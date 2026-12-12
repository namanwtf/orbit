package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.features.HighwayStop
import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.features.ServiceInfo
import org.orbitmaps.app.features.ServiceReminders
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.geo.LngLat

/** Highway card and sheet: TalkBack texts, distances, and where the card goes in the alert column. */
class HighwayUiTest {
    private val metric = Units(UnitSystem.METRIC, "CN")
    private val us = Units(UnitSystem.IMPERIAL, "US")

    private fun stop(kind: String, label: String, extra: String = "", at: Double = 0.0): HighwayStop {
        val f = RoadFeature(kind, LngLat(0.0, 0.0), label, extra)
        return HighwayStop(f, at, if (kind == "toll") ServiceInfo.UNKNOWN else ServiceInfo.parse(extra))
    }

    @Test
    fun serviceCardIsOneTalkBackSentence() {
        val s = stop("services", "Helong Service Area", "a=pfctr")
        assertEquals(
            "Helong Service Area, 8.8 kilometres, parking, fuel, charging, toilets, food. Remind me, off",
            HighwayText.serviceCard(s, 8_800.0, metric, reminded = false),
        )
        val branded = stop("services", "", "a=fc;fuel=Sinopec;ev=State Grid")
        assertEquals(
            "Service area, 12.0 kilometres, fuel, charging. Fuel: Sinopec. Charging: State Grid. Remind me, on",
            HighwayText.serviceCard(branded, 12_000.0, metric, reminded = true),
        )
        // An old pack: no amenities, nothing made up.
        assertEquals("Qiaotou, 3.5 miles", HighwayText.serviceCard(stop("services", "Qiaotou"), 5_633.0, us, reminded = null))
        assertEquals("Rest area, 500 metres", HighwayText.serviceCard(stop("rest_area", ""), 500.0, metric, reminded = null))
    }

    @Test
    fun tollAndHudCardTexts() {
        val toll = stop("toll", "", at = 41_300.0)
        assertEquals("Toll gate, 40.3 kilometres", HighwayText.tollCard(toll, 40_300.0, metric))
        val s = stop("services", "Helong", "a=pt", at = 11_500.0)
        assertEquals(
            "Next service area: Helong, 10.5 kilometres, parking, toilets. Next toll gate: Toll gate, 40.3 kilometres. Show highway ahead",
            HighwayText.hudCard(s, toll, 1_000.0, metric),
        )
        assertEquals("Next toll gate: Toll gate, 40.3 kilometres. Show highway ahead", HighwayText.hudCard(null, toll, 1_000.0, metric))
        assertEquals("Fuel: Shell / BP", HighwayText.brands(stop("services", "x", "a=f;fuel=Shell / BP")))
    }

    @Test
    fun placesThatCanBeAddedAsStops() {
        val service = stop("services", "Helong Service Area", "a=pf")
        val fuel = stop("fuel", "Indraprastha Gas Limited CNG station")
        val charging = stop("charging", "")
        val toll = stop("toll", "Shatian Toll Station")
        assertTrue(HighwayText.canStop(service))
        assertTrue(HighwayText.canStop(fuel))
        assertTrue(HighwayText.canStop(charging))
        // A toll gate is driven through, not stopped at.
        assertFalse(HighwayText.canStop(toll))
        assertEquals("Helong Service Area", HighwayText.placeName(service))
        assertEquals("Indraprastha Gas Limited CNG station", HighwayText.placeName(fuel))
        assertEquals("Charging station", HighwayText.placeName(charging))
        assertEquals("Fuel station", HighwayText.placeName(stop("fuel", "")))
    }

    @Test
    fun choiceDetourLine() {
        assertEquals("Working out the detour…", aheadDetourLine(org.orbitmaps.app.stops.AheadDetour.Working, "X", metric))
        assertEquals("Detour: +3 min, +1.2 km", aheadDetourLine(org.orbitmaps.app.stops.AheadDetour.Ready(180.0, 1_200.0), "X", metric))
        assertEquals("No route through X from here. Your route is unchanged.", aheadDetourLine(org.orbitmaps.app.stops.AheadDetour.NoRoute, "X", metric))
        assertEquals("Detour not worked out: Orbit is set to plan routes online.", aheadDetourLine(org.orbitmaps.app.stops.AheadDetour.Online, "X", metric))
    }

