package com.efira.app.modem

import com.efira.app.modem.asn1.AsnNode
import com.efira.app.modem.qc.L3Layer
import com.efira.app.modem.qc.L3Message
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The RoHC rate of a call whose modem reports none: the bearer from RRC, the IP version from the SDP. */
class RohcRateTest {
    private var number = 0L
    private var tree: AsnNode? = null
    private val tracker = VolteTracker { tree }

    private fun sip(text: String) = tracker.on(L3Message(++number, 5_000, 1, L3Layer.SIP, true, null, SipText(text).name, null, null, null, text.toByteArray()))

    private fun node(name: String, vararg children: AsnNode, value: String? = null) = AsnNode(name, value, children.toList())

    private fun rrc(layer: L3Layer, name: String, vararg bearers: AsnNode): Boolean {
        tree = node("message", node("drb-ToAddModList", *bearers))
        return tracker.on(L3Message(++number, 5_000, 1, layer, false, null, name, null, null, null, ByteArray(1)))
    }

    private fun lte(size: String, rohc: Boolean) = node(
        "[0]", node("pdcp-Config", node("rlc-UM", node("pdcp-SN-Size", value = size)), node("headerCompression", node(if (rohc) "rohc" else "notUsed"))),
    )

    private fun invite(ip: String) = sip("INVITE tel:1 SIP/2.0\r\nCall-ID: a@x\r\nCSeq: 1 INVITE\r\n\r\nv=0\r\nc=IN $ip\r\n")

    @Test
    fun uplinkAndDownlinkOfAVolteCall() {
        // No call yet: its bearer is another's.
        assertFalse(rrc(L3Layer.LTE_RRC, "RRC Connection Reconfiguration", lte("len12bits", true)))
        invite("IP4 10.26.184.175")
        assertNull(rohcRate(5.0, tracker.of(0)))
        // An acknowledged bearer beside the voice one.
        val data = node("[0]", node("pdcp-Config", node("rlc-AM"), node("headerCompression", node("notUsed"))))
        assertTrue(rrc(L3Layer.LTE_RRC, "RRC Connection Reconfiguration", data, lte("len12bits", true)))
        assertEquals(2, tracker.of(0)!!.rohcPdcpBytes)
        assertEquals(7.5, rohcRate(5.0, tracker.of(0))!!, 1e-9)
        assertEquals(12.5, rohcRate(7.0, tracker.of(0))!!, 1e-9)
        assertNull(rohcRate(null, tracker.of(0)))
        // Not compressed yet.
        assertNull(rohcRate(43.0, tracker.of(0)))
    }

    @Test
    fun ipv6AndTheShortNumber() {
        invite("IP6 2a00:20::1")
        rrc(L3Layer.LTE_RRC, "RRC Connection Reconfiguration", lte("len7bits", true))
        assertEquals(5.0, rohcRate(4.0, tracker.of(0))!!, 1e-9)
    }

    @Test
    fun nrBearerThenCompressionOff() {
        invite("IP6 2a00:20::1")
        rrc(L3Layer.NR_RRC, "RRC Reconfiguration", node("[0]", node("pdcp-Config", node("drb", node("pdcp-SN-SizeUL", value = "len12bits"), node("headerCompression", node("rohc"))))))
        assertEquals(2, tracker.of(0)!!.rohcPdcpBytes)
        assertTrue(rrc(L3Layer.LTE_RRC, "RRC Connection Reconfiguration", lte("len12bits", false)))
        assertNull(rohcRate(5.0, tracker.of(0)))
    }
}
