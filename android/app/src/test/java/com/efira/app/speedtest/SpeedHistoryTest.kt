package com.efira.app.speedtest

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SpeedHistoryTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val file by lazy { File(folder.root, "speedtest/history.jsonl") }

    @After
    fun end() = scope.cancel()

    private fun result(at: Long, points: Int = 3) = SpeedResult(
        at = at, server = "Test \"stand\"", serverKind = ServerKind.LIBRESPEED, where = "line\nbreak", transport = Transport.CELLULAR,
        pingMs = 12.5, jitterMs = 1.0, downBps = 1e8, upBps = null, downPingMs = null, downJitterMs = null, upPingMs = null, upJitterMs = null,
        downPeakBps = 1.2e8, upPeakBps = null, downAverageBps = 9e7, upAverageBps = null, bytes = 1_000, streams = 4, upStreams = null,
        autoStreams = true, downMs = 10_000, upMs = null, cell = null, cellCount = 0, downCurve = List(points) { 90.5f + it }, upCurve = emptyList(),
    )

    private fun open(before: List<SpeedResult> = emptyList(), onMoved: () -> Unit = {}) =
        SpeedHistory(file, scope, { before }, onMoved).also { runBlocking { it.settled() } }

    private fun SpeedHistory.put(result: SpeedResult) = runBlocking { add(result) }

    private fun SpeedHistory.times() = runBlocking { settled(); list.value.map { it.at } }

    @Test
    fun keepsResultsOverARestart() {
        val first = open()
        first.put(result(1))
        first.put(result(2))
        assertEquals(listOf(2L, 1L), first.times())
        val again = open()
        assertEquals(listOf(2L, 1L), again.times())
        val read = again.list.value.first()
        assertEquals("Test \"stand\"", read.server)
        assertEquals("line\nbreak", read.where)
        assertEquals(listOf(90.5f, 91.5f, 92.5f), read.downCurve)
        assertEquals(1e8, read.downBps!!, 0.0)
    }

    @Test
    fun deletesAndClears() {
        val history = open()
        for (at in 1L..3) history.put(result(at))
        history.delete(2)
        assertEquals(listOf(3L, 1L), history.times())
        assertEquals(listOf(3L, 1L), open().times())
        history.clear()
        history.put(result(9))
        assertEquals(listOf(9L), history.times())
        assertEquals(listOf(9L), open().times())
    }

    @Test
    fun aLineCutShortSpoilsOnlyItself() {
        open().apply { put(result(1)); put(result(2)); times() }
        file.writeText(file.readText().dropLast(40))
        val history = open()
        assertEquals(listOf(1L), history.times())
        history.put(result(3))
        history.times()
        assertEquals(listOf(3L, 1L), open().times())
    }

    @Test
    fun takesOverTheOldHistoryOnce() {
        var moved = 0
        val history = open(before = listOf(result(5), result(4))) { moved++ }
        assertEquals(listOf(5L, 4L), history.times())
        assertEquals(1, moved)
        assertEquals(listOf(5L, 4L), open().times())
        // Moved, but the preferences still had it (the process ended in between): no doubles.
        assertEquals(listOf(5L, 4L), open(before = listOf(result(5), result(4))).times())
    }

    @Test
    fun keepsTheOldHistoryWhereTheFileCannotBeWritten() {
        File(folder.root, "speedtest").writeText("a file where the folder should be")
        var moved = false
        val history = open(before = listOf(result(5))) { moved = true }
        assertEquals(listOf(5L), history.times())
        assertFalse(moved)
    }

    @Test
    fun aTestDuringTheReadingIsKept() {
        open().apply { for (at in 1L..50) put(result(at)); times() }
        val history = SpeedHistory(file, scope)
        history.put(result(60))
        assertEquals(51, history.times().size)
        assertEquals(60L, history.list.value.first().at)
        assertEquals(51, open().times().size)
    }

    @Test
    fun theOldestLeaveOnceItIsFull() {
        val full = SpeedHistory.SIZE + SpeedHistory.SPARE
        file.parentFile!!.mkdirs()
        file.writeText((1L..full).joinToString("") { "\n" + result(it, points = 130).toJson() })
        val history = open()
        assertEquals(SpeedHistory.SIZE, history.times().size)
        assertEquals(full, file.readLines().count { it.isNotBlank() })
        history.put(result(full + 1L))
        assertEquals(full + 1L, history.times().first())
        assertEquals(SpeedHistory.SIZE, history.list.value.size)
        assertEquals(SpeedHistory.SIZE, file.readLines().count { it.isNotBlank() })
        assertTrue(open().times().first() == full + 1L)
    }
}
