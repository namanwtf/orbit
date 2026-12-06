package org.orbitmaps.app.location

/**
 * What the user allowed: nothing, only the approximate (coarse) location, or the
 * precise one. Orbit works from the GPS alone and needs the precise location to
 * show the position, drive or navigate; with only the approximate one it says so
 * in plain words where it matters instead of acting as if nothing was allowed.
 */
enum class LocationAccess {
    NONE,
    APPROXIMATE,
    PRECISE,
    ;

    companion object {
        fun of(fine: Boolean, coarse: Boolean): LocationAccess = when {
            fine -> PRECISE
            coarse -> APPROXIMATE
            else -> NONE
        }
    }
}

/** The plain words for each [LocationAccess] where the position is needed. Pure. */
object LocationAccessText {
    const val PRECISE_OFF = "Precise location is off. Turn it on to see where you are."
    const val PRECISE_OFF_NAVIGATE = "Precise location is off. Turn it on for turn-by-turn navigation."
    const val PRECISE_OFF_DRIVE = "Precise location is off. Turn it on to drive."
    const val PRECISE_OFF_BLOCKED = "Precise location is off. Turn it on in the phone's Settings, under Apps › Orbit › Permissions › Location."
    const val ALLOW_TO_NAVIGATE = "Allow location to navigate. Simulate shows the trip without it."
    const val ALLOW_TO_DRIVE = "Allow location to drive."

    /**
     * Ask for location before a trip or a drive starts (then start once it is allowed): a real one
     * (not [simulate]d) without the precise location. The simulator needs no position.
     */
    fun askFirst(simulate: Boolean, access: LocationAccess): Boolean = !simulate && access != LocationAccess.PRECISE

    /** Why a real trip cannot start, or null when it can. */
    fun navigate(access: LocationAccess): String? = when (access) {
        LocationAccess.PRECISE -> null
        LocationAccess.APPROXIMATE -> PRECISE_OFF_NAVIGATE
        LocationAccess.NONE -> ALLOW_TO_NAVIGATE
    }

    /** Why a free drive cannot start, or null when it can. */
    fun drive(access: LocationAccess): String? = when (access) {
        LocationAccess.PRECISE -> null
        LocationAccess.APPROXIMATE -> PRECISE_OFF_DRIVE
        LocationAccess.NONE -> ALLOW_TO_DRIVE
    }

    /** The system no longer asks: where to turn it on. */
    fun blocked(access: LocationAccess): String = if (access == LocationAccess.APPROXIMATE) PRECISE_OFF_BLOCKED else LocateFeedback.BLOCKED

    /** After the user answered the question with only the approximate location (null otherwise): said once, there. */
    fun answered(access: LocationAccess): String? = if (access == LocationAccess.APPROXIMATE) PRECISE_OFF else null

    /** The "Allow location" panel on the map. */
    fun panel(access: LocationAccess): String =
        if (access == LocationAccess.APPROXIMATE) PRECISE_OFF else "Allow location to see where you are. GPS only, never shared."
}
