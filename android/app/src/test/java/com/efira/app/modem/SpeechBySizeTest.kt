package com.efira.app.modem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The codec rate an RTP payload's size gives, where the modem names none (Shannon). */
class SpeechBySizeTest {
    @Test
    fun amrWideband() {
        // Bandwidth-efficient, as a call on an Exynos 5123 sent and received them (packet sizes less the 12-byte header).
        assertEquals("AMR-WB 6.60", speechBySize("AMR-WB/16000/1", 18))
        assertEquals("AMR-WB 8.85", speechBySize("AMR-WB/16000/1", 24))
        assertEquals("AMR-WB 12.65", speechBySize("AMR-WB/16000/1", 33))
        assertEquals("AMR-WB 23.85", speechBySize("AMR-WB/16000/1", 61))
        // Octet-aligned.
        assertEquals("AMR-WB 6.60", speechBySize("AMR-WB/16000", 19))
        assertEquals("AMR-WB 12.65", speechBySize("AMR-WB/16000", 34))
        assertEquals("AMR-WB 23.85", speechBySize("AMR-WB/16000", 62))
        // Silence descriptor, two frames.
        assertNull(speechBySize("AMR-WB/16000/1", 7))
        assertNull(speechBySize("AMR-WB/16000/1", 66))
    }

    @Test
    fun amrNarrowband() {
        assertEquals("AMR 12.20", speechBySize("AMR/8000/1", 32))
        assertEquals("AMR 12.20", speechBySize("AMR/8000/1", 33))
        assertEquals("AMR 4.75", speechBySize("amr/8000", 14))
        assertNull(speechBySize("AMR/8000/1", 7))
    }

    @Test
    fun everyModeComesBackInBothLayouts() {
        val wide = intArrayOf(132, 177, 253, 285, 317, 365, 397, 461, 477) to listOf("6.60", "8.85", "12.65", "14.25", "15.85", "18.25", "19.85", "23.05", "23.85")
        val narrow = intArrayOf(95, 103, 118, 134, 148, 159, 204, 244) to listOf("4.75", "5.15", "5.90", "6.70", "7.40", "7.95", "10.20", "12.20")
        for ((name, table) in listOf("AMR-WB" to wide, "AMR" to narrow)) {
            table.first.forEachIndexed { mode, bits ->
                val efficient = (4 + 6 + bits + 7) / 8
                val aligned = 1 + 1 + (bits + 7) / 8
                assertEquals("$name ${table.second[mode]}", speechBySize("$name/16000", efficient))
                assertEquals("$name ${table.second[mode]}", speechBySize("$name/16000", aligned))
            }
        }
    }

    @Test
    fun evsCompactOnly() {
        assertEquals("EVS 13.2", speechBySize("EVS/16000/1", 33))
        assertEquals("EVS 24.4", speechBySize("EVS/16000/1", 61))
        assertEquals("EVS 7.2", speechBySize("EVS/16000", 18))
        assertEquals("EVS IO 12.65", speechBySize("EVS/16000", 32))
        assertEquals("EVS IO 23.85", speechBySize("EVS/16000", 60))
        // SID; 2.8 kbit/s or an AMR-WB IO SID; header-full sizes; hf-only.
        assertNull(speechBySize("EVS/16000", 6))
        assertNull(speechBySize("EVS/16000", 7))
        assertNull(speechBySize("EVS/16000", 19))
        assertNull(speechBySize("EVS/16000", 33, headerFull = true))
        assertNull(speechBySize("PCMA/8000", 160))
    }

    @Test
    fun hfOnlyFromTheSdp() {
        val sdp = SipText(
            "SIP/2.0 200 OK\r\nCall-ID: a@x\r\nCSeq: 1 INVITE\r\n\r\nv=0\r\nm=audio 7010 RTP/AVP 127 100\r\n" +
                "a=rtpmap:127 EVS/16000/1\r\na=fmtp:127 br=5.9-24.4; bw=nb-swb; hf-only=1\r\n" +
                "a=rtpmap:100 AMR-WB/16000/1\r\na=fmtp:100 mode-change-capability=2; max-red=220\r\n",
        )
        assertEquals(setOf(127), sdp.headerFull)
        assertEquals(emptySet<Int>(), SipText("v=0\r\na=fmtp:127 hf-only=0\r\n").headerFull)
    }
}
