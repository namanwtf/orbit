package org.orbitmaps.app.nav

import org.orbitmaps.app.features.RouteFeature
import org.orbitmaps.app.features.SpeedZone
import org.orbitmaps.app.features.SpeedZones
import org.orbitmaps.app.features.ZoneTracker
import org.orbitmaps.app.settings.SpeedWarning
import kotlin.math.roundToInt

/** The edge glow while over the limit ([SpeedAlerts.glow]). */
enum class OverGlow {
    NONE,

    /** Over a posted limit: the red sweep, again and again, and the chime. */
    POSTED,

    /** Clearly over an estimated limit: a softer amber edge, one sweep, no chime. */
    ESTIMATED,
}

/** What the speed part of the HUD shows beyond the speed and the sign. */
data class SpeedAlerts(
    /**
     * Over the shown limit by more than the tolerance, posted or estimated: what the warnings below
     * are judged from. The speed circle turns red only for [red].
     */
    val over: Boolean = false,
    /** [over] against a posted limit: the red edge glow and the chime. */
    val overPosted: Boolean = false,
    /**
     * Over an estimated limit (no maxspeed in the data) by the tolerance and
     * [OverSpeedMonitor.estimateMargin] more: the softer amber glow, no chime,
     * since the estimate itself may be a little off.
     */
    val overEstimated: Boolean = false,
    /** Goes up each time [warned] comes on (TalkBack says it once per crossing). */
    val overSeq: Int = 0,
    /** Goes up each time the shown limit changes (the sign shows the new one large for a few seconds). */
    val limitSeq: Int = 0,
    /** The next speed camera or limit change within 1.5 km ("80 | 885 m"). */
    val callout: Callout? = null,
    /** Inside an average-speed zone: the panel's numbers. */
    val zone: ZoneTracker.Shown? = null,
    /** The last zone entry or exit, and a counter that goes up with each (TalkBack, voice). */
    val zoneEvent: ZoneTracker.Event? = null,
    val zoneSeq: Int = 0,
) {
    /**
     * The red speed circle and its over-limit panel: over a posted limit only. An estimated limit is a
     * guess from the road's class, so being over it never turns the circle red (clearly over it, the amber
     * glow says so). Inside an average-speed zone the zone panel keeps its own cue, [over].
     */
    val red: Boolean get() = if (zone != null) over else over && overPosted

    /** A warning is on: the red one over a posted limit, or the amber one clearly over an estimated limit. */
    val warned: Boolean get() = over && (overPosted || overEstimated)

    /** Which edge glow to draw; none unless [over] (a lost GPS signal clears [over] and so the glow). */
    val glow: OverGlow
        get() = when {
            !over -> OverGlow.NONE
            overPosted -> OverGlow.POSTED
            overEstimated -> OverGlow.ESTIMATED
            else -> OverGlow.NONE
        }

    companion object {
        val NONE = SpeedAlerts()
    }
}

/**
 * The speed warnings for one trip, fed once per fix by the view model:
 * over-speed ([OverSpeedMonitor]), limit changes ([LimitChangeDetector]),
 * the camera / limit-change callout ([AheadCallout]) and average-speed zones
 * ([ZoneTracker]). Route-derived data (the posted limits along the route,
 * the zones) is built once per route and per feature list, never per fix.
 */
class SpeedWatch {
    data class Result(val alerts: SpeedAlerts, val chime: Boolean, val zoneEvents: List<ZoneTracker.Event>)

    private val overSpeed = OverSpeedMonitor()
    private val overEstimate = OverSpeedMonitor()
    private val limits = LimitChangeDetector()
    private val tracker = ZoneTracker()
    private var route: RouteInfo? = null
    private var profile = LimitProfile.EMPTY
    private var features: List<RouteFeature>? = null
    private var zones: List<SpeedZone> = emptyList()
    private var alerts = SpeedAlerts.NONE

    fun reset() {
        overSpeed.reset()
        overEstimate.reset()
        limits.reset()
        tracker.reset()
        route = null
        profile = LimitProfile.EMPTY
        features = null
        zones = emptyList()
        alerts = SpeedAlerts.NONE
    }

    /**
     * @param speedUnit the unit the bubble shows ("km/h" or "mph").
     * @param timeS trip time (simulated time in a simulation), for zone averages.
     * @param nowMs monotonic clock, for the chime's quiet gap.
     * @param checkSpeed warn about speeding (motor modes; not in a sped-up simulation, whose speeds are not driven ones).
     * @param motorised zones and the callout apply (drive, two-wheeler).
     */
    fun update(
        info: RouteInfo,
        hud: HudState,
        speedMps: Double,
        speedUnit: String,
        ahead: List<RouteFeature>,
        timeS: Double,
        nowMs: Long,
        warning: SpeedWarning,
        checkSpeed: Boolean,
        motorised: Boolean,
    ): Result {
        if (info !== route) {
            route = info
            profile = if (motorised) LimitProfile.of(info) else LimitProfile.EMPTY
        }
        if (ahead !== features) {
            features = ahead
            zones = if (motorised) SpeedZones.along(ahead) else emptyList()
        }
        val shown = hud.shownSpeedLimit
        val speed = shownSpeed(speedMps, speedUnit)
        val o = overSpeed.update(speed, if (checkSpeed && shown != null) OverSpeedMonitor.inUnit(shown, speedUnit) else null, warning, nowMs)
        val oe = overEstimate.update(speed, if (checkSpeed) OverSpeedMonitor.estimateLine(shown, speedUnit) else null, warning, nowMs)
        val changed = motorised && limits.update(shown)
        val z = if (motorised) tracker.update(zones, hud.travelled, timeS, info, warning) else ZoneTracker.Update(null, emptyList())
        val callout = if (motorised) AheadCallout.pick(ahead, profile, hud.travelled, shown, warnsCameras = true) else null
        val prev = alerts
        val next = SpeedAlerts(
            over = o.over,
            overPosted = o.over && shown?.inferred == false,
            overEstimated = o.over && oe.over && shown?.inferred == true,
        )
        alerts = next.copy(
            overSeq = prev.overSeq + if (next.warned && !prev.warned) 1 else 0,
            limitSeq = prev.limitSeq + if (changed) 1 else 0,
            callout = callout,
            zone = z.shown,
            zoneEvent = z.events.lastOrNull() ?: prev.zoneEvent,
            zoneSeq = prev.zoneSeq + z.events.size,
        )
        return Result(alerts, o.chime && shown?.inferred == false, z.events)
    }

    companion object {
        /** The speed as the bubble shows it (ui/NavHud, format/Units.speed). */
        fun shownSpeed(mps: Double, unit: String): Int = (if (unit == "mph") mps * 2.236936 else mps * 3.6).roundToInt().coerceAtLeast(0)
    }
}
