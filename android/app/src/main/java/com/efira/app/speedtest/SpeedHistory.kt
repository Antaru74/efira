package com.efira.app.speedtest

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.io.File

/**
 * Finished speed tests, the last [SIZE]. [file] holds one JSON object per line, oldest first: a test appends its line,
 * where a preferences string would be written whole each time (a full history is about 3 MB). Until it is read ([settled]),
 * [list] is empty.
 */
internal class SpeedHistory(
    private val file: File,
    private val scope: CoroutineScope,
    /** Results stored elsewhere before [file] was; [onMoved] is called once they are in it. */
    private val before: () -> List<SpeedResult> = { emptyList() },
    private val onMoved: () -> Unit = {},
) {
    private val _list = MutableStateFlow<List<SpeedResult>>(emptyList())

    /** Newest first. */
    val list: StateFlow<List<SpeedResult>> = _list

    /** Takes one task at a time, in order: the reading first, then every change to [list] and the file. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val io = Dispatchers.IO.limitedParallelism(1)

    /** Lines in [file]; used on [io] only. */
    private var lines = 0

    /** Started by the first use, or [READ_AFTER_MS] after the start: reading a full history at once would hold up the app's opening. */
    private val reading = scope.launch(io, CoroutineStart.LAZY) { read() }

    init {
        scope.launch {
            delay(READ_AFTER_MS)
            reading.start()
        }
    }

    /** Waits until the history is read and every change so far is made. */
    suspend fun settled() = inTurn {}.join()

    /** Returns once [list] has the result; it is kept even if the caller is cancelled meanwhile. */
    suspend fun add(result: SpeedResult) = inTurn {
        _list.value = (listOf(result) + _list.value).take(SIZE)
        append(result)
    }.join()

    fun delete(at: Long) = change { list -> list.filterNot { it.at == at } }

    fun clear() = change { emptyList() }

    private fun change(edit: (List<SpeedResult>) -> List<SpeedResult>) {
        inTurn {
            _list.value = edit(_list.value)
            rewrite(_list.value)
        }
    }

    private fun inTurn(task: () -> Unit): Job {
        reading.start()
        return scope.launch(io) { task() }
    }

    private fun read() {
        val saved = runCatching { if (file.exists()) file.useLines { all -> all.filter { it.isNotBlank() }.onEach { lines++ }.mapNotNull(::parse).toList() } else emptyList() }
            .getOrDefault(emptyList())
        val moved = before()
        // A result may be in both if the process ended before [onMoved].
        val all = (saved + moved).distinctBy { it.at }.sortedByDescending { it.at }.take(SIZE)
        _list.value = all
        if (moved.isNotEmpty()) {
            if (rewrite(all)) onMoved()
        } else if (lines > SIZE + SPARE) {
            rewrite(all)
        }
    }

    /** Null for a line cut short by the process's end. */
    private fun parse(line: String): SpeedResult? = runCatching { SpeedResult.fromJson(Json.parseToJsonElement(line).jsonObject) }.getOrNull()

    /** The line break comes first, so a line cut short spoils only itself. */
    private fun append(result: SpeedResult) {
        runCatching {
            file.parentFile?.mkdirs()
            file.appendText("\n" + result.toJson())
            if (++lines > SIZE + SPARE) rewrite(_list.value)
        }
    }

    /** False if it could not be written: the file then stays as it was. */
    private fun rewrite(results: List<SpeedResult>): Boolean = runCatching {
        file.parentFile?.mkdirs()
        val whole = File(file.path + ".tmp")
        whole.bufferedWriter().use { out -> for (result in results.asReversed()) out.append('\n').append(result.toJson().toString()) }
        whole.renameTo(file).also { if (it) lines = results.size }
    }.getOrDefault(false)

    companion object {
        /** Repeated tests make about a hundred an hour. */
        const val SIZE = 2_000

        private const val READ_AFTER_MS = 5_000L

        /** Lines beyond [SIZE] before the file is written anew without the oldest. */
        const val SPARE = 200
    }
}
