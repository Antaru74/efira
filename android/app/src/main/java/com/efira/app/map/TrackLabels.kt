package com.efira.app.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import com.efira.app.modem.Geo
import com.efira.app.modem.LatLon
import com.efira.app.modem.Sample
import com.efira.app.modem.log.Timed
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import org.json.JSONObject
import org.maplibre.android.maps.ImageContent
import org.maplibre.android.maps.ImageStretches
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource

/**
 * Labels beside the modem track: the value the track is coloured by, and DL / UL throughput there (Mbps), each averaged
 * over the time it covers: the value over readings that had it, a direction's rate over the time it moved data (idle
 * time between tests weighs nothing).
 *
 * [geoJson] gives the map one point per fix the readings were placed on (readings more frequent than fixes add up on
 * one): `mt` time (ms) the readings had the value, `mv` value × time; `dt` / `ut` time spent moving data down / up (at
 * least [MOVING_MBPS]), `dv` / `uv` rate × time (Mbps × ms); `h` the track direction there (cos 2θ × ms: above 0
 * east–west, below 0 north–south, 0 standing); `t` the first reading's time. The map clusters nearby points into one
 * label and sums their properties ([TrackLabelLayers], MapLibre clusters), so a label is the average of what it covers
 * at any zoom: a stretch of road far out, a few metres close in.
 */
object TrackLabels {
    /** Minimum rate for a reading to count as moving data; slower is background traffic between tests. */
    const val MOVING_MBPS = 0.1

    /** A reading weighs the time since the previous one, or nothing after a longer gap (as in ShareSummary). */
    private const val GAP_MS = 6_000L

    /**
     * Track direction at a fix: the chord from the fix this far before to the one this far after (along the track,
     * within [AXIS_MS]); a chord shorter than [STANDING_METRES] means the phone is standing.
     */
    private const val AXIS_METRES = 25.0
    private const val AXIS_MS = 20_000L
    private const val STANDING_METRES = 5.0

    /** [value]: the labelled value of a reading (ModemTrack.valueOf), or null for speeds only. */
    fun geoJson(places: List<Timed<LatLon>>, samples: List<Sample>, value: ((Sample) -> Double?)? = null): String {
        val out = StringBuilder()
        var point = -1
        var pointAt = 0L
        var valueTime = 0L
        var valueSum = 0.0
        var downTime = 0L
        var downSum = 0.0
        var upTime = 0L
        var upSum = 0.0
        var axis = 0.0
        var axisTime = 0L
        fun flush() {
            if (point < 0 || valueTime + downTime + upTime == 0L) return
            val place = places[point].value
            if (out.isNotEmpty()) out.append(',')
            out.append("""{"type":"Feature","geometry":{"type":"Point","coordinates":[""").append(place.lon).append(',').append(place.lat)
            out.append("""]},"properties":{"mt":""").append(valueTime).append(""","mv":""").append(valueSum.roundToLong())
            out.append(""","dt":""").append(downTime).append(""","dv":""").append(downSum.roundToLong())
            out.append(""","ut":""").append(upTime).append(""","uv":""").append(upSum.roundToLong())
            out.append(""","h":""").append((axis * axisTime).roundToLong()).append(""","t":""").append(pointAt).append("}}")
        }

        var fix = 0
        for (index in 1 until samples.size) {
            val sample = samples[index]
            val weight = sample.at - samples[index - 1].at
            if (weight <= 0 || weight > GAP_MS) continue
            val number = value?.invoke(sample)
            val down = sample.down?.takeIf { it >= MOVING_MBPS }
            val up = sample.up?.takeIf { it >= MOVING_MBPS }
            if (number == null && down == null && up == null) continue
            // The fix the reading's dot sits on (ModemTrack.build): the last one before it, or the next one just after.
            while (fix < places.size && places[fix].at <= sample.at) fix++
            val at = when {
                fix > 0 && sample.at - places[fix - 1].at <= ModemTrack.FIX_REACH_MS -> fix - 1
                fix < places.size && places[fix].at - sample.at <= ModemTrack.SAMPLE_REACH_MS -> fix
                else -> continue
            }
            if (at != point) {
                flush()
                point = at
                pointAt = sample.at
                valueTime = 0L
                valueSum = 0.0
                downTime = 0L
                downSum = 0.0
                upTime = 0L
                upSum = 0.0
                axisTime = 0L
                axis = axisAt(places, at)
            }
            if (number != null) {
                valueTime += weight
                valueSum += number * weight
            }
            if (down != null) {
                downTime += weight
                downSum += down * weight
            }
            if (up != null) {
                upTime += weight
                upSum += up * weight
            }
            axisTime += weight
        }
        flush()
        return if (out.isEmpty()) MapEngine.EMPTY else """{"type":"FeatureCollection","features":[$out]}"""
    }

