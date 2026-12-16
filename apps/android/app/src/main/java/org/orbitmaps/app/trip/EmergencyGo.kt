package org.orbitmaps.app.trip

/**
 * What "Go" on the emergency card does with the trip on screen, kept apart so it is unit-tested.
 * During a trip the help becomes the destination at once, on a new route from where the car is,
 * and the stops still ahead are dropped (help comes first); guidance never stops for it, and if no
 * route is found the trip goes on as it was and says so. During a free drive the drive ends and
 * the route to the help is shown to start, as from the map; after the arrival the finished trip
 * closes first. Otherwise the route preview opens, as before.
 */
object EmergencyGo {
    enum class Way {
        /** The trip goes on to the help instead (AppViewModel.goThereInstead without the stops). */
        NEW_DESTINATION,

        /** The free drive ends, then the route preview to the help. */
        END_FREE_DRIVE,

        /** The arrived trip is closed (Done), then the route preview to the help. */
        FINISH_ARRIVAL,

        /** The route preview to the help. */
        PREVIEW,
    }

    fun way(navigating: Boolean, arrived: Boolean, freeDrive: Boolean): Way = when {
        navigating && arrived -> Way.FINISH_ARRIVAL
        navigating -> Way.NEW_DESTINATION
        freeDrive -> Way.END_FREE_DRIVE
        else -> Way.PREVIEW
    }
}
