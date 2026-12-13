package org.orbitmaps.app.e2e

import android.graphics.Point
import android.graphics.Rect
import android.os.SystemClock
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.orbitmaps.app.ui.OnTheWay
import java.util.regex.Pattern

/**
 * The car parks near the destination on the final approach of the simulated drive, as a person sees
 * them: a suggestion on the way like the others (ui/OnTheWay), in the callout bottom-left above the
 * trip bar (not a card under the turn card); a tap on the car park opens the add-a-stop choice
 * (closed again with Cancel, so the trip goes on unchanged); its "+N" opens the list in place, and
 * Close folds it back into the callout.
 *
 * The car keeps driving meanwhile and may arrive at any point: from then on the arrival sheet lists
 * the car parks (the arrival step), so what was not reached is a note, never a pass. A destination
 * with no car park mapped near it is a note too.
 */
object ParkingCalloutCheck {
    private const val ARRIVED = "You have arrived"

    /** A car park's own button: its words end with or carry "from the destination", the card's start with the heading. */
    private val CAR_PARK = By.desc(Pattern.compile("^(?!${Pattern.quote(OnTheWay.PARKING_HEADING)}).*from the destination.*", Pattern.DOTALL))
    private val MORE = By.desc(Pattern.compile("Show \\d+ more suggestions?"))

    /** Waits for the callout until the car arrives (at most [timeoutMs]); [shot] takes "parking-callout" and "parking-list". */
    fun run(report: E2eReport, timeoutMs: Long, shot: (name: String, caption: String) -> Unit) {
        val ui = Device.ui
        fun arrived() = ui.findObject(By.text(ARRIVED)) != null
        var found: Rect? = null
        Device.waitFor(timeoutMs, 250) {
            if (arrived()) return@waitFor true
            found = read(By.descStartsWith(OnTheWay.PARKING_HEADING), 0) { it.visibleBounds }
            found != null
        }
        val bounds = found ?: run {
            report.note("parking callout: not seen before the arrival (no car park mapped near the destination, or the approach went by between looks)")
            return
        }
        val w = ui.displayWidth
        val h = ui.displayHeight
        report.metric("parking_callout_bounds", bounds.toShortString())
        report.check(
            "ui", "parking suggestion is the small callout bottom-left", bounds.left < w / 2 && bounds.centerY() > h / 2 && bounds.width() < w * 3 / 4,
            bounds.toShortString(), "left half, lower half, not full width", "screen ${w}x$h",
        )
        shot("parking-callout", "Final approach: the car parks near the destination as a suggestion on the way, the small callout bottom-left above the trip bar")

        // The car park itself: the same add-a-stop choice as a petrol station on the card. Cancelled, the trip stays as it was.
        val place = read(CAR_PARK, 2_000) { it.visibleCenter }
        if (place == null && arrived()) return report.note("parking callout: the car arrived before the car park was tapped")
        report.check("ui", "the car park on the callout is a button", place != null, if (place != null) "found" else "not found", "its own TalkBack item")
        if (place != null) {
            ui.click(place.x, place.y)
            val cancel = Device.find(By.text("Cancel"), 5_000)
            if (cancel == null && arrived()) return report.note("parking callout: the car arrived before the choice was checked")
            report.check("ui", "a tap on the car park opens the add-a-stop choice", cancel != null, if (cancel != null) "open" else "not shown", "the choice with Cancel")
            if (cancel != null) {
                runCatching { cancel.click() }
                ui.wait(Until.gone(By.text("Cancel")), 5_000)
            }
        }

        // "+N": the other car parks (and anything else on the way) in the list, opened in place.
        val more: Point? = read(MORE, 2_000) { it.visibleCenter }
        if (more == null) {
            if (arrived()) return report.note("parking list: the car arrived before the list was checked")
            return report.note("parking callout: one car park only, no \"+N\" list to open")
        }
        ui.click(more.x, more.y)
        val heading = Device.find(By.text(OnTheWay.PARKING_HEADING), 5_000)
        // The arrival sheet has the same heading over its own list: from then on that is what shows.
        if (arrived()) return report.note("parking list: the car arrived before the list was checked")
        report.check("ui", "\"+N\" opens the list in place", heading != null, if (heading != null) "open" else "not shown", "\"${OnTheWay.PARKING_HEADING}\" on screen")
        if (heading == null) return
        val rows = runCatching { ui.findObjects(CAR_PARK).size }.getOrDefault(0)
        report.metric("parking_list_rows", rows)
        report.check("ui", "the list shows the car parks", rows >= 2, rows, "≥ 2 rows (the card's and the \"+N\")")
        shot("parking-list", "The callout opened: every car park with its tags and distance to the destination, each a tap into the add-a-stop choice")

        val close = read(By.desc(OnTheWay.CLOSE), 3_000) { it.visibleCenter }
        if (close == null) {
            if (!arrived()) report.check("ui", "the list has a Close button", false, "not shown", "shown")
            return
        }
        ui.click(close.x, close.y)
        val back = Device.find(By.descStartsWith(OnTheWay.PARKING_HEADING), 5_000)
        if (back == null && arrived()) return report.note("parking list: the car arrived before the list closed")
        report.check("ui", "Close folds the list back into the callout", back != null, if (back != null) "callout" else "not shown", "the callout again")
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
}
