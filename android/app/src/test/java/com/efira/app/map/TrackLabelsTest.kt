package com.efira.app.map

import com.efira.app.modem.LatLon
import com.efira.app.modem.Sample
import com.efira.app.modem.log.Timed
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackLabelsTest {
    private fun sample(at: Long, down: Double?, up: Double?) = Sample(
        at = at, cellId = 1L, rsrp = -90.0, rsrq = null, sinr = null, rssi = null, s1Rsrp = null, s1Sinr = null, s1Rssi = null,
        pusch = null, down = down, up = up, rbs = null, mods = null, ulMods = null, ranks = null,
    )

    /** One fix per second, moving [north] and [east] degrees per step (0.0001° north ≈ 11 m). */
    private fun walk(count: Int, north: Double, east: Double, from: Long = 0): List<Timed<LatLon>> =
        List(count) { Timed(from + it * 1_000L, LatLon(50.44 + it * north, 30.52 + it * east)) }

    private fun points(json: String) = JSONObject(json).getJSONArray("features").let { array -> List(array.length()) { array.getJSONObject(it).getJSONObject("properties") } }

    @Test
    fun aPointAFixWithTheTimeAndRateSums() {
        val places = walk(4, north = 0.0001, east = 0.0)
        // A reading a second: 100 down, 10 up, then 200 down, 20 up.
        val samples = List(4) { sample(it * 1_000L, if (it < 2) 100.0 else 200.0, if (it < 2) 10.0 else 20.0) }
        val points = points(TrackLabels.geoJson(places, samples))
        // The first reading has no time before it: it weighs nothing.
        assertEquals(3, points.size)
        assertEquals(1_000L, points[0].getLong("dt"))
        assertEquals(100_000L, points[0].getLong("dv"))
        assertEquals(10_000L, points[0].getLong("uv"))
        assertEquals(200_000L, points[2].getLong("dv"))
        // Heading north: vertical on the map.
        assertTrue(points.all { it.getLong("h") < 0 })
    }

    @Test
    fun readingsFasterThanTheFixesAddUpOnOne() {
        val places = listOf(Timed(0L, LatLon(50.44, 30.52)), Timed(2_000L, LatLon(50.4401, 30.52)))
        // Readings every 500 ms: four on the first fix (the first weighs nothing), two on the second.
        val samples = listOf(0L, 500L, 1_000L, 1_500L, 2_000L, 2_500L).map { sample(it, 50.0, null) }
        val points = points(TrackLabels.geoJson(places, samples))
        assertEquals(2, points.size)
        assertEquals(1_500L, points[0].getLong("dt"))
        // A point's time is that of the first reading that counted on its fix.
        assertEquals(listOf(500L, 2_000L), points.map { it.getLong("t") })
        assertEquals(75_000L, points[0].getLong("dv"))
        assertEquals(1_000L, points[1].getLong("dt"))
        assertEquals(0L, points[1].getLong("ut"))
    }

    @Test
    fun theIdlePhoneAndGapsWeighNothing() {
        val places = walk(10, north = 0.0, east = 0.0001)
        val samples = listOf(
            sample(0L, 80.0, 5.0),
            // Idle: background traffic under 0.1 Mbps each way is not a test.
            sample(1_000L, 0.05, 0.02),
            sample(2_000L, null, null),
            sample(3_000L, 80.0, 0.05),
            // After a gap of 6 s or more, the next reading weighs nothing.
            sample(9_500L, 300.0, 30.0),
        )
        val points = points(TrackLabels.geoJson(places, samples))
        assertEquals(1, points.size)
        assertEquals(1_000L, points[0].getLong("dt"))
        assertEquals(80_000L, points[0].getLong("dv"))
        // Its upload was background traffic: no upload time.
        assertEquals(0L, points[0].getLong("ut"))
        // Heading east: horizontal on the map.
        assertTrue(points[0].getLong("h") > 0)
    }

    @Test
    fun noTestNoLabels() {
        val places = walk(5, north = 0.0001, east = 0.0)
        val samples = List(5) { sample(it * 1_000L, 0.01, null) }
        assertEquals(MapEngine.EMPTY, TrackLabels.geoJson(places, samples))
    }

    @Test
    fun theTrackNumberAddsUpOverTheTimeOfTheReadingsThatHadIt() {
        val places = walk(4, north = 0.0001, east = 0.0)
        // No traffic at all: the value alone makes the points.
        val samples = listOf(sample(0L, null, null), sample(1_000L, null, null), sample(2_000L, null, null), sample(3_000L, null, null))
        val rsrp = mapOf(1_000L to -90.0, 2_000L to -100.5, 3_000L to null)
        val points = points(TrackLabels.geoJson(places, samples) { rsrp[it.at] })
        assertEquals(2, points.size)
        assertEquals(1_000L, points[0].getLong("mt"))
        assertEquals(-90_000L, points[0].getLong("mv"))
        assertEquals(-100_500L, points[1].getLong("mv"))
        assertEquals(0L, points[1].getLong("dt"))
        // Without a requested value, those readings make no points.
        assertEquals(MapEngine.EMPTY, TrackLabels.geoJson(places, samples))
    }

    @Test
    fun aCellsLabelIsInTheMiddleOfItsStretch() {
        val places = walk(9, north = 0.0001, east = 0.0)
        fun cellSample(at: Long, cell: Long) = Sample(
            at = at, cellId = cell, rsrp = -90.0, rsrq = null, sinr = null, rssi = null, s1Rsrp = null, s1Sinr = null, s1Rssi = null,
            pusch = null, down = null, up = null, rbs = null, mods = null, ulMods = null, ranks = null,
        )
        // Cell 7 for five readings, 8 for three, 7 again for one.
        val cells = listOf(7L, 7L, 7L, 7L, 7L, 8L, 8L, 8L, 7L)
        val view = ModemTrack.build(places, cells.mapIndexed { index, cell -> cellSample(index * 1_000L, cell) }, com.efira.app.core.TrackMetric.CELL, { _, _ -> 0 }, 0)
        assertEquals(listOf(7L, 8L, 7L), view.runs.map { it.cell })
        assertEquals(listOf(5, 3, 1), view.runs.map { it.readings })
        // The first stretch's middle: its third reading's place.
        assertEquals(places[2].value.lat, view.runs[0].lat, 1e-9)
        assertEquals(listOf(0, 1, 0), view.runs.map { it.index })
        val json = JSONObject(TrackLabels.cellsJson(view.runs) { "cell $it" }).getJSONArray("features")
        assertEquals("cell 8", json.getJSONObject(1).getJSONObject("properties").getString("n"))
        assertEquals(3, json.getJSONObject(1).getJSONObject("properties").getInt("k"))
        // When the phone was there: the middle reading's moment, matching the dot under the label.
        assertEquals(listOf(2_000L, 6_000L, 8_000L), List(3) { json.getJSONObject(it).getJSONObject("properties").getLong("t") })
        // Dots know their cells: a box around the first four holds only cell 7.
        assertEquals(setOf(0), view.points.cellsWithin(doubleArrayOf(30.51, 50.43, 30.53, places[3].value.lat)))
        assertEquals(setOf(0, 1), view.points.cellsWithin(doubleArrayOf(30.51, 50.43, 30.53, 50.45)))
    }

    @Test
    fun theSpeedIsTheStraightWayOverTheLastSeconds() {
        // 0.0001° north a second: about 11.1 m/s.
        val places = walk(10, north = 0.0001, east = 0.0)
        val speed = ModemTrack.speedAt(places, 9_500L)
        assertNotNull(speed)
        assertEquals(11.1, speed!!, 0.2)
        // A fix 5–25 s old and none since: the phone stood still (the session writes no unmoved fix).
        assertEquals(0.0, ModemTrack.speedAt(places, 20_000L)!!, 0.0)
        // Older, or before any fix: unknown.
        assertNull(ModemTrack.speedAt(places, 40_000L))
        assertNull(ModemTrack.speedAt(places, -1L))
        // A held moment mid-walk uses the fixes before it.
        assertEquals(11.1, ModemTrack.speedAt(places, 4_000L)!!, 0.2)
    }

    @Test
    fun theWayAtAFix() {
        assertEquals(1.0, TrackLabels.axisAt(walk(9, north = 0.0, east = 0.0002), 4), 1e-6)
        assertEquals(-1.0, TrackLabels.axisAt(walk(9, north = 0.0002, east = 0.0), 4), 1e-6)
        // Diagonal (on the ground, not in degrees): neither.
        val diagonal = walk(9, north = 0.0001, east = 0.0001 / Math.cos(Math.toRadians(50.44)))
        assertEquals(0.0, TrackLabels.axisAt(diagonal, 4), 0.01)
        // Standing (GPS wander of a metre): no direction.
        val standing = List(9) { Timed(it * 1_000L, LatLon(50.44 + (it % 2) * 0.000005, 30.52)) }
        assertEquals(0.0, TrackLabels.axisAt(standing, 4), 1e-9)
    }
}
