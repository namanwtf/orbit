package org.orbitmaps.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import org.orbitmaps.app.nav.Maneuver
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin

/**
 * Maneuver glyphs drawn with paths (no icon font, no image assets), ported
 * from apps/web/src/ui/ManeuverIcon.tsx and drawn on a 48×48 grid. The same
 * code paints the Compose turn card, the lane strip and the notification icon.
 * Driving side matters: clockwise roundabouts and right-hand U-turns in
 * left-hand traffic.
 */
object ManeuverPainter {

    fun angleFor(modifier: String?): Double = when (modifier) {
        "sharp left" -> -135.0
        "left" -> -90.0
        "slight left" -> -40.0
        "slight right" -> 40.0
        "right" -> 90.0
        "sharp right" -> 135.0
        else -> 0.0
    }

    /** Paint [m] into a square of [size] px at the canvas origin. */
    fun draw(canvas: Canvas, m: Maneuver, size: Float, color: Int, junction: Boolean = false) {
        val s = size / 48f
        canvas.save()
        canvas.scale(s, s)
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = 4.5f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.FILL
        }
        val type = m.type
        val roundabout = type.contains("rotary") || type.contains("roundabout")
        if (junction && type != "arrive" && type != "depart" && !roundabout) {
            val j = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                alpha = 41
                style = Paint.Style.STROKE
                strokeWidth = 10f
                strokeCap = Paint.Cap.BUTT
            }
            canvas.drawLine(24f, 47f, 24f, 1f, j)
            canvas.drawLine(1f, 24f, 47f, 24f, j)
        }
        when {
            type == "arrive" -> {
                canvas.drawLine(14f, 42f, 14f, 8f, stroke)
                val flag = Path().apply {
                    moveTo(15f, 9f); lineTo(36f, 9f); lineTo(31f, 16f); lineTo(36f, 23f); lineTo(15f, 23f); close()
                }
                canvas.drawPath(flag, fill)
            }
            type == "depart" -> {
                canvas.drawCircle(24f, 38f, 5f, fill)
                canvas.drawPath(Path().apply { moveTo(24f, 32f); lineTo(24f, 10f); moveTo(16f, 18f); lineTo(24f, 10f); lineTo(32f, 18f) }, stroke)
            }
            roundabout -> drawRoundabout(canvas, m, stroke)
            m.modifier == "uturn" -> drawUturn(canvas, !m.leftHandTraffic, stroke)
            else -> {
                var angle = angleFor(m.modifier)
                if (type == "fork" || type == "off ramp" || type == "on ramp" || type == "merge") {
                    angle = sign(angle) * min(abs(angle), 40.0)
                }
                if (type == "fork") {
                    val faint = Paint(stroke).apply { alpha = 89 }
                    canvas.drawLine(24f, 24f, 24f, 8f, faint)
                }
                drawBentArrow(canvas, angle, stroke)
            }
        }
        canvas.restore()
    }

    private fun drawBentArrow(canvas: Canvas, angle: Double, stroke: Paint) {
        val rad = angle * PI / 180
        val len = 14.0
        val ex = (24 + sin(rad) * len).toFloat()
        val ey = (24 - cos(rad) * len).toFloat()
        canvas.drawPath(Path().apply { moveTo(24f, 42f); lineTo(24f, 24f); lineTo(ex, ey) }, stroke)
        val h = 7.0
        val a1 = rad + PI * 0.8
        val a2 = rad - PI * 0.8
        canvas.drawPath(
            Path().apply {
                moveTo((ex + sin(a1) * h).toFloat(), (ey - cos(a1) * h).toFloat())
                lineTo(ex, ey)
                lineTo((ex + sin(a2) * h).toFloat(), (ey - cos(a2) * h).toFloat())
            },
            stroke,
        )
    }

    private fun drawRoundabout(canvas: Canvas, m: Maneuver, stroke: Paint) {
        // Clockwise in left-hand traffic, counter-clockwise otherwise.
        val cw = m.leftHandTraffic
        val exitAngle = angleFor(m.modifier).takeIf { it != 0.0 || m.modifier == "straight" } ?: if (cw) -90.0 else 90.0
        val r = 9f
        val ring = Paint(stroke).apply { strokeWidth = 3f; alpha = 128 }
        canvas.drawCircle(24f, 22f, r, ring)
        canvas.drawLine(24f, 44f, 24f, 31f, stroke)
        // Canvas angles: 0° = +x, clockwise (y down). Entry is the bottom of the ring (90°).
        val theta = (exitAngle - 90).toFloat()
        val sweep = if (cw) positiveMod(theta - 90f) else -positiveMod(90f - theta)
        val path = Path()
        path.moveTo(24f, 31f)
        path.arcTo(RectF(24f - r, 22f - r, 24f + r, 22f + r), 90f, sweep, false)
        val rad = exitAngle * PI / 180
        path.lineTo((24 + sin(rad) * 21).toFloat(), (22 - cos(rad) * 21).toFloat())
        canvas.drawPath(path, stroke)
    }

    private fun positiveMod(x: Float): Float {
        val v = ((x % 360f) + 360f) % 360f
        return if (v == 0f) 360f else v
    }

    /** U-turn towards the centre of the road: to the left in right-hand traffic. */
    private fun drawUturn(canvas: Canvas, toLeft: Boolean, stroke: Paint) {
        val p = Path()
        if (toLeft) {
            p.moveTo(30f, 42f); p.lineTo(30f, 20f)
            p.arcTo(RectF(14f, 12f, 30f, 28f), 0f, -180f, false)
            p.lineTo(14f, 30f)
            p.moveTo(8f, 24f); p.lineTo(14f, 31f); p.lineTo(20f, 24f)
        } else {
            p.moveTo(18f, 42f); p.lineTo(18f, 20f)
            p.arcTo(RectF(18f, 12f, 34f, 28f), 180f, 180f, false)
            p.lineTo(34f, 30f)
            p.moveTo(28f, 24f); p.lineTo(34f, 31f); p.lineTo(40f, 24f)
        }
        canvas.drawPath(p, stroke)
    }

    /** Maneuver used to draw one lane marking ("left", "slight right", "merge_to_left", …). */
    fun laneManeuver(indication: String, leftHandTraffic: Boolean): Maneuver {
        val ind = indication.replace('_', ' ')
        return when {
            ind == "uturn" || ind == "reverse" -> Maneuver("turn", "uturn", leftHandTraffic)
            ind == "none" || ind.isEmpty() || ind == "straight" || ind == "through" -> Maneuver("continue", "straight")
            ind.startsWith("merge to") -> Maneuver("merge", if (ind.endsWith("left")) "slight left" else "slight right")
            else -> Maneuver("turn", ind)
        }
    }

    fun bitmap(m: Maneuver, sizePx: Int, color: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        draw(Canvas(bmp), m, sizePx.toFloat(), color, junction = false)
        return bmp
    }
}
