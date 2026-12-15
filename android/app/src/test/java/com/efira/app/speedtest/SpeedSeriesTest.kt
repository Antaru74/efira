package com.efira.app.speedtest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedSeriesTest {
    private val options = SpeedOptions(repeat = true, pause = 0, limitGb = 1)
    private val series = SpeedSeries(since = 1_000, startedAt = 100)

    private fun done(down: Long = 100_000_000, up: Long = 20_000_000, failure: Failure? = null) =
        SpeedTestState(Phase.DONE, downBytes = down, upBytes = up, failure = failure, series = series)

    private fun failed(failure: Failure, down: Long? = null) = SpeedTestState(Phase.FAILED, downBytes = down, failure = failure, series = series)

    @Test
    fun goesOnAfterATest() {
        val after = series.after(done(), options.copy(pause = 15), now = 50_000)
        assertNull(after.end)
        assertTrue(after.waiting)
        assertEquals(1, after.tests)
        assertEquals(120_000_000, after.bytes)
        assertEquals(65_000, after.nextAt)
        // Between two tests the state still counts as running, though no test is under way.
        val between = done().copy(series = after)
        assertTrue(between.running)
        assertFalse(between.testing)
    }

    @Test
    fun noPauseStartsTheNextAtOnce() {
        val after = series.after(done(), options, now = 50_000)
        assertTrue(after.waiting)
        assertEquals(50_000, after.nextAt)
    }

    @Test
    fun aFailedTestIsRetriedAfterAPause() {
        for (failure in listOf(Failure.NO_CELLULAR, Failure.NO_NETWORK, Failure.SERVER, Failure.VPN)) {
            val after = series.after(failed(failure, down = 30_000_000), options, now = 50_000)
            assertTrue("$failure", after.waiting)
            assertEquals(50_000L + SpeedSeries.RETRY_SECONDS * 1000, after.nextAt)
            assertEquals(0, after.tests)
            assertEquals(1, after.failed)
            assertEquals(30_000_000, after.bytes)
        }
        // A longer pause stands.
        assertEquals(110_000, series.after(failed(Failure.SERVER), options.copy(pause = 60), now = 50_000).nextAt)
    }

    @Test
    fun endsWhereARetryCannotHelp() {
        for (failure in listOf(Failure.CONSENT, Failure.DAILY_LIMIT, Failure.LOCAL_NETWORK, Failure.RATE_LIMITED)) {
            val after = series.after(failed(failure), options, now = 50_000)
            assertEquals(SeriesEnd.FAILED, after.end)
            assertEquals(50_000, after.endedAt)
            assertFalse(failed(failure).copy(series = after).running)
        }
    }

    @Test
    fun stopEndsItAndKeepsAPartialResult() {
        val partial = series.after(done(failure = Failure.STOPPED), options, now = 50_000)
        assertEquals(SeriesEnd.STOPPED, partial.end)
        assertEquals(1, partial.tests)
        val early = series.after(failed(Failure.STOPPED), options, now = 50_000)
        assertEquals(SeriesEnd.STOPPED, early.end)
        assertEquals(0, early.tests)
        assertEquals(0, early.failed)
    }

    @Test
    fun endsAtTheDataLimit() {
        val before = series.copy(tests = 7, bytes = 900_000_000)
        // Cut short by the limit, the test ends as if stopped; the limit is the reason.
        assertEquals(SeriesEnd.LIMIT, before.after(done(down = 100_000_000, up = 0, failure = Failure.STOPPED), options, now = 1).end)
        assertNull(before.after(done(down = 99_999_999, up = 0), options, now = 1).end)
        assertNull(before.after(done(down = 100_000_000, up = 0), options.copy(limitGb = 0), now = 1).end)
    }

    @Test
    fun turningRepeatOffEndsItAfterTheTest() {
        assertEquals(SeriesEnd.DONE, series.after(done(), options.copy(repeat = false), now = 1).end)
    }

    @Test
    fun anEndedSeriesKeepsItsReason() {
        val ended = series.ended(SeriesEnd.LIMIT, 10)
        assertEquals(ended, ended.ended(SeriesEnd.STOPPED, 20))
    }

    @Test
    fun serversWithoutUnattendedTestsDoNotRepeat() {
        assertTrue(SpeedServer.CLOUDFLARE.repeats)
        val mlab = SpeedServer("m", "M-Lab", MlabProvider.kind, SpeedServer.CLOUDFLARE.base)
        assertFalse(mlab.repeats)
    }
}
