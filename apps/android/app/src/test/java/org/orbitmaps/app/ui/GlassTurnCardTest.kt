package org.orbitmaps.app.ui

import androidx.compose.ui.graphics.Color
import org.orbitmaps.app.ui.theme.Contrast
import org.orbitmaps.app.ui.theme.DayColors
import org.orbitmaps.app.ui.theme.NightColors
import org.orbitmaps.app.ui.theme.saver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.location.SatCount
import org.orbitmaps.app.nav.GpsSignal

/** The pure parts of the anchored turn card: the distance split, its word lines, the status bar and the GPS line. */
class GlassTurnCardTest {
    private val metric = Units(UnitSystem.METRIC, "IN")
    private val us = Units(UnitSystem.IMPERIAL, "US")

    private fun snap(used: Int, unused: Int) = SatCount(used, anyInView = used + unused > 0)

    @Test
    fun distanceSplitsIntoTheHugeNumberAndTheSmallUnit() {
        val d = metric.distance(800.0)
        assertEquals("800", d.value)
        assertEquals("m", d.unit)
        assertEquals("1.2" to "km", metric.distance(1_230.0).let { it.value to it.unit })
        // The spoken row ("In 800 m, …") keeps both parts with a space.
        assertEquals("800 m", d.toString())
        assertEquals("mi", us.distance(5_000.0).unit)
    }

    @Test
    fun theTurnCardsDescriptionKeepsTheLandmarkOrWalkNote() {
        // The merged row's description replaces its text, so the sub-line must be in it.
        assertEquals("In 300 m, Turn left Main Street. After the HDFC Bank", TurnCardText.description("300 m", "Turn left", "Main Street", "After the HDFC Bank"))
        assertEquals("In 80 m, Turn right. Steps in 40 m", TurnCardText.description("80 m", "Turn right", "", "Steps in 40 m"))
        assertEquals("In 1.2 km, Continue A10", TurnCardText.description("1.2 km", "Continue", "A10", null))
        assertEquals("In 1.2 km, Continue", TurnCardText.description("1.2 km", "Continue", " ", " "))
    }

    @Test
    fun cardSizesFollowTheRedesign() {
        // The arrow is about as tall as the distance figure (and the line under it); the road is the second-biggest text.
        assertTrue(GlassTurnLayout.ARROW_DP in 60..68)
        assertTrue(GlassTurnLayout.ARROW_DP >= GlassTurnLayout.DISTANCE_SP)
        assertTrue(GlassTurnLayout.ROAD_SP < GlassTurnLayout.DISTANCE_SP / 2 + 1f)
        assertTrue(GlassTurnLayout.SMALL_SP < GlassTurnLayout.ROAD_SP)
        // Readable at arm's length: nothing on the card below 13 sp.
        assertTrue(GlassTurnLayout.SMALL_SP >= 13f)
        // Large text: the big number grows less than the words do.
        assertTrue(GlassTurnLayout.DISTANCE_CAP < FontScaleCap.HUD_WORDS)
    }

    @Test
    fun theRoadToTakeIsTheBigLineAndTheVerbGoesSmall() {
        // A named road without its "onto"; the verb small above it.
        assertEquals(TurnCardText.Lines("Turn right", "Mauritskade"), TurnCardText.lines("Turn right", "onto Mauritskade", null))
        // A sign's destination keeps "towards".
        assertEquals(TurnCardText.Lines("Keep left", "towards A10 Ring"), TurnCardText.lines("Keep left", "towards A10 Ring", null))
        // An unnamed road keeps its words, as the voice says them.
        assertEquals(
            TurnCardText.Lines("Turn left", "onto the service road"),
            TurnCardText.lines("Turn left", "onto the service road", "onto the service road"),
        )
        assertEquals(TurnCardText.Lines("Keep right", "up the flyover"), TurnCardText.lines("Keep right", "up the flyover", "up the flyover"))
        // No road at all: the verb is the big line.
        assertEquals(TurnCardText.Lines(null, "Turn right"), TurnCardText.lines("Turn right", " ", null))
        // Arriving: the destination is the big line.
        assertEquals(TurnCardText.Lines("Arrive", "Rijksmuseum"), TurnCardText.lines("Arrive", "Rijksmuseum", null))
    }

    @Test
    fun theThenLineReadsAsOneSentence() {
        assertEquals("Then turn left", TurnCardText.then("Turn left"))
        assertEquals("Then take the 2nd exit", TurnCardText.then("Take the 2nd exit"))
        assertEquals("Then make a U-turn", TurnCardText.then("Make a U-turn"))
        assertEquals("Then", TurnCardText.then(" "))
    }

