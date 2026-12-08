package org.orbitmaps.app.car

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.car.app.model.CarIcon
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.IconCompat
import androidx.core.graphics.withTranslation
import org.orbitmaps.app.ui.LaneEstimateStyle
import org.orbitmaps.app.ui.ManeuverPainter
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Where the lanes image puts its cells, as fractions of the image's height: a row of rounded lane
 * cells, then for an estimate the "≈" mark. Pure, so the size rule is unit-tested.
 */
object CarLaneImageLayout {
    /** The host fits the image into 294 × 44 dp, keeping its aspect (`Step.Builder.setLanesImage`). */
    const val HEIGHT_DP = 44
    const val MAX_WIDTH_DP = 294

    const val PAD = 0.06f
    const val CELL_HEIGHT = 1f - 2 * PAD
    const val CELL_WIDTH = CELL_HEIGHT * 0.8f
    const val GAP = 0.08f
    const val MARK = 0.42f
    const val CORNER = CELL_HEIGHT * 0.2f

    /** The image's height in pixels for a screen of [density]: the full 44 dp, so the host never scales it up. */
    fun heightPx(density: Float): Int = (HEIGHT_DP * density.coerceIn(1f, 4f)).roundToInt()

    fun cellLeft(index: Int, heightPx: Int): Float = heightPx * (PAD + index * (CELL_WIDTH + GAP))

    fun widthPx(lanes: Int, estimated: Boolean, heightPx: Int): Int {
        val n = lanes.coerceAtLeast(1)
        val w = 2 * PAD + n * CELL_WIDTH + (n - 1) * GAP + if (estimated) MARK else 0f
        return ceil(w * heightPx).toInt()
    }
}

/**
 * The car screen's lanes image (the host asks for one with every step that has lanes), drawn from
 * the same lane arrows as the phone's strip ([ManeuverPainter.laneManeuver]) in the phone's manner:
 * the lane to take bright on a light chip, the others dimmed, a lane closed to cars crossed out. An
 * estimate ([CarLaneSignature.estimated]) gets the phone's estimate style ([LaneEstimateStyle]):
 * dashed cell outlines, a softer chip and a "≈" at the end, so it never reads as the router's lanes.
 *
 * White ink on a transparent ground: the host draws it on its own dark guidance card.
 */
object CarLaneImage {
    private const val INK = 0xFFFFFFFF.toInt()
    private const val DIM_INK = 0x8CFFFFFF.toInt()
    private const val CLOSED_INK = 0x4DFFFFFF
    private const val CHIP = 0x52FFFFFF
    private const val CELL = 0x1FFFFFFF
    private const val CLOSED_RED = 0xFFEF4444.toInt()

    fun icon(signature: CarLaneSignature, heightPx: Int): CarIcon =
        CarIcon.Builder(IconCompat.createWithBitmap(draw(signature, heightPx))).build()

    fun draw(signature: CarLaneSignature, heightPx: Int): Bitmap {
        val h = heightPx.toFloat()
        val width = CarLaneImageLayout.widthPx(signature.cells.size, signature.estimated, heightPx)
        val bmp = createBitmap(width, heightPx)
        val canvas = Canvas(bmp)
        val cellW = CarLaneImageLayout.CELL_WIDTH * h
        val cellH = CarLaneImageLayout.CELL_HEIGHT * h
        val top = CarLaneImageLayout.PAD * h
        val corner = CarLaneImageLayout.CORNER * h
        val icon = minOf(cellW, cellH) * 0.86f
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        signature.cells.forEachIndexed { i, cell ->
            val left = CarLaneImageLayout.cellLeft(i, heightPx)
            val ink = when {
                cell.recommended -> INK
                cell.closed -> CLOSED_INK
                else -> DIM_INK
            }
            fill.color = if (cell.recommended) CHIP else CELL
            if (signature.estimated && cell.recommended) fill.alpha = (fill.alpha * LaneEstimateStyle.CHIP_ALPHA).roundToInt()
            canvas.drawRoundRect(RectF(left, top, left + cellW, top + cellH), corner, corner, fill)
            if (signature.estimated) {
                // The phone's dashed estimate outline (ui/LaneEstimateStyle), thicker round the lane to take.
                val w = h * if (cell.recommended) 0.034f else 0.023f
                outline.color = ink
                outline.strokeWidth = w
                outline.pathEffect = DashPathEffect(floatArrayOf(w * 3f, w * 2.2f), 0f)
                canvas.drawRoundRect(RectF(left + w / 2, top + w / 2, left + cellW - w / 2, top + cellH - w / 2), corner - w / 2, corner - w / 2, outline)
            }
            canvas.withTranslation(left + (cellW - icon) / 2, top + (cellH - icon) / 2) {
                ManeuverPainter.draw(this, ManeuverPainter.laneManeuver(cell.shown, signature.leftHandTraffic), icon, ink)
                if (cell.closed) cross(this, icon)
            }
        }
        if (signature.estimated) {
            val x = CarLaneImageLayout.cellLeft(signature.cells.size, heightPx) - CarLaneImageLayout.GAP * h + CarLaneImageLayout.MARK * h / 2
            val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = DIM_INK
                textSize = h * 0.5f
                textAlign = Paint.Align.CENTER
                typeface = Typeface.DEFAULT_BOLD
            }
            canvas.drawText(LaneEstimateStyle.MARK, x, h / 2 - (text.ascent() + text.descent()) / 2, text)
        }
        return bmp
    }

    /** The phone's closed-lane ✕ (ui/NavHud ClosedLaneCross): red strokes on a white outline. */
    private fun cross(canvas: Canvas, size: Float) {
        val inset = size * 0.18f
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        for ((w, colour) in listOf(size * 0.26f to INK, size * 0.15f to CLOSED_RED)) {
            p.strokeWidth = w
            p.color = colour
            canvas.drawLine(inset, inset, size - inset, size - inset, p)
            canvas.drawLine(size - inset, inset, inset, size - inset, p)
        }
    }
}
