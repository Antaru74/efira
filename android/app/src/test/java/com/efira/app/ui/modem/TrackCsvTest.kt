package com.efira.app.ui.modem

import com.efira.app.core.CellIdFormat
import com.efira.app.core.NrCellIdFormat
import com.efira.app.modem.CellRole
import com.efira.app.modem.LatLon
import com.efira.app.modem.RadioCell
import com.efira.app.modem.Rat
import com.efira.app.modem.ResolvedCell
import com.efira.app.modem.Sample
import com.efira.app.modem.log.Timed
import com.efira.app.ui.modem.TrackCsv.number
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZoneOffset

class TrackCsvTest {
    private val utc: ZoneId = ZoneOffset.UTC
    // 2026-12-15 10:00:00 UTC.
    private val start = 1_797_328_800_000L

    // eNB 201134, cell 13.
    private val eci = 201_134L * 256 + 13

    // gNB 1234567 at a 26-bit gNB ID length, cell 3.
    private val nci = 1_234_567L * 1024 + 3

    private val lte = RadioCell(Rat.LTE, CellRole.PRIMARY, mcc = "262", mnc = "02", tac = 41001, cellId = eci, pci = 151, arfcn = 1300, band = 3)
    private val nr = RadioCell(Rat.NR, CellRole.PRIMARY, mcc = "262", mnc = "02", tac = 7, cellId = nci, pci = 494, arfcn = 643296, band = 78)
    private val cells = mapOf(eci to ResolvedCell(lte, null), nci to ResolvedCell(nr, null))

    private fun sample(at: Long, cell: Long?, rsrp: Double?, rat: Rat? = null, nrRsrp: Double? = null, down: Double? = null) = Sample(
        at = at, cellId = cell, rsrp = rsrp, rsrq = -10.5, sinr = 12.25, rssi = null, s1Rsrp = null, s1Sinr = null, s1Rssi = null,
        pusch = 21.0, down = down, up = null, rbs = null, mods = null, ulMods = null, ranks = null, nrRsrp = nrRsrp, rat = rat,
    )

    private fun csv(
        samples: List<Sample>, places: List<Timed<LatLon>>, nciShow: NciShow = NciShow(NrCellIdFormat.DECIMAL, 26, emptyMap()),
        ids: IdFormats = IdFormats(),
    ): List<Map<String, String>> {
        val out = StringBuilder()
        TrackCsv.write(out, 1, places, samples, cells, nciShow, ids, utc)
        assertEquals(TrackCsv.BOM, out[0])
        val lines = out.substring(1).trimEnd('\n').split('\n')
        assertEquals(TrackCsv.COLUMNS.joinToString(","), lines[0])
        return lines.drop(1).map { line ->
            val fields = line.split(',')
            assertEquals(line, TrackCsv.COLUMNS.size, fields.size)
            TrackCsv.COLUMNS.zip(fields).toMap()
        }
    }

    @Test
    fun aRowPerReadingWithTheWholeCellIdAndItsSplit() {
        val places = listOf(Timed(start, LatLon(50.4501234, 8.5234567)), Timed(start + 5_000, LatLon(50.4505, 8.5234567)))
        val rows = csv(
            listOf(sample(start + 1_000, eci, -95.0625, Rat.LTE, nrRsrp = -101.0, down = 152.456), sample(start + 6_000, nci, -88.0, Rat.NR)),
            places,
        )
        assertEquals(2, rows.size)
        val first = rows[0]
        assertEquals("2026-12-15T10:00:01.000Z", first["time_utc"])
        assertEquals("2026-12-15 10:00:01.000", first["time_local"])
        assertEquals("2", first["sim"])
        assertEquals("50.450123", first["lat"])
        assertEquals("8.523457", first["lon"])
        assertEquals("LTE", first["rat"])
        assertEquals("262", first["mcc"])
        assertEquals("02", first["mnc"])
        assertEquals("41001", first["tac"])
        assertEquals("eNB 201134", first["station"])
        assertEquals("", first["site_lat"])
        assertEquals(eci.toString(), first["cell_id"])
        assertEquals("201134 / 13", first["enb_gnb_cell"])
        assertEquals("151", first["pci"])
        assertEquals("1300", first["arfcn"])
        assertEquals("3", first["band"])
        assertEquals("-95.06", first["rsrp_dbm"])
        assertEquals("-10.5", first["rsrq_db"])
        assertEquals("12.25", first["sinr_db"])
        assertEquals("", first["rssi_dbm"])
        assertEquals("-101", first["nr_rsrp_dbm"])
        assertEquals("152.46", first["dl_mbps"])
        assertEquals("21", first["tx_dbm"])
        // NR: the whole NCI, split at the customization's gNB ID length even though its format writes it whole.
        val second = rows[1]
        assertEquals("NR", second["rat"])
        assertEquals(nci.toString(), second["cell_id"])
        assertEquals("1234567 / 3", second["enb_gnb_cell"])
        assertEquals("gNB 1234567", second["station"])
        assertEquals("78", second["band"])
    }