    /**
     * Cell labels for a track coloured by cell: a point at the middle of each stretch a cell served
     * ([ModemTrackView.runs]); `n` the name ([name]), `c` the colour index in ModemTrack.CELL_COLORS, `k` the reading
     * count (longer stretches win placement), `t` when the phone was there.
     */
    fun cellsJson(runs: List<CellRun>, name: (Long) -> String): String {
        if (runs.isEmpty()) return MapEngine.EMPTY
        val out = StringBuilder("""{"type":"FeatureCollection","features":[""")
        runs.forEachIndexed { index, run ->
            if (index > 0) out.append(',')
            out.append("""{"type":"Feature","geometry":{"type":"Point","coordinates":[""").append(run.lon).append(',').append(run.lat)
            out.append("""]},"properties":{"n":""").append(JSONObject.quote(name(run.cell)))
            out.append(""","c":""").append(run.index % ModemTrack.CELL_COLORS.size).append(""","k":""").append(run.readings)
            out.append(""","t":""").append(run.at).append("}}")
        }
        return out.append("]}").toString()
    }

    /** cos 2θ of the track direction at fix [index] (θ from east): 1 east–west, −1 north–south, 0 standing/unknown. */
    internal fun axisAt(places: List<Timed<LatLon>>, index: Int): Double {
        val from = reach(places, index, -1)
        val to = reach(places, index, 1)
        if (from == to) return 0.0
        val a = places[from].value
        val b = places[to].value
        val east = (b.lon - a.lon) * Math.cos(Math.toRadians((a.lat + b.lat) / 2))
        val north = b.lat - a.lat
        val square = east * east + north * north
        if (Geo.distance(a.lat, a.lon, b.lat, b.lon) < STANDING_METRES || square == 0.0) return 0.0
        return (east * east - north * north) / square
    }

    /**
     * The fix [AXIS_METRES] along the track from [index] towards [way] (−1 back, 1 ahead), stopping at a gap or jump.
     */
    private fun reach(places: List<Timed<LatLon>>, index: Int, way: Int): Int {
        var at = index
        var walked = 0.0
        while (walked < AXIS_METRES) {
            val next = at + way
            val step = places.getOrNull(next) ?: break
            val here = places[at]
            if (Math.abs(step.at - places[index].at) > AXIS_MS || Math.abs(step.at - here.at) > ModemTrack.GAP_MS) break
            val metres = Geo.distance(here.value.lat, here.value.lon, step.value.lat, step.value.lon)
            if (metres > ModemTrack.GAP_METRES) break
            walked += metres
            at = next
        }
        return at
    }
}

/**
 * Draws [TrackLabels] on the map. Nearby points form one label (MapLibre clusters: sums added, averages written); where
 * labels would overlap, the one covering more data stays. Labels sit off the track: above or below an east–west
 * stretch, left or right of a north–south one. A track coloured by cell gets each cell's name at the middle of its
 * stretches instead. The text uses the map's own glyphs ([FONT]).
 *
 * At a past moment (MapEngine.setModemMoment) labels on the track ahead are muted like the track there
 * (ModemTrack.ahead) and yield to the others: they are separate layers ([AHEAD]) underneath.
 */
object TrackLabelLayers {
    /** Label contents: the value in [unit] (null: none), the speeds [down] and [up], the cell names. */
    data class Parts(val unit: String? = null, val down: Boolean = false, val up: Boolean = false, val cells: Boolean = false) {
        val any: Boolean get() = unit != null || down || up
    }

    private const val SOURCE = "modem-labels"
    private const val SOURCE_CELLS = "modem-cell-labels"
    private const val LAYER_ACROSS = "modem-labels-across"
    private const val LAYER_ALONG = "modem-labels-along"
    private const val LAYER_CELLS = "modem-cell-labels"
    private const val PLATE = "modem-label-plate"
    private val LAYERS = listOf(LAYER_ACROSS, LAYER_ALONG)

