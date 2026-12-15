package com.efira.app.modem.sec

import com.efira.app.modem.qc.CaCombo
import com.efira.app.modem.qc.ComboBand
import java.util.zip.CRC32

/**
 * A carrier configuration sequence of a Pixel's Shannon modem (`/vendor/firmware/carrierconfig/confseqs/<sha1>`): NV
 * values the modem writes for a carrier, by NV id (CRC-32 of the NV name). The file is a protocol buffer — 1 version,
 * 2 name, 4 repeated item {1 id, 2 repeated value {3 number}} — stored as is or LZ4-compressed behind a `CLZ4` header
 * (u32 size, u32 compressed size, u32 checksum, LE). A value without its number is 0 (proto3 leaves zeros out).
 */
class Confseq(val name: String, val items: List<Pair<Long, List<Long>>>) {
    companion object {
        /** Null if [bytes] is not a confseq. */
        fun parse(bytes: ByteArray): Confseq? = runCatching {
            val raw = if (bytes.size >= 16 && bytes[0] == 'C'.code.toByte() && bytes[1] == 'L'.code.toByte() &&
                bytes[2] == 'Z'.code.toByte() && bytes[3] == '4'.code.toByte()
            ) {
                val size = le32(bytes, 4)
                val packed = le32(bytes, 8)
                lz4(bytes, 16, packed, size)
            } else {
                bytes
            }
            var name: String? = null
            val items = ArrayList<Pair<Long, List<Long>>>()
            fields(raw) { field, value ->
                when (field) {
                    2 -> name = String(value as ByteArray, Charsets.UTF_8)
                    4 -> {
                        var id = -1L
                        val values = ArrayList<Long>()
                        fields(value as ByteArray) { inner, part ->
                            when (inner) {
                                1 -> id = part as Long
                                2 -> {
                                    var number = 0L
                                    fields(part as ByteArray) { f, v -> if (f == 3 && v is Long) number = v }
                                    values += number
                                }
                            }
                        }
                        if (id >= 0) items += id to values
                    }
                }
            }
            Confseq(name ?: return null, items)
        }.getOrNull()

        /** An NV name's id in confseqs. */
        fun id(name: String): Long = CRC32().apply { update(name.toByteArray(Charsets.US_ASCII)) }.value

        private fun le32(b: ByteArray, at: Int): Int =
            (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8) or ((b[at + 2].toInt() and 0xFF) shl 16) or ((b[at + 3].toInt() and 0xFF) shl 24)

        /** An LZ4 block ([length] bytes at [from]) into [size] bytes; throws on a malformed block. */
        internal fun lz4(src: ByteArray, from: Int, length: Int, size: Int): ByteArray {
            require(size in 0..MAX_SIZE && from + length <= src.size)
            val out = ByteArray(size)
            var i = from
            val end = from + length
            var o = 0
            while (i < end) {
                val token = src[i++].toInt() and 0xFF
                var literals = token ushr 4
                if (literals == 15) do { val b = src[i++].toInt() and 0xFF; literals += b } while (b == 255)
                System.arraycopy(src, i, out, o, literals)
                i += literals
                o += literals
                if (i >= end) break
                val offset = (src[i].toInt() and 0xFF) or ((src[i + 1].toInt() and 0xFF) shl 8)
                i += 2
                var match = token and 15
                if (match == 15) do { val b = src[i++].toInt() and 0xFF; match += b } while (b == 255)
                match += 4
                require(offset in 1..o)
                // Byte by byte: a match may overlap what it copies.
                repeat(match) { out[o] = out[o - offset]; o++ }
            }
            require(o == size)
            return out
        }

        /** Each field of a protocol buffer message: varints as Long, length-delimited as ByteArray; others skipped. */
        private fun fields(b: ByteArray, each: (Int, Any) -> Unit) {
            var i = 0
            fun varint(): Long {
                var value = 0L
                var shift = 0
                while (true) {
                    val x = b[i++].toInt() and 0xFF
                    value = value or ((x and 0x7F).toLong() shl shift)
                    if (x and 0x80 == 0) return value
                    shift += 7
                }
            }
            while (i < b.size) {
                val key = varint()
                val field = (key ushr 3).toInt()
                when ((key and 7).toInt()) {
                    0 -> each(field, varint())
                    1 -> i += 8
                    2 -> {
                        val n = varint().toInt()
                        each(field, b.copyOfRange(i, i + n))
                        i += n
                    }
                    5 -> i += 4
                    else -> throw IllegalArgumentException("wire type ${key and 7}")
                }
            }
        }

        /** Larger than any confseq (the biggest LTE CA one unpacks to about 300 KB). */
        private const val MAX_SIZE = 16 shl 20
    }
}

