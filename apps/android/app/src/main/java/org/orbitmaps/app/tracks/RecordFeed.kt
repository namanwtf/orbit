package org.orbitmaps.app.tracks

/**
 * Which shown positions go into a recording. The map's position comes from
 * the GPS (browsing, free drive, guidance) or from the route simulator; only
 * real fixes are recorded, so a simulated drive never ends up in a track. A
 * simulated position is built with [SIMULATED_PROVIDER]; the view model also
 * says whether a simulation is running now ([simulating]), in case a late
 * position reaches the recorder after the simulation ended or before it began.
 * A position the browse map took from a fix the phone already had (another
 * app's, heard passively, or the last-known cache: [CACHED_PROVIDER]) is not
 * recorded either: it may be coarse or old, and a track is the GPS's.
 */
object RecordFeed {
    /** The provider name of a shown position built from the route simulator. */
    const val SIMULATED_PROVIDER = "orbit-simulated"

    /** The provider name of a shown position built from a real fix. */
    const val PROVIDER = "orbit"

    /** The provider name of a shown position built from a passive or cached fix, not the GPS stream. */
    const val CACHED_PROVIDER = "orbit-cached"

    /** The provider name for a shown position. */
    fun provider(simulated: Boolean): String = if (simulated) SIMULATED_PROVIDER else PROVIDER

    /**
     * The point to record for a shown position, or null when it must not be recorded (simulated).
     * The elevation is the fix's altitude when it has one.
     */
    fun point(
        lat: Double,
        lon: Double,
        hasAltitude: Boolean,
        altitudeM: Double,
        timeMs: Long,
        provider: String?,
        simulating: Boolean,
    ): TrackPoint? {
        if (simulating || provider == SIMULATED_PROVIDER || provider == CACHED_PROVIDER) return null
        val ele = altitudeM.takeIf { hasAltitude && it.isFinite() }
        return TrackPoint(lat, lon, ele, timeMs.takeIf { it > 0L })
    }
}
