package com.efira.app.ui.modem

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.efira.app.EfiraApp
import com.efira.app.R
import com.efira.app.modem.log.LogCut
import com.efira.app.modem.log.LogStore
import com.efira.app.modem.log.ModemSession
import com.efira.app.ui.components.AppButton
import com.efira.app.ui.components.AppTextField
import com.efira.app.ui.components.ButtonKind
import com.efira.app.ui.components.GlassModalSheet
import com.efira.app.ui.settings.SwitchRow
import com.efira.app.ui.statistics.Hairline
import com.efira.app.ui.theme.AppType
import com.efira.app.ui.theme.appColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A part of [session] to keep as a log of its own: [from]..[to] of [source], its file; [live] while it is recorded. */
internal class CutRequest(val session: ModemSession, val source: File, val live: Boolean, val from: Long, val to: Long)

/**
 * Saves a part of a log ([LogCut]) among the saved logs, by its source's folder unless another is picked; raw DIAG
 * can stay out. A saved log can be replaced by its part instead: the part takes its name and folder, and opens in
 * its place. Closing the sheet stops the saving. [onSaved] gets the new log's name.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CutSheet(request: CutRequest?, services: EfiraApp.Services, onDismiss: () -> Unit, onSaved: (String) -> Unit) {
    val colors = appColors
    val context = LocalContext.current
    val store = services.modem.logs
    val player = services.modemPlayer
    val shown = remember { mutableStateOf<CutRequest?>(null) }
    request?.let { shown.value = it }
    // A request holds its session: dropped once the sheet has gone.
    LaunchedEffect(request) {
        if (request != null) return@LaunchedEffect
        delay(GONE_MS)
        shown.value = null
    }
    val scope = rememberCoroutineScope()
    // The listed log the part comes from: its folder, and the log to replace. None for a log being recorded or opened from elsewhere.
    val entry by produceState<LogStore.Entry?>(null, request) {
        value = request?.takeIf { !it.live }?.let { cut -> withContext(Dispatchers.IO) { runCatching { store.entryOf(cut.source) }.getOrNull() } }
    }
    val folders by produceState(emptyList<String>(), request) {
        if (request != null) value = withContext(Dispatchers.IO) { runCatching { store.listing().folders }.getOrDefault(emptyList()) }
    }
    val size by produceState<LogCut.Size?>(null, request) {
        value = request?.let { cut ->
            withContext(Dispatchers.IO) {
                LogCut.chunksOf(cut.source)?.let { LogCut.estimate(it, cut.from, cut.to, until = cut.session.lastAt.takeIf { cut.live }) }
            }
        }
    }
    var name by remember(request) { mutableStateOf(request?.let(::partName).orEmpty()) }
    var into by remember(request) { mutableStateOf<String?>(null) }
    LaunchedEffect(entry) { entry?.folder?.let { into = it } }
    var keepDiag by remember(request) { mutableStateOf(true) }
    var replace by remember(request) { mutableStateOf(false) }
    var making by remember { mutableStateOf<Float?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var failure by remember(request) { mutableStateOf<String?>(null) }

    fun stop() {
        job?.cancel()
        job = null
        making = null
    }
    LaunchedEffect(request) { if (request == null) stop() }

    fun save(cut: CutRequest) {
        failure = null
        making = 0f
        val original = entry?.takeIf { replace && it.saved }
        val wanted = LogStore.clean(original?.name ?: name).ifEmpty { partName(cut) }
        val folder = if (original != null) original.folder else into
        val diag = keepDiag
        job = scope.launch {
            try {
                val part = withContext(Dispatchers.IO) {
                    // A log being recorded: what came so far goes to disk first, so it is read from the file.
                    if (cut.live) cut.session.checkpoint()
                    val target = store.partFile(wanted)
                    LogCut.write(cut.source, target, cut.from, cut.to, cut.session.lead(cut.from, cut.to), diag, openEnd = !cut.live) {
                        ensureActive()
                        making = it
                    }
                    target
                }
                if (original == null) {
                    withContext(Dispatchers.IO) { store.saveCopy(part, wanted, folder) }
                    store.lastFolder = folder
                    onSaved(wanted)
                    return@launch
                }
                // The original goes, then the part takes its place and opens instead.
                val opened = withContext(Dispatchers.IO) {
                    val gone = store.delete(original)
                    store.saveCopy(part, wanted, folder)
                    if (!gone) return@withContext null
                    store.listing().entries.firstOrNull { it.saved && it.name.equals(wanted, ignoreCase = true) && it.folder.equals(folder, ignoreCase = true) }
                        ?.let { store.readable(it, keep = null) }
                }
                if (opened == null) {
                    onSaved(wanted)
                    return@launch
                }
                onDismiss()
                player.open(opened, { wrong -> Toast.makeText(context, logFailure(context, wrong), Toast.LENGTH_LONG).show() })
            } catch (stopped: CancellationException) {
                throw stopped
            } catch (wrong: Exception) {
                failure = if (wrong is LogStore.EmptyLog) context.getString(R.string.modem_trim_nothing) else context.getString(R.string.modem_trim_failed, wrong.message ?: wrong.javaClass.simpleName)
            } finally {
                making = null
            }
        }
    }

    GlassModalSheet(request != null, onDismiss, cornerRadius = 14.dp) {
        val cut = shown.value ?: return@GlassModalSheet
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 10.dp)) {
            Text(stringResource(R.string.modem_trim_title), style = AppType.base.copy(fontWeight = FontWeight(500)), color = colors.foreground)
            val bytes = size?.let { it.records + if (keepDiag) it.diag else 0 }
            Text(
                listOfNotNull(
                    replayClock(cut.from) + " – " + replayClock(cut.to), duration(cut.to - cut.from),
                    bytes?.let { stringResource(R.string.modem_trim_size, sizeText(it)) },
                ).joinToString(" · "),
                style = AppType.xs, color = colors.mutedForeground,
            )
        }
        Hairline(colors.border)
        val canReplace = entry?.saved == true
        com.efira.app.ui.filters.Reveal(!replace || !canReplace) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                AppTextField(
                    name, { name = it }, stringResource(R.string.modem_log_name), Modifier.fillMaxWidth(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                )
                if (folders.isNotEmpty()) {
                    Text(stringResource(R.string.modem_log_into), style = AppType.xs, color = colors.mutedForeground, modifier = Modifier.padding(top = 2.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        FolderChip(into == null, stringResource(R.string.modem_log_no_folder), null) { into = null }
                        for (folder in folders) FolderChip(folder.equals(into, ignoreCase = true), folder, R.drawable.ic_folder) { into = folder }
                    }
                }
            }
        }
        val diagBytes = size?.diag ?: 0L
        com.efira.app.ui.filters.Reveal(diagBytes > 0) {
            SwitchRow(stringResource(R.string.modem_trim_diag), stringResource(R.string.modem_trim_diag_hint, sizeText(diagBytes)), keepDiag, enabled = making == null) { keepDiag = it }
        }
        com.efira.app.ui.filters.Reveal(canReplace) {
            SwitchRow(
                stringResource(R.string.modem_trim_replace), stringResource(R.string.modem_trim_replace_hint, entry?.name.orEmpty()), replace, enabled = making == null,
            ) { replace = it }
        }
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (cut.live) Text(stringResource(R.string.modem_trim_live), style = AppType.xs, color = colors.mutedForeground)
            com.efira.app.ui.filters.Reveal(failure != null) {
                val said = remember { mutableStateOf("") }
                failure?.let { said.value = it }
                Text(said.value, style = AppType.xs, color = colors.destructive)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton(stringResource(R.string.modem_log_cancel), { if (making != null) stop() else onDismiss() }, Modifier.weight(1f), kind = ButtonKind.OUTLINE, height = 38.dp)
                val progress = making
                AppButton(
                    when {
                        progress != null -> stringResource(R.string.modem_trim_making, (progress * 100).toInt().coerceIn(0, 100))
                        replace && canReplace -> stringResource(R.string.modem_trim_replace_button)
                        else -> stringResource(R.string.modem_log_save)
                    },
                    { save(cut) },
                    Modifier.weight(1f),
                    enabled = progress == null && (replace && canReplace || LogStore.clean(name).isNotEmpty()), height = 38.dp,
                )
            }
        }
        Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.ime.exclude(WindowInsets.navigationBars)))
    }
}

/**
 * A part's name: a named log's name with the part's clock times, "Drive (12-41–12-55)"; a session never named (its
 * name is its start) gets the part's own start, as sessions do.
 */
private fun partName(cut: CutRequest): String {
    val base = cut.source.nameWithoutExtension
    if (STAMPED.matches(base)) return LogStore.stamp(cut.from)
    val clock = SimpleDateFormat("HH-mm", Locale.US)
    return "$base (${clock.format(Date(cut.from))}–${clock.format(Date(cut.to))})"
}

/** [LogStore.stamp]'s names, numbered or not. */
private val STAMPED = Regex("""\d{4}-\d{2}-\d{2} \d{2}-\d{2}-\d{2}(?: \(\d+\))?""")

/** Past the sheet's way out. */
private const val GONE_MS = 400L