/**
 * The LTE CA combinations a Shannon modem keeps in NV (Exynos 5123 and 5300; the 5400 has files instead), as its
 * confseqs set them: `UECAPA_REL10_CA_COMB_NUM` combinations, combination n in `UECAPA_REL10_CA_COMB_<n>_BAND` (one
 * value per band), `_DL_BW_CLASS_BIT_MAP` and `_UL_BW_CLASS_BIT_MAP` (per band: bandwidth class in the high byte, A
 * 0x80 … F 0x04; DL bit 0 of the low byte for four layers, else two). UL 0xFFFF on every band means the uplink on any
 * one of them, as the phone then reports it, one combination per band; 0 means no uplink on that band.
 */
object LteCaNv {
    val NUM: Long = Confseq.id("UECAPA_REL10_CA_COMB_NUM")

    /** The values by id, later confseqs overriding earlier ones, as the modem loads them. */
    fun merge(confseqs: List<Confseq>): Map<Long, List<Long>> {
        val out = HashMap<Long, List<Long>>()
        for (confseq in confseqs) for ((id, values) in confseq.items) out[id] = values
        return out
    }

    /** How many combinations [values] set; null if none. */
    fun count(values: Map<Long, List<Long>>): Int? = values[NUM]?.firstOrNull()?.toInt()?.takeIf { it > 0 }

    /** The combinations [values] set, in their order; empty if they set none. */
    fun combos(values: Map<Long, List<Long>>): List<CaCombo> {
        val count = count(values) ?: return emptyList()
        val out = ArrayList<CaCombo>()
        for (n in 1..count) {
            val bands = values[Confseq.id("UECAPA_REL10_CA_COMB_${n}_BAND")]?.map { it.toInt() }?.takeIf { it.isNotEmpty() } ?: continue
            val dl = values[Confseq.id("UECAPA_REL10_CA_COMB_${n}_DL_BW_CLASS_BIT_MAP")].orEmpty()
            val ul = values[Confseq.id("UECAPA_REL10_CA_COMB_${n}_UL_BW_CLASS_BIT_MAP")].orEmpty()
            val down = bands.indices.map { index ->
                val value = dl.getOrNull(index)?.toInt() ?: 0
                val dlClass = bandwidthClass(value) ?: 'A'
                val layers = if (value and 1 != 0) 4 else 2
                Triple(bands[index], dlClass, List(carriers(dlClass)) { layers })
            }
            val uls = bands.indices.map { ul.getOrNull(it)?.toInt() ?: 0 }
            fun combo(ulOf: (Int) -> Char?) = CaCombo(
                down.mapIndexed { index, (band, dlClass, layers) ->
                    val ulClass = ulOf(index)
                    ComboBand(band, false, dlClass, layers, ulClass, ulClass?.let { List(carriers(it)) { 1 } }.orEmpty())
                },
            )
            if (uls.isNotEmpty() && uls.all { it == ANY_ONE }) {
                for (index in bands.indices) out += combo { at -> if (at == index) 'A' else null }
            } else {
                out += combo { at -> uls[at].takeIf { it != ANY_ONE }?.let(::bandwidthClass) }
            }
        }
        return out.distinct()
    }

    private const val ANY_ONE = 0xFFFF

    /** The class in the high byte, the widest if several bits are set; null for none. */
    private fun bandwidthClass(value: Int): Char? {
        val high = (value ushr 8) and 0xFF
        for ((bit, name) in CLASSES) if (high and bit != 0) return name
        return null
    }

    /** Carriers of a bandwidth class (36.101 Table 5.6A-1): A one, B and C two, D three, E four, F five. */
    private fun carriers(name: Char): Int = when (name) {
        'B', 'C' -> 2
        'D' -> 3
        'E' -> 4
        'F' -> 5
        else -> 1
    }

    private val CLASSES = listOf(0x04 to 'F', 0x08 to 'E', 0x10 to 'D', 0x20 to 'C', 0x40 to 'B', 0x80 to 'A')
}
