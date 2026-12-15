package com.efira.app.speedtest

/** Why a series of tests ended. DONE: [SpeedOptions.repeat] was turned off. FAILED: a failure that a retry can't help. */
enum class SeriesEnd { DONE, STOPPED, LIMIT, FAILED }

/**
 * Tests repeated until stopped ([SpeedOptions.repeat]). Kept in [SpeedTestState], so the state counts as running between
 * two tests too. Times are elapsedRealtime, except [since].
 */
data class SpeedSeries(
    /** Start, epoch ms: the series' results are those in the history from here on. */
    val since: Long,
    val startedAt: Long,
    /** Tests with a result, and failed ones. */
    val tests: Int = 0,
    val failed: Int = 0,
    /** Moved by the ended tests, failed ones included. */
    val bytes: Long = 0,
    /** When the next test starts; 0 while one runs and after the end. */
    val nextAt: Long = 0,
    val endedAt: Long = 0,
    val end: SeriesEnd? = null,
) {
    val going: Boolean get() = end == null

    val waiting: Boolean get() = going && nextAt > 0

    /** The series once [test] has ended ([Phase.DONE] or [Phase.FAILED]), under the current [options]. */
    fun after(test: SpeedTestState, options: SpeedOptions, now: Long): SpeedSeries {
        val done = test.phase == Phase.DONE
        val counted = copy(
            tests = tests + if (done) 1 else 0,
            failed = failed + if (!done && test.failure != Failure.STOPPED) 1 else 0,
            bytes = bytes + test.moved,
        )
        val end = when {
            options.overLimit(counted.bytes) -> SeriesEnd.LIMIT
            test.failure == Failure.STOPPED -> SeriesEnd.STOPPED
            test.failure in FINAL -> SeriesEnd.FAILED
            !options.repeat -> SeriesEnd.DONE
            else -> null
        }
        if (end != null) return counted.ended(end, now)
        val wait = if (done) options.pause else maxOf(options.pause, RETRY_SECONDS)
        // At least 1: 0 means that no test waits.
        return counted.copy(nextAt = (now + wait * 1000L).coerceAtLeast(1))
    }

    fun ended(end: SeriesEnd, now: Long): SpeedSeries = if (going) copy(nextAt = 0, endedAt = now, end = end) else this

    companion object {
        /** The least time before a failed test or script repetition is tried again, s: without a network it fails at once. */
        const val RETRY_SECONDS = 5

        /** Failures that stay until something is changed by hand; for [Failure.RATE_LIMITED] a retry prolongs the limit. */
        private val FINAL = setOf(Failure.CONSENT, Failure.DAILY_LIMIT, Failure.LOCAL_NETWORK, Failure.RATE_LIMITED)
    }
}

/** False for servers whose terms rule out unattended tests ([SpeedProvider.inScripts]): they run one test at a time. */
internal val SpeedServer.repeats: Boolean get() = kind.provider?.inScripts != false
