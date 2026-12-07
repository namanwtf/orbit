package org.orbitmaps.app.drive

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.channels.awaitClose
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.features.RoadFeatures
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.location.fusion.Fix
import org.orbitmaps.app.nav.SpeedLimit
import org.orbitmaps.app.settings.SpeedWarning

class FreeDriveControllerTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val gps = MutableSharedFlow<Fix>(extraBufferCapacity = 64)
    private var collecting = 0
    private var clock = 0L
    private val said = ArrayList<String>()
    private var chimes = 0
    private var lookups = 0
    private var road: RoadHere? = RoadHere("Ring Road", 50, 48.0, "secondary", false)
    private var rows: List<RoadFeature> = emptyList()

    private val lat0 = 50.0
    private val lon0 = 10.0
    private val perMetreLon = 1.0 / (111_195.0 * Math.cos(Math.toRadians(lat0)))

    private fun controller(
        unit: String = "km/h",
        infer: (String, RoadHere) -> SpeedLimit? = { _, r -> r.expectedKmh?.let { SpeedLimit(100, "km/h", inferred = true, confidence = 0.5) } },
    ) = FreeDriveController(
        scope = scope,
        fixes = { callbackFlow { collecting++; val j = launch { gps.collect { trySend(it) } }; awaitClose { collecting--; j.cancel() } } },
        features = { RoadFeatures(rows) },
        roadAt = { _, _ -> lookups++; road },
        speedUnit = { unit },
        warning = { SpeedWarning.AT_LIMIT },
        country = { "DE" },
        infer = infer,
        monoMs = { clock },
        say = { said += it },
        chime = { chimes++ },
        compute = Dispatchers.Unconfined,
        wait = { ms -> waits += ms; val d = CompletableDeferred<Unit>(); timers += d; d.await() },
        onIdle = { idles++ },
    )

    /** How often the controller asked for the drive to end (the view model then stops it). */
    private var idles = 0

    /** The "GPS signal lost" timers the controller armed, and how long each waits. */
    private val timers = ArrayList<CompletableDeferred<Unit>>()
    private val waits = ArrayList<Long>()

    /** One fix a second, driving east at [mps] along the equator-ish line; [i]-th fix is [i] seconds in. */
    private fun drive(c: FreeDriveController, seconds: Int, mps: Double, from: Int = 0) {
        for (i in from until from + seconds) {
            clock = i * 1_000L
            gps.tryEmit(Fix(LngLat(lon0 + i * mps * perMetreLon, lat0), clock, accuracyM = 5.0, speedMps = mps, courseDeg = 90.0, courseAccuracyDeg = 5.0))
        }
    }

    private fun aheadOf(metres: Double, kind: String, side: Double = 0.0, extra: String = "") =
        RoadFeature(kind, LngLat(lon0 + metres * perMetreLon, lat0 + side / 111_195.0), "", extra)

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun nothingRunsBeforeStartAndEverythingStopsAtStop() {
        val c = controller()
        assertEquals(0, collecting)
        assertFalse(c.ui.value.active)
        c.start()
        assertEquals(1, collecting)
        assertTrue(c.ui.value.active)
        c.start() // a second start does nothing
        assertEquals(1, collecting)
        drive(c, 5, 15.0)
        c.stop()
        assertEquals(0, collecting)
        assertFalse(c.ui.value.active)
        assertNull(c.ui.value.shown)
        // A late fix after Stop changes nothing.
        drive(c, 3, 15.0, from = 10)
        assertNull(c.ui.value.shown)
    }

    @Test
    fun theRoadAndThePostedLimitCome_fromTheMatch() {
        val c = controller()
        c.start()
        drive(c, 12, 15.0)
        val ui = c.ui.value
        assertEquals("Ring Road", ui.road)
        assertEquals(SpeedLimit(50, "km/h"), ui.limit)
        assertTrue(lookups >= 1)
        assertNotNull(ui.shown?.heading)
        assertEquals(90.0, ui.shown!!.heading!!, 5.0)
        c.stop()
    }

    @Test
    fun theRoadIsLookedUpRarelyNotPerFix() {
        val c = controller()
        c.start()
        drive(c, 60, 15.0)
        // At most one lookup per 5 s while moving.
        assertTrue("lookups = $lookups", lookups in 1..13)
        c.stop()
    }

    @Test
    fun noPostedLimitFallsBackToTheEstimate() {
        road = RoadHere("Lane", null, 60.0, "tertiary", false)
        val c = controller()
        c.start()
        drive(c, 12, 10.0)
        val l = c.ui.value.limit!!
        assertTrue(l.inferred)
        // Over an estimate by more than its margin (144 km/h against an estimated 100): the softer
        // amber glow, never the red one or the chime.
        drive(c, 6, 40.0, from = 12)
        val a = c.ui.value.alerts
        assertTrue(a.over)
        assertTrue(a.overEstimated)
        assertFalse(a.overPosted)
        assertEquals(org.orbitmaps.app.nav.OverGlow.ESTIMATED, a.glow)
        assertEquals(0, chimes)
        c.stop()
    }

    @Test
    fun theEstimateFollowsTheMatchedRoadAndOneWrongMatchDoesNotDropIt() {
        // An untagged expressway in India: the class of the matched road, not a city-street 50.
        road = RoadHere("Noida-Greater Noida Expressway", null, 89.0, "motorway", false)
        val c = controller(infer = { _, r -> r.estimatedLimit("IN") })
        c.start()
        drive(c, 12, 15.0)
        assertEquals(80, c.ui.value.limit!!.value)
        // One lookup lands on the service road beside it: the sign keeps the expressway's estimate.
        road = RoadHere("Service Road", null, 20.0, "service_other", false)
        val before = lookups
        var t = 12
        while (lookups == before) drive(c, 1, 15.0, from = t++)
        assertEquals(80, c.ui.value.limit!!.value)
        // Matched there again on the next lookup: now it is the road under the car.
        val again = lookups
        while (lookups == again) drive(c, 1, 15.0, from = t++)
        assertEquals(20, c.ui.value.limit!!.value)
        c.stop()
    }

    @Test
    fun noRoadMatchMeansNoRoadAndNoLimit() {
        road = null
        val c = controller()
        c.start()
        drive(c, 12, 15.0)
        assertEquals("", c.ui.value.road)
        assertNull(c.ui.value.limit)
        assertFalse(c.ui.value.alerts.over)
        c.stop()
    }

    @Test
    fun overThePostedLimitTheWarningAndTheChimeComeOnce() {
        val c = controller()
        c.start()
        drive(c, 12, 12.0) // 43 km/h in a 50 zone
        assertFalse(c.ui.value.alerts.over)
        drive(c, 6, 20.0, from = 12) // 72 km/h
        val a = c.ui.value.alerts
        assertTrue(a.over)
        assertTrue(a.overPosted)
        assertEquals(1, a.overSeq)
        assertEquals(1, chimes)
        c.stop()
    }

    @Test
    fun camerasZonesAndFuelAheadAlongTheHeading() {
        rows = listOf(
            aheadOf(1_000.0, "camera", extra = "maxspeed=50"),
            aheadOf(-500.0, "camera"), // behind
            aheadOf(600.0, "camera", side = 200.0), // another road
            aheadOf(1_500.0, "avgspeed_start", extra = "zone=4;maxspeed=80"),
            aheadOf(4_000.0, "fuel", side = 30.0),
        )
        val c = controller()
        c.start()
        drive(c, 10, 15.0)
        val ui = c.ui.value
        assertEquals(listOf("camera", "avgspeed_start", "fuel"), ui.ahead.map { it.feature.kind })
        // The car has driven about 135 m: the camera is that much nearer than its 1,000 m from the start.
        assertEquals(865.0, ui.camera!!.at, 40.0)
        assertTrue(said.isEmpty())
        // Closing in: the voice says it once at 800 m, then the chip's range takes over.
        drive(c, 10, 15.0, from = 10)
        assertEquals(1, said.size)
        assertTrue(said[0].startsWith("Speed camera ahead, limit 50"))
        c.stop()
    }

    @Test
    fun theCalloutShowsACameraBeyondTheChipRange() {
        rows = listOf(aheadOf(1_400.0, "camera"))
        val c = controller()
        c.start()
        drive(c, 6, 15.0)
        val callout = c.ui.value.alerts.callout
        assertNotNull(callout)
        assertEquals(org.orbitmaps.app.nav.Callout.Kind.CAMERA, callout!!.kind)
        c.stop()
    }

    @Test
    fun aStopHoldsThePositionAndTheSpeedIsZero() {
        val c = controller()
        c.start()
        drive(c, 10, 15.0)
        val moving = c.ui.value.shown!!.position
        // Standing at a light: the same spot, fix after fix.
        for (i in 10 until 30) {
            clock = i * 1_000L
            gps.tryEmit(Fix(LngLat(lon0 + 9 * 15.0 * perMetreLon, lat0), clock, accuracyM = 5.0, speedMps = 0.0, courseDeg = 90.0, courseAccuracyDeg = 5.0))
        }
        assertEquals(0.0, c.ui.value.speedMps, 1e-9)
        assertTrue(c.ui.value.shown!!.held)
        assertTrue(kotlin.math.abs(c.ui.value.shown!!.position.lon - moving.lon) < 40 * perMetreLon)
        c.stop()
    }

    @Test
    fun standingStillTheCarKeepsTheLastHeadingAndPointsNorthBeforeAnyHeading() {
        val c = controller()
        c.start()
        // At 0 km/h from the start, with no course: the car is drawn pointing north, never a dot.
        for (i in 0 until 5) {
            clock = i * 1_000L
            gps.tryEmit(Fix(LngLat(lon0, lat0), clock, accuracyM = 5.0, speedMps = 0.0))
        }
        assertNotNull(c.ui.value.shown)
        assertNull(c.ui.value.heading)
        assertEquals(0.0, c.ui.value.puckHeading, 1e-9)
        // Driving east, then stopping with no course on the fixes: the car keeps facing east.
        for (i in 5 until 15) {
            clock = i * 1_000L
            gps.tryEmit(Fix(LngLat(lon0 + (i - 5) * 15.0 * perMetreLon, lat0), clock, accuracyM = 5.0, speedMps = 15.0, courseDeg = 90.0, courseAccuracyDeg = 5.0))
        }
        assertEquals(90.0, c.ui.value.puckHeading, 5.0)
        for (i in 15 until 30) {
            clock = i * 1_000L
            gps.tryEmit(Fix(LngLat(lon0 + 9 * 15.0 * perMetreLon, lat0), clock, accuracyM = 5.0, speedMps = 0.0))
        }
        assertEquals(0.0, c.ui.value.speedMps, 1e-9)
        assertEquals(90.0, c.ui.value.puckHeading, 5.0)
        c.stop()
    }

    @Test
    fun drivenDistanceCountsAndAJumpDoesNot() {
        val c = controller()
        c.start()
        drive(c, 11, 10.0) // 100 m
        assertEquals(100.0, c.ui.value.drivenM, 8.0)
        clock = 11_000
        gps.tryEmit(Fix(LngLat(lon0 + 50_000 * perMetreLon, lat0), clock, accuracyM = 5.0, speedMps = 10.0, courseDeg = 90.0, courseAccuracyDeg = 5.0))
        assertEquals(100.0, c.ui.value.drivenM, 8.0)
        c.stop()
    }

    @Test
    fun gpsLostIsTheNavigationOutageRuleAtOneFixASecond() {
        assertEquals(2_500L, FreeDriveController.GPS_LOST_MS)
    }

    @Test
    fun noFixForTheTimeoutShowsGpsLostAndTheNextFixClearsIt() {
        val c = controller()
        c.start()
        // Before the first fix only the idle end waits ("Waiting for GPS…" is not "lost").
        assertEquals(listOf(FreeDriveIdle.END_AFTER_MS), waits)
        assertFalse(c.ui.value.gpsLost)
        drive(c, 12, 12.0)
        drive(c, 6, 20.0, from = 12) // over the posted 50
        assertTrue(c.ui.value.alerts.over)
        assertFalse(c.ui.value.gpsLost)
        // One timer per fix (and the one from the start), each re-armed by the next: only the last one is still waiting.
        assertEquals(19, timers.size)
        assertTrue(waits.drop(1).all { it == FreeDriveController.GPS_LOST_MS })
        timers.first().complete(Unit) // an old timer, cancelled by the next fix: nothing happens
        assertFalse(c.ui.value.gpsLost)
        // Fixes stop (a tunnel): the timer fires.
        timers.last().complete(Unit)
        val lost = c.ui.value
        assertTrue(lost.gpsLost)
        assertTrue(lost.active)
        assertNotNull(lost.shown) // the last position stays on the map, greyed
        assertFalse(lost.alerts.over) // no warning judged on a speed that is not live
        assertFalse(lost.alerts.overPosted)
        assertEquals(1, lost.alerts.overSeq)
        // Fixes return: live again at once.
        drive(c, 1, 20.0, from = 25)
        assertFalse(c.ui.value.gpsLost)
        c.stop()
    }

    @Test
    fun stopCancelsTheGpsLostTimer() {
        val c = controller()
        c.start()
        drive(c, 3, 10.0)
        c.stop()
        timers.last().complete(Unit)
        assertFalse(c.ui.value.gpsLost)
        assertFalse(c.ui.value.active)
    }

    @Test
    fun parkedForFifteenMinutesEndsTheDrive() {
        val c = controller()
        c.start()
        drive(c, 30, 15.0)
        // Parked with the phone in the mount: fixes keep coming, the car does not move.
        val parkedAt = 30
        fun parked(until: Int, from: Int) {
            for (i in from until until) {
                if (idles > 0) return
                clock = i * 1_000L
                gps.tryEmit(Fix(LngLat(lon0 + 30 * 15.0 * perMetreLon, lat0), clock, accuracyM = 5.0, speedMps = 0.0, courseDeg = null, courseAccuracyDeg = null))
            }
        }
        parked(until = parkedAt + 14 * 60, from = parkedAt)
        assertEquals(0, idles)
        parked(until = parkedAt + 16 * 60, from = parkedAt + 14 * 60)
        assertEquals(1, idles)
        // Ended about 15 minutes after the car stopped, not later.
        assertTrue("ended at ${clock / 1000} s", clock in (parkedAt + 15 * 60 - 1) * 1_000L..(parkedAt + 15 * 60 + 10) * 1_000L)
        c.stop()
    }

    @Test
    fun stopAndGoTrafficDoesNotEndTheDrive() {
        val c = controller()
        c.start()
        var t = 0
        repeat(6) {
            drive(c, 10, 10.0, from = t)
            t += 10
            // Ten minutes in a queue, then it moves again.
            for (i in t until t + 600) {
                clock = i * 1_000L
                gps.tryEmit(Fix(LngLat(lon0 + t * 10.0 * perMetreLon, lat0), clock, accuracyM = 5.0, speedMps = 0.0, courseDeg = null, courseAccuracyDeg = null))
            }
            t += 600
        }
        assertEquals(0, idles)
        assertTrue(c.ui.value.active)
        c.stop()
    }

    @Test
    fun noFixAtAllEndsTheDriveAfterFifteenMinutes() {
        val c = controller()
        c.start()
        assertEquals(1, timers.size)
        clock = FreeDriveIdle.END_AFTER_MS
        timers.last().complete(Unit)
        assertEquals(1, idles)
        c.stop()
    }

    @Test
    fun theFixesStoppingAfterParkingEndTheDriveFromTheLostTimer() {
        val c = controller()
        c.start()
        drive(c, 20, 15.0) // last moving fix at 19 s
        clock = 22_000L
        timers.last().complete(Unit) // GPS lost: greyed, then it waits for the rest of the idle time
        assertTrue(c.ui.value.gpsLost)
        assertEquals(0, idles)
        assertEquals(19_000L + FreeDriveIdle.END_AFTER_MS - 22_000L, waits.last())
        clock = 19_000L + FreeDriveIdle.END_AFTER_MS
        timers.last().complete(Unit)
        assertEquals(1, idles)
        c.stop()
    }

    @Test
    fun stopCancelsTheIdleEnd() {
        val c = controller()
        c.start()
        c.stop()
        clock = FreeDriveIdle.END_AFTER_MS
        timers.last().complete(Unit)
        assertEquals(0, idles)
    }
}

