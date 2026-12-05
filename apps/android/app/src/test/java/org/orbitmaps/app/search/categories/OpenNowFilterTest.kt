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
}
