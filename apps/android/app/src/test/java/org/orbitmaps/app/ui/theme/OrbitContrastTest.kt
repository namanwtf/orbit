package org.orbitmaps.app.ui.theme

import androidx.compose.ui.graphics.Color
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

/**
 * WCAG 2.2 AA contrast of the theme tokens, computed from the tokens
 * themselves: 4.5:1 for text, 3:1 for icons and other graphics.
 *
 * Frosted panels are translucent, so each one is checked over the worst
 * colour that can be behind it: every area colour of the exported map style
 * for that theme (background and fill layers, which is what the downscaled,
 * blurred map copy under a panel is made of). Thin lines and labels are
 * averaged away by the 1/8 downscale and the 14 dp blur, so they are not
 * backdrops of their own.
 */
class OrbitContrastTest {
    private data class Check(val what: String, val ratio: Double, val min: Double)

    /** Area colours (background and fill layers) of an exported style under assets/styles. */
    private fun areaColours(name: String): List<Color> {
        val file = listOf(File("src/main/assets/styles/$name"), File("app/src/main/assets/styles/$name")).first { it.isFile }
        val layers = JSONObject(file.readText()).getJSONArray("layers")
        val out = ArrayList<Color>()
        for (i in 0 until layers.length()) {
            val paint = layers.getJSONObject(i).optJSONObject("paint") ?: continue
            for (key in listOf("background-color", "fill-color", "fill-extrusion-color")) {
                val v = paint.opt(key) as? String ?: continue
                hex(v)?.let(out::add)
            }
        }
        return out
    }

    private fun hex(s: String): Color? {
        val h = s.trim().removePrefix("#")
        if (!s.trim().startsWith("#") || (h.length != 6 && h.length != 3)) return null
        val full = if (h.length == 3) h.map { "$it$it" }.joinToString("") else h
        return Color(0xFF000000 or full.toLong(16))
    }

    private fun mapColours(night: Boolean): List<Color> {
        val t = if (night) "night" else "day"
        return (areaColours("orbit-$t.json") + areaColours("orbit-$t-nobasemap.json")).distinct()
    }

    private val white = Color.White

