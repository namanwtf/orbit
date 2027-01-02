package org.orbitmaps.app.drive

import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.features.RouteFeature
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine

/** Everything the cruise HUD shows, folded into the free-drive state when cruise is on. */
data class CruiseUi(
    val active: Boolean = false,
    /** The coming junction or exit on the road ahead, or null when none is in range. */
    val whatAhead: CruiseAheadItem? = null,
    /** The nearest essentials ahead (fuel, charging, rest), nearest first. */
    val essentials: List<CruiseEssential> = emptyList(),
)

/**
 * The cruise layer: an ambient, destination-free awareness layer that sits on
 * top of free drive. Free drive still owns the car, the speed, the posted
 * limit, the over-limit cue and the camera/toll/zone callouts; cruise adds the
 * two pieces that answer "what's next" without a route — the coming junction
 * or exit ([CruiseAhead]) and the nearest essentials ([CruiseEssentials]) — on
 * a battery-aware cadence ([CruiseCadence], [CruiseTuning]).
 *
 * A clear mode the rider enters and leaves ([enter]/[leave]); leaving restores
 * plain free drive with nothing lost. No Android types and no clock of its
 * own: it is fed one reading per fix from the free drive's own stream, so the
 * whole layer runs in JVM tests.
 *
 * @param cadence when a fresh recompute is due (injected for tests; the real rule is [CruiseCadence.due]).
 */
class CruiseLayer(
    private val cadence: (CruiseCadence.Sample?, CruiseCadence.Sample, CruiseTuning) -> Boolean = CruiseCadence::due,
) {
    private var on = false
    private var last: CruiseCadence.Sample? = null
    private var selectedAt: LngLat? = null
    private var whatAhead: CruiseAheadItem? = null
    private var essentials: List<CruiseEssential> = emptyList()

    val isActive: Boolean get() = on

    /** Enter cruise; a second call while on does nothing. The next fix fills the layer. */
    fun enter() {
        if (on) return
        on = true
        clearSelection()
    }

    /** Leave cruise: the layer empties and free drive carries on exactly as before. Reversible. */
    fun leave() {
        on = false
        clearSelection()
    }

    private fun clearSelection() {
        last = null
        selectedAt = null
        whatAhead = null
        essentials = emptyList()
    }

    /**
     * One fix. [candidates] are the junction/exit rows ([CruiseAhead.relevant]);
     * [ahead] is the free drive's matched features, nearest first (for the
     * essentials). [here] is where the car is, [headingDeg] where it points
     * (null when unknown), [held] whether the car is standing still, [timeMs]
     * the clock, [batterySaver] the battery state. Returns what the HUD shows.
     *
     * The heavy selection runs only when the cadence says so; between recomputes
     * the distances shrink with the car, so the numbers stay honest without
     * re-scanning the index every second.
     */
    fun onFix(
        candidates: List<RoadFeature>,
        ahead: List<RouteFeature>,
        here: LngLat,
        headingDeg: Double?,
        held: Boolean,
        timeMs: Long,
        batterySaver: Boolean,
    ): CruiseUi {
        if (!on) return CruiseUi()
        val tuning = CruiseTuning.of(batterySaver)
        val now = CruiseCadence.Sample(here, headingDeg, timeMs)
        val recompute = !held && headingDeg != null && cadence(last, now, tuning)
        if (recompute) {
            whatAhead = CruiseAhead.next(candidates, here, headingDeg, tuning.exitRangeM)
            essentials = CruiseEssentials.select(ahead, tuning.essentialsRangeM, tuning.maxEssentials)
            last = now
            selectedAt = here
            return CruiseUi(true, whatAhead, essentials)
        }
        val from = selectedAt ?: return CruiseUi(true, whatAhead, essentials)
        // Between recomputes the car has moved on by this much: the distances shrink by it.
        val shift = haversine(from, here)
        val shownAhead = whatAhead?.let { it.copy(distanceM = it.distanceM - shift) }?.takeIf { it.distanceM >= CruiseAhead.MIN_AHEAD_M }
        val shownEssentials = essentials
            .map { it.copy(distanceM = it.distanceM - shift) }
            .filter { it.distanceM >= FreeAhead.MIN_AHEAD_M / 2 }
        return CruiseUi(true, shownAhead, shownEssentials)
    }
}
