package org.orbitmaps.app.theme

/**
 * When the day/night theme clock (sunrise and sunset, AppViewModel) runs:
 * only while someone can see the map, on screen or while guiding or driving
 * (the trip's notification and Picture-in-Picture follow the theme). In the
 * background and idle it does not wake the app at all. Pure.
 */
object ThemeClock {
    fun runs(foreground: Boolean, navigating: Boolean, freeDriving: Boolean): Boolean = foreground || navigating || freeDriving
}
