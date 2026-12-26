package org.orbitmaps.app.transit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.transit.TransitMode

class LiveTimesTest {
    private fun iso(s: String): Long = LiveTimes.time(s)!!

    private fun ride(
        lineName: String,
        fromName: String,
        startSec: Long,
        endSec: Long = startSec + 600,
        toName: String = "End",
        mode: TransitMode = TransitMode.SUBWAY,
    ) = TransitLegUi.Ride(
        startEpochSec = startSec,
        endEpochSec = endSec,
        line = emptyList(),
        lineName = lineName,
        mode = mode,
        color = 0x2563EB,
        textColor = 0xFFFFFF,
        headsign = "",
        fromName = fromName,
        toName = toName,
        platform = "",
        stopsBetween = 2,
        agency = "Agency",
    )

    private fun walk(startSec: Long, endSec: Long = startSec + 60) = TransitLegUi.Walk(
        startEpochSec = startSec,
        endEpochSec = endSec,
        line = emptyList(),
        meters = 80,
        toName = "Stop",
        kind = org.orbitmaps.transit.WalkKind.ACCESS,
    )

    private fun option(vararg legs: TransitLegUi) =
        TransitOption(legs.first().startEpochSec, legs.last().endEpochSec, 0, 0, legs.toList())

    private fun live(
        line: String,
        from: String,
        schedDep: Long,
        delaySec: Long,
        realTime: Boolean = true,
        cancelled: Boolean = false,
    ) = LiveRide(
        line = line, headsign = "", fromName = from, toName = "End",
        scheduledDepSec = schedDep, scheduledArrSec = schedDep + 600,
        liveDepSec = schedDep + delaySec, liveArrSec = schedDep + 600 + delaySec,
        realTime = realTime, cancelled = cancelled,
    )

    private fun fixture(): String =
        javaClass.getResourceAsStream("/transit/plan-realtime.json")!!.bufferedReader().use { it.readText() }

    // --- ISO / timezone parsing ---------------------------------------------------------------

    @Test
    fun parsesIsoInstantsIncludingOffsetsAndZulu() {
        // A zone offset and the equivalent UTC time land on the same instant.
        assertEquals(iso("2026-03-02T08:00:00Z"), iso("2026-03-02T10:00:00+02:00"))
        // +02:00 is two hours earlier than UTC for the same wall clock.
        assertEquals(iso("2026-03-02T08:00:00Z") - 2 * 3600, iso("2026-03-02T08:00:00+02:00"))
    }

    @Test
    fun timeReturnsNullForBlankOrUnparseable() {
        assertNull(LiveTimes.time(null))
        assertNull(LiveTimes.time(""))
        assertNull(LiveTimes.time("   "))
        assertNull(LiveTimes.time("not a timestamp"))
    }

    // --- parsing a plan response --------------------------------------------------------------

    @Test
    fun parsesRideLegsFromThePlanFixtureAndDropsWalks() {
        val rides = LiveTimes.parsePlanLegs(fixture())
        // Two rides in the first itinerary (walk dropped) plus one in the second.
        assertEquals(3, rides.size)
        val m1 = rides.first { it.line == "M1" }
        assertEquals(iso("2026-03-02T08:04:00+02:00"), m1.scheduledDepSec)
        assertEquals(iso("2026-03-02T08:07:00+02:00"), m1.liveDepSec)
        assertEquals(180L, m1.depDelaySec)
        assertEquals(iso("2026-03-02T08:16:00+02:00"), m1.scheduledArrSec)
        assertTrue(m1.realTime)
        assertFalse(m1.cancelled)
        assertEquals("Central", m1.fromName)
        assertEquals("Delta", m1.toName)
        assertTrue(rides.first { it.line == "T3" }.cancelled)
    }

    @Test
    fun parseToleratesDamagedOrEmptyDocuments() {
        assertTrue(LiveTimes.parsePlanLegs("not json").isEmpty())
        assertTrue(LiveTimes.parsePlanLegs("{}").isEmpty())
        assertTrue(LiveTimes.parsePlanLegs("""{"itineraries":[]}""").isEmpty())
        assertTrue(LiveTimes.parsePlanLegs("""{"itineraries":[{"legs":[{"mode":"WALK"}]}]}""").isEmpty())
    }

    @Test
    fun legWithoutUsableTimesIsDropped() {
        assertTrue(LiveTimes.parsePlanLegs("""{"itineraries":[{"legs":[{"mode":"BUS","displayName":"X"}]}]}""").isEmpty())
    }

    // --- merging live data onto scheduled legs ------------------------------------------------

