package com.efira.app.modem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A cell's band as "Forcing" names it, from what Android's readings give. */
class SeenBandsTest {
    private fun cell(rat: Rat, arfcn: Int?, band: Int? = null, mcc: String? = null) =
        RadioCell(rat = rat, role = CellRole.NEIGHBOUR, mcc = mcc, arfcn = arfcn, band = band)

    @Test
    fun lteByChannelOverTheCellsOwnNumber() {
        assertEquals(BandFamily.LTE to 3, SeenBands.bandOf(cell(Rat.LTE, 1600)))
        assertEquals(BandFamily.LTE to 20, SeenBands.bandOf(cell(Rat.LTE, 6300, band = 7)))
        assertEquals(BandFamily.LTE to 7, SeenBands.bandOf(cell(Rat.LTE, null, band = 7)))
        assertNull(SeenBands.bandOf(cell(Rat.LTE, null)))
    }

    @Test
    fun nrTakesTheBandMostDeployed() {
        assertEquals(BandFamily.NR to 78, SeenBands.bandOf(cell(Rat.NR, 643296)))
        assertEquals(BandFamily.NR to 1, SeenBands.bandOf(cell(Rat.NR, 428000)))
        assertEquals(BandFamily.NR to 28, SeenBands.bandOf(cell(Rat.NR, 154570)))
    }

    @Test
    fun gsmByItsMegahertz() {
        assertEquals(BandFamily.GSM to 900, SeenBands.bandOf(cell(Rat.GSM, 60)))
        assertEquals(BandFamily.GSM to 900, SeenBands.bandOf(cell(Rat.GSM, 1000)))
        assertEquals(BandFamily.GSM to 1800, SeenBands.bandOf(cell(Rat.GSM, 700, mcc = "255")))
        assertEquals(BandFamily.GSM to 1900, SeenBands.bandOf(cell(Rat.GSM, 700, mcc = "310")))
        assertEquals(BandFamily.GSM to 1800, SeenBands.bandOf(cell(Rat.GSM, null, band = 1800)))
        assertNull(SeenBands.bandOf(cell(Rat.GSM, null, band = 3)))
    }

    @Test
    fun wcdmaByChannel() {
        assertEquals(BandFamily.WCDMA to 1, SeenBands.bandOf(cell(Rat.WCDMA, 10700)))
        assertEquals(BandFamily.WCDMA to 8, SeenBands.bandOf(cell(Rat.WCDMA, 3000)))
    }
}