class FreeDriveIdleTest {
    private val min = 60_000L

    @Test
    fun theThresholdIsTheBreakReminderLongStop() {
        assertEquals(15 * min, FreeDriveIdle.END_AFTER_MS)
        assertEquals(org.orbitmaps.app.trip.BreakTimer.RESET_STOP_MS, FreeDriveIdle.END_AFTER_MS)
    }

    @Test
    fun endsOnlyAfterFifteenMinutesWithoutMoving() {
        assertFalse(FreeDriveIdle.ended(nowMs = 14 * min + 59_000, lastMovingAtMs = 0))
        assertTrue(FreeDriveIdle.ended(nowMs = 15 * min, lastMovingAtMs = 0))
        assertTrue(FreeDriveIdle.ended(nowMs = 3 * 60 * min, lastMovingAtMs = 0))
        assertEquals(60_000L, FreeDriveIdle.leftMs(nowMs = 14 * min, lastMovingAtMs = 0))
    }

    @Test
    fun walkingPaceOrAHeldFixIsNotMoving() {
        assertTrue(FreeDriveIdle.moving(held = false, speedMps = 10.0))
        assertTrue(FreeDriveIdle.moving(held = false, speedMps = 1.4))
        assertFalse(FreeDriveIdle.moving(held = false, speedMps = 1.0))
        assertFalse(FreeDriveIdle.moving(held = true, speedMps = 10.0))
    }
}