    @Test
    fun mergesLateOnTimeAndKeepsOrderWithTheFixture() {
        val dep = iso("2026-03-02T08:04:00+02:00")
        val opt = option(
            walk(dep - 60),
            ride("M1", "Central", dep),
            ride("B5", "Delta", iso("2026-03-02T08:22:00+02:00")),
        )
        val merged = LiveTimes.merge(opt, LiveTimes.parsePlanLegs(fixture()), fetchedAtSec = dep)
        assertEquals(2, merged.statuses.size)
        assertEquals(LiveKind.LATE, merged.statuses[0].kind)
        assertEquals(180L, merged.statuses[0].delaySec)
        assertEquals(dep + 180, merged.statuses[0].liveDepSec)
        assertEquals("+3 min", merged.statuses[0].label)
        assertEquals(LiveKind.ON_TIME, merged.statuses[1].kind)
        assertEquals("On time", merged.statuses[1].label)
        assertTrue(merged.anyRealTime)
    }

    @Test
    fun earlyRideReadsEarly() {
        val dep = 1_000_000L
        val opt = option(ride("E7", "Alpha", dep))
        val merged = LiveTimes.merge(opt, listOf(live("E7", "Alpha", dep, delaySec = -120)), dep)
        assertEquals(LiveKind.EARLY, merged.statuses[0].kind)
        assertEquals(-120L, merged.statuses[0].delaySec)
        assertEquals("2 min early", merged.statuses[0].label)
    }

    @Test
    fun cancelledRideReadsCancelled() {
        val dep = 1_000_000L
        val opt = option(ride("T3", "Central", dep))
        val merged = LiveTimes.merge(opt, listOf(live("T3", "Central", dep, delaySec = 0, cancelled = true)), dep)
        assertEquals(LiveKind.CANCELLED, merged.statuses[0].kind)
        assertEquals("Cancelled", merged.statuses[0].label)
        assertNull(merged.statuses[0].liveDepSec)
    }

    @Test
    fun missingLiveDataLeavesRideUnknown() {
        val dep = 1_000_000L
        val opt = option(ride("M1", "Central", dep), ride("M9", "Nowhere", dep + 1800))
        // Only M1 has a match; a trip the feed does not report (realTime=false) and an unmatched ride stay unknown.
        val merged = LiveTimes.merge(
            opt,
            listOf(live("M1", "Central", dep, delaySec = 0, realTime = false)),
            dep,
        )
        assertEquals(LiveKind.UNKNOWN, merged.statuses[0].kind)
        assertEquals("", merged.statuses[0].label)
        assertFalse(merged.statuses[0].known)
        assertEquals(LiveKind.UNKNOWN, merged.statuses[1].kind)
        assertFalse(merged.anyRealTime)
    }

    @Test
    fun noRidesYieldsNoStatuses() {
        val merged = LiveTimes.merge(option(walk(0L)), LiveTimes.parsePlanLegs(fixture()), 0L)
        assertTrue(merged.statuses.isEmpty())
        assertFalse(merged.anyRealTime)
    }

    @Test
    fun aCandidateTooFarInTimeDoesNotMatch() {
        val dep = 1_000_000L
        val opt = option(ride("M1", "Central", dep))
        // Same line but an hour off — beyond MATCH_WINDOW_SEC.
        val merged = LiveTimes.merge(opt, listOf(live("M1", "Central", dep + 3600, delaySec = 120)), dep)
        assertEquals(LiveKind.UNKNOWN, merged.statuses[0].kind)
    }

    @Test
    fun eachLiveRideMatchesAtMostOneScheduledRide() {
        val dep = 1_000_000L
        val a = ride("M1", "Central", dep)
        val b = ride("M1", "Central", dep + 300)
        val opt = option(a, b)
        val candidates = listOf(
            live("M1", "Central", dep, delaySec = 60),
            live("M1", "Central", dep + 300, delaySec = 600),
        )
        val merged = LiveTimes.merge(opt, candidates, dep)
        // The nearer-in-time candidate goes to each ride; neither is reused.
        assertEquals(60L, merged.statuses[0].delaySec)
        assertEquals(600L, merged.statuses[1].delaySec)
    }

    @Test
    fun fallsBackToStopNameWhenLineIsBlank() {
        val dep = 1_000_000L
        val opt = option(ride(lineName = "", fromName = "Pier 7", startSec = dep))
        val merged = LiveTimes.merge(opt, listOf(live(line = "", from = "Pier 7", schedDep = dep, delaySec = 90)), dep)
        assertEquals(LiveKind.LATE, merged.statuses[0].kind)
    }

    @Test
    fun onTimeSlackKeepsSmallDeltasOnTime() {
        val dep = 1_000_000L
        val opt = option(ride("M1", "Central", dep))
        val merged = LiveTimes.merge(opt, listOf(live("M1", "Central", dep, delaySec = 59)), dep)
        assertEquals(LiveKind.ON_TIME, merged.statuses[0].kind)
    }
}
