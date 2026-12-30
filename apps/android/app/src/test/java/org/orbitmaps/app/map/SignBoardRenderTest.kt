package org.orbitmaps.app.map

import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.guidance.signs.GuideSignStyle
import java.awt.AlphaComposite
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.io.File
import java.util.zip.GZIPInputStream
import javax.imageio.ImageIO
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Draws signboards as MapLibre would at 2.75 px per dp, outside the phone,
 * and checks the text stays inside the keyline. The pieces are the app's
 * own: the panel geometry ([SignPanel]), the layer's text size, line height
 * and padding, and the bundled Noto Sans Bold glyphs (their SDF bitmaps and
 * metrics, laid out with MapLibre's shaping constants). The stand-in is the
 * drawing: the panel is drawn here with AWT from the same geometry, and
 * stretched with MapLibre's nine-slice rule for `icon-text-fit` with a
 * content box (quads.cpp, getIconQuads). The images go to build/sign-preview
 * (with the old panel, a whole-scaled 24 dp sprite, beside each new one).
 */
class SignBoardRenderTest {
    private val ratio = 2.75f
    private val out = File(if (File("build.gradle.kts").isFile) "build/sign-preview" else "app/build/sign-preview")

    private data class Sign(val lines: List<String>, val style: GuideSignStyle, val emphasised: Boolean = true)

    private val signs = listOf(
        Sign(listOf("Delhi Ring Road", "Noida"), GuideSignStyle.GREEN),
        Sign(listOf("Exit 14", "A10", "Amersfoort", "Utrecht"), GuideSignStyle.BLUE),
        Sign(listOf("A4", "Schiphol", "Haarlem"), GuideSignStyle.BLUE, emphasised = false),
        Sign(listOf("Zürich", "Bern"), GuideSignStyle.GREEN, emphasised = false),
        Sign(listOf("A1", "Lyon"), GuideSignStyle.YELLOW),
        Sign(listOf("Mahatma Gandhi Marg"), GuideSignStyle.NEUTRAL),
    )

    @Test
    fun textStaysInsideTheKeylineAtEveryDensity() {
        val glyphs = Glyphs.load()
        for (d in listOf(1f, 2f, 2.75f, 3.5f)) {
            for (s in signs) {
                val board = Board(s, glyphs, d)
                val ink = board.inkBox()
                val k = board.keylineInnerOnScreen()
                // A dp of sign colour at least between any glyph and the keyline, on every side.
                val clear = d * 1f
                assertTrue("${s.lines} at $d: ink $ink, keyline $k", ink[0] >= k[0] + clear && ink[2] <= k[2] - clear && ink[1] >= k[1] + clear && ink[3] <= k[3] - clear)
            }
        }
    }

    @Test
    fun drawPreviews() {
        out.mkdirs()
        val glyphs = Glyphs.load()
        for ((bgName, bg) in listOf("night" to Color(0x12, 0x18, 0x26), "day" to Color(0xEC, 0xEA, 0xE4))) {
            val boards = signs.map { Board(it, glyphs, ratio) }
            val pad = (16 * ratio).toInt()
            val colW = boards.maxOf { max(it.oldWidthPx(), it.widthPx()) } + pad
            val rowH = boards.maxOf { max(it.oldHeightPx(), it.heightPx()) } + pad
            val img = BufferedImage(2 * colW + pad, boards.size * rowH + 2 * pad, BufferedImage.TYPE_INT_ARGB)
            val g = img.createGraphics()
            g.color = bg
            g.fillRect(0, 0, img.width, img.height)
            g.font = Font(Font.SANS_SERIF, Font.PLAIN, (10 * ratio).toInt())
            g.color = if (bgName == "night") Color(0x9C, 0xA3, 0xAF) else Color(0x4B, 0x55, 0x63)
            g.drawString("before (24 dp sprite scaled whole)", pad, (pad * 0.8).toInt())
            g.drawString("after (SignPanel, nine-slice)", colW + pad, (pad * 0.8).toInt())
            boards.forEachIndexed { i, b ->
                b.drawOld(g, pad, pad + i * rowH)
                b.draw(g, colW + pad, pad + i * rowH)
            }
            g.dispose()
            ImageIO.write(img, "png", File(out, "signboards-$bgName-2.75x.png"))
        }
        // The sprite itself at 2.75, magnified 8× (nearest), with its stretch band and content box marked.
        val gp = SignPanel.of(ratio)
        val sprite = Board.sprite(GuideSignStyle.GREEN, gp)
        val m = 8
        val big = BufferedImage(gp.size * m, gp.size * m, BufferedImage.TYPE_INT_ARGB)
        val g = big.createGraphics()
        g.color = Color(0x12, 0x18, 0x26)
        g.fillRect(0, 0, big.width, big.height)
        g.drawImage(sprite, 0, 0, big.width, big.height, null)
        g.color = Color(255, 0, 255, 160)
        val (a, b) = gp.stretch
        for (v in listOf(a, b)) {
            g.drawLine((v * m).toInt(), 0, (v * m).toInt(), big.height)
            g.drawLine(0, (v * m).toInt(), big.width, (v * m).toInt())
        }
        g.color = Color(0, 255, 255, 200)
        val c = gp.content
        g.drawRect((c.left * m).toInt(), (c.top * m).toInt(), (c.width * m).toInt(), (c.height * m).toInt())
        g.dispose()
        ImageIO.write(big, "png", File(out, "sprite-green-2.75x-zoom8.png"))
        assertTrue(File(out, "signboards-night-2.75x.png").isFile)
    }

    /** One signboard laid out as the SIGN layer does, at [ratio] screen px per dp. */
    private class Board(val sign: Sign, val glyphs: Glyphs, val ratio: Float) {
        val size = if (sign.emphasised) 14.0 else 12.0
        val lineHeight = 1.2 * 24
        val unit = size / 24 * ratio // screen px per glyph unit
        val lineWidths = sign.lines.map { glyphs.width(it) }
        val maxLine = lineWidths.max()
        val pad = SignPanel.TEXT_PADDING_DP
        val textW = maxLine * unit
        val textH = sign.lines.size * lineHeight * unit

        /** The fitted box (text box plus padding) in screen px, origin at the fitted box's top left. */
        val fitW = textW + (pad[1] + pad[3]) * ratio
        val fitH = textH + (pad[0] + pad[2]) * ratio
        val panel = SignPanel.of(ratio)

        /** Sprite x (px) to screen x relative to the fitted box's left (MapLibre's getIconQuads with a content box). */
        private fun map(u: Float, fitted: Double): Double {
            val (a, b) = panel.stretch
            val sw = b - a
            val s = (u - a).coerceIn(0f, sw)
            val c0 = panel.content.left
            val fixedContent = panel.content.width - sw
            return fitted * s / sw + ((u - s) - c0 - fixedContent * s / sw) / panel.pixelRatio * ratio
        }

        fun widthPx() = (map(panel.size.toFloat(), fitW) - map(0f, fitW)).roundToInt()
        fun heightPx() = (map(panel.size.toFloat(), fitH) - map(0f, fitH)).roundToInt()

        /** The keyline's inner edge on screen, relative to the fitted box: left, top, right, bottom. */
        fun keylineInnerOnScreen(): DoubleArray {
            val k = panel.keylineInner
            return doubleArrayOf(map(k.left, fitW), map(k.top, fitH), map(k.right, fitW), map(k.bottom, fitH))
        }

        /** Glyph quads: screen box (relative to the fitted box) and glyph, as MapLibre's shaping places them. */
        fun quads(): List<Pair<DoubleArray, Glyphs.Glyph>> {
            val out = ArrayList<Pair<DoubleArray, Glyphs.Glyph>>()
            sign.lines.forEachIndexed { i, line ->
                var x = (maxLine - lineWidths[i]) / 2.0 // text-justify center
                // shaping: y = line * lineHeight + SHAPING_DEFAULT_OFFSET (-17), shifted so the box starts at 0 (+ lineHeight / 2).
                val y = i * lineHeight - 17 + lineHeight / 2
                for (ch in line) {
                    val g = glyphs.of(ch)
                    if (g.w > 0) {
                        val x1 = x + g.left - 3
                        val y1 = y - g.top - 3
                        out.add(
                            doubleArrayOf(
                                pad[3] * ratio + x1 * unit, pad[0] * ratio + y1 * unit,
                                pad[3] * ratio + (x1 + g.w + 6) * unit, pad[0] * ratio + (y1 + g.h + 6) * unit,
                            ) to g,
                        )
                    }
                    x += g.advance
                }
            }
            return out
        }

        /** Where the text really inks (SDF over the fill threshold): left, top, right, bottom, relative to the fitted box. */
        fun inkBox(): DoubleArray {
            var l = Double.MAX_VALUE
            var t = Double.MAX_VALUE
            var r = -Double.MAX_VALUE
            var b = -Double.MAX_VALUE
            for ((q, g) in quads()) {
                val sw = g.w + 6
                for (py in 0 until g.h + 6) for (px in 0 until sw) {
                    if ((g.sdf[py * sw + px].toInt() and 0xFF) < 192) continue
                    val x0 = q[0] + px * unit
                    val y0 = q[1] + py * unit
                    l = min(l, x0); t = min(t, y0); r = max(r, x0 + unit); b = max(b, y0 + unit)
                }
            }
            return doubleArrayOf(l, t, r, b)
        }

        fun draw(g: Graphics2D, x: Int, y: Int) {
            val sprite = sprite(sign.style, panel)
            val ox = x - map(0f, fitW)
            val oy = y - map(0f, fitH)
            val (a, b) = panel.stretch
            val cuts = floatArrayOf(0f, a, b, panel.size.toFloat())
            val comp = g.composite
            if (!sign.emphasised) g.composite = AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.8f)
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            for (i in 0..2) for (j in 0..2) {
                val sx1 = cuts[i]; val sx2 = cuts[i + 1]; val sy1 = cuts[j]; val sy2 = cuts[j + 1]
                g.drawImage(
                    sprite,
                    (ox + map(sx1, fitW)).roundToInt(), (oy + map(sy1, fitH)).roundToInt(),
                    (ox + map(sx2, fitW)).roundToInt(), (oy + map(sy2, fitH)).roundToInt(),
                    sx1.toInt(), sy1.toInt(), sx2.toInt(), sy2.toInt(), null,
                )
            }
            drawText(g, ox, oy)
            g.composite = comp
        }

        /** The old panel: a 24 dp sprite (2 dp border, 5 dp corners), no stretch, scaled whole to the text plus 5/8 dp padding. */
        fun oldWidthPx() = (textW + 16 * ratio).roundToInt()
        fun oldHeightPx() = (textH + 10 * ratio).roundToInt()

        fun drawOld(g: Graphics2D, x: Int, y: Int) {
            val px = (24 * ratio).toInt()
            val img = BufferedImage(px, px, BufferedImage.TYPE_INT_ARGB)
            val s = img.createGraphics()
            s.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            val r = 5 * ratio
            val border = 2 * ratio
            s.color = argb(sign.style.border)
            s.fill(RoundRectangle2D.Float(0f, 0f, px.toFloat(), px.toFloat(), 2 * r, 2 * r))
            s.color = argb(sign.style.background)
            s.fill(RoundRectangle2D.Float(border, border, px - 2 * border, px - 2 * border, 2 * r - border, 2 * r - border))
            s.dispose()
            val comp = g.composite
            if (!sign.emphasised) g.composite = AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.8f)
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g.drawImage(img, x, y, oldWidthPx(), oldHeightPx(), null)
            // Text in the same place relative to the box: 8 dp in, 5 dp down.
            drawText(g, x + (8 - pad[3]) * ratio, y + (5 - pad[0]) * ratio)
            g.composite = comp
        }

        private fun drawText(g: Graphics2D, x: Double, y: Double) {
            val col = argb(sign.style.text)
            // MapLibre's SDF edge: buffer 0.75, gamma 0.105 / (font scale × pixel ratio).
            val gamma = 0.105 / (size / 24 * ratio)
            for ((q, gl) in quads()) {
                val sw = gl.w + 6
                val sh = gl.h + 6
                val w = (q[2] - q[0]).roundToInt().coerceAtLeast(1)
                val h = (q[3] - q[1]).roundToInt().coerceAtLeast(1)
                val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
                for (py in 0 until h) for (px in 0 until w) {
                    val u = (px + 0.5) / w * sw - 0.5
                    val v = (py + 0.5) / h * sh - 0.5
                    val dist = bilinear(gl.sdf, sw, sh, u, v)
                    val a = smoothstep(0.75 - gamma, 0.75 + gamma, dist)
                    if (a > 0) img.setRGB(px, py, ((a * 255).roundToInt() shl 24) or (col.rgb and 0xFFFFFF))
                }
                g.drawImage(img, (x + q[0]).roundToInt(), (y + q[1]).roundToInt(), null)
            }
        }

        companion object {
            fun argb(c: Long) = Color(((c shr 16) and 0xFF).toInt(), ((c shr 8) and 0xFF).toInt(), (c and 0xFF).toInt(), ((c shr 24) and 0xFF).toInt())

            /** The panel sprite drawn from [SignPanel] as LaneLayers draws it on the phone (shadow by a blurred mask). */
            fun sprite(style: GuideSignStyle, p: SignPanel): BufferedImage {
                val n = p.size
                fun rr(b: SignPanel.Box, r: Float) = RoundRectangle2D.Float(b.left, b.top, b.width, b.height, 2 * r, 2 * r)
                // Shadow: the panel's shape moved down, blurred.
                val mask = BufferedImage(n, n, BufferedImage.TYPE_INT_ARGB)
                mask.createGraphics().apply {
                    setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                    color = Color.BLACK
                    translate(0.0, p.shadowDy.toDouble())
                    fill(rr(p.panel, p.radius))
                    dispose()
                }
                val shadowAlpha = ((SignPanel.SHADOW_ARGB shr 24) and 0xFF) / 255.0
                val blurred = blur(mask, (p.shadowBlur / 2).roundToInt().coerceAtLeast(1))
                val img = BufferedImage(n, n, BufferedImage.TYPE_INT_ARGB)
                for (yy in 0 until n) for (xx in 0 until n) {
                    val a = ((blurred.getRGB(xx, yy) ushr 24) * shadowAlpha).roundToInt()
                    img.setRGB(xx, yy, a shl 24)
                }
                val g = img.createGraphics()
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
                g.color = argb(style.background)
                g.fill(rr(p.panel, p.radius))
                val e = p.edgeWidth
                g.color = argb(SignPanel.edgeColor(style.background))
                g.stroke = BasicStroke(e)
                g.draw(rr(p.panel.inset(e / 2), p.radius - e / 2))
                g.color = argb(style.border)
                g.stroke = BasicStroke(p.keylineWidth)
                g.draw(rr(p.keyline, p.keylineRadius))
                g.dispose()
                return img
            }

            private fun blur(src: BufferedImage, r: Int): BufferedImage {
                var cur = src
                repeat(3) { // three box blurs ≈ a Gaussian
                    for (horizontal in listOf(true, false)) {
                        val next = BufferedImage(cur.width, cur.height, BufferedImage.TYPE_INT_ARGB)
                        for (y in 0 until cur.height) for (x in 0 until cur.width) {
                            var sum = 0
                            var cnt = 0
                            for (k in -r..r) {
                                val xx = if (horizontal) x + k else x
                                val yy = if (horizontal) y else y + k
                                if (xx in 0 until cur.width && yy in 0 until cur.height) sum += cur.getRGB(xx, yy) ushr 24
                                cnt++
                            }
                            next.setRGB(x, y, (sum / cnt) shl 24)
                        }
                        cur = next
                    }
                }
                return cur
            }

            private fun bilinear(a: ByteArray, w: Int, h: Int, u: Double, v: Double): Double {
                fun at(x: Int, y: Int) = (a[y.coerceIn(0, h - 1) * w + x.coerceIn(0, w - 1)].toInt() and 0xFF) / 255.0
                val x0 = kotlin.math.floor(u).toInt()
                val y0 = kotlin.math.floor(v).toInt()
                val fx = u - x0
                val fy = v - y0
                return at(x0, y0) * (1 - fx) * (1 - fy) + at(x0 + 1, y0) * fx * (1 - fy) + at(x0, y0 + 1) * (1 - fx) * fy + at(x0 + 1, y0 + 1) * fx * fy
            }

            private fun smoothstep(e0: Double, e1: Double, x: Double): Double {
                val t = ((x - e0) / (e1 - e0)).coerceIn(0.0, 1.0)
                return t * t * (3 - 2 * t)
            }
        }
    }

    /** The bundled Noto Sans Bold glyphs (assets/glyphs, MapLibre's PBF format: 24 px SDF bitmaps with a 3 px border). */
    private class Glyphs(private val byId: Map<Int, Glyph>) {
        class Glyph(val w: Int, val h: Int, val left: Int, val top: Int, val advance: Int, val sdf: ByteArray)

        fun of(c: Char): Glyph = byId[c.code] ?: byId['?'.code]!!

        /** A line's width in glyph units (MapLibre: the sum of the advances, no kerning). */
        fun width(line: String): Double = line.sumOf { of(it).advance }.toDouble()

        companion object {
            fun load(): Glyphs {
                val all = HashMap<Int, Glyph>()
                for (range in listOf("0-255", "256-511")) {
                    val f = listOf(File("src/main/assets/glyphs/Noto Sans Bold/$range.pbf"), File("app/src/main/assets/glyphs/Noto Sans Bold/$range.pbf")).first { it.isFile }
                    var bytes = f.readBytes()
                    if (bytes.size > 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) bytes = GZIPInputStream(bytes.inputStream()).readBytes()
                    for ((n, stack) in fields(bytes)) if (n == 1) for ((n2, glyph) in fields(stack as ByteArray)) if (n2 == 3) {
                        val m = HashMap<Int, Any>()
                        for ((k, v) in fields(glyph as ByteArray)) m[k] = v
                        fun int(k: Int) = (m[k] as Long?)?.toInt() ?: 0
                        fun sint(k: Int) = int(k).let { (it ushr 1) xor -(it and 1) }
                        all[int(1)] = Glyph(int(3), int(4), sint(5), sint(6), int(7), (m[2] as ByteArray?) ?: ByteArray(0))
                    }
                }
                return Glyphs(all)
            }

            /** Protocol buffer fields (varints as Long, length-delimited as ByteArray). */
            private fun fields(b: ByteArray): List<Pair<Int, Any>> {
                val out = ArrayList<Pair<Int, Any>>()
                var i = 0
                fun varint(): Long {
                    var r = 0L
                    var s = 0
                    while (true) {
                        val c = b[i++].toInt() and 0xFF
                        r = r or ((c and 0x7F).toLong() shl s)
                        s += 7
                        if (c < 0x80) return r
                    }
                }
                while (i < b.size) {
                    val key = varint().toInt()
                    when (key and 7) {
                        0 -> out.add((key ushr 3) to varint())
                        2 -> {
                            val len = varint().toInt()
                            out.add((key ushr 3) to b.copyOfRange(i, i + len))
                            i += len
                        }
                        5 -> i += 4
                        1 -> i += 8
                        else -> error("wire type ${key and 7}")
                    }
                }
                return out
            }
        }
    }
}
