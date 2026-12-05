package org.orbitmaps.app.location

/**
 * What "Show my position" says when there is no position to show, instead of
 * doing nothing. Pure.
 */
object LocateFeedback {
    const val BLOCKED = "Location is off for Orbit. Turn it on in the phone's Settings, under Apps › Orbit › Permissions."
    const val GPS_OFF = "Location is turned off on this phone. Turn it on to see where you are."
    const val SEARCHING = "Looking for your position. Outdoors with a clear view of the sky this takes a few seconds."

    /**
     * The message for a tap with no fix. Null when [hasPermission] is false and the system can still ask
     * ([canAsk]): the permission question itself is the answer then.
     */
    fun message(hasPermission: Boolean, canAsk: Boolean, gpsOn: Boolean): String? = when {
        !hasPermission -> if (canAsk) null else BLOCKED
        !gpsOn -> GPS_OFF
        else -> SEARCHING
    }
}
