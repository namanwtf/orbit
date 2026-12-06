package org.orbitmaps.app.ui

/**
 * When Orbit holds the screen on (`FLAG_KEEP_SCREEN_ON`): only while it guides.
 * The display is the biggest draw on a phone, so the flag is never left set on
 * a screen nobody needs to glance at.
 */
object ScreenOnPolicy {
    /**
     * A trip that is still guiding, or a free drive. Not on the arrival screen:
     * the trip is over, the arrival card stays until Done and the phone's own
     * screen timeout applies, so a phone left in the car mount after arriving
     * does not keep its screen lit until someone taps Done.
     */
    fun keepOn(navActive: Boolean, arrived: Boolean, freeDrive: Boolean): Boolean =
        (navActive && !arrived) || freeDrive
}
