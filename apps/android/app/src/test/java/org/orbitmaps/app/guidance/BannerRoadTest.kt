package org.orbitmaps.app.guidance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.orbitmaps.app.lanes.LaneFixtures
import org.orbitmaps.app.nav.Maneuver
import org.orbitmaps.guidance.UnitSystem

/**
 * On unnamed roads Valhalla puts its whole sentence in the banner ("Take the exit on the right."),
 * which is not a road name: the voice and the turn card use the same rule (Maneuver.bannerRoad).
 * Real banners from the on-device Macau answer (src/test/resources/lanes/macau-taipa-route.json).
 */
class BannerRoadTest {
    private val route = LaneFixtures.macau(withExtras = false).first
    private val guidance = RouteGuidance.build(route, UnitSystem.METRIC)

    private fun spoken(i: Int, distance: Double?): String? =
        guidance.instruction(i, distance, null, route.steps.getOrNull(i + 1)?.distance)?.spoken

    @Test
    fun theFixtureHasTheSentenceBanners() {
        assertEquals("Take the exit on the right.", route.steps[2].visualInstructions[0].primaryContent.text)
        assertNull(route.steps[3].roadName)
        assertEquals("Enter 航空圓形地 Rotunda da Aeronáutica and take the 1st exit.", route.steps[11].visualInstructions[0].primaryContent.text)
    }

    @Test
    fun anUnnamedExitIsNotSaidAsARoad() {
        assertNull(guidance.step(2)!!.maneuver.roadName)
        // The roundabout 298 m after the exit is its "Then".
        assertEquals("In 150 metres, take the exit on the right. Then at the roundabout, take the first exit", spoken(2, 150.0))
        assertEquals("Take the exit on the right. Then at the roundabout, take the first exit", spoken(2, null))
    }

    @Test
    fun aRoundaboutSentenceIsNotSaidAsARoad() {
        assertNull(guidance.step(11)!!.maneuver.roadName)
        assertEquals("At the roundabout, take the first exit", spoken(11, null))
    }

    @Test
    fun aNamedRoadIsKept() {
        assertEquals("殷皇子大馬路 Avenida do Infante D. Henrique", guidance.step(1)!!.maneuver.roadName)
    }

    @Test
    fun theTurnCardAndTheVoiceShareTheRule() {
        assertNull(Maneuver.bannerRoad("Take the exit on the right.", null))
        assertNull(Maneuver.bannerRoad("Bear left", ""))
        assertEquals("Main Street", Maneuver.bannerRoad("Take the exit.", "Main Street"))
        assertNull(Maneuver.bannerRoad("Turn left.", "Exit the roundabout."))
        assertEquals("Sikandra Road", Maneuver.bannerRoad("Sikandra Road", "Radial Road 7"))
    }
}
