package com.efira.app.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.toPath
import androidx.compose.ui.res.vectorResource
import com.efira.app.R
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * A log mark's flag on the map (MapEngine.setMarkFlags): the flag icon with its pennant filled, in one colour over a
 * white rim, standing on the end of its pole, where the icon's path starts. Group transforms aren't applied (the app's
 * icons have none).
 */
internal class MarkFlagImage(context: Context) {
    private val density = context.resources.displayMetrics.density
    private val path = Path()

    /** The icon's line width and the pole's end, in icon units. */
    private var stroke = 1.5f
    private var footX = 0f
    private var footY = 0f

    init {
        collect(ImageVector.vectorResource(null, context.resources, R.drawable.ic_flag).root)
    }

    private fun collect(group: VectorGroup) {
        for (node in group) when (node) {
            is VectorGroup -> collect(node)
            is VectorPath -> {
                if (path.isEmpty) {
                    stroke = node.strokeLineWidth
                    (node.pathData.firstOrNull() as? PathNode.MoveTo)?.let {
                        footX = it.x
                        footY = it.y
                    }
                }
                path.addPath(node.pathData.toPath().asAndroidPath())
            }
        }
    }

    /** By control points, so a little loose at the curves; the room covers the strokes. */
    private val bounds = RectF().also { path.computeBounds(it, true) }
    private val scale = UNIT_DP * density
    private val room = (stroke / 2 * UNIT_DP + RIM_DP) * density + 1

    /** Icon offset (dp) that puts the pole's end on the place, for an icon anchored at its top left. */
    val offset: Array<Float> = arrayOf(-(room + (footX - bounds.left) * scale) / density, -(room + (footY - bounds.top) * scale) / density)

    /**
     * Density set, so MapLibre takes the bitmap's size in dp. Fill and line are drawn apart: FILL_AND_STROKE takes the
     * path's direction from its first contour, the pole, and the pennant's fill then cancels a band inside its line.
     */
    fun bitmap(color: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(ceil(bounds.width() * scale + 2 * room).toInt(), ceil(bounds.height() * scale + 2 * room).toInt(), Bitmap.Config.ARGB_8888)
        bitmap.density = (density * 160).roundToInt()
        val canvas = Canvas(bitmap)
        canvas.translate(room - bounds.left * scale, room - bounds.top * scale)
        canvas.scale(scale, scale)
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        canvas.drawPath(path, line.apply { this.color = android.graphics.Color.WHITE; strokeWidth = stroke + 2 * RIM_DP / UNIT_DP })
        canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
        canvas.drawPath(path, line.apply { this.color = color; strokeWidth = stroke })
        return bitmap
    }

    private companion object {
        /** dp per icon unit: the 24-unit icon's flag stands about 23 dp tall. */
        const val UNIT_DP = 1.2f

        /** The white rim around the flag, dp. */
        const val RIM_DP = 1.5f
    }
}
