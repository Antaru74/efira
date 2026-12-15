package com.efira.app.ui.modem

import org.junit.Assert.assertEquals
import org.junit.Test

/** A codec with its rate as the pages write it. */
class CodecNameTest {
    @Test
    fun rateAfterASlash() {
        assertEquals("AMR/12.20 kbps", kbpsNamed("AMR 12.20"))
        assertEquals("AMR-WB/12.65 kbps", kbpsNamed("AMR-WB 12.65"))
        assertEquals("EVS-SWB/13.2 kbps", kbpsNamed("EVS-SWB 13.2"))
        assertEquals("EVS IO/23.85 kbps", kbpsNamed("EVS IO 23.85"))
        // No rate: the digit is the name's.
        assertEquals("AMR_WB_1", kbpsNamed("AMR_WB_1"))
        assertEquals("EVS", kbpsNamed("EVS"))
    }
}