    /** Layer suffix for the same labels on the track ahead: "modem-labels-across-ahead". */
    private const val AHEAD = "-ahead"
    private const val AHEAD_OPACITY = 0.45f

    /**
     * Direction marks, drawn like the speed test's DirectionMark in its colours (download: Theme.kt's primary, light
     * and dark; upload: violet), [MARK_DP] across.
     */
    private const val DOWN_MARK = "modem-label-down"
    private const val UP_MARK = "modem-label-up"
    private const val DOWN_LIGHT = 0xFF144E77.toInt()
    private const val DOWN_DARK = 0xFF5197C6.toInt()
    private const val UP = 0xFF8B5CF6.toInt()
    private const val MARK_DP = 9.5f

    /** Image name prefix of a cell's coloured dot before its name: "modem-label-cell-3". */
    private const val CELL_DOT = "modem-label-cell-"
    private const val CELL_DOT_DP = 8f
    private const val CELL_DOT_AHEAD = "modem-label-cell-ahead-"

    /**
     * MapLibre puts an inline image's bottom 1 em below the line top (its shaping "aligns bottom of an image to a
     * baseline level": its own baseline, not the font's), which in Noto Sans at 12 px is [IMAGE_DROP_DP] below the
     * digits' foot; their middle is [DIGITS_MIDDLE_DP] above it (figures ≈ 0.71 em). Images are drawn that much higher
     * in their bitmaps, over a clear strip, so their middle lines up with the digits' (without it a mark sits ≈ 1.7 dp
     * low).
     */
    private const val IMAGE_DROP_DP = 2.15f
    private const val DIGITS_MIDDLE_DP = 4.3f

    /** A ring with an arrow looks ≈ 0.7 dp higher than a dot of its height, so it is set that much lower. */
    private const val MARK_NUDGE_DP = -0.7f

    /** Points within this distance (screen px at 512 px tiles, ≈ dp) form one label, up to [CLUSTER_MAX_ZOOM]. */
    private const val CLUSTER_RADIUS = 44
    private const val CLUSTER_MAX_ZOOM = 18

    private val SUMS = listOf("mt", "mv", "dt", "dv", "ut", "uv", "h")

    /**
     * A font every base map's glyphs include: OpenFreeMap's (its vector style, and MapStyles.GLYPHS for raster ones)
     * and CARTO's. Not Bold: CARTO lacks it, and a label in a font the map lacks is not drawn.
     */
    private const val FONT = "Noto Sans Regular"

    /** Unit colour: Theme.kt's mutedForeground, light and dark. */
    private const val UNIT_LIGHT = 0xFF636A6E.toInt()
    private const val UNIT_DARK = 0xFF81878A.toInt()

    /**
     * Three spaces (≈ 10 dp) between parts; [MARK_GAP], a space plus a thin space (≈ 3.5 dp; a space alone gave ≈ 2 dp,
     * a thin one ≈ 1 dp), between a mark and its number.
     */
    private const val BETWEEN = "   "
    private const val MARK_GAP = " \u2009"

    private var dark = false

    fun setGeoJson(style: Style, json: String) {
        (style.getSource(SOURCE) as? GeoJsonSource)?.setGeoJson(json)
    }

    fun setCellsJson(style: Style, json: String) {
        (style.getSource(SOURCE_CELLS) as? GeoJsonSource)?.setGeoJson(json)
    }