    @Test
    fun theStatusBarIconsFollowTheCardsGlass() {
        // By day the card behind the status bar is light glass: dark icons, as over the day map.
        assertTrue(TurnCardBar.darkIcons(night = false))
        // At night the card is dark glass: light icons.
        assertFalse(TurnCardBar.darkIcons(night = true))
        // The card's glass is light by day and dark at night, so the icons stay readable over it.
        val day = TurnCardInk.glass(DayColors)
        val night = TurnCardInk.glass(NightColors)
        assertTrue(Contrast.luminance(day.copy(alpha = 1f)) > 0.9)
        assertTrue(Contrast.luminance(night.copy(alpha = 1f)) < 0.05)
    }

    // ---- The GPS line (no satellite chip) ---------------------------------------------------

    private fun note(line: GpsSignal.Line, simulating: Boolean = false, weak: Boolean = false, accuracy: Double? = null) =
        GpsNote.of(line, simulating, weak, accuracy) { metric.distance(it).toString() }

    @Test
    fun aGoodFixShowsNoGpsLine() {
        assertNull(note(GpsSignal.Line.NONE, accuracy = 6.0))
        assertNull(note(GpsSignal.Line.NONE))
        assertFalse(GpsNote.weak(6.0, snap(14, 10), wasWeak = false))
        // Nothing known is not poor.
        assertFalse(GpsNote.weak(null, null, wasWeak = false))
    }

    @Test
    fun aLostOrPoorFixIsSaidOnTheCard() {
        assertEquals(GpsNote.Note(GpsNote.Kind.LOST, "GPS signal lost"), note(GpsSignal.Line.LOST))
        assertEquals(GpsNote.Kind.ESTIMATING, note(GpsSignal.Line.ESTIMATING)?.kind)
        assertEquals(GpsNote.Note(GpsNote.Kind.LOCATION_OFF, GpsSignal.LOCATION_OFF_TEXT), note(GpsSignal.Line.LOCATION_OFF))
        // Poor: the accuracy, rounded up to 10 m so the line does not change at every fix.
        assertEquals(GpsNote.Note(GpsNote.Kind.WEAK, "Weak GPS signal, ±50 m"), note(GpsSignal.Line.NONE, weak = true, accuracy = 41.2))
        assertEquals("Weak GPS signal, ±40 m", note(GpsSignal.Line.NONE, weak = true, accuracy = 31.0)?.text)
        assertEquals(GpsNote.Note(GpsNote.Kind.WEAK, "Weak GPS signal"), note(GpsSignal.Line.NONE, weak = true))
        // Lost outranks poor.
        assertEquals(GpsNote.Kind.LOST, note(GpsSignal.Line.LOST, weak = true, accuracy = 80.0)?.kind)
        // A simulated drive has no GPS to speak of.
        for (l in GpsSignal.Line.values()) assertNull(note(l, simulating = true, weak = true, accuracy = 80.0))
    }

    @Test
    fun thePoorFixRuleHoldsUntilTheFixIsClearlyBetter() {
        assertTrue(GpsNote.weak(GpsNote.WEAK_ABOVE_M + 1, null, wasWeak = false))
        assertFalse(GpsNote.weak(GpsNote.WEAK_ABOVE_M - 1, null, wasWeak = false))
        // Once shown, it stays until the accuracy is under the lower limit.
        assertTrue(GpsNote.weak(GpsNote.WEAK_ABOVE_M - 1, null, wasWeak = true))
        assertFalse(GpsNote.weak(GpsNote.CLEAR_BELOW_M - 1, null, wasWeak = true))
        // Too few satellites in the fix (location/SatelliteFeed's count), even with a good-looking accuracy.
        assertTrue(GpsNote.weak(8.0, snap(3, 9), wasWeak = false))
        assertFalse(GpsNote.weak(8.0, snap(GpsNote.MIN_SATELLITES, 2), wasWeak = false))
        // No count in the fix yet is not "few".
        assertFalse(GpsNote.weak(8.0, snap(0, 5), wasWeak = false))
    }

    @Test
    fun theGpsLineOpensTheSatellitePanelAndStepsAsideWhileItIsOpen() {
        val lost = note(GpsSignal.Line.LOST)!!
        assertEquals("GPS signal lost. Show satellite positioning", GpsNote.description(lost, opensPanel = true))
        assertEquals("GPS signal lost", GpsNote.description(lost, opensPanel = false))
        // A weak fix is said without its changing figure, so the live region speaks once.
        assertEquals("Weak GPS signal. Show satellite positioning", GpsNote.description(note(GpsSignal.Line.NONE, weak = true, accuracy = 55.0)!!, opensPanel = true))
        // The panel says it already; only "Location is off" (what to do) stays.
        assertFalse(GpsNote.shownWith(lost, panelOpen = true))
        assertTrue(GpsNote.shownWith(lost, panelOpen = false))
        assertTrue(GpsNote.shownWith(note(GpsSignal.Line.LOCATION_OFF), panelOpen = true))
        assertFalse(GpsNote.shownWith(null, panelOpen = false))
    }

