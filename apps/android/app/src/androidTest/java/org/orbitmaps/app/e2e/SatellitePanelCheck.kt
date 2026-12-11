package org.orbitmaps.app.e2e

import android.graphics.Point
import android.graphics.Rect
import android.os.SystemClock
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.orbitmaps.app.ui.CloseCountdown
import org.orbitmaps.app.ui.GpsNote

/**
 * The satellite panel during a trip, as a person opens it: the turn card has
 * no satellite chip, so a tap on "Satellites" in the route overview (or on the
 * turn card's GPS line, shown only while the fix is poor or lost) must bring up
 * "Satellite positioning" on screen (title and its Close pill laid out and
 * visible), and a tap on Close must take it away again. Shared by the drive
 * test and the reroute scenario (guidance on GPS fixes, where the panel shows
 * the satellite table rather than the simulated drive's short note).
 *
 * The panel's Close pill counts down to closing it ([CloseCountdown]), and its
 * node goes stale when the panel closes, so each node is read once, right after
 * it is found ([read]), and the pill is tapped before the slow screenshot.
 */
object SatellitePanelCheck {
    /** What the overview's "Satellites" button and the card's GPS line say they do ([GpsNote.SHOW_PANEL]). */
    private const val OPEN = GpsNote.SHOW_PANEL
    /** The drive screen's overview button, and its description while the overview is open. */
    private const val OVERVIEW = "Route overview"
    private const val LEAVE_OVERVIEW = "Back to guidance"
    private const val CLOSE = "Close satellite positioning"
    private const val TITLE = "Satellite positioning"

    private class Entry(val desc: String, val center: Point)
    private class Title(val bounds: Rect, val panel: Rect?)

    /**
     * The way into the panel, tapped: the turn card's GPS line when it is up, else "Satellites" in
     * the route overview (the overview opened first). Null when neither is found; the overview is
     * then left again so the trip goes on as it was.
     */
    private fun open(): Entry? {
        val ui = Device.ui
        read(By.descContains(OPEN), 1_000) { Entry(it.contentDescription?.toString() ?: OPEN, it.visibleCenter) }?.let {
            ui.click(it.center.x, it.center.y)
            return it
        }
        val overview = read(By.desc(OVERVIEW), 10_000) { it.visibleCenter } ?: return null
        ui.click(overview.x, overview.y)
        val entry = read(By.descContains(OPEN), 5_000) { Entry("route overview: " + (it.contentDescription ?: OPEN), it.visibleCenter) }
        if (entry == null) {
            read(By.desc(LEAVE_OVERVIEW), 2_000) { it.visibleCenter }?.let { ui.click(it.x, it.y) }
            return null
        }
        ui.click(entry.center.x, entry.center.y)
        return entry
    }

    /**
     * Opens the panel from the route overview, checks it, closes it by its pill, then opens it again
     * for [shot] ("satellite-during-nav"). [what] names the trip in the report ("simulated drive", "guidance on GPS").
     */
    fun run(report: E2eReport, what: String, shot: (name: String, caption: String) -> Unit) {
        val ui = Device.ui
        val entry = open()
        report.check("ui", "a way into the satellite panel ($what)", entry != null, entry?.desc ?: "not found", "shown")
        if (entry == null) return
        report.metric("satellite_entry_${key(what)}", entry.desc)
        val close = read(By.desc(CLOSE), 5_000) { it.visibleBounds }
        val title = read(By.text(TITLE), 1_000) { Title(it.visibleBounds, it.parent?.parent?.visibleBounds) }
        val h = ui.displayHeight
        fun Rect.onScreen() = height() > 0 && top >= 0 && bottom <= h
        report.metric("satellite_panel_${key(what)}_bounds", title?.panel?.toShortString())
        report.check(
            "ui", "satellite panel opens from the route overview ($what)", close?.onScreen() == true && title?.bounds?.onScreen() == true,
            "title ${title?.bounds?.toShortString() ?: "not shown"}, close ${close?.toShortString() ?: "not shown"}",
            "\"$TITLE\" and its Close pill on screen",
        )
        if (close == null) {
            // Not on screen: leave the overview if it is still open, so the trip goes on as it was.
            read(By.desc(LEAVE_OVERVIEW), 2_000) { it.visibleCenter }?.let { ui.click(it.x, it.y) }
            return
        }
        // Closed by its pill straight away: the panel closes itself after
        // [CloseCountdown.SECONDS] untouched, and on a slow software renderer
        // the screenshot alone can take most of that.
        val closeAt = read(By.desc(CLOSE), 2_000) { it.visibleCenter }
        val gone = closeAt != null && run {
            ui.click(closeAt.x, closeAt.y)
            ui.wait(Until.gone(By.desc(CLOSE)), 5_000) == true
        }
        report.check("ui", "satellite panel closes by its Close pill ($what)", gone,
            if (closeAt == null) "Close gone before the tap" else if (gone) "closed" else "still open", "closed")
        if (!gone) return
        // Opened again for the screenshot, then left to its own countdown (or closed by the pill if still there).
        if (open() == null || read(By.desc(CLOSE), 5_000) { true } != true) {
            report.note("satellite panel ($what) not opened again for the screenshot")
            return
        }
        shot("satellite-during-nav", "Satellite panel opened from the route overview during $what")
        read(By.desc(CLOSE), 1_000) { it.visibleCenter }?.let { ui.click(it.x, it.y) }
        ui.wait(Until.gone(By.desc(CLOSE)), (CloseCountdown.SECONDS + 2) * 1_000L)
    }

    /** Finds [selector] within [timeoutMs] and reads it at once; null if not found (or stale every time). */
    private fun <T> read(selector: BySelector, timeoutMs: Long, value: (UiObject2) -> T): T? {
        val end = SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            val node = Device.find(selector, maxOf(0L, end - SystemClock.uptimeMillis())) ?: return null
            try {
                return value(node)
            } catch (_: StaleObjectException) {
                if (SystemClock.uptimeMillis() >= end) return null
            }
        }
    }

    private fun key(what: String) = what.replace(Regex("[^A-Za-z0-9]+"), "_").trim('_').lowercase()
}
