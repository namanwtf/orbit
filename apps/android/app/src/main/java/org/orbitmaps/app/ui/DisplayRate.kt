package org.orbitmaps.app.ui

import android.os.Build
import android.view.Display
import android.view.Window

/**
 * The display refresh rate Orbit asks for. On a 90, 120 or 144 Hz screen the
 * display refreshes that often while anything on it changes, however few
 * frames the app draws, and a refresh costs power whether it carries a new
 * frame or not. While a trip is guided (or a free drive runs) the map draws at
 * most 30 frames a second (map/FrameCap) and changes all the time, so the
 * screen would sit at its top rate for the whole drive for frames that do not
 * exist. There, and in battery saver, the window asks for the slowest mode of
 * the same resolution that still refreshes at least [HZ] times a second: every
 * 30 (20, 15) fps frame lands on a refresh, and touch and panels stay fluid.
 *
 * The ask is the window's preferred display mode (the same request a video
 * player makes; the system may still pick another mode, for instance while
 * the phone is hot or in its own power-save mode). Browsing outside battery
 * saver asks for nothing, so lists and the map keep the screen's full rate.
 */
object DisplayRate {
    /** The lowest refresh rate asked for: twice the drive screen's 30 fps frame cap. */
    const val HZ = 60f

    /** Refresh rates this close count as the same (displays report 59.94, 60.000004 and the like). */
    private const val SLACK_HZ = 0.5f

    /** A display mode as [Display.Mode] gives it. */
    data class Mode(val id: Int, val width: Int, val height: Int, val hz: Float)

    /** Whether the lower rate is wanted: guiding (arrival screen included), a free drive, or battery saver. */
    fun wanted(navigating: Boolean, freeDrive: Boolean, saver: Boolean): Boolean = navigating || freeDrive || saver

    /**
     * The mode id to ask for, or 0 for no preference: none [wanted], no [current] mode known, or no
     * mode of [current]'s resolution between [HZ] and the fastest one (a 60 Hz screen, or a screen
     * already held at its lowest rate by the phone's settings) — then asking would change nothing.
     */
    fun modeId(wanted: Boolean, modes: List<Mode>, current: Mode?): Int {
        if (!wanted || current == null) return 0
        val same = modes.filter { it.width == current.width && it.height == current.height }
        val top = same.maxOfOrNull { it.hz } ?: return 0
        val pick = same.filter { it.hz >= HZ - SLACK_HZ }.minByOrNull { it.hz } ?: return 0
        return if (pick.hz >= top - SLACK_HZ) 0 else pick.id
    }

    /**
     * Asks [window] on [display] for the lower rate, or for no preference, when that is not what
     * it asks for already (a change to the window's attributes is a relayout, so only on a change).
     */
    fun apply(window: Window, display: Display?, wanted: Boolean) {
        val modes = display?.supportedModes?.map { it.toMode() }.orEmpty()
        val id = modeId(wanted, modes, display?.mode?.toMode())
        val attrs = window.attributes
        if (attrs.preferredDisplayModeId == id) return
        attrs.preferredDisplayModeId = id
        window.attributes = attrs
    }

    /** The display [window] is on (the default display before Android 11). */
    @Suppress("DEPRECATION")
    fun displayOf(window: Window): Display? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) runCatching { window.context.display }.getOrNull() else window.windowManager.defaultDisplay

    private fun Display.Mode.toMode() = Mode(modeId, physicalWidth, physicalHeight, refreshRate)
}
