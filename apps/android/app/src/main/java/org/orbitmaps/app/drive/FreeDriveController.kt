package org.orbitmaps.app.drive

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.features.RoadFeatures
import org.orbitmaps.app.features.RouteFeature
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.location.DeadReckoningProvider
import org.orbitmaps.app.location.fusion.DeadReckoner
import org.orbitmaps.app.location.fusion.Fix
import org.orbitmaps.app.location.fusion.Positioned
import org.orbitmaps.app.location.fusion.Positioner
import org.orbitmaps.app.location.roads.RoadJudge
import org.orbitmaps.app.location.roads.RoadPath
import org.orbitmaps.app.nav.AheadCallout
import org.orbitmaps.app.nav.Callout
import org.orbitmaps.app.nav.LimitChangeDetector
import org.orbitmaps.app.nav.LimitProfile
import org.orbitmaps.app.nav.OverSpeedMonitor
import org.orbitmaps.app.nav.SpeedAlerts
import org.orbitmaps.app.nav.SpeedLimit
import org.orbitmaps.app.nav.SpeedWatch
import org.orbitmaps.app.settings.SpeedWarning

/** Everything the free-drive screen and the notification show, one value per fix. */
data class FreeDriveUi(
    val active: Boolean = false,
    /** The shown position (stationary deadband applied); null until the first fix. */
    val shown: Positioned? = null,
    val fixTimeMs: Long = 0L,
    val accuracyM: Double? = null,
    val speedMps: Double = 0.0,
    /** The road under the car (empty until the first match, or where no road is known). */
    val road: String = "",
    /** The limit the sign shows: posted, else estimated ([SpeedLimit.inferred]). */
    val limit: SpeedLimit? = null,
    val alerts: SpeedAlerts = SpeedAlerts.NONE,
    /** Cameras, zone gates, tolls, fuel and services in front of the car, nearest first ([FreeAhead]). */
    val ahead: List<RouteFeature> = emptyList(),
    val fixIntervalMs: Int = 1000,
    val drivenM: Double = 0.0,
    val elapsedS: Double = 0.0,
    /** The last heading this drive had (kept while standing still, when the fix has none); null before the first. */
    val lastHeading: Double? = null,
    /**
     * No fix for [FreeDriveController.GPS_LOST_MS] after the last one (a tunnel, indoors, GPS
     * off): the speed and position on screen are no longer live. Clears with the next fix.
     */
    val gpsLost: Boolean = false,
    /**
     * The cruise layer on top of free drive: the coming junction/exit and the nearest essentials
     * ([CruiseLayer]). Empty and inactive until the rider enters cruise ([FreeDriveController.enterCruise]);
     * leaving it ([FreeDriveController.leaveCruise]) empties it and plain free drive carries on.
     */
    val cruise: CruiseUi = CruiseUi(),
) {
    val heading: Double? get() = shown?.heading

    /**
     * Where the car points: the heading, else the last one this drive had
     * (stopped at a light it keeps facing the way it came), else north. The
     * car is always drawn, as while navigating; never the plain location dot.
     */
    val puckHeading: Double get() = heading ?: lastHeading ?: 0.0

    /** The next speed camera in front of the car. */
    val camera: RouteFeature? get() = FreeAhead.next(ahead, "camera")
}

/**
 * Driving without a destination. One GPS stream at the navigation rate (1 s),
 * the same positioning pipeline as the browse map, the road under the car
 * (on-device map matching, every few seconds), the speed warnings of a trip
 * (over-speed, limit change) and what lies ahead along the heading
 * ([FreeAhead]). Nothing runs until [start] and everything stops at [stop].
 *
 * No Android types here: positions come in as [Fix]es, the road lookup and the
 * features are functions, so the whole thing runs in plain JVM tests.
 *
 * @param fixes a cold flow of GPS fixes at the navigation rate; collected only while driving.
 * @param features the pack's features index (loaded once per drive).
 * @param roadAt the road for the trail of recent positions (blocking engine call, run by the caller's dispatcher).
 * @param infer the estimated limit for a matched road with none posted ([RoadHere.estimatedLimit]).
 */
