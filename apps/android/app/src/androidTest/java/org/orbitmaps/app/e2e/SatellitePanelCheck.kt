package org.orbitmaps.app.e2e

import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until

/**
 * The satellite panel during a trip, as a person opens it: a tap on the
 * satellite chip at the top right of the turn card must bring up "Satellite
 * positioning" on screen (title and its Close pill laid out and visible), and
 * a tap on Close must take it away again. Shared by the drive test and the
 * reroute scenario (guidance on GPS fixes, where the panel shows the
 * satellite table rather than the simulated drive's short note).
 */
object SatellitePanelCheck {
    /** The chip's description ends so while the panel is closed ([org.orbitmaps.app.ui.SatChipText]). */
    private const val CHIP_CLOSED = "Show satellite positioning"
    private const val CLOSE = "Close satellite positioning"
    private const val TITLE = "Satellite positioning"

    /**
     * Taps the chip, checks the panel, takes [shot] ("satellite-during-nav") while it is open, then
     * closes it. [what] names the trip in the report ("simulated drive", "guidance on GPS").
     */
    fun run(report: E2eReport, what: String, shot: (name: String, caption: String) -> Unit) {
        val ui = Device.ui
        val chip = Device.find(By.descContains(CHIP_CLOSED), 10_000)
        report.check("ui", "satellite chip on the turn card ($what)", chip != null, chip?.contentDescription ?: "not found", "shown")
        if (chip == null) return
        report.metric("satellite_chip_${key(what)}", chip.contentDescription)
        val c = chip.visibleCenter
        ui.click(c.x, c.y)
        val close = Device.find(By.desc(CLOSE), 5_000)
        val title = ui.findObject(By.text(TITLE))
        val h = ui.displayHeight
        val closeOn = close?.visibleBounds?.let { it.height() > 0 && it.top >= 0 && it.bottom <= h }
        val titleOn = title?.visibleBounds?.let { it.height() > 0 && it.top >= 0 && it.bottom <= h }
        val panel = title?.parent?.parent?.visibleBounds
        report.metric("satellite_panel_${key(what)}_bounds", panel?.toShortString())
        report.check(
            "ui", "satellite panel opens from the chip ($what)", closeOn == true && titleOn == true,
            "title ${title?.visibleBounds?.toShortString() ?: "not shown"}, close ${close?.visibleBounds?.toShortString() ?: "not shown"}",
            "\"$TITLE\" and its Close pill on screen",
        )
        shot("satellite-during-nav", "Satellite panel opened from the turn card's chip during $what")
        if (close == null) {
            // Not on screen: tap the chip again so the trip goes on as it was.
            Device.find(By.descContains("Hide satellite positioning"), 2_000)?.let { ui.click(it.visibleCenter.x, it.visibleCenter.y) }
            return
        }
        // Found again after the screenshot: on a software renderer the shot takes seconds and the trip
        // rebuilds the panel's nodes meanwhile, so the Close found before it can be stale.
        val closeNow = Device.find(By.desc(CLOSE), 5_000)
        if (closeNow == null) {
            report.check("ui", "satellite panel closes by its Close pill ($what)", false, "Close not found after the screenshot", "closed")
            return
        }
        ui.click(closeNow.visibleCenter.x, closeNow.visibleCenter.y)
        val gone = ui.wait(Until.gone(By.desc(CLOSE)), 5_000) == true
        report.check("ui", "satellite panel closes by its Close pill ($what)", gone, if (gone) "closed" else "still open", "closed")
    }

    private fun key(what: String) = what.replace(Regex("[^A-Za-z0-9]+"), "_").trim('_').lowercase()
}
