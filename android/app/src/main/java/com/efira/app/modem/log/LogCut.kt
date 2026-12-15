package com.efira.app.modem.log

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile

/**
 * A part of a log, [from] to [to], as a log of its own. Chunks wholly inside are copied byte for byte; only the chunks
 * at the part's edges (and an open end) are unpacked, cut and packed again, so cutting an 8-hour log repacks a few
 * hundred kilobytes. What the part needs from before its start ([ModemSession.lead]) goes first, in a chunk of its own.
 * Raw DIAG goes along, or not at all.
 */
object LogCut {
    /** Bytes the part is expected to take: its records and its raw DIAG. */
    class Size(val records: Long, val diag: Long)

    /**
     * Expected size of [opened]'s part [from]..[to]: each chunk's packed bytes in proportion to its time inside, the
     * open end's records as they will pack. A log still written has records after the file was read, up to [until];
     * they count at the rate of the rest.
     */
    fun estimate(opened: OpenedLog, from: Long, to: Long, until: Long? = null): Size {
        fun bytes(chunk: ChunkInfo): Double =
            if (chunk.codec == LogFormat.OPEN) chunk.packedLength * OPEN_PACKED else (LogFormat.CHUNK_HEADER + chunk.packedLength).toDouble()
        fun share(chunks: List<ChunkInfo>): Long {
            var sum = 0.0
            for (chunk in chunks) {
                val span = chunk.lastAt - chunk.firstAt
                val inside = minOf(to, chunk.lastAt) - maxOf(from, chunk.firstAt)
                if (inside < 0) continue
                sum += bytes(chunk) * (if (span <= 0) 1.0 else inside.toDouble() / span)
            }
            val first = chunks.minOfOrNull { it.firstAt }
            val last = chunks.maxOfOrNull { it.lastAt }
            if (until != null && first != null && last != null && until > last && last > first) {
                sum += chunks.sumOf(::bytes) / (last - first) * (minOf(to, until) - maxOf(from, last)).coerceAtLeast(0)
            }
            return sum.toLong()
        }
        return Size(share(opened.chunks), share(opened.diag))
    }

    /**
     * [estimate]'s [OpenedLog]: the open end too, as far as it reads while written ([LogFormat.open]); else the
     * sealed chunks alone.
     */
    fun chunksOf(file: File): OpenedLog? = runCatching { LogFormat.open(file) }.recoverCatching { LogFormat.open(file, openEnd = false) }.getOrNull()

    /**
     * Writes [source]'s part [from]..[to] into [target], [lead] first; with [diag], its raw DIAG too. Without
     * [openEnd] the source's open end is left out (a log being written: [ModemSession.checkpoint] sealed what came
     * before). Blocking; [progress] 0…1 may throw to cancel. Throws [LogStore.EmptyLog] when the part holds nothing;
     * [target] is deleted on any failure.
     */
    fun write(
        source: File, target: File, from: Long, to: Long, lead: List<LogRecord>, diag: Boolean, openEnd: Boolean = true,
        progress: (Float) -> Unit = {},
    ) {
        try {
            val opened = LogFormat.open(source, openEnd)
            val chunks = (opened.chunks + if (diag) opened.diag else emptyList())
                .filter { it.lastAt >= from && it.firstAt <= to }
                .sortedBy { it.offset }
            val total = chunks.sumOf { it.packedLength.toLong() }.coerceAtLeast(1)
            var done = 0L
            var kept = 0
            RandomAccessFile(source, "r").use { input ->
                FileOutputStream(target).use { file ->
                    val out = BufferedOutputStream(file, 256 * 1024)
                    out.write(LogFormat.header(meta(opened.meta, from)))
                    packed(lead, LogFormat.RECORDS).forEach { out.chunk(it) }
                    for (chunk in chunks) {
                        if (chunk.codec != LogFormat.OPEN && chunk.firstAt >= from && chunk.lastAt <= to) {
                            // Whole: header and packed bytes as they are.
                            val bytes = ByteArray(LogFormat.CHUNK_HEADER + chunk.packedLength)
                            input.seek(chunk.offset - LogFormat.CHUNK_HEADER)
                            input.readFully(bytes)
                            out.write(bytes)
                            if (chunk.kind == LogFormat.RECORDS) kept += chunk.records
                        } else {
                            // A damaged chunk is left out, as a reader leaves it.
                            val records = try {
                                LogFormat.records(input.channel, chunk)
                            } catch (_: IOException) {
                                emptyList()
                            }
                            val inside = records.filter { it.at in from..to }
                            if (chunk.kind == LogFormat.RECORDS) kept += inside.size
                            packed(inside, chunk.kind).forEach { out.chunk(it) }
                        }
                        done += chunk.packedLength
                        progress(done.toFloat() / total)
                    }
                    out.flush()
                    file.fd.sync()
                }
            }
            if (kept == 0 || LogFormat.open(target).chunks.isEmpty()) throw LogStore.EmptyLog()
        } catch (failure: Throwable) {
            target.delete()
            throw failure
        }
    }

    /** The source's description, starting at the part. */
    private fun meta(meta: LogMeta, from: Long) = LogMeta(
        startedAt = maxOf(meta.startedAt, from), app = meta.app, device = meta.device, android = meta.android, zone = meta.zone,
        commit = meta.commit, chip = meta.chip, baseband = meta.baseband, firmware = meta.firmware, fingerprint = meta.fingerprint,
        helpers = meta.helpers, anonymous = meta.anonymous,
    )

    /** [records] packed into chunks of [kind], [CHUNK_BYTES] of records each at most. */
    private fun packed(records: List<LogRecord>, kind: Int): List<PackedChunk> {
        val out = ArrayList<PackedChunk>()
        val builder = ChunkBuilder()
        fun seal() {
            val sealed = builder.seal() ?: return
            out += if (kind == LogFormat.DIAG) sealed.pack(LogFormat.LZMA2, kind = LogFormat.DIAG, preset = DIAG_PRESET) else sealed.pack()
        }
        for (record in records) {
            builder.put(record)
            if (builder.rawSize >= if (kind == LogFormat.DIAG) DIAG_CHUNK_BYTES else CHUNK_BYTES) seal()
        }
        seal()
        return out
    }

    private fun java.io.OutputStream.chunk(chunk: PackedChunk) {
        write(LogFormat.chunkHeader(chunk))
        write(chunk.packed)
    }

    private const val CHUNK_BYTES = 512 * 1024
    private const val DIAG_CHUNK_BYTES = 1024 * 1024

    /** As the log was written: raw DIAG is packed for speed. */
    private const val DIAG_PRESET = 1

    /** Records pack to 7–10 % of their size (LZMA2, phone logs). */
    private const val OPEN_PACKED = 0.1
}
