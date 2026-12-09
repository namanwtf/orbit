package org.orbitmaps.app.search.categories

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.search.PlaceExtra
import org.orbitmaps.app.search.PlaceIndex
import java.time.ZoneId
import java.time.ZonedDateTime

class OpenNowFilterTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    // Wednesday 2026-12-02, 14:00 in Delhi
    private val wednesdayAfternoon = ZonedDateTime.of(2026, 12, 2, 14, 0, 0, 0, zone).toInstant().toEpochMilli()
    private val wednesdayNight = ZonedDateTime.of(2026, 12, 2, 23, 30, 0, 0, zone).toInstant().toEpochMilli()

    private data class P(val name: String, val hours: String?)

    private val places = listOf(
        P("closed-early", "Mo-Su 06:00-12:00"),
        P("unknown-1", null),
        P("open-1", "Mo-Su 09:00-21:00"),
        P("weird", "Mo-Su sunrise-sunset"),
        P("open-2", "24/7"),
        P("sunday-only", "Su 10:00-12:00"),
        P("blank", "  "),
    )

    @Test
    fun openFirstThenNoHoursAndClosedHidden() {
        val r = OpenNowFilter.apply(places, { it.hours }, wednesdayAfternoon, zone)
        assertEquals(listOf("open-1", "open-2", "unknown-1", "weird", "blank"), r.shown.map { it.name })
        assertEquals(2, r.open)
        assertEquals(3, r.unknown)
        assertEquals(2, r.closedHidden)
        assertEquals("2 open now · 3 with no hours listed · 2 closed hidden", OpenNowFilter.summary(r))
    }

    @Test
    fun theOrderOfTheListIsKeptWithinAGroup() {
        val r = OpenNowFilter.apply(listOf(P("b", "24/7"), P("a", "24/7"), P("d", null), P("c", null)), { it.hours }, wednesdayAfternoon, zone)
        assertEquals(listOf("b", "a", "d", "c"), r.shown.map { it.name })
    }

    @Test
    fun itDependsOnTheClock() {
        val r = OpenNowFilter.apply(places, { it.hours }, wednesdayNight, zone)
        assertEquals(listOf("open-2"), r.shown.take(r.open).map { it.name })
        assertEquals(3, r.closedHidden) // closed-early, open-1 (shut at 21:00), sunday-only
    }

    @Test
    fun stateOfAPlace() {
        assertEquals(OpenNowFilter.State.OPEN, OpenNowFilter.stateOf("Mo-Su 09:00-21:00", wednesdayAfternoon, zone))
        assertEquals(OpenNowFilter.State.CLOSED, OpenNowFilter.stateOf("Mo-Su 09:00-12:00", wednesdayAfternoon, zone))
        assertEquals(OpenNowFilter.State.UNKNOWN, OpenNowFilter.stateOf(null, wednesdayAfternoon, zone))
        assertEquals(OpenNowFilter.State.UNKNOWN, OpenNowFilter.stateOf("Jan-Mar Mo 09:00-10:00", wednesdayAfternoon, zone))
    }

    @Test
    fun allClosedLeavesAnEmptyListTheScreenExplains() {
        val r = OpenNowFilter.apply(listOf(P("x", "Mo-Su 06:00-12:00")), { it.hours }, wednesdayAfternoon, zone)
        assertTrue(r.shown.isEmpty())
        assertEquals(1, r.closedHidden)
    }

    @Test
    fun theChipOnlyShowsWhenSomePlaceHasHours() {
        assertTrue(OpenNowFilter.anyHours(places) { it.hours })
        assertFalse(OpenNowFilter.anyHours(listOf(P("a", null), P("b", " "))) { it.hours })
        assertFalse(OpenNowFilter.anyHours(emptyList<P>()) { it.hours })
    }

    @Test
    fun hoursReachCategoryPlacesFromTheIndex() {
        // pharmacy with hours (tag position 1), another without; the tags section comes first
        val json = """{"v":3,"tags":{"amenity=pharmacy":[0,1]},"items":[["Open Chemist","amenity",77.2,28.6,25,{"h":"24/7"}],["Plain Chemist","amenity",77.21,28.6,25]]}"""
        val idx = PlaceIndex.parse(json)
        val all = CategoryPlaces.build(idx.categories, emptyList())
        val near = all.nearest(SearchCategory.PHARMACY, LngLat(77.2, 28.6))
        assertEquals(listOf("Open Chemist", "Plain Chemist"), near.map { it.place.name })
        assertEquals("24/7", near[0].place.hours)
        assertNull(near[1].place.hours)
        assertEquals("24/7", near[0].place.extra?.toDetails()?.openingHours)
        val shown = OpenNowFilter.apply(near, { it.place.hours }, wednesdayAfternoon, zone)
        assertEquals(listOf("Open Chemist", "Plain Chemist"), shown.shown.map { it.place.name })
        assertEquals(1, shown.open)
    }

    @Test
    fun packsWithoutDetailsStillBuildCategories() {
        val json = """{"v":2,"items":[["Chemist","amenity",77.2,28.6,25]]}"""
        val idx = PlaceIndex.parse(json)
        val all = CategoryPlaces.build(idx.categories, emptyList())
        assertEquals(0, all.size) // no tags section and not a legacy kind: nothing, as before
        assertNull(PlaceExtra().hours)
    }

    // ---- Time zones: the place card's rule, per place ----

    private data class Z(val name: String, val hours: String?, val at: LngLat, val fromUserM: Double?)

    @Test
    fun aListOfAnotherCountryIsNotJudgedByThePhonesClock() {
        // A phone in Delhi at 22:00 IST browses Amsterdam from the map centre (17:30 there).
        val delhiNight = ZonedDateTime.of(2026, 12, 2, 22, 0, 0, 0, zone).toInstant().toEpochMilli()
        val amsterdam = LngLat(4.9041, 52.3676)
        val pharmacies = listOf(Z("until-18", "Mo-Su 09:00-18:00", amsterdam, null), Z("no-hours", null, amsterdam, null))
        val r = OpenNowFilter.apply(pharmacies, { it.hours }, delhiNight, zone) { OpenNowFilter.inDeviceZone(it.fromUserM, it.at, "IN") }
        // Not hidden as closed: its status is not known.
        assertEquals(listOf("until-18", "no-hours"), r.shown.map { it.name })
        assertEquals(0, r.closedHidden)
        assertEquals(1, r.otherZone)
        assertEquals("0 open now · 1 with no hours listed · 1 not checked (may be in another time zone)", OpenNowFilter.summary(r))
    }

    @Test
    fun placesNearTheUserOrInThePhonesCountryAreStillFiltered() {
        val delhi = LngLat(77.2090, 28.6139)
        val mumbai = LngLat(72.8777, 19.0760)
        val list = listOf(
            Z("delhi-closed", "Mo-Su 06:00-12:00", delhi, null),
            Z("mumbai-open", "Mo-Su 09:00-21:00", mumbai, null),
        )
        val r = OpenNowFilter.apply(list, { it.hours }, wednesdayAfternoon, zone) { OpenNowFilter.inDeviceZone(it.fromUserM, it.at, "IN") }
        assertEquals(listOf("mumbai-open"), r.shown.map { it.name })
        assertEquals(1, r.closedHidden)
        assertEquals(0, r.otherZone)
        // Near the user it counts whatever the zone's country.
        val near = OpenNowFilter.apply(list, { it.hours }, wednesdayAfternoon, zone) { OpenNowFilter.inDeviceZone(10_000.0, it.at, null) }
        assertEquals(1, near.closedHidden)
        // Far, with no zone country known: unknown, as on the place card.
        val unsure = OpenNowFilter.apply(list, { it.hours }, wednesdayAfternoon, zone) { OpenNowFilter.inDeviceZone(null, it.at, null) }
        assertEquals(0, unsure.closedHidden)
        assertEquals(2, unsure.otherZone)
    }
}