    @Test
    fun theSplitFollowsTheCustomizationBase() {
        val rows = csv(
            listOf(sample(start, eci, -90.0, Rat.LTE), sample(start + 1_000, nci, -90.0, Rat.NR)), emptyList(),
            NciShow(NrCellIdFormat.GNB_CELL_HEX, 26, emptyMap()), IdFormats(lteCell = CellIdFormat.HEX),
        )
        // The whole ID stays decimal; the split takes the format's hex.
        assertEquals(eci.toString(), rows[0]["cell_id"])
        assertEquals("311AE / D", rows[0]["enb_gnb_cell"])
        assertEquals(nci.toString(), rows[1]["cell_id"])
        assertEquals("12D687 / 3", rows[1]["enb_gnb_cell"])
    }

    @Test
    fun aReadingWithoutAFixOrACellKeepsItsRow() {
        // The only fix is 2 minutes before the second reading: too old to place it.
        val places = listOf(Timed(start, LatLon(50.45, 8.52)))
        val rows = csv(listOf(sample(start + 2_000, null, null), sample(start + 120_000, eci, -100.0, Rat.LTE)), places)
        assertEquals("50.45", rows[0]["lat"])
        assertEquals("", rows[0]["cell_id"])
        assertEquals("", rows[0]["station"])
        assertEquals("", rows[0]["rsrp_dbm"])
        assertEquals("", rows[1]["lat"])
        assertEquals("", rows[1]["lon"])
        assertEquals("", rows[1]["speed_kmh"])
        assertEquals(eci.toString(), rows[1]["cell_id"])
    }

    @Test
    fun aReadingBeforeTheFirstFixTakesTheNextOneNearby() {
        val places = listOf(Timed(start + 3_000, LatLon(50.45, 8.52)))
        val rows = csv(listOf(sample(start, eci, -90.0, Rat.LTE), sample(start - 10_000, eci, -90.0, Rat.LTE)), places)
        assertEquals("50.45", rows[0]["lat"])
        assertEquals("", rows[1]["lat"])
    }

    @Test
    fun numbersAreRoundedWithoutTrailingZeros() {
        fun text(value: Double?, decimals: Int) = StringBuilder().number(value, decimals).toString()
        assertEquals("-95.06", text(-95.0625, 2))
        assertEquals("0.05", text(0.05, 2))
        assertEquals("1.5", text(1.5, 2))
        assertEquals("0", text(-0.001, 2))
        assertEquals("-3", text(-3.0, 2))
        assertEquals("50.000001", text(50.000001, 6))
        assertEquals("", text(null, 2))
        assertEquals("", text(Double.NaN, 2))
    }

    @Test
    fun fileNames() {
        assertEquals("2026-12-15 10-00-00-track.csv", TrackCsv.fileName("2026-12-15 10-00-00.mlog", start, 0, 1, utc))
        assertEquals("efira-2026-12-15_10-00-00-track-sim2.csv", TrackCsv.fileName(null, start, 1, 2, utc))
        assertTrue(TrackCsv.fileName("", start, 0, 1, utc).startsWith("efira-"))
    }
}