    /** All the pairs the screens draw, for one palette over its map. */
    private fun checks(c: OrbitColors, map: List<Color>): List<Check> {
        val out = ArrayList<Check>()
        fun worst(what: String, fg: Color, min: Double, backs: List<Color>) {
            val r = backs.minOf { Contrast.of(fg, it) }
            out += Check(what, r, min)
        }
        fun over(layer: Color) = map.map { Contrast.stack(listOf(it, layer)) }
        val surfaces = mapOf(
            "glass" to over(c.glass),
            "glassSolid" to over(c.glassSolid),
            "panel" to over(c.panel),
            "panelSolid" to listOf(c.panelSolid),
        )
        for ((name, backs) in surfaces) {
            val inset = backs.map { Contrast.over(c.inset, it) }
            val line = backs.map { Contrast.over(c.line, it) }
            val accentTint = backs.map { Contrast.over(c.accent.copy(alpha = 0.22f), it) }
            worst("text on $name", c.text, Contrast.TEXT, backs)
            worst("muted on $name", c.muted, Contrast.TEXT, backs)
            worst("text on inset/$name", c.text, Contrast.TEXT, inset)
            worst("muted on inset/$name", c.muted, Contrast.TEXT, inset)
            worst("text on line/$name", c.text, Contrast.TEXT, line)
            worst("muted on line/$name", c.muted, Contrast.TEXT, line)
            worst("accentInk on $name", c.accentInk, Contrast.TEXT, backs)
            worst("accentInk on inset/$name", c.accentInk, Contrast.TEXT, inset)
            worst("accentInk on accent tint/$name", c.accentInk, Contrast.TEXT, accentTint)
            worst("dangerInk on $name", c.dangerInk, Contrast.TEXT, backs)
            worst("dangerInk on inset/$name", c.dangerInk, Contrast.TEXT, inset)
            worst("warningInk on $name", c.warningInk, Contrast.TEXT, backs)
            for ((ink, inkName) in listOf(c.goodInk to "goodInk", c.warningInk to "warningInk", c.accentInk to "accentInk", c.dangerInk to "dangerInk")) {
                // Icons on their own 18 % tint (highway panel, toll counts) and on inset chips.
                worst("$inkName icon on its tint/$name", ink, Contrast.GRAPHIC, backs.map { Contrast.over(ink.copy(alpha = 0.18f), it) })
                worst("$inkName icon on inset/$name", ink, Contrast.GRAPHIC, inset)
            }
            worst("text icon on $name", c.text, Contrast.GRAPHIC, backs)
            // Highway card and sheet: service areas on a 16 % green tint, toll gates on a 16 % blue one.
            for ((tint, tintName) in listOf(c.good to "service", c.accent to "toll")) {
                val tinted = backs.map { Contrast.over(tint.copy(alpha = 0.16f), it) }
                worst("text on $tintName tint/$name", c.text, Contrast.TEXT, tinted)
                worst("muted on $tintName tint/$name", c.muted, Contrast.TEXT, tinted)
                worst("goodInk icon on $tintName tint/$name", c.goodInk, Contrast.GRAPHIC, tinted)
                worst("accentInk icon on $tintName tint/$name", c.accentInk, Contrast.GRAPHIC, tinted)
                worst("text on inset over $tintName tint/$name", c.text, Contrast.TEXT, tinted.map { Contrast.over(c.inset, it) })
            }
        }
        // Filled surfaces with white text or icons.
        worst("white on accentFill", white, Contrast.TEXT, listOf(c.accentFill))
        worst("white on accentFillDeep", white, Contrast.TEXT, listOf(c.accentFillDeep))
        worst("white on dangerFill", white, Contrast.TEXT, listOf(c.dangerFill))
        worst("white on goodFill", white, Contrast.TEXT, listOf(c.goodFill))
        worst("white icon on accentDeep (active map button)", white, Contrast.GRAPHIC, listOf(c.accentDeep))
        // The turn card over the map: its texts, including the softer ones.
        val turn = over(c.turn)
        for (a in listOf(1f, 0.92f, 0.9f, 0.85f)) worst("turn text @$a on turn", c.turnText.copy(alpha = a), Contrast.TEXT, turn)
        worst("lane arrow on lane strip", Color.White, Contrast.GRAPHIC, turn.map { Contrast.over(Color(0x33FFFFFF), Contrast.over(Color(0x40000000), it)) })
        // OpenStreetMap credit: muted on a 60 % glass chip.
        worst("muted on attribution", c.muted, Contrast.TEXT, over(c.glassSolid.copy(alpha = c.glassSolid.alpha * 0.6f)))
        // Icons and status colours drawn on panels.
        worst("accent route line in junction view", c.accent, Contrast.GRAPHIC, over(c.glassSolid))
        return out
    }