    @Test
    fun titleAndStationTexts() {
        assertEquals("Details of the highway ahead", HighwayText.TITLE)
        val fuel = HighwayStop(RoadFeature("fuel", LngLat(0.0, 0.0), "Qiaotou Station", "Sinopec"), 5_200.0, ServiceInfo(listOf(org.orbitmaps.app.features.Amenity.FUEL), "Sinopec", null))
        assertEquals("Qiaotou Station, 4.2 kilometres, fuel station", HighwayText.stationCard(fuel, 4_200.0, metric))
        assertEquals("Sinopec", HighwayText.stationBrand(fuel))
        // The brand is the name when the station has none, and is not said twice.
        val unnamed = HighwayStop(RoadFeature("fuel", LngLat(0.0, 0.0), "", "Sinopec"), 0.0, ServiceInfo(listOf(org.orbitmaps.app.features.Amenity.FUEL), "Sinopec", null))
        assertEquals("Sinopec", HighwayText.stationName(unnamed))
        assertEquals(null, HighwayText.stationBrand(unnamed))
        assertEquals("Fuel station", HighwayText.fuelName(RoadFeature("fuel", LngLat(0.0, 0.0), "", "")))
        val ev = HighwayStop(RoadFeature("charging", LngLat(0.0, 0.0), "", "4"), 12_000.0, ServiceInfo(listOf(org.orbitmaps.app.features.Amenity.CHARGING), null, null))
        assertEquals("Charging station, 12.0 kilometres", HighwayText.stationCard(ev, 12_000.0, metric))
        val toll = stop("toll", "Shatian Toll", at = 41_300.0)
        // With no service area, the nearer station is said first.
        assertEquals(
            "Next fuel station: Qiaotou Station, 4.2 kilometres, fuel station. Next toll gate: Shatian Toll, 40.3 kilometres. Show highway ahead",
            HighwayText.hudCard(null, toll, 1_000.0, metric, petrol = fuel.copy(at = 5_200.0)),
        )
        assertEquals(
            "Next charging station: Charging station, 11.0 kilometres. Show highway ahead",
            HighwayText.hudCard(null, null, 1_000.0, metric, petrol = ev),
        )
    }

    @Test
    fun noticeInTheTurnCard() {
        val f = RoadFeature("services", LngLat(0.0, 0.0), "Helong", "")
        assertEquals("Service area Helong in 2.0 km", HighwayText.notice(ServiceReminders.Prompt(f, ServiceReminders.Stage.APPROACH, 1_990.0), metric))
        assertEquals("Service area Helong: exit in 500 m", HighwayText.notice(ServiceReminders.Prompt(f, ServiceReminders.Stage.EXIT, 495.0), metric))
    }

    @Test
    fun roadDistancesKeepOneDecimalUpTo100() {
        assertEquals("10.5 km", metric.roadDistance(10_500.0).toString())
        assertEquals("40.3 km", metric.roadDistance(40_270.0).toString())
        assertEquals("120 km", metric.roadDistance(120_400.0).toString())
        assertEquals("850 m", metric.roadDistance(850.0).toString())
        assertEquals("25.0 mi", us.roadDistance(25.0 * 1609.344).toString())
        assertEquals("8.8 kilometres", metric.roadDistance(8_800.0).spoken())
        assertEquals("1 kilometre", org.orbitmaps.app.format.Quantity("1", "km").spoken())
        assertEquals("500 feet", us.distance(152.4).spoken())
    }

    @Test
    fun highwayCardGoesToTheBottomOfTheColumnWithoutTouchingTheAlerts() {
        // camera chip 40, junction 150 at the top; the highway card (flagged) 120 at the bottom of a 500 px box.
        val heights = listOf(40, 150, 120)
        val low = listOf(false, false, true)
        val ys = StackPlacement.offsets(heights, low, 8, 500, bottom = false)
        assertEquals(listOf(0, 48, 380), ys)
        assertEquals(500, StackPlacement.height(heights, low, 8, 500, bottom = false))
        for (i in heights.indices) for (j in i + 1 until heights.size) {
            val apart = ys[i] + heights[i] <= ys[j] || ys[j] + heights[j] <= ys[i]
            assertTrue("$i and $j overlap", apart)
        }
        // Exactly full: still apart.
        val tight = StackPlacement.offsets(listOf(100, 92), listOf(false, true), 8, 200, bottom = false)
        assertEquals(listOf(0, 108), tight)
        // Without the card the column is as before: from the top, as tall as its children.
        assertEquals(listOf(0, 48), StackPlacement.offsets(listOf(40, 150), listOf(false, false), 8, 500, bottom = false))
        assertEquals(198, StackPlacement.height(listOf(40, 150), listOf(false, false), 8, 500, bottom = false))
        assertEquals(listOf(302, 350), StackPlacement.offsets(listOf(40, 150), listOf(false, false), 8, 500, bottom = true))
        assertFalse(StackPlacement.height(listOf(40), listOf(true), 8, null, bottom = false) == 0)
    }
}
