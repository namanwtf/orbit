package org.orbitmaps.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import org.orbitmaps.app.nav.Maneuver

/**
 * Maneuver glyphs drawn with paths (no icon font, no image assets) from the
 * geometry in [ManeuverGlyph], on a 48×48 grid. The same code paints the
 * Compose turn card, the lane strip and the notification icon.
 * Driving side matters: clockwise roundabouts and right-hand U-turns in
 * left-hand traffic.
 */
object ManeuverPainter {

    fun angleFor(modifier: String?): Double = ManeuverGlyph.angleFor(modifier)

    /** Paint [m] into a square of [size] px at the canvas origin; [numbered]: a roundabout's exit number in its ring. */
    fun draw(canvas: Canvas, m: Maneuver, size: Float, color: Int, junction: Boolean = false, numbered: Boolean = false) {
        canvas.save()
        canvas.scale(size / ManeuverGlyph.GRID, size / ManeuverGlyph.GRID)
        drawParts(canvas, ManeuverGlyph.parts(m, junction, numbered), color)
        canvas.restore()
    }

    private fun drawParts(canvas: Canvas, parts: List<GlyphPart>, color: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (p in parts) {
            paint.reset()
            paint.isAntiAlias = true
            paint.color = color
            when (p) {
                is GlyphPart.Stroke -> {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = p.width
                    paint.strokeCap = if (p.roundCap) Paint.Cap.ROUND else Paint.Cap.BUTT
                    paint.strokeJoin = Paint.Join.ROUND
                    p.alpha?.let { paint.alpha = it }
                    canvas.drawPath(path(p.ops, close = false), paint)
                }
                is GlyphPart.Fill -> {
                    paint.style = Paint.Style.FILL
                    canvas.drawPath(path(p.ops, close = true), paint)
                }
                is GlyphPart.Dot -> {
                    paint.style = Paint.Style.FILL
                    canvas.drawCircle(p.cx, p.cy, p.r, paint)
                }
                is GlyphPart.Ring -> {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = p.width
                    p.alpha?.let { paint.alpha = it }
                    canvas.drawCircle(p.cx, p.cy, p.r, paint)
                }
                is GlyphPart.Label -> {
                    paint.style = Paint.Style.FILL
                    paint.typeface = Typeface.DEFAULT_BOLD
                    paint.textAlign = Paint.Align.CENTER
                    paint.fontFeatureSettings = "tnum"
                    paint.textSize = p.size
                    // Centred on its ink: the baseline below the centre by half the digits' height.
                    val fm = paint.fontMetrics
                    canvas.drawText(p.text, p.cx, p.cy - (fm.ascent + fm.descent) / 2f, paint)
                }
            }
        }
    }

    private fun path(ops: List<PathOp>, close: Boolean): Path {
        val path = Path()
        for (op in ops) when (op) {
            is PathOp.Move -> path.moveTo(op.x, op.y)
            is PathOp.Line -> path.lineTo(op.x, op.y)
            is PathOp.Arc -> path.arcTo(RectF(op.cx - op.r, op.cy - op.r, op.cx + op.r, op.cy + op.r), op.start, op.sweep, false)
        }
        if (close) path.close()
        return path
    }

    /** Maneuver used to draw one lane marking ("left", "slight right", "merge_to_left", …). */
    fun laneManeuver(indication: String, leftHandTraffic: Boolean): Maneuver =
        ManeuverGlyph.laneManeuver(indication, leftHandTraffic)

    /**
     * The notification's large icon: a white glyph on the turn card's dark glass, as a
     * self-contained rounded tile so it reads on any notification background (light, dark,
     * or a lock screen tinted by the wallpaper). The glyph is centred on its ink and takes
     * [NotificationTile.GLYPH_FRACTION] of the tile, so a system crop of the icon's frame
     * never reaches it.
     */
    fun notificationTile(m: Maneuver, sizePx: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val s = sizePx.toFloat()
        val radius = s * NotificationTile.CORNER_FRACTION
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = NotificationTile.FILL; style = Paint.Style.FILL }
        canvas.drawRoundRect(RectF(0f, 0f, s, s), radius, radius, fill)
        val rimWidth = (s / 48f).coerceAtLeast(1f)
        val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = NotificationTile.RIM
            style = Paint.Style.STROKE
            strokeWidth = rimWidth
        }
        val h = rimWidth / 2
        canvas.drawRoundRect(RectF(h, h, s - h, s - h), radius - h, radius - h, rim)
        val parts = ManeuverGlyph.parts(m)
        val (scale, dx, dy) = ManeuverGlyph.tilePlacement(ManeuverGlyph.bounds(parts), sizePx, NotificationTile.GLYPH_FRACTION)
        canvas.save()
        canvas.translate(dx, dy)
        canvas.scale(scale, scale)
        drawParts(canvas, parts, NotificationTile.INK)
        canvas.restore()
        return bmp
    }
}
