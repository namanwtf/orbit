package org.orbitmaps.app.nav

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.stadiamaps.ferrostar.core.NavigationState
import com.stadiamaps.ferrostar.core.service.ForegroundServiceManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.orbitmaps.app.guidance.LaneEstimates
import org.orbitmaps.app.guidance.RouteGuidance
import org.orbitmaps.app.service.NavigationService
import uniffi.ferrostar.TripState

/** What the ongoing notification shows: next maneuver, distance to it, ETA. */
data class GuidanceNotice(
    val maneuver: Maneuver,
    val distanceToNext: Double,
    val road: String,
    val remainingM: Double,
    val remainingS: Double,
    /** The route's length when the trip began (Ferrostar's metres), for the notification's progress bar; 0 when unknown. */
    val totalM: Double = 0.0,
    /**
     * The lane strip of the shown banner, for the car screen (car/); where the router gave none, the
     * lanes estimated at a split ([org.orbitmaps.app.guidance.LaneEstimates], then [lanesEstimated]).
     * Empty when there are neither.
     */
    val lanes: List<Lane> = emptyList(),
    /** [lanes] are an estimate, not the router's: the car screen draws them as one (car/CarLanes). */
    val lanesEstimated: Boolean = false,
    /**
     * While the turn card says "Rerouting…" (nav/RerouteShown): what it says. The notification and the
     * car screen show it in place of [maneuver], which is on the route the car has left. Null otherwise.
     */
    val reroute: String? = null,
)

/** The notice's lanes and whether they are an estimate ([NavigationServiceManager.noticeStrip]). */
data class NoticeLanes(val lanes: List<Lane>, val estimated: Boolean)

/**
 * Bridges Ferrostar to Orbit's own foreground service (instead of Ferrostar's
 * default one) so the notification can be rate-limited: it is rebuilt only
 * when its text changes, not on every 1 Hz fix (docs/battery.md).
 *
 * [guidance] is the guidance of the route being driven, when built (for its estimated lanes);
 * [bends] the sharp bends of that route ([RouteBends]), when the trip's travel mode says them;
 * [reroute] the turn card's reroute line for a trip state ([GuidanceNotice.reroute]).
 */
