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

/**
 * The satellite panel during a trip, as a person opens it: a tap on the
 * satellite chip at the top right of the turn card must bring up "Satellite
 * positioning" on screen (title and its Close pill laid out and visible), and
 * a tap on Close must take it away again. Shared by the drive test and the
 * reroute scenario (guidance on GPS fixes, where the panel shows the
 * satellite table rather than the simulated drive's short note).
 *
 * The panel's Close pill counts down to closing it ([CloseCountdown]), and its
 * node goes stale when the panel closes, so each node is read once, right after
 * it is found ([read]), and the pill is tapped before the slow screenshot.
 */
object SatellitePanelCheck {
    /** The chip's description ends so while the panel is closed ([org.orbitmaps.app.ui.SatChipText]). */
    private const val CHIP_CLOSED = "Show satellite positioning"
    private const val CLOSE = "Close satellite positioning"
    private const val TITLE = "Satellite positioning"

    private class Chip(val desc: String, val center: Point)
    private class Title(val bounds: Rect, val panel: Rect?)

    /**
     * Taps the chip, checks the panel, closes it by its pill, then opens it again for [shot]
     * ("satellite-during-nav"). [what] names the trip in the report ("simulated drive", "guidance on GPS").
     */
    fun run(report: E2eReport, what: String, shot: (name: String, caption: String) -> Unit) {
        val ui = Device.ui
        val chip = read(By.descContains(CHIP_CLOSED), 10_000) { Chip(it.contentDescription, it.visibleCenter) }
        report.check("ui", "satellite chip on the turn card ($what)", chip != null, chip?.desc ?: "not found", "shown")
        if (chip == null) return
        report.metric("satellite_chip_${key(what)}", chip.desc)
        ui.click(chip.center.x, chip.center.y)
        // Generous finds: on the emulator's slowest frames the panel can take several seconds to draw after the
        // tap. A longer wait changes nothing that is judged — the panel must still appear — it only gives it time.
        val close = read(By.desc(CLOSE), 15_000) { it.visibleBounds }
        val title = read(By.text(TITLE), 5_000) { Title(it.visibleBounds, it.parent?.parent?.visibleBounds) }
        val h = ui.displayHeight
        fun Rect.onScreen() = height() > 0 && top >= 0 && bottom <= h
        report.metric("satellite_panel_${key(what)}_bounds", title?.panel?.toShortString())
        report.check(
            "ui", "satellite panel opens from the chip ($what)", close?.onScreen() == true && title?.bounds?.onScreen() == true,
            "title ${title?.bounds?.toShortString() ?: "not shown"}, close ${close?.toShortString() ?: "not shown"}",
            "\"$TITLE\" and its Close pill on screen",
        )
        if (close == null) {
            // Not on screen: tap the chip again so the trip goes on as it was.
            read(By.descContains("Hide satellite positioning"), 2_000) { it.visibleCenter }?.let { ui.click(it.x, it.y) }
            return
        }
        // Closed by its pill straight away: the panel closes itself after
        // [CloseCountdown.SECONDS] untouched, and on a slow software renderer
        // the screenshot alone can take most of that.
        val closeAt = read(By.desc(CLOSE), 8_000) { it.visibleCenter }
        val gone = closeAt != null && run {
            ui.click(closeAt.x, closeAt.y)
            ui.wait(Until.gone(By.desc(CLOSE)), 10_000) == true
        }
        report.check("ui", "satellite panel closes by its Close pill ($what)", gone,
            if (closeAt == null) "Close gone before the tap" else if (gone) "closed" else "still open", "closed")
        if (!gone) return
        // Opened again for the screenshot, then left to its own countdown (or closed by the pill if still there).
        val again = read(By.descContains(CHIP_CLOSED), 5_000) { it.visibleCenter }
        if (again == null || run { ui.click(again.x, again.y); read(By.desc(CLOSE), 5_000) { true } } != true) {
            report.note("satellite panel ($what) not opened again for the screenshot")
            return
        }
        shot("satellite-during-nav", "Satellite panel opened from the turn card's chip during $what")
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