    /**
     * Everything the turn card, its junction picture and lane row draw, over the card's own glass
     * (TurnCardInk.glass) composited on every area colour of its map and on the route line under it
     * (at night the brightest thing under the card); the satellite panel's inks over the panel's own
     * frosted fill (OrbitColors.glassSolid, as Frosted draws it in the moving HUD). The same thresholds
     * for night and day: 4.5:1 for text, 3:1 for the arrows, the route and the bar.
     */
    private fun turnCardChecks(c: OrbitColors, map: List<Color>): List<Check> {
        val g = org.orbitmaps.app.ui.GlassInks.of(c.night)
        val glass = org.orbitmaps.app.ui.TurnCardInk.glass(c)
        val route = Color(0xFF000000.toInt() or if (c.night) org.orbitmaps.app.map.RouteInk.NIGHT else org.orbitmaps.app.map.RouteInk.DAY)
        val backs = (map + route).map { Contrast.stack(listOf(it, glass)) }
        val panel = (map + route).map { Contrast.stack(listOf(it, c.glassSolid)) }
        val out = ArrayList<Check>()
        fun worst(what: String, fg: Color, min: Double, on: List<Color>) {
            out += Check(what, on.minOf { Contrast.of(fg, it) }, min)
        }
        fun on(layer: Color) = backs.map { Contrast.over(layer, it) }
        // Texts on the glass: the distance and road, the verb and "Then", the unit and landmark, the GPS line.
        worst("card ink", g.ink, Contrast.TEXT, backs)
        worst("card ink2", g.ink2, Contrast.TEXT, backs)
        worst("card muted", g.muted, Contrast.TEXT, backs)
        worst("card gps line", g.gps, Contrast.TEXT, backs)
        // The arrow and the "Then" glyph.
        worst("card arrow", g.ink, Contrast.GRAPHIC, backs)
        worst("card then glyph", g.ink2, Contrast.GRAPHIC, backs)
        // The service-area notice's pill; the satellite chip, closed and open.
        worst("ink on pill", g.ink, Contrast.TEXT, on(g.pill))
        worst("satellite chip count", g.chipOnInk, Contrast.TEXT, on(g.chip))
        worst("satellite chip count (open)", g.chipOnInk, Contrast.TEXT, on(g.chipOn))
        // The satellite panel on its own fill: texts (also under the blue glow), the close pill, the
        // "Simulated" tag and the NavIC count.
        fun onPanel(layer: Color) = panel.map { Contrast.over(layer, it) }
        for ((what, fg) in listOf("ink" to g.ink, "ink2" to g.ink2, "muted" to g.muted)) {
            worst("panel $what", fg, Contrast.TEXT, panel)
            worst("panel $what on glow", fg, Contrast.TEXT, onPanel(g.glow))
        }
        worst("panel close pill", g.ink2, Contrast.TEXT, onPanel(g.pill))
        worst("panel simulated tag", g.simulatedInk, Contrast.TEXT, onPanel(g.simulated))
        worst("panel navic count", g.chipOnInk, Contrast.TEXT, onPanel(g.glow))
        // The junction picture's well: its label, the route on the well and on a road.
        val well = backs.map { Contrast.over(g.well, Contrast.over(org.orbitmaps.app.ui.TurnCardInk.wellBase(c), it)) }
        worst("junction label on well", g.muted, Contrast.TEXT, well)
        worst("junction route on well", g.route, Contrast.GRAPHIC, well)
        worst("junction route on road", g.route, Contrast.GRAPHIC, well.map { Contrast.over(g.road, it) })
        worst("reroute glyph", g.route, Contrast.GRAPHIC, backs)
        // The lane row: the lane to take on its chip (and an estimated lane's softer chip), the others on inset cells.
        worst("lane arrow on its chip", g.laneArrow, Contrast.GRAPHIC, on(g.laneChip))
        val soft = g.laneChip.copy(alpha = g.laneChip.alpha * org.orbitmaps.app.ui.LaneEstimateStyle.CHIP_ALPHA)
        worst("lane arrow on estimated chip", g.laneArrow, Contrast.GRAPHIC, on(soft))
        worst("other lane arrow on inset", c.muted, Contrast.GRAPHIC, backs.map { Contrast.over(c.inset, Contrast.over(c.inset, it)) })
        // The countdown bar's fill against its track.
        worst("countdown fill on track", g.barFill, Contrast.GRAPHIC, on(g.barTrack))
        return out
    }

    @Test
    fun turnCardInksMeetWcagAaOverTheirGlassInDayAndNight() {
        val failures = report("night card", turnCardChecks(NightColors, mapColours(true))) +
            report("night saver card", turnCardChecks(NightColors.saver(), mapColours(true))) +
            report("day card", turnCardChecks(DayColors, mapColours(false))) +
            report("day saver card", turnCardChecks(DayColors.saver(), mapColours(false)))
        assertEquals(failures.joinToString("\n"), 0, failures.size)
    }

    @Test
    fun turnCardGlassOverTheNightMapAndTheRouteKeepsItsText() {
        val n = NightColors
        val glass = org.orbitmaps.app.ui.TurnCardInk.glass(n)
        // The night map's own colours and the night route line, the brightest thing under the card.
        val route = Color(0xFF000000.toInt() or org.orbitmaps.app.map.RouteInk.NIGHT)
        val backs = (mapColours(night = true) + route).map { Contrast.stack(listOf(it, glass)) }
        for ((what, fg) in listOf("text" to n.text, "muted" to n.muted, "white" to white)) {
            val r = backs.minOf { Contrast.of(fg, it) }
            assertTrue("night $what on the turn card over the night map and route: $r", r >= Contrast.TEXT)
        }
    }

    @Test
    fun theDayCardIsLightGlassOverTheDayMap() {
        val d = DayColors
        val backs = mapColours(night = false).map { Contrast.stack(listOf(it, org.orbitmaps.app.ui.TurnCardInk.glass(d))) }
        // Light: every composite is brighter than the darkest day ink by far, and the day text keeps its contrast.
        for ((what, fg) in listOf("text" to d.text, "muted" to d.muted)) {
            val r = backs.minOf { Contrast.of(fg, it) }
            assertTrue("day $what on the day turn card: $r", r >= Contrast.TEXT)
        }
        assertTrue(backs.all { Contrast.luminance(it) > 0.7 })
    }