class FreeDriveController(
    private val scope: CoroutineScope,
    private val fixes: () -> Flow<Fix>,
    private val features: suspend () -> RoadFeatures,
    private val roadAt: suspend (List<LngLat>, Double?) -> RoadHere?,
    private val speedUnit: () -> String,
    private val warning: () -> SpeedWarning,
    private val country: () -> String?,
    private val infer: (country: String, road: RoadHere) -> SpeedLimit?,
    private val monoMs: () -> Long,
    /**
     * Battery saver on (Orbit's switch or the system's): the cruise layer recomputes far less
     * often and trims to one essential ([CruiseTuning]). It never turns the layer off. Free
     * drive's own battery care (the flat camera) is handled by the screen.
     */
    private val saver: () -> Boolean = { false },
    private val say: (String) -> Unit = {},
    private val chime: () -> Unit = {},
    private val compute: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.Default,
    /** Waits [Long] ms on the caller's clock: the one-shot "GPS signal lost" timer (a test fires it by hand). */
    private val wait: suspend (Long) -> Unit = { delay(it) },
    /**
     * The car has not moved for [FreeDriveIdle.END_AFTER_MS] (parked, or no fix at all): the caller
     * ends the drive the normal way, so GPS, the foreground service and keep-screen-on all go.
     */
    private val onIdle: () -> Unit = {},
) {
    private val _ui = MutableStateFlow(FreeDriveUi())
    val ui: StateFlow<FreeDriveUi> = _ui.asStateFlow()

    val active: Boolean get() = _ui.value.active

    private val positioner = Positioner()
    private val trail = RoadTrail()

    /**
     * Which of two roads side by side the car is on (location/roads/RoadJudge), from the matched paths
     * of the road lookups: a later match of the parallel road, with no junction between, does not
     * rename the road on one answer. No route, so no preference for one road.
     */
    private val judge = RoadJudge(leaveRoute = 0.0)

    /** The road lookup each candidate path came with. */
    private val roadsByPath = java.util.IdentityHashMap<RoadPath, RoadHere>()
    private var lastRaw: Positioned? = null
    private var lastShown: Positioned? = null
    private val overSpeed = OverSpeedMonitor()
    private val overEstimate = OverSpeedMonitor()
    private val limits = LimitChangeDetector()
    private val hold = LimitHold()
    private var job: Job? = null
    private var lostTimer: Job? = null
    private var candidates: List<RoadFeature>? = null

    /** The cruise layer and its own candidate rows (junctions/exits), loaded beside [candidates]. */
    private val cruise = CruiseLayer()
    private var cruiseCandidates: List<RoadFeature> = emptyList()
    private var cruiseUi = CruiseUi()

    private var startedAt = 0L
    private var lastFixAt = 0L
    /** The last fix the car was moving at (or the start): the idle end counts from here. */
    private var lastMovingAt = 0L
    private var hadFix = false
    private var lastPos: LngLat? = null
    private var drivenM = 0.0
    private var overSeq = 0
    private var warned = false
    private var limitSeq = 0
    private var announcedCamera: RoadFeature? = null

    private var here: RoadHere? = null
    private var hereAt = 0L
    /** The limit for [here]: posted, else estimated, through [hold]. */
    private var hereLimit: SpeedLimit? = null
    private var lookingUp = false
    private var lastLookupAt = Long.MIN_VALUE / 2
    private var lastLookupPos: LngLat? = null
    private var selectedAt: LngLat? = null
    private var selectedHeading: Double? = null
    private var selected: List<RouteFeature> = emptyList()
    private var ahead: List<RouteFeature> = emptyList()

    /** Begin a free drive; a second call while driving does nothing. */
    fun start() {
        if (job?.isActive == true) return
        positioner.reset()
        trail.reset()
        judge.reset()
        roadsByPath.clear()
        lastRaw = null
        lastShown = null
        overSpeed.reset()
        overEstimate.reset()
        limits.reset()
        hold.reset()
        candidates = null
        cruise.leave()
        cruiseCandidates = emptyList()
        cruiseUi = CruiseUi()
        startedAt = monoMs()
        lastFixAt = 0L
        lastMovingAt = startedAt
        hadFix = false
        lastPos = null
        drivenM = 0.0
        overSeq = 0
        warned = false
        limitSeq = 0
        announcedCamera = null
        here = null
        hereAt = 0L
        hereLimit = null
        lookingUp = false
        lastLookupAt = Long.MIN_VALUE / 2
        lastLookupPos = null
        selectedAt = null
        selectedHeading = null
        selected = emptyList()
        ahead = emptyList()
        _ui.value = FreeDriveUi(active = true)
        job = scope.launch {
            // The features index loads beside the GPS stream: until it is there nothing is ahead.
            launch { loadFeatures() }
            fixes().collect { onFix(it) }
        }
        // No fix ever (an underground garage): the same timer ends the drive after the idle time.
        armLostTimer()
    }

    private suspend fun loadFeatures() {
        val all = runCatching { features() }.getOrDefault(RoadFeatures.EMPTY)
        candidates = withContext(compute) { FreeAhead.relevant(all.all) }
        cruiseCandidates = withContext(compute) { CruiseAhead.relevant(all.all) }
        // Ahead again with the new rows at the next fix.
        selectedAt = null
    }

    /** The active region changed while driving: read the features of the new one. */
    fun reloadFeatures() {
        if (!active) return
        scope.launch { loadFeatures() }
    }

    /** End the free drive: the GPS stream and every lookup stop, the state is cleared. */
    fun stop() {
        job?.cancel()
        job = null
        lostTimer?.cancel()
        lostTimer = null
        lookingUp = false
        cruise.leave()
        cruiseUi = CruiseUi()
        _ui.value = FreeDriveUi()
    }

    /**
     * Enter cruise: the ambient layer (the coming junction/exit and the nearest essentials) comes
     * on top of free drive at the next fix. Only while driving; a second call does nothing.
     */
    fun enterCruise() {
        if (!active) return
        cruise.enter()
    }

    /** Leave cruise: the ambient layer empties and plain free drive carries on, nothing lost. Reversible. */
    fun leaveCruise() {
        cruise.leave()
        cruiseUi = CruiseUi()
        _ui.update { if (it.active) it.copy(cruise = CruiseUi()) else it }
    }

    private fun onFix(fix: Fix) {
        if (!_ui.value.active) return
        val now = monoMs()
        val dt = if (lastFixAt == 0L) 1000L else (now - lastFixAt).coerceIn(100L, 3000L)
        lastFixAt = now
        hadFix = true
        val raw = positioner.update(fix)
        val verdict = if (!raw.held) judge.onFix(fix) else null
        val p = onRoad(raw, verdict)
        followRoad()
        val prev = lastPos
        val moved = if (prev != null && !p.held) haversine(prev, p.position) else 0.0
        // A jump (a GPS glitch, a tunnel exit) is not driven distance.
        if (moved in 0.0..MAX_STEP_M) drivenM += moved
        lastPos = p.position
        val speed = when {
            p.held -> 0.0
            fix.speedMps != null -> p.speedMps
            else -> (moved / (dt / 1000.0)).coerceAtLeast(0.0)
        }
        // The fixes as measured: matching the shown (snapped) positions would only find the road already chosen.
        if (!p.held) trail.add(fix.position)
        lookUpRoad(p, fix.accuracyM, now)
        selectAhead(p)
        // The cruise layer reuses this fix's position, heading and the features already matched ahead;
        // it does its own (rare, battery-aware) work only when cruise is on.
        cruiseUi = cruise.onFix(cruiseCandidates, ahead, p.position, p.heading, p.held, now, saver())
        publish(p, fix, speed, dt.toInt(), now)
        if (FreeDriveIdle.moving(p.held, speed)) lastMovingAt = now
        if (FreeDriveIdle.ended(now, lastMovingAt)) {
            onIdle()
            return
        }
        armLostTimer()
    }

    /**
     * Re-armed by every fix, so it fires only when fixes stop for [GPS_LOST_MS] (the
     * navigation's own outage rule): one timer per drive, never a polling loop, and the
     * stream that cancels it is the one that is already running. With still no fix it
     * then sleeps until the idle end ([FreeDriveIdle]) and ends the drive.
     */
    private fun armLostTimer() {
        lostTimer?.cancel()
        lostTimer = scope.launch {
            // Nothing to lose before the first fix ("Waiting for GPS…").
            if (hadFix) {
                wait(GPS_LOST_MS)
                onLost()
            }
            while (true) {
                val left = FreeDriveIdle.leftMs(monoMs(), lastMovingAt)
                if (left <= 0L) break
                wait(left)
            }
            if (_ui.value.active) onIdle()
        }
    }

    /** Fixes stopped: the speed and position are no longer live, and no warning is judged on them. */
    private fun onLost() {
        _ui.update {
            if (!it.active || it.gpsLost) it
            else it.copy(gpsLost = true, alerts = it.alerts.copy(over = false, overPosted = false, overEstimated = false, callout = null))
        }
        overSpeed.reset()
        overEstimate.reset()
    }

    /** The road under the car, every [LOOKUP_GAP_MS] and [LOOKUP_MOVE_M] while it moves; one call at a time. */
    private fun lookUpRoad(p: Positioned, accuracyM: Double?, now: Long) {
        if (lookingUp || p.held) return
        if (now - lastLookupAt < LOOKUP_GAP_MS) return
        val from = lastLookupPos
        if (from != null && haversine(from, p.position) < LOOKUP_MOVE_M) return
        val shape = trail.shape() ?: return
        lookingUp = true
        lastLookupAt = now
        lastLookupPos = p.position
        scope.launch {
            val found = try {
                roadAt(shape, accuracyM)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            lookingUp = false
            if (!_ui.value.active) return@launch
            if (found != null) {
                val path = found.path
                if (path == null) {
                    applyRoad(found)
                    return@launch
                }
                roadsByPath[path] = found
                judge.offer(path)
                val keep = judge.others
                roadsByPath.keys.retainAll { k -> keep.any { it === k } }
                // The road the judge keeps the car on: this answer, or the one before when this one is the
                // parallel road with nothing joining them yet (still the road under the car: not stale).
                val road = judge.chosenPath?.let { roadsByPath[it] } ?: found
                if (road === here) hereAt = monoMs() else applyRoad(road)
            }
        }
    }

    /** [found] is the road under the car from now: its name and its limit (posted, else estimated) on screen. */
    private fun applyRoad(found: RoadHere) {
        // After a stale gap the sign went blank: the next limit is shown as found, not held.
        if (monoMs() - hereAt > ROAD_STALE_MS) hold.reset()
        here = found
        hereAt = monoMs()
        hereLimit = hold.next(found.limit(speedUnit()) ?: country()?.let { c -> infer(c, found) })
        // The sign and the road name follow at once; the warnings are judged on the next fix.
        val (name, limit) = roadAndLimit(hereAt)
        _ui.update { if (it.active) it.copy(road = name, limit = limit) else it }
    }

    /** The judge moved the car onto another known road at this fix: its name and limit follow. */
    private fun followRoad() {
        val road = judge.chosenPath?.let { roadsByPath[it] } ?: return
        if (road !== here) applyRoad(road)
    }

    /**
     * [raw] drawn on the road the judge chose ([v]) when the fix lies within [SNAP_M] of it (and on the
     * road as matched, not far past its end): the car on its road, not beside it with the fix's error.
     * Held still, the car stays where it was drawn; the very same object while the deadband holds.
     */
    private fun onRoad(raw: Positioned, v: RoadJudge.Verdict?): Positioned {
        if (raw === lastRaw) return lastShown ?: raw
        val prev = lastShown
        val m = v?.measure
        val out = when {
            raw.held && prev != null -> raw.copy(position = prev.position)
            v != null && m != null && m.offsetM <= SNAP_M && m.along in -SNAP_BEYOND_M..v.path.length + SNAP_BEYOND_M -> raw.copy(position = m.point)
            else -> raw
        }
        lastRaw = raw
        lastShown = out
        return out
    }

    /** What is ahead, again after [REDO_M] driven or [REDO_TURN_DEG] of turn, and always for the first heading. */
    private fun selectAhead(p: Positioned) {
        val all = candidates ?: return
        val heading = p.heading ?: return
        if (p.held && selectedAt != null) return
        val from = selectedAt
        val h0 = selectedHeading
        val due = from == null || h0 == null || haversine(from, p.position) >= REDO_M ||
            kotlin.math.abs(org.orbitmaps.app.geo.angleDelta(h0, heading)) >= REDO_TURN_DEG
        if (due) {
            selected = FreeAhead.select(all, p.position, heading)
            selectedAt = p.position
            selectedHeading = heading
            ahead = selected
            return
        }
        // Between two selections the distances still shrink with the car.
        val shift = haversine(from!!, p.position)
        ahead = selected.map { it.copy(at = it.at - shift) }.filter { it.at >= FreeAhead.MIN_AHEAD_M / 2 }
    }

    /** The road name and the limit the sign shows at [now]: posted, else estimated; both empty once the match is stale. */
    private fun roadAndLimit(now: Long): Pair<String, SpeedLimit?> {
        val road = here?.takeIf { now - hereAt <= ROAD_STALE_MS } ?: return "" to null
        return road.name to hereLimit
    }

    private fun publish(p: Positioned, fix: Fix, speed: Double, dtMs: Int, now: Long) {
        val unit = speedUnit()
        val (name, limit) = roadAndLimit(now)
        val shownSpeed = SpeedWatch.shownSpeed(speed, unit)
        val o = overSpeed.update(shownSpeed, limit?.let { OverSpeedMonitor.inUnit(it, unit) }, warning(), now)
        val oe = overEstimate.update(shownSpeed, OverSpeedMonitor.estimateLine(limit, unit), warning(), now)
        val changed = limits.update(limit)
        if (changed) limitSeq++
        val postedLimit = limit?.takeIf { !it.inferred }
        val callout: Callout? = AheadCallout.pick(ahead, LimitProfile.EMPTY, 0.0, limit, warnsCameras = true)
        val over = SpeedAlerts(
            over = o.over,
            overPosted = o.over && postedLimit != null,
            overEstimated = o.over && oe.over && limit?.inferred == true,
        )
        // TalkBack says it once each time a warning (red or amber) comes on, never for a little over an estimate.
        if (over.warned && !warned) overSeq++
        warned = over.warned
        val alerts = over.copy(
            overSeq = overSeq,
            limitSeq = limitSeq,
            callout = callout,
        )
        if (o.chime && postedLimit != null) chime()
        val cam = FreeAhead.next(ahead, "camera")
        if (cam != null && cam.at <= CAMERA_SAY_M && cam.feature != announcedCamera) {
            announcedCamera = cam.feature
            val v = cam.feature.cameraSpeedLimit?.value
            say(if (v != null) "Speed camera ahead, limit $v" else "Speed camera ahead")
        }
        val next = _ui.value.copy(
            active = true,
            shown = p,
            fixTimeMs = fix.timeMs,
            accuracyM = fix.accuracyM,
            speedMps = speed,
            road = name,
            limit = limit,
            alerts = alerts,
            ahead = ahead,
            fixIntervalMs = dtMs,
            drivenM = drivenM,
            elapsedS = (now - startedAt) / 1000.0,
            lastHeading = p.heading ?: _ui.value.lastHeading,
            gpsLost = false,
            cruise = cruiseUi,
        )
        _ui.update { next }
    }

    companion object {
        /** The fix interval of a free drive (the guidance rate). */
        const val FIX_INTERVAL_MS = 1_000L

        /**
         * How long without a fix counts as "GPS signal lost": the navigation's outage rule
         * ([DeadReckoningProvider.outageAfterMs] of [DeadReckoner.OUTAGE_AFTER_MS]) at the
         * free drive's 1 s fixes, two missed fixes and a bit.
         */
        val GPS_LOST_MS: Long = DeadReckoningProvider.outageAfterMs(DeadReckoner.OUTAGE_AFTER_MS, FIX_INTERVAL_MS)

        /** Road lookups: at most this often, and only after the car moved this far. */
        const val LOOKUP_GAP_MS = 5_000L
        const val LOOKUP_MOVE_M = 40.0

        /** A road match older than this is not shown any more (no match for a while: off the mapped roads). */
        const val ROAD_STALE_MS = 30_000L

        /** What is ahead is worked out again after this far or this much turning. */
        const val REDO_M = 25.0
        const val REDO_TURN_DEG = 12.0

        /** One fix farther than this from the last is a jump, not driven distance. */
        const val MAX_STEP_M = 500.0

        /** A fix this close to the road the car is judged on is drawn on it. */
        const val SNAP_M = 25.0

        /** ...on the road as matched, or at most this far past its end. */
        const val SNAP_BEYOND_M = 40.0

        /** The voice says "Speed camera ahead" from this far. */
        const val CAMERA_SAY_M = 800.0
    }
}