    /**
     * Adds the sources, images and layers for [parts], above everything but the phone's dot. Labels are placed without
     * fading: the label at the phone's position changes with each reading, MapLibre treats changed text as a new label,
     * and a fade would keep it invisible about a third of the time while recording.
     */
    fun add(style: Style, json: String, cellsJson: String, dark: Boolean, density: Float, parts: Parts, until: Long, opacity: Float) {
        this.dark = dark
        val transition = style.transition
        style.transition = org.maplibre.android.style.layers.TransitionOptions(transition.duration, transition.delay, false)
        val options = GeoJsonOptions().withCluster(true).withClusterRadius(CLUSTER_RADIUS).withClusterMaxZoom(CLUSTER_MAX_ZOOM)
        for (name in SUMS) options.withClusterProperty(name, Expression.literal("+"), Expression.get(name))
        // A label is ahead only while everything it covers is.
        options.withClusterProperty("t", Expression.literal("min"), Expression.get("t"))
        style.addSource(GeoJsonSource(SOURCE, json, options))
        style.addSource(GeoJsonSource(SOURCE_CELLS, cellsJson))
        addPlate(style, dark, density)
        style.addImage(DOWN_MARK, mark(up = false, if (dark) DOWN_DARK else DOWN_LIGHT, density))
        style.addImage(UP_MARK, mark(up = true, UP, density))
        ModemTrack.CELL_COLORS.forEachIndexed { index, color -> style.addImage("$CELL_DOT$index", cellDot(color, density)) }
        val muted = if (dark) UNIT_DARK else UNIT_LIGHT
        style.addImage(DOWN_MARK + AHEAD, mark(up = false, ModemTrack.ahead(if (dark) DOWN_DARK else DOWN_LIGHT, muted), density))
        style.addImage(UP_MARK + AHEAD, mark(up = true, ModemTrack.ahead(UP, muted), density))
        ModemTrack.CELL_COLORS.forEachIndexed { index, color -> style.addImage("$CELL_DOT_AHEAD$index", cellDot(ModemTrack.ahead(color, muted), density)) }
        val ink = if (dark) 0xFFF2F5F8.toInt() else 0xFF04080C.toInt()
        val across = arrayOf(Property.TEXT_ANCHOR_BOTTOM, Property.TEXT_ANCHOR_TOP)
        val along = arrayOf(Property.TEXT_ANCHOR_LEFT, Property.TEXT_ANCHOR_RIGHT)
        for (ahead in listOf(AHEAD, "")) for ((id, anchors) in listOf(LAYER_ACROSS to across, LAYER_ALONG to along, LAYER_CELLS to across + along)) {
            val source = if (id == LAYER_CELLS) SOURCE_CELLS else SOURCE
            // Where two labels would overlap, the one covering more of the test wins.
            val weight = if (id == LAYER_CELLS) Expression.get("k") else Expression.sum(Expression.get("mt"), Expression.get("dt"), Expression.get("ut"))
            style.addLayer(
                SymbolLayer(id + ahead, source).withProperties(
                    PropertyFactory.textFont(arrayOf(FONT)),
                    PropertyFactory.textSize(12f),
                    PropertyFactory.textColor(if (ahead.isEmpty()) ink else muted),
                    PropertyFactory.textVariableAnchor(anchors),
                    PropertyFactory.textRadialOffset(1f),
                    PropertyFactory.textPadding(3f),
                    // Keep each line whole: MapLibre wraps past 10 em by default, and "(↓) 1250  (↑) 120" is longer.
                    PropertyFactory.textMaxWidth(60f),
                    PropertyFactory.iconImage(PLATE),
                    PropertyFactory.iconTextFit(Property.ICON_TEXT_FIT_BOTH),
                    // ≈ 6 dp each side, ≈ 3.5 dp above and below the digits.
                    PropertyFactory.iconTextFitPadding(arrayOf(1.5f, 6.5f, 1.5f, 6.5f)),
                    PropertyFactory.symbolSortKey(Expression.product(Expression.literal(-1), weight)),
                ),
            )
        }
        apply(style, parts, until)
        setOpacity(style, opacity)
    }

    /** Shows the enabled [parts], each where it has data; with none enabled, no labels. */
    fun apply(style: Style, parts: Parts, until: Long) {
        for (ahead in listOf("", AHEAD)) {
            val wanted = wanted(parts, ahead)
            for (id in LAYERS) {
                val layer = style.getLayer(id + ahead) as? SymbolLayer ?: continue
                layer.setProperties(PropertyFactory.visibility(if (wanted.isEmpty()) Property.NONE else Property.VISIBLE))
                if (wanted.isNotEmpty()) layer.setProperties(PropertyFactory.textField(text(wanted, parts.unit != null)))
            }
            val dot = Expression.concat(Expression.literal(if (ahead.isEmpty()) CELL_DOT else CELL_DOT_AHEAD), Expression.toString(Expression.get("c")))
            style.getLayer(LAYER_CELLS + ahead)?.setProperties(
                PropertyFactory.visibility(if (parts.cells) Property.VISIBLE else Property.NONE),
                PropertyFactory.textField(
                    Expression.format(Expression.formatEntry(Expression.image(dot)), Expression.formatEntry(" "), Expression.formatEntry(Expression.get("n"))),
                ),
            )
        }
        setUntil(style, parts, until)
    }