    @Test
    fun chipCountsTheSatellitesInTheFixAndADashWithoutData() {
        assertEquals("32", SatChipText.count(snap(32, 6), simulating = false))
        assertEquals("0", SatChipText.count(snap(0, 4), simulating = false))
        assertEquals("–", SatChipText.count(null, simulating = false))
        // A simulated drive has no GPS: never a count, even if a stale status is around.
        assertEquals("–", SatChipText.count(snap(12, 0), simulating = true))
    }

    @Test
    fun chipKeepsTheFormerGpsPillDescriptions() {
        assertEquals(
            "GPS fix, accuracy plus or minus 5 metres, 32 satellites in use. Show satellite positioning",
            SatChipText.description(false, 5.4, snap(32, 6), open = false),
        )
        assertEquals("GPS fix, accuracy plus or minus 1 metres. Show satellite positioning", SatChipText.description(false, 0.3, null, open = false))
        assertEquals("Simulated drive, GPS is off. Show satellite positioning", SatChipText.description(true, 4.0, snap(3, 0), open = false))
        assertEquals("No GPS fix yet. Show satellite positioning", SatChipText.description(false, null, snap(0, 3), open = false))
        assertEquals("Finding GPS. Show satellite positioning", SatChipText.description(false, null, null, open = false))
        // Open: a tap closes the panel, and the chip says so.
        assertEquals("Finding GPS. Hide satellite positioning", SatChipText.description(false, null, null, open = true))
    }

    @Test
    fun theChipIsSmallerAndQuieterButStillReadable() {
        assertTrue(GlassTurnLayout.CHIP_GLYPH_DP < 20)
        assertTrue(GlassTurnLayout.CHIP_SP < 15f)
        assertTrue(GlassTurnLayout.CHIP_SP >= 13f)
    }

    @Test
    fun theCardUsesTheMapsRouteColourInEachTheme() {
        assertEquals(Color(0xFF8F86FF), GlassInks.Night.route)
        assertEquals(Color(0xFF000000.toInt() or org.orbitmaps.app.map.RouteInk.NIGHT), GlassInks.Night.route)
        assertEquals(Color(0xFF4A3AFF), GlassInks.Day.route)
        assertEquals(Color(0xFF000000.toInt() or org.orbitmaps.app.map.RouteInk.DAY), GlassInks.Day.route)
        assertEquals(GlassInks.Night, GlassInks.of(night = true))
        assertEquals(GlassInks.Day, GlassInks.of(night = false))
    }

    @Test
    fun theNightCardIsExactlyAsBefore() {
        // Pinned: the day card must not move a single night colour.
        val n = GlassInks.Night
        assertEquals(Color.White, n.ink)
        assertEquals(Color(0xFFCBD5E1), n.ink2)
        assertEquals(Color(0xFF94A3B8), n.muted)
        assertEquals(Color(0x29F97316), n.chip)
        assertEquals(Color(0x47F97316), n.chipOn)
        assertEquals(Color(0xFFFDBA74), n.chipOnInk)
        assertEquals(Color(0x2494A3B8), n.pill)
        assertEquals(Color(0x2EEAB308), n.simulated)
        assertEquals(Color(0xFFFDE68A), n.simulatedInk)
        assertEquals(Color(0x402563EB), n.glow)
        assertEquals(Color(0x2994A3B8), n.line)
        assertEquals(Color(0x7394A3B8), n.skyRing)
        assertEquals(Color(0x3394A3B8), n.skyFaint)
        assertEquals(Color(0xFFFBBF24), n.gps)
        assertEquals(Color.White.copy(alpha = 0.05f), n.well)
        assertEquals(Color(0xFF3C495C), n.road)
        assertEquals(Color(0xFF0B1220), n.roadCasing)
        assertEquals(Color.White, n.laneChip)
        assertEquals(Color(NotificationTile.FILL), n.laneArrow)
        assertEquals(Color(0x30FFFFFF), n.barTrack)
        assertEquals(Color.White, n.barFill)
        assertEquals(NightColors.turnText, n.barFill)
        // The night glass: 78 % of the night glass tint, the saver's 97 % never thinned, the well's backing at 60 %.
        assertEquals(0.78f, TurnCardInk.NIGHT_ALPHA)
        assertEquals(NightColors.glass.copy(alpha = 0.78f), TurnCardInk.glass(NightColors))
        assertEquals(NightColors.saver().glass, TurnCardInk.glass(NightColors.saver()))
        assertEquals(0.6f, TurnCardInk.WELL_BASE_ALPHA)
        assertEquals(NightColors.glass.copy(alpha = 0.6f), TurnCardInk.wellBase(NightColors))
        // The lane to take at night: a white chip with the dark arrow.
        assertEquals(Color.White, LaneOnCard.chip(NightColors))
        assertEquals(Color(NotificationTile.FILL), LaneOnCard.arrow(NightColors))
    }