    private fun report(name: String, checks: List<Check>): List<String> {
        println("== $name")
        for (k in checks.sortedBy { it.ratio / it.min }.take(12)) {
            println(String.format(Locale.ROOT, "  %-48s %5.2f (needs %.1f)", k.what, k.ratio, k.min))
        }
        return checks.filter { it.ratio + 1e-9 < it.min }.map { String.format(Locale.ROOT, "%s: %s %.2f < %.1f", name, it.what, it.ratio, it.min) }
    }

    @Test
    fun mapStylesGiveTheBackdrops() {
        assertTrue(mapColours(night = true).size >= 5)
        assertTrue(mapColours(night = false).size >= 5)
    }

    @Test
    fun nightAndDayTokensMeetWcagAaOverTheWorstMap() {
        val failures = report("night", checks(NightColors, mapColours(true))) +
            report("day", checks(DayColors, mapColours(false)))
        assertEquals(failures.joinToString("\n"), 0, failures.size)
    }

    @Test
    fun batterySaverTokensMeetWcagAaToo() {
        val failures = report("night saver", checks(NightColors.saver(), mapColours(true))) +
            report("day saver", checks(DayColors.saver(), mapColours(false)))
        assertEquals(failures.joinToString("\n"), 0, failures.size)
    }

    /**
     * "Details of the highway ahead" covers the drive screen: its surface is opaque, so the turn card's
     * big white distance and the map behind it leave no trace, and its words, row tints and the
     * "Add stop" chip keep their contrast on it, by day, by night and in battery saver.
     */
    @Test
    fun highwaySheetIsSolidSoNothingReadsThrough() {
        val failures = ArrayList<String>()
        for ((name, c) in listOf("night" to NightColors, "day" to DayColors, "night saver" to NightColors.saver(), "day saver" to DayColors.saver())) {
            val fill = org.orbitmaps.app.ui.highwaySheetFill(c)
            assertEquals("$name sheet alpha", 1f, fill.alpha, 0f)
            val map = mapColours(c.night)
            for (behind in map + listOf(Color.White, c.turn, c.turnText)) {
                assertEquals("$name: nothing shows through", fill, Contrast.stack(listOf(behind, fill)))
            }
            fun need(what: String, fg: Color, bg: Color, min: Double) {
                val r = Contrast.of(fg, bg)
                if (r + 1e-9 < min) failures += String.format(Locale.ROOT, "%s: %s %.2f < %.1f", name, what, r, min)
            }
            need("title text", c.text, fill, Contrast.TEXT)
            need("muted note", c.muted, fill, Contrast.TEXT)
            val station = Contrast.over(c.inset, fill)
            need("station row text", c.text, station, Contrast.TEXT)
            need("station row brand", c.muted, station, Contrast.TEXT)
            for ((tint, tintName) in listOf(c.good to "service", c.accent to "toll")) {
                val row = Contrast.over(tint.copy(alpha = 0.16f), fill)
                need("text on $tintName row", c.text, row, Contrast.TEXT)
                need("muted on $tintName row", c.muted, row, Contrast.TEXT)
            }
            // The "Add stop" chip: its words in text colour and its plus in accent ink, on an inset, on each row it sits on.
            for (row in listOf(station, Contrast.over(c.good.copy(alpha = 0.16f), fill))) {
                val chip = Contrast.over(c.inset, row)
                need("Add stop chip words", c.text, chip, Contrast.TEXT)
                need("Add stop chip plus", c.accentInk, chip, Contrast.GRAPHIC)
            }
        }
        assertEquals(failures.joinToString("\n"), 0, failures.size)
    }

    @Test
    fun contrastMathMatchesWcagReferenceValues() {
        assertEquals(21.0, Contrast.ratio(Color.Black, Color.White), 1e-6)
        assertEquals(1.0, Contrast.ratio(Color(0xFF777777), Color(0xFF777777)), 1e-6)
        // #767676 on white is the classic 4.54:1.
        assertEquals(4.54, Contrast.ratio(Color(0xFF767676), Color.White), 0.01)
        // 50 % black over white is a mid grey (#7F7F7F to #808080), about 4:1 against white.
        val half = Contrast.over(Color.Black.copy(alpha = 0.5f), Color.White)
        assertEquals(0.5f, half.red, 0.01f)
        assertEquals(1f, half.alpha, 1e-6f)
        assertEquals(4.0, Contrast.of(Color.Black.copy(alpha = 0.5f), Color.White), 0.05)
    }
}