class NavigationServiceManager(
    private val context: Context,
    private val bends: () -> RouteBends? = { null },
    private val reroute: (TripState.Navigating) -> String? = { null },
    private val guidance: () -> RouteGuidance? = { null },
    /**
     * The trip's current ETA slowdown factor ([EtaCorrection]), so the notification's arrival time
     * eases toward the car's actual pace exactly as the on-screen trip bar does. 1.0 (no change) by default.
     */
    private val etaFactor: () -> Double = { 1.0 },
) : ForegroundServiceManager {
    private var total = 0.0

    // The notification's End stops the trip through the engine (NavigationEngine.requestStop), which ends
    // the session through its gate (nav/SessionGate), never with Ferrostar's [stopNavigation] directly.
    override fun startService(stopNavigation: () -> Unit) {
        notice.value = null
        total = 0.0
        // A location-type foreground service needs the location permission. The
        // simulator works without it; then guidance just stops with the screen.
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!granted) return
        runCatching { ContextCompat.startForegroundService(context, Intent(context, NavigationService::class.java)) }
    }

    override fun stopService() {
        notice.value = null
        context.stopService(Intent(context, NavigationService::class.java))
    }

    override fun onNavigationStateUpdated(state: NavigationState) {
        val trip = state.tripState as? TripState.Navigating ?: return
        // The first distance seen is the trip's length; a reroute that is longer raises it.
        total = maxOf(total, trip.progress.distanceRemaining)
        val fresh = notice(trip, total, guidance(), bends(), etaFactor())
        notice.value = reroute(trip)?.let { fresh.copy(reroute = it) } ?: fresh
    }

    companion object {
        private val notice = MutableStateFlow<GuidanceNotice?>(null)
        val guidance: StateFlow<GuidanceNotice?> = notice.asStateFlow()

        /**
         * The notice for [trip]: the maneuver ending the current step, or a sharp bend of the road
         * before it ([bends], [RouteBends.ahead]), as the turn card shows it ([BendCue]).
         */
        fun notice(trip: TripState.Navigating, total: Double, guidance: RouteGuidance?, bends: RouteBends?, etaFactor: Double = 1.0): GuidanceNotice {
            // Display-only: the arrival time eased toward the car's actual pace, as on the trip bar.
            val shownRemainingS = EtaCorrection.correctedRemainingS(trip.progress.durationRemaining, etaFactor, trip.progress.distanceRemaining, total)
            val step = trip.remainingSteps.firstOrNull()
            val content = (trip.visualInstruction ?: step?.visualInstructions?.firstOrNull())?.primaryContent
            // A roundabout's exit count is on the step after the one driving up to it (Maneuver.roundaboutExit):
            // the notification and the car screen say which exit, as the turn card does.
            val exit = Maneuver.roundaboutExit(content, trip.remainingSteps.getOrNull(1))
            // The road's kind for a road with no name ("onto the service road"), as on the turn card.
            val kind = guidance?.let { it.roadKind(it.stepIndex(trip.remainingSteps.size)) }
            val maneuver = content?.let { Maneuver.from(it, step?.drivingSide, exit, step, trip.remainingSteps.getOrNull(1), trip.remainingSteps.getOrNull(2)).copy(roadKind = kind) } ?: Maneuver("arrive")
            val toNext = trip.progress.distanceToNextManeuver
            val bend = if (step != null && bends != null) bends.ahead(bends.stepCount - trip.remainingSteps.size, toNext) else null
            if (bend != null) {
                return GuidanceNotice(
                    maneuver = BendCue.maneuver(bend, maneuver.leftHandTraffic),
                    distanceToNext = (toNext - bend.beforeManeuverM).coerceAtLeast(0.0),
                    road = "",
                    remainingM = trip.progress.distanceRemaining,
                    remainingS = shownRemainingS,
                    totalM = total,
                )
            }
            val lanes = noticeStrip(
                (trip.visualInstruction?.subContent?.laneInfo ?: content?.laneInfo).orEmpty().map { Lane(it.directions, it.active, it.activeDirection) },
                guidance,
                trip.remainingSteps.size,
            )
            return GuidanceNotice(
                maneuver = maneuver,
                distanceToNext = toNext,
                // The turn card's road: the banner's name, else the next step's (Maneuver.bannerRoad).
                road = Maneuver.bannerRoad(content?.text, trip.remainingSteps.getOrNull(1)?.roadName).orEmpty(),
                remainingM = trip.progress.distanceRemaining,
                remainingS = shownRemainingS,
                totalM = total,
                lanes = lanes.lanes,
                lanesEstimated = lanes.estimated,
            )
        }

        @Volatile
        var destinationName: String? = null

        /**
         * The notice's lanes: the banner's when it has two or more, else the estimate at the split
         * the guidance has for the current step ([remainingSteps] Ferrostar steps left), else none.
         */
        fun noticeLanes(banner: List<Lane>, guidance: RouteGuidance?, remainingSteps: Int): List<Lane> =
            noticeStrip(banner, guidance, remainingSteps).lanes

        /** [noticeLanes], and whether they are the estimate (the same rule as the turn card's [org.orbitmaps.app.nav.HudState.lanesEstimated]). */
        fun noticeStrip(banner: List<Lane>, guidance: RouteGuidance?, remainingSteps: Int): NoticeLanes {
            if (banner.size >= 2 || guidance == null) return NoticeLanes(banner, estimated = false)
            val strip = guidance.lanes(guidance.stepIndex(remainingSteps), banner)
            return if (strip != null && LaneEstimates.isEstimate(strip)) NoticeLanes(LaneEstimates.toLanes(strip), estimated = true) else NoticeLanes(banner, estimated = false)
        }
    }
}