    /**
     * Splits labels into those passed by [until] and those ahead, each in its own layers (only enabled ones: a filter
     * change lays out the source's labels again).
     */
    fun setUntil(style: Style, parts: Parts, until: Long) {
        val wanted = wanted(parts, "")
        val across = Expression.gte(Expression.get("h"), 0)
        for (ahead in listOf("", AHEAD)) {
            val moment = MapEngine.moment(until)
            val side = if (ahead.isEmpty()) Expression.lte(Expression.get("t"), moment) else Expression.gt(Expression.get("t"), moment)
            if (wanted.isNotEmpty()) for (id in LAYERS) {
                val written = Expression.any(*wanted.map { it.first }.toTypedArray())
                (style.getLayer(id + ahead) as? SymbolLayer)?.setFilter(Expression.all(side, written, if (id == LAYER_ACROSS) across else Expression.not(across)))
            }
            if (parts.cells) (style.getLayer(LAYER_CELLS + ahead) as? SymbolLayer)?.setFilter(side)
        }
    }

    /** Fades the labels with the track on a SIM switch (MapEngine.setModemTrackOpacity). */
    fun setOpacity(style: Style, value: Float) {
        for (ahead in listOf("", AHEAD)) {
            val shown = if (ahead.isEmpty()) value else value * AHEAD_OPACITY
            for (id in LAYERS + LAYER_CELLS) style.getLayer(id + ahead)?.setProperties(PropertyFactory.textOpacity(shown), PropertyFactory.iconOpacity(shown))
        }
    }

    /** Enabled parts in order: the condition that a label has each, and its text (marks muted when [ahead]). */
    private fun wanted(parts: Parts, ahead: String): List<Pair<Expression, Array<Expression.FormatEntry>>> {
        val wanted = ArrayList<Pair<Expression, Array<Expression.FormatEntry>>>()
        parts.unit?.let { unit -> wanted += Expression.gt(Expression.get("mt"), 0) to level(unit) }
        if (parts.down) wanted += Expression.gt(Expression.get("dt"), 0) to way(DOWN_MARK + ahead, "dv", "dt")
        if (parts.up) wanted += Expression.gt(Expression.get("ut"), 0) to way(UP_MARK + ahead, "uv", "ut")
        return wanted
    }

    /**
     * Text of the [wanted] parts a label has, in order: the value ([numbered]: the first part) on its own line, the
     * speeds below separated by [BETWEEN] (one line does not fit). One case per subset (largest first), since a label
     * may have the value without speeds, or one direction without the other.
     */
    private fun text(wanted: List<Pair<Expression, Array<Expression.FormatEntry>>>, numbered: Boolean): Expression {
        if (wanted.size == 1) return Expression.format(*wanted[0].second)
        val number = if (numbered) wanted[0] else null
        val cases = ArrayList<Expression>()
        for (mask in (1 until (1 shl wanted.size)).sortedByDescending { Integer.bitCount(it) }) {
            val chosen = wanted.filterIndexed { index, _ -> mask and (1 shl index) != 0 }
            val entries = chosen.flatMapIndexed { index, part ->
                val before = when {
                    index == 0 -> emptyList()
                    chosen[index - 1] === number -> listOf(Expression.formatEntry("\n"))
                    else -> listOf(Expression.formatEntry(BETWEEN))
                }
                before + part.second
            }
            cases += Expression.all(*wanted.mapIndexed { index, part -> if (mask and (1 shl index) != 0) part.first else Expression.not(part.first) }.toTypedArray())
            cases += Expression.format(*entries.toTypedArray())
        }
        cases += Expression.format(Expression.formatEntry(""))
        return Expression.switchCase(*cases.toTypedArray())
    }

    /** The value to one decimal with a true minus ("−95.3"), then [unit] in the muted colour. */
    private fun level(unit: String): Array<Expression.FormatEntry> {
        val mean = Expression.division(Expression.get("mv"), Expression.get("mt"))
        val tenth = Expression.division(Expression.round(Expression.product(mean, Expression.literal(10))), Expression.literal(10))
        fun digits(value: Expression) = Expression.numberFormat(
            value,
            Expression.NumberFormatOption.locale("en"),
            Expression.NumberFormatOption.minFractionDigits(1),
            Expression.NumberFormatOption.maxFractionDigits(1),
        )
        val number = Expression.switchCase(Expression.lt(tenth, 0), Expression.concat(Expression.literal("−"), digits(Expression.abs(tenth))), digits(tenth))
        return arrayOf(
            Expression.formatEntry(number),
            Expression.formatEntry(" $unit", Expression.FormatOption.formatTextColor(if (dark) UNIT_DARK else UNIT_LIGHT)),
        )
    }

