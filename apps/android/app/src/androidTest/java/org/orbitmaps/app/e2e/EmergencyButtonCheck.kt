package org.orbitmaps.app.e2e

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.orbitmaps.app.ui.DriveButtonStack

/**
 * The drive screen's red Emergency button during a trip, as a person uses it: the button is on
 * screen at the top of the map buttons, at least 48 dp and red; a tap opens the emergency card
 * over the drive ("Call …" and "Close emergency" on screen), the trip goes on underneath (still
 * active, the distance left going down while the card is open), and Close takes the card away and
 * leaves the drive screen with its turn card. Screenshots: the drive screen with the button
 * ("drive-emergency-button") and the card over the drive ("emergency-over-drive").
 */
object EmergencyButtonCheck {
    private const val CLOSE = "Close emergency"

    /** The trip as the view model has it: active, arrived, the distance left (m). */
    class Trip(val active: Boolean, val arrived: Boolean, val remainingM: Double?)

    fun run(report: E2eReport, what: String, trip: () -> Trip, shot: (name: String, caption: String) -> Unit) {
        val ui = Device.ui
        val density = Device.instrumentation.targetContext.resources.displayMetrics.density
        val bounds = read(By.desc(DriveButtonStack.EMERGENCY), 10_000) { it.visibleBounds }
        val minPx = (48 * density).toInt() - 1
        report.check(
            "ui", "Emergency button on the drive screen ($what)", bounds != null && bounds.width() >= minPx && bounds.height() >= minPx,
            bounds?.toShortString() ?: "not found", "shown, ≥ 48 dp",
        )
        if (bounds == null) return
        // Above the other map buttons (it heads the column): nothing of Overview above it.
        val overview = read(By.desc("Route overview"), 2_000) { it.visibleBounds }
        report.check(
            "ui", "Emergency heads the map buttons ($what)", overview == null || bounds.bottom <= overview.top,
            "emergency ${bounds.toShortString()}, overview ${overview?.toShortString() ?: "not found"}", "above Route overview",
        )
        val red = redAt(bounds)
        report.check("ui", "Emergency button is red ($what)", red?.let { isRed(it) } == true, red?.let { "#%06X".format(it and 0xFFFFFF) } ?: "unread", "a red fill")
        shot("drive-emergency-button", "Drive screen during $what: the red Emergency button above the map buttons")

        val before = trip()
        ui.click(bounds.centerX(), bounds.centerY())
        val call = read(By.textStartsWith("Call "), 5_000) { it.visibleBounds } ?: read(By.descStartsWith("Call "), 1_000) { it.visibleBounds }
        val close = read(By.desc(CLOSE), 2_000) { it.visibleBounds }
        val h = ui.displayHeight
        fun Rect.onScreen() = height() > 0 && top >= 0 && bottom <= h
        report.check(
            "ui", "emergency card opens over the drive ($what)", call?.onScreen() == true && close?.onScreen() == true,
            "call ${call?.toShortString() ?: "not shown"}, close ${close?.toShortString() ?: "not shown"}", "\"Call …\" and Close on screen",
        )
        if (close == null) return
        shot("emergency-over-drive", "The emergency card opened from the drive screen during $what; the trip goes on underneath")
        // Guidance goes on while the card is open: the trip is still active and the car still moves.
        val moved = Device.waitFor(20_000, 500) {
            val now = trip()
            val a = before.remainingM
            val b = now.remainingM
            now.arrived || (now.active && a != null && b != null && b < a - 1.0)
        }
        val during = trip()
        report.check(
            "nav", "trip goes on under the emergency card ($what)", during.active && moved,
            "active ${during.active}, ${before.remainingM?.toInt()} m → ${during.remainingM?.toInt()} m left", "active, distance left going down",
        )
        val closeAt = read(By.desc(CLOSE), 2_000) { it.visibleCenter }
        val gone = closeAt != null && run {
            ui.click(closeAt.x, closeAt.y)
            ui.wait(Until.gone(By.desc(CLOSE)), 5_000) == true
        }
        report.check("ui", "emergency card closes by Close ($what)", gone, if (gone) "closed" else "still open", "closed")
        if (!gone) {
            ui.pressBack()
            ui.wait(Until.gone(By.desc(CLOSE)), 5_000)
        }
        val after = trip()
        val back = after.arrived || (after.active && Device.find(By.descStartsWith("In "), 5_000) != null && Device.find(By.desc(DriveButtonStack.EMERGENCY), 2_000) != null)
        report.check("nav", "guidance continues after the emergency card ($what)", after.active && back, "active ${after.active}, arrived ${after.arrived}", "the drive screen with its turn card")
    }

    /** The button's fill just inside its ring, above the beacon glyph; null when the screen cannot be read. */
    private fun redAt(b: Rect): Int? {
        val raw = Device.instrumentation.uiAutomation.takeScreenshot() ?: return null
        // Pixels cannot be read from a hardware bitmap.
        val shot = if (raw.config == Bitmap.Config.HARDWARE) raw.copy(Bitmap.Config.ARGB_8888, false).also { raw.recycle() } else raw
        return try {
            val x = b.centerX()
            val y = b.top + b.height() / 5
            if (x in 0 until shot.width && y in 0 until shot.height) shot.getPixel(x, y) else null
        } finally {
            shot.recycle()
        }
    }

    private fun isRed(c: Int): Boolean = Color.red(c) >= 150 && Color.green(c) <= 110 && Color.blue(c) <= 110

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