    @Test
    fun theCardIsFrostedGlassSoTheRoadsShowThrough() {
        val night = NightColors
        // Over the dark night map: the night glass's tint, dense enough that the route and roads
        // behind the arrow and the road name stay faint shapes, still not opaque.
        val overNight = TurnCardInk.glass(night)
        assertEquals(night.glass.copy(alpha = TurnCardInk.NIGHT_ALPHA), overNight)
        assertTrue(overNight.alpha in 0.7f..0.85f)
        assertTrue(overNight.alpha > night.glass.alpha)
        assertTrue(GlassInks.Night.well.alpha < 0.1f)
        // Over the bright day map: the day's light frosted glass, the trip bar's own fill, still not opaque.
        val overDay = TurnCardInk.glass(DayColors)
        assertEquals(DayColors.glassSolid, overDay)
        assertTrue(overDay.alpha < 0.95f)
        assertEquals(1f, overDay.red)
        assertEquals(1f, overDay.green)
        assertEquals(1f, overDay.blue)
        assertTrue(GlassInks.Day.well.alpha < 0.1f)
    }

    @Test
    fun batterySaverGlassIsNeverThinner() {
        val nightSaver = NightColors.saver()
        assertTrue(TurnCardInk.glass(nightSaver).alpha >= nightSaver.glass.alpha)
        assertTrue(TurnCardInk.glass(nightSaver).alpha > TurnCardInk.NIGHT_ALPHA)
        // By day the saver uses the day colours' more opaque saver glass, never the thinner one.
        val daySaver = DayColors.saver()
        assertEquals(daySaver.glassSolid, TurnCardInk.glass(daySaver))
        assertTrue(TurnCardInk.glass(daySaver).alpha > TurnCardInk.glass(DayColors).alpha)
        assertTrue(TurnCardInk.glass(daySaver).alpha >= 0.95f)
        assertTrue(TurnCardInk.wellBase(daySaver).alpha >= TurnCardInk.wellBase(DayColors).alpha)
    }

    @Test
    fun theJunctionPictureSitsOnNearlySolidGlassSoMapRoadsDoNotJoinTheDrawing() {
        for (c in listOf(NightColors, DayColors)) {
            fun seeThrough(card: Float) = (1 - card) * (1 - TurnCardInk.wellBase(c).alpha)
            // How much of the map shows through behind the junction picture: at most a tenth at night, a fiftieth by day.
            assertTrue(seeThrough(TurnCardInk.glass(c).alpha) <= if (c.night) 0.1f else 0.02f)
            // The same tint as the card, so the well still reads as part of the glass, a shade off it.
            assertEquals(c.glass.copy(alpha = 1f), TurnCardInk.wellBase(c).copy(alpha = 1f))
        }
    }

    @Test
    fun theDayCardIsLightGlassWithDarkInksAndARouteIndigoLaneChip() {
        val d = GlassInks.Day
        // Dark slate inks, the day tokens' own text and muted.
        assertEquals(DayColors.text, d.ink)
        assertEquals(DayColors.muted, d.muted)
        assertEquals(DayColors.text, d.barFill)
        for (ink in listOf(d.ink, d.ink2, d.muted, d.chipOnInk, d.simulatedInk, d.gps)) assertTrue(Contrast.luminance(ink) < 0.2)
        // The lane to take: an indigo chip with a white arrow, the route's hue a step deeper.
        assertEquals(Color.White, LaneOnCard.arrow(DayColors))
        assertEquals(d.laneChip, LaneOnCard.chip(DayColors))
        assertTrue(d.laneChip.blue > d.laneChip.red && d.laneChip.blue > d.laneChip.green)
        assertTrue(Contrast.luminance(d.laneChip) <= Contrast.luminance(d.route))
        // The junction picture: grey roads under the indigo route; a darker casing like a map road.
        assertTrue(Contrast.luminance(d.roadCasing) < Contrast.luminance(d.road))
        assertEquals(d.road.red, d.road.blue, 0.1f)
        // The rim and the shadow: soft, a few faint bands over a few dp.
        assertTrue(TurnCardInk.SHADOW_STEPS * TurnCardInk.SHADOW_STEP_ALPHA <= 0.2f)
        assertTrue(TurnCardInk.SHADOW_DP in 4..12)
    }
}