    /** Direction mark, [MARK_GAP], then the average: [sum] over [time]. */
    private fun way(mark: String, sum: String, time: String): Array<Expression.FormatEntry> = arrayOf(
        Expression.formatEntry(Expression.image(Expression.literal(mark))),
        Expression.formatEntry(MARK_GAP),
        Expression.formatEntry(rate(Expression.division(Expression.get(sum), Expression.get(time)))),
    )

    /** Mbps format: whole numbers from 10 up ("245", "38"), one decimal below ("2.4"). */
    private fun rate(value: Expression): Expression = Expression.step(
        value,
        Expression.toString(Expression.division(Expression.round(Expression.product(value, Expression.literal(10))), Expression.literal(10))),
        Expression.stop(10, Expression.toString(Expression.round(value))),
    )

    /** Label background like FileSiteImages.chip: 4 dp corners, theme glass, hairline border; its centre stretches. */
    private fun addPlate(style: Style, dark: Boolean, density: Float) {
        val corner = 4f * density
        val side = ceil(2 * corner + 2 * density).toInt()
        val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        bitmap.density = (density * 160).roundToInt()
        val canvas = Canvas(bitmap)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (dark) 0xE612171A.toInt() else 0xEBFFFFFF.toInt() }
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.style = Paint.Style.STROKE
            strokeWidth = density * 0.75f
            color = if (dark) 0x33FFFFFF else 0x24000000
        }
        val inset = line.strokeWidth / 2
        canvas.drawRoundRect(RectF(0f, 0f, side.toFloat(), side.toFloat()), corner, corner, fill)
        canvas.drawRoundRect(RectF(inset, inset, side - inset, side - inset), corner - inset, corner - inset, line)
        val middle = listOf(ImageStretches(corner, side - corner))
        style.addImage(PLATE, bitmap, middle, middle, ImageContent(0f, 0f, side.toFloat(), side.toFloat()))
    }

    /** Bitmap for an inline image [sideDp] across; a clear strip below lifts it level with the digits (+ [nudgeDp]). */
    private fun textPicture(sideDp: Float, density: Float, nudgeDp: Float = 0f): Pair<Bitmap, Float> {
        val lift = (DIGITS_MIDDLE_DP + IMAGE_DROP_DP - sideDp / 2 + nudgeDp).coerceAtLeast(0f)
        val side = sideDp * density
        val bitmap = Bitmap.createBitmap(ceil(side).toInt(), ceil(side + lift * density).toInt(), Bitmap.Config.ARGB_8888)
        bitmap.density = (density * 160).roundToInt()
        return bitmap to side
    }

    /**
     * The speed test's DirectionMark (SpeedTestScreen.kt) in [color], [MARK_DP] across: a ring with an arrow pointing
     * [up] or down, strokes 1/12 of the size (at least 1 dp), round caps.
     */
    private fun mark(up: Boolean, color: Int, density: Float): Bitmap {
        val (bitmap, side) = textPicture(MARK_DP, density, MARK_NUDGE_DP)
        val canvas = Canvas(bitmap)
        val line = maxOf(side / 12f, density)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.style = Paint.Style.STROKE
            strokeWidth = line
            strokeCap = Paint.Cap.ROUND
            this.color = color
        }
        val x = side / 2
        canvas.drawCircle(x, side / 2, side / 2 - line / 2, paint)
        val top = side * 0.27f
        val bottom = side * 0.73f
        val tip = if (up) top else bottom
        val head = side * 0.17f
        val back = if (up) head else -head
        canvas.drawLine(x, top, x, bottom, paint)
        canvas.drawLine(x, tip, x - head, tip + back, paint)
        canvas.drawLine(x, tip, x + head, tip + back, paint)
        return bitmap
    }

    /** A cell's dot: its colour in a dark rim, as in TrackCellsPanel. */
    private fun cellDot(color: Int, density: Float): Bitmap {
        val (bitmap, side) = textPicture(CELL_DOT_DP, density)
        val canvas = Canvas(bitmap)
        val rim = density
        canvas.drawCircle(side / 2, side / 2, side / 2, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = 0x990B0F12.toInt() })
        canvas.drawCircle(side / 2, side / 2, side / 2 - rim, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
        return bitmap
    }
}
