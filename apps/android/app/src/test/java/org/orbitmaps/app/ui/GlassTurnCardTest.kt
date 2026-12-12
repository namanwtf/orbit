package org.orbitmaps.app.ui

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
    fun theStatusBarIconsAreLightWhileTheCardIsUnderThem() {
        assertTrue(TurnCardBar.underStatusBar(navigating = true, arrived = false, onMap = true, inPip = false))
        assertFalse(TurnCardBar.underStatusBar(navigating = true, arrived = true, onMap = true, inPip = false))
        assertFalse(TurnCardBar.underStatusBar(navigating = true, arrived = false, onMap = false, inPip = false))
        assertFalse(TurnCardBar.underStatusBar(navigating = true, arrived = false, onMap = true, inPip = true))
        assertFalse(TurnCardBar.underStatusBar(navigating = false, arrived = false, onMap = true, inPip = false))
        // Dark icons only over the day map; over the dark card, light ones by day too.
        assertTrue(TurnCardBar.darkIcons(night = false, cardUnderBar = false))
        assertFalse(TurnCardBar.darkIcons(night = false, cardUnderBar = true))
        assertFalse(TurnCardBar.darkIcons(night = true, cardUnderBar = false))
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
    fun theCardUsesTheMapsNightRouteColour() {
        assertEquals(androidx.compose.ui.graphics.Color(0xFF8F86FF), TurnCardInk.route)
    }

    @Test
    fun theCardIsFrostedGlassSoTheRoadsShowThrough() {
        val night = org.orbitmaps.app.ui.theme.NightColors
        // Over the dark night map: the night glass's tint, dense enough that the route and roads
        // behind the arrow and the road name stay faint shapes, still not opaque.
        val overNight = TurnCardInk.glass(night, mapNight = true)
        assertEquals(night.glass.copy(alpha = TurnCardInk.NIGHT_ALPHA), overNight)
        assertTrue(overNight.alpha in 0.7f..0.85f)
        assertTrue(overNight.alpha > night.glass.alpha)
        // Over the bright day map: the denser glass, still not opaque.
        assertEquals(night.glassSolid, TurnCardInk.glass(night, mapNight = false))
        assertTrue(TurnCardInk.glass(night, mapNight = false).alpha < 0.9f)
        assertTrue(TurnCardInk.well.alpha < 0.1f)
    }

    @Test
    fun batterySaverKeepsItsNearOpaqueGlassOverTheNightMap() {
        val saver = org.orbitmaps.app.ui.theme.NightColors.saver()
        assertTrue(TurnCardInk.glass(saver, mapNight = true).alpha >= saver.glass.alpha)
        assertTrue(TurnCardInk.glass(saver, mapNight = true).alpha > TurnCardInk.NIGHT_ALPHA)
    }

    @Test
    fun theJunctionPictureSitsOnNearlySolidGlassSoMapRoadsDoNotJoinTheDrawing() {
        val night = org.orbitmaps.app.ui.theme.NightColors
        fun seeThrough(card: Float) = (1 - card) * (1 - TurnCardInk.wellBase(night).alpha)
        // How much of the map shows through behind the junction picture: at most a tenth at night, less by day.
        assertTrue(seeThrough(TurnCardInk.glass(night, mapNight = true).alpha) <= 0.1f)
        assertTrue(seeThrough(TurnCardInk.glass(night, mapNight = false).alpha) <= 0.07f)
        // The same tint as the card, so the well still reads as part of the glass, a shade lighter.
        assertEquals(night.glass.copy(alpha = 1f), TurnCardInk.wellBase(night).copy(alpha = 1f))
    }
}
