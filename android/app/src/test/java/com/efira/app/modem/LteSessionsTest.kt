package com.efira.app.modem

import com.efira.app.modem.asn1.NasLte
import com.efira.app.modem.qc.L3Layer
import com.efira.app.modem.qc.L3Message
import org.junit.Assert.assertEquals
import org.junit.Test

/** LTE default bearers and their APN-AMBR (TS 24.301 §9.9.4.2, §9.9.4.29). Bearers are made up. */
class LteSessionsTest {
    private fun hex(s: String) = s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun esm(body: String) = L3Message(1, 0, 1, L3Layer.LTE_ESM, false, null, "ESM", null, null, null, hex(body))

    /** Bearer 5, QCI 8, APN "internet", IPv4 10.0.0.1, then [options]. */
    private fun activate(options: String) = esm("52 01 c1  01 08  09 08696e7465726e6574  05 01 0a000001  $options")

    @Test
    fun onlyTheExtendedAmbrIsSent() {
        // 16777 × 256 Mbit/s each way (about 2³² kbit/s), no APN-AMBR beside it.
        val tracker = SessionTracker()
        tracker.on(activate("5f 06 06 4189 06 4189"))
        val bearer = tracker.of(0)!!.bearers.single()
        assertEquals("internet", bearer.apn)
        assertEquals("4.295 Tbps", bearer.ambrDown)
        assertEquals("4.295 Tbps", bearer.ambrUp)
    }

    @Test
    fun theExtendedAmbrCountsOnlyAbove65280Mbps() {
        // APN-AMBR 4096 / 256 Mbit/s; the extended IE's 4000 Mbit/s each way is not above 65280 Mbit/s, so ignored.
        val tracker = SessionTracker()
        tracker.on(activate("5e 06 fe fe fa fa 0f 00  5f 06 03 03e8 03 03e8"))
        val bearer = tracker.of(0)!!.bearers.single()
        assertEquals("4096 Mbps", bearer.ambrDown)
        assertEquals("256 Mbps", bearer.ambrUp)
        // A modification raises the downlink above the APN-AMBR's range: 300 × 256 Mbit/s.
        tracker.on(esm("52 00 c9  5f 06 06 012c 03 03e8"))
        val modified = tracker.of(0)!!.bearers.single()
        assertEquals("76800 Mbps", modified.ambrDown)
        assertEquals("256 Mbps", modified.ambrUp)
    }

    @Test
    fun ratesTakeTheirUnit() {
        assertEquals("384 Kbps", NasLte.rate(384))
        assertEquals("1.024 Mbps", NasLte.rate(1_024))
        assertEquals("50 Mbps", NasLte.rate(50_000))
        assertEquals("1 Mbps", NasLte.rate(999.9996))
        assertEquals("65280 Mbps", NasLte.rate(65_280_000))
        assertEquals("999999.999 Mbps", NasLte.rate(999_999_999))
        assertEquals("1 Tbps", NasLte.rate(999_999_999.6))
        assertEquals("4.295 Tbps", NasLte.rate(4_294_967_295))
        assertEquals("256000 Tbps", NasLte.rate(256e12))
    }
}
