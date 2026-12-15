package com.efira.app.modem.sec

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream

/** Confseqs in the layout of a Pixel's carrier configuration, and the LTE CA combinations they set. */
class ConfseqTest {
    private class Proto {
        val out = ByteArrayOutputStream()
        fun varint(value: Long) = apply {
            var v = value
            while (v and 0x7F.inv().toLong() != 0L) { out.write(((v and 0x7F) or 0x80).toInt()); v = v ushr 7 }
            out.write(v.toInt())
        }
        fun number(field: Int, value: Long) = varint((field shl 3).toLong()).varint(value)
        fun bytes(field: Int, value: ByteArray) = apply { varint(((field shl 3) or 2).toLong()).varint(value.size.toLong()); out.write(value) }
        fun bytes() = out.toByteArray()
    }

    /** A confseq: each item an NV name and its values (0 written as an empty value, as proto3 does). */
    private fun confseq(name: String, items: List<Pair<String, List<Long>>>): ByteArray {
        val p = Proto().bytes(1, "v1.0".toByteArray()).bytes(2, name.toByteArray())
        for ((nv, values) in items) {
            val item = Proto().number(1, Confseq.id(nv))
            for (v in values) item.bytes(2, if (v == 0L) ByteArray(0) else Proto().number(3, v).bytes())
            p.bytes(4, item.bytes())
        }
        return p.bytes()
    }

    private fun comb(n: Int, bands: List<Long>, dl: List<Long>, ul: List<Long>) = listOf(
        "UECAPA_REL10_CA_COMB_${n}_NUM_BAND" to listOf(bands.size.toLong()),
        "UECAPA_REL10_CA_COMB_${n}_BAND" to bands,
        "UECAPA_REL10_CA_COMB_${n}_DL_BW_CLASS_BIT_MAP" to dl,
        "UECAPA_REL10_CA_COMB_${n}_UL_BW_CLASS_BIT_MAP" to ul,
    )

    @Test
    fun idIsTheNamesCrc32() {
        // CRC-32 of the name, as the files hold it.
        assertEquals(2763910569L, Confseq.id("UECAPA_REL10_CA_COMB_173_NUM_BAND"))
        assertEquals(1082294787L, Confseq.id("UECAPA_REL10_CA_COMB_173_BAND"))
    }

    @Test
    fun plainAndCompressedReadAlike() {
        val plain = confseq("lte_ca_common.common", listOf("UECAPA_REL10_CA_COMB_NUM" to listOf(1323L)))
        val read = Confseq.parse(plain)!!
        assertEquals("lte_ca_common.common", read.name)
        assertEquals(listOf(Confseq.id("UECAPA_REL10_CA_COMB_NUM") to listOf(1323L)), read.items)
        // CLZ4: the whole message as one literal run.
        val block = ByteArrayOutputStream().apply {
            val n = plain.size
            write(0xF0); var rest = n - 15
            while (rest >= 255) { write(255); rest -= 255 }
            write(rest); write(plain)
        }.toByteArray()
        val packed = ByteArrayOutputStream().apply {
            write("CLZ4".toByteArray())
            for (v in listOf(plain.size, block.size, 0)) for (k in 0 until 4) write((v ushr (8 * k)) and 0xFF)
            write(block)
        }.toByteArray()
        assertEquals(read.items, Confseq.parse(packed)!!.items)
        assertNull(Confseq.parse(byteArrayOf(1, 2, 3)))
    }

    @Test
    fun lz4MatchesMayOverlap() {
        // "ab" then a match 2 back, 6 long: "abababab".
        val block = byteArrayOf(0x22, 'a'.code.toByte(), 'b'.code.toByte(), 2, 0)
        assertArrayEquals("abababab".toByteArray(), Confseq.lz4(block, 0, block.size, 8))
    }

    @Test
    fun combinationsAsThePhoneReportsThem() {
        val items = listOf("UECAPA_REL10_CA_COMB_NUM" to listOf(4L)) +
            // 1A-3A, four layers on B3, uplink on either band: two combinations, as in the phone's answer.
            comb(1, listOf(1, 3), listOf(0x8000, 0x8001), listOf(0xFFFF, 0xFFFF)) +
            // 3C with UL 3C.
            comb(2, listOf(3), listOf(0x2001), listOf(0x2000)) +
            // 1A-1A, uplink on the second carrier only.
            comb(3, listOf(1, 1), listOf(0x8001, 0x8001), listOf(0, 0x8000)) +
            // 1A-38A-7D: uplink on B38 and B7 at once.
            comb(4, listOf(1, 38, 7), listOf(0x8000, 0x8001, 0x1001), listOf(0, 0x8000, 0x8000))
        val values = LteCaNv.merge(listOf(Confseq.parse(confseq("lte_ca_0.common", items))!!))
        assertEquals(4, LteCaNv.count(values))
        val combos = LteCaNv.combos(values)
        assertEquals(listOf("1A-3A", "1A-3A", "3C", "1A-1A", "1A-38A-7D"), combos.map { it.notation })
        assertEquals(listOf("1A", "3A", "3C", "1A", "38A-7A"), combos.map { it.uplink })
        assertEquals(listOf(2, 4), combos[0].bands.map { it.dlLayers.single() })
        assertEquals(listOf(4, 4), combos[2].bands.single().dlLayers)
        assertEquals(listOf(1, 1), combos[2].bands.single().ulLayers)
        assertEquals(listOf(4, 4, 4), combos[4].bands[2].dlLayers)
    }

    @Test
    fun laterConfseqsOverrideAndSetsGroup() {
        val first = Confseq.parse(confseq("lte_ca_common.common", listOf("UECAPA_REL10_CA_COMB_NUM" to listOf(2L))))!!
        val second = Confseq.parse(confseq("lte_ca_b3_common.common", listOf("UECAPA_REL10_CA_COMB_NUM" to listOf(1L))))!!
        assertEquals(1, LteCaNv.count(LteCaNv.merge(listOf(first, second))))
        assertEquals("lte_ca", ModemLteCa.group("lte_ca_common.common"))
        assertEquals("lte_ca", ModemLteCa.group("lte_ca_1.common"))
        assertEquals("lte_ca_b3", ModemLteCa.group("lte_ca_b3_0.common"))
        assertEquals("lte_ca_b3", ModemLteCa.group("lte_ca_b3_common"))
        assertEquals("lte_ca_0x242", ModemLteCa.group("lte_ca_0x242_0.common"))
        assertEquals("lte_ca_0x18F", ModemLteCa.group("lte_ca_0x18F_common.common"))
        assertEquals(listOf(true, true, false, false), listOf("lte_ca_0x242", "lte_ca_0x18F", "lte_ca", "lte_ca_b3").map(ModemLteCa::perHardware))
    }
}
