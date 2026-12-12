package com.efira.app.speedtest

import android.content.Context
import androidx.annotation.FontRes
import androidx.annotation.StringRes
import com.efira.app.R
import okhttp3.OkHttpClient
import java.io.Closeable
import java.io.IOException
import java.net.DatagramSocket
import java.util.concurrent.atomic.AtomicLong

/**
 * A source of servers beyond the built-in kinds: its own [kind], a server list, and its own measurement ([protocol])
 * instead of plain HTTP. [SpeedProviders.all] lists the registered providers.
 */
internal interface SpeedProvider {
    /** Its servers' kind (its [ServerKind.provider] is this). */
    val kind: ServerKind

    /** Display name. */
    @get:StringRes
    val label: Int

    /** Message for a server list that failed to load. */
    @get:StringRes
    val listError: Int

    /** Preference key for the server picked from its list. */
    val savedKey: String

    /** True if its servers can measure packet loss. */
    val countsLoss: Boolean

    /** Its servers matching [search] (nearby ones when empty); throws [IOException] if the list fails to load. */
    suspend fun servers(context: Context, search: String): List<SpeedServer>

    /** Measures [server] over [client] (bound to the tested network) for one test; [Protocol.close] at the end. */
    fun protocol(client: OkHttpClient, server: SpeedServer): Protocol

    /** Typeface for the dial's figure on the whole page (not only its servers); null: [DialFigures.OPEN]. */
    val dialFigures: DialFigures? get() = null
}

/** Typeface of the dial's figure: font, size and letter spacing. */
internal class DialFigures(@FontRes val font: Int, val sizeSp: Float, val trackingEm: Float) {
    companion object {
        /**
         * A static Roboto Flex cut (wght 270, wdth 70, opsz 144; digits and a few marks), sized and
         * spaced to match the digits on common speed test dials.
         */
        val OPEN = DialFigures(R.font.roboto_flex_dial, sizeSp = 46.0f, trackingEm = 0.069f)

        /** The dial typeface: a provider's own, else [OPEN]. */
        val shown: DialFigures get() = SpeedProviders.all.firstNotNullOfOrNull { it.dialFigures } ?: OPEN
    }
}

/** The registered providers. */
internal object SpeedProviders {
    val all: List<SpeedProvider> get() = speedProviders
}

/**
 * How one test measures a provider's server instead of [Meter]'s HTTP requests: ping, connections, loaded ping, its own
 * figure and stop rule ([Figure]), auto connection counts, packet loss. A direction's connections close together
 * ([shut]), so whatever waits on one ends at once.
 */
internal interface Protocol : Closeable {
    /** Idle ping before the transfers: [count] replies, each passed to [onSample], ms. */
    suspend fun ping(count: Int, onSample: (Double) -> Unit): PingResult

    /** A direction starts: allows its connections. */
    fun open()

    /** The direction ended or was stopped: closes all its connections, and any opened before the next [open]. */
    fun shut()

    /** The server's own upload count for a direction of at most [maxMs]; null if it keeps none. */
    suspend fun uploadCount(maxMs: Long): ServerCount?

    /**
     * One connection moving data in [chunk]s while [active], reporting each piece to [count]. Returns when done or when
     * [active] turns false; throws [IOException] if it breaks (the stream then opens another).
     */
    suspend fun carry(upload: Boolean, chunk: Long, active: () -> Boolean, count: (Long) -> Unit)

    /** Loaded ping until [deadline] (ns): every reply into [latencies], some passed to [onLatency]. */
    suspend fun loadedPing(deadline: AtomicLong, latencies: MutableList<Double>, onLatency: (Double) -> Unit)

    /** Result of the loaded ping [samples]; null without any. */
    fun pingResult(samples: List<Double>): PingResult?

    /** Its figure and stop rule for one direction of at most [maxMs]. */
    fun figure(maxMs: Long, upload: Boolean): Figure

    /** Auto: initial connections of a direction; null: as for HTTP servers. */
    fun autoFirst(upload: Boolean): Int?

    /** Auto: maximum connections of a direction; null: as for HTTP servers. */
    fun autoMost(upload: Boolean): Int?

    /** Auto download: connections needed for [bitsPerSecond] at idle ping [pingMs], at most [most]. */
    fun autoStreams(bitsPerSecond: Double, pingMs: Double, most: Int): Int

    /** Auto download: how often the count is revised in the first half of the time, ms. */
    val autoStepMs: Long

    /** Starts packet-loss pings beside the transfers over a socket from [udp]; null where unsupported. */
    suspend fun startLoss(udp: () -> DatagramSocket): LossCount?
}

/** Upload bytes received, as reported by the server. */
internal fun interface ServerCount {
    /** Reads the server's counts as they come (ms from its first byte, bytes) until the connection ends. */
    fun read(onCount: (atMs: Long, bytes: Long) -> Unit)
}

/** A provider's own running figure for a direction, and when the direction may end. */
internal interface Figure {
    /** Reading interval, ms: [Meter.STEP_MS] or an integer fraction of it. */
    val stepMs: Long

    /** Records the bytes moved by [atMs], at every reading. */
    fun record(atMs: Long, bytes: Long)

    /** The figure at [atMs] with [bytes] moved and [progress] of the maximum time elapsed, bit/s. */
    fun figure(atMs: Long, bytes: Long, progress: Double): Double

    /** Checked at every reading with the current figure: true once the direction may end (after its minimum time). */
    fun stop(bitsPerSecond: Double, atMs: Long, bytes: Long): Boolean
}

/** A packet-loss measurement in progress. */
internal interface LossCount {
    /**
     * Ends it and asks the server for the loss, percent; null if it counted none or didn't say. [quick]: the test was
     * stopped manually, so the reply gets little time.
     */
    suspend fun finish(quick: Boolean = false): Double?

    /** Abandons it without a result. */
    fun close()
}
