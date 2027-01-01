package org.orbitmaps.app.location.fusion

import org.orbitmaps.app.nav.TravelMode

/**
 * How the positioning pipeline ([Positioner]) is tuned for one way of
 * travelling. A car's numbers freeze a walker: walking pace (1.2–1.5 m/s) never
 * reaches a car's "moving again" speed (1.8 m/s), and the route bearing hides
 * which way a walker faces.
 *
 *  - [DRIVE] (car and two-wheeler): the pipeline's own defaults, unchanged;
 *  - [BIKE]: a cyclist stops and starts slower than a car, so the hold ends
 *    sooner; the rest as a car (a bike has a usable course and a mount);
 *  - [WALK]: the hold starts and ends at walking speeds and after a short
 *    creep; below [HeadingArbiter]'s course speed the compass comes before the
 *    route bearing (the arrow shows where the walker faces); the snap tolerance
 *    is narrower, and going back along the route is shown;
 *  - [BROWSE]: the map outside navigation, where the mode is unknown: low
 *    speeds, so a walker's dot does not freeze either, while a car at a red
 *    light (a Doppler speed near 0) is still held.
 *
 * Pure: the numbers and the pipeline they build, nothing else.
 */
data class PositioningProfile(
    /** Slower than this (m/s) the position is held ([StationaryDeadband]). */
    val stillEnterMps: Double,
    /** From this speed (m/s) the hold ends. */
    val stillExitMps: Double,
    /** A move this far from where the hold began always ends it. */
    val stillMaxCreepM: Double,
    /** Below this speed a fresh compass reading outranks the route bearing; null: never. */
    val compassFirstBelowMps: Double?,
    val snapBaseM: Double,
    val snapPerAccuracy: Double,
    val snapMinM: Double,
    val snapMaxM: Double,
    /** Going back along the route by more than this is shown; null: only a U-turn. */
    val reverseAfterM: Double?,
    /** Moving along the route, the car stays on its line up to this far beside it (guidance's corridor); null: the tolerance only. */
    val snapBesideM: Double? = null,
) {
    /** A fresh pipeline with these numbers. */
    fun positioner(): Positioner = Positioner(
        deadband = StationaryDeadband(enterSpeedMps = stillEnterMps, exitSpeedMps = stillExitMps, maxCreepM = stillMaxCreepM),
        snapper = RouteSnapper(
            toleranceBaseM = snapBaseM,
            tolerancePerAccuracy = snapPerAccuracy,
            minToleranceM = snapMinM,
            maxToleranceM = snapMaxM,
            reverseAfterM = reverseAfterM,
            besideM = snapBesideM,
        ),
        arbiter = HeadingArbiter(compassFirstBelowMps = compassFirstBelowMps),
    )

    companion object {
        /** A car or a two-wheeler: the pipeline's defaults. */
        val DRIVE = PositioningProfile(
            stillEnterMps = 1.0,
            stillExitMps = 1.8,
            stillMaxCreepM = Double.POSITIVE_INFINITY,
            compassFirstBelowMps = null,
            snapBaseM = 10.0,
            snapPerAccuracy = 2.0,
            snapMinM = 25.0,
            snapMaxM = 80.0,
            reverseAfterM = null,
            snapBesideM = RouteSnapper.BESIDE_M,
        )

        /** Guidance keeps a cyclist on the route within 30 m, 45 m moving along it (nav/OffRouteJudge). */
        val BIKE = DRIVE.copy(stillEnterMps = 0.7, stillExitMps = 1.3, stillMaxCreepM = 10.0, snapBesideM = 45.0)

        val WALK = PositioningProfile(
            stillEnterMps = 0.4,
            stillExitMps = 0.8,
            stillMaxCreepM = 5.0,
            compassFirstBelowMps = 2.5,
            snapBaseM = 5.0,
            snapPerAccuracy = 1.5,
            snapMinM = 15.0,
            snapMaxM = 40.0,
            reverseAfterM = 8.0,
        )

        /** Outside navigation (the blue dot): held only when clearly standing, as low as a walker's numbers. */
        val BROWSE = DRIVE.copy(stillEnterMps = 0.5, stillExitMps = 0.9, stillMaxCreepM = 8.0)

        fun of(mode: TravelMode): PositioningProfile = when (mode) {
            TravelMode.DRIVE, TravelMode.EV, TravelMode.TWO_WHEELER -> DRIVE
            TravelMode.BIKE -> BIKE
            TravelMode.WALK -> WALK
        }
    }
}
