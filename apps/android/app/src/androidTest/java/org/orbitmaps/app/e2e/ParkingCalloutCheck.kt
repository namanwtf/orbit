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
import org.orbitmaps.app.ui.RoadAhead
import java.util.regex.Pattern
import kotlin.math.abs

/**
 * The car parks near the destination on the final approach of the simulated drive, as a person sees
 * them: a suggestion on the way like the others (ui/OnTheWay), in the callout bottom-left above the
 * trip bar (not a card under the turn card). The drive is slowed to 1× before the approach
 * ([guardApproach], from the drive's start; [run] then sets the trip bar's button to 1× too), so every
 * part runs before the car arrives: the callout ("parking-callout"); its "+N" opening the list with
 * at least two car parks seen whole ("parking-list"), in place or, when the slot is crowded (the
 * junction view and the full speed column on this approach), as a sheet; and Close folding it back; then a tap on the car park
 * opening the add-a-stop choice, closed with Cancel so the trip goes on unchanged.
 *
 * The route and its map data are fixed (the test region, the destination's car parks): a callout
 * that never shows, a car that arrives first, or fewer than two car parks fail the run.
 */
object ParkingCalloutCheck {
    private const val ARRIVED = "You have arrived"

    /** The drive goes down to 1× this far from the destination, well before the car parks are suggested. */
    private const val SLOW_AT_M = RoadAhead.PARKING_APPROACH_M + 1_000.0

    /** From there at 1×, the car parks are on screen well within this (city speeds: about 2 minutes). */
    private const val APPROACH_MS = 300_000L

    /** A car park's own button: its words carry "from the destination"; the card's start with the heading. */
    private val CAR_PARK = By.desc(Pattern.compile("^(?!${Pattern.quote(OnTheWay.PARKING_HEADING)}).*from the destination.*", Pattern.DOTALL))
    private val MORE = By.desc(Pattern.compile("Show \\d+ more suggestions?"))

    /** The card: its words start "Parking near destination: …". */
    private val CARD = By.descStartsWith("${OnTheWay.PARKING_HEADING}:")

    /** The open list's heading: drawn in full or short ("Parking"), it says the full heading to TalkBack. */
    private val LIST_HEADING = By.desc(OnTheWay.PARKING_HEADING)

    /**
     * Waits (at most [timeoutMs]) until the car is [SLOW_AT_M] from the destination ([remainingM]), slows
     * the drive to 1×, then checks the callout, its list and its choice; [shot] takes the two frames.
     */
    fun run(report: E2eReport, timeoutMs: Long, remainingM: () -> Double?, shot: (name: String, caption: String) -> Unit) {
        val ui = Device.ui
        fun arrived() = ui.findObject(By.text(ARRIVED)) != null
        fun failArrived(what: String) = report.check("ui", "parking checks done before the arrival", false, "arrived before $what", "every parking check before the arrival")

        Device.waitFor(timeoutMs, 250) { arrived() || (remainingM()?.let { it <= SLOW_AT_M } == true) }
        report.metric("parking_slow_at_remaining_m", remainingM()?.toInt())
        if (arrived()) return failArrived("the drive was slowed for the final approach")
        val slowed = slowToOne()
        report.check("app", "drive slowed to 1× for the final approach", slowed, if (slowed) "1×" else "not slowed", "1×", "the trip bar's simulation speed button")

        var found: Rect? = null
        Device.waitFor(APPROACH_MS, 250) {
            if (arrived()) return@waitFor true
            found = read(CARD, 0) { it.visibleBounds }
            found != null
        }
        val bounds = found
        if (bounds == null) {
            if (arrived()) return failArrived("the parking suggestion showed")
            report.check("ui", "parking suggestion shown on the final approach", false, "not shown", "shown within ${APPROACH_MS / 1000} s at 1×")
            return
        }
        report.metric("parking_shown_at_remaining_m", remainingM()?.toInt())
        val w = ui.displayWidth
        val h = ui.displayHeight
        report.metric("parking_callout_bounds", bounds.toShortString())
        report.check(
            "ui", "parking suggestion is the small callout bottom-left", bounds.left < w / 2 && bounds.centerY() > h / 2 && bounds.width() < w * 3 / 4,
            bounds.toShortString(), "left half, lower half, not full width", "screen ${w}x$h",
        )
        shot("parking-callout", "Final approach: the car parks near the destination as a suggestion on the way, the small callout bottom-left above the trip bar")

        // "+N" first: the other car parks in the list, opened in place (or as a sheet when the slot is crowded).
        val more: Point? = read(MORE, 5_000) { it.visibleCenter }
        if (more == null && arrived()) return failArrived("\"+N\" was found")
        report.check("ui", "the parking callout has \"+N\" for the other car parks", more != null, if (more != null) "shown" else "not shown", "shown (the destination has several car parks)")
        if (more != null) {
            val opened = tapMore(more, ::arrived)
            report.metric("parking_more_taps", opened.taps.size)
            // The arrival sheet has the same heading over its own list.
            if (arrived()) return failArrived("the list was checked")
            val heading = opened.heading
            report.check("ui", "\"+N\" opens the list", heading != null, if (heading != null) "open" else "not shown", "\"${OnTheWay.PARKING_HEADING}\" on screen", opened.taps.joinToString("; "))
            if (heading != null) {
                // In place in the callout slot, or as a sheet over the map when the slot has no room for the
                // heading and two rows (the junction view and the full speed column on this approach): either
                // way at least two car parks must be seen whole.
                // The sheet slides up (220 ms) a frame after the list found no room in place: give it that long.
                Device.waitFor(5_000, 250) { wholeCarParks() >= 2 }
                val headingBounds = read(LIST_HEADING, 1_000) { it.visibleBounds }
                // The sheet ends with Continue, as the highway ahead's sheet does; the list in place has none.
                val sheet = ui.findObject(By.text("Continue")) != null
                report.metric("parking_list_mode", if (sheet) "sheet" else "in place")
                headingBounds?.let { report.metric("parking_list_heading_bounds", it.toShortString()) }
                val rows = wholeCarParks()
                report.metric("parking_list_rows", rows)
                report.check("ui", "the list shows the car parks", rows >= 2, rows, "≥ 2 car parks seen whole", if (sheet) "as a sheet" else "in place")
                shot("parking-list", "The callout opened: every car park with its tags and distance to the destination, each a tap into the add-a-stop choice (in place, or as a sheet when the slot is crowded)")
                val close = read(By.desc(OnTheWay.CLOSE), 3_000) { it.visibleCenter }
                if (close == null && arrived()) return failArrived("the list was closed")
                report.check("ui", "the list has a Close button", close != null, if (close != null) "shown" else "not shown", "shown")
                if (close != null) {
                    ui.click(close.x, close.y)
                    val back = Device.find(CARD, 5_000)
                    if (back == null && arrived()) return failArrived("the list closed")
                    report.check("ui", "Close folds the list back into the callout", back != null, if (back != null) "callout" else "not shown", "the callout again")
                }
            }
        }

        // Then the car park itself: the same add-a-stop choice as a petrol station on the card. Cancelled, the trip stays as it was.
        val place = read(CAR_PARK, 5_000) { it.visibleCenter }
        if (place == null && arrived()) return failArrived("the car park was tapped")
        report.check("ui", "the car park on the callout is a button", place != null, if (place != null) "found" else "not found", "its own TalkBack item")
        if (place == null) return
        ui.click(place.x, place.y)
        val cancel = Device.find(By.text("Cancel"), 5_000)
        if (cancel == null && arrived()) return failArrived("the choice was checked")
        report.check("ui", "a tap on the car park opens the add-a-stop choice", cancel != null, if (cancel != null) "open" else "not shown", "the choice with Cancel")
        if (cancel != null) {
            runCatching { cancel.click() }
            val gone = ui.wait(Until.gone(By.text("Cancel")), 5_000) == true
            report.check("ui", "Cancel closes the choice", gone, if (gone) "closed" else "still open", "closed")
        }
    }

    /**
     * From the start of the drive: once the car is [SLOW_AT_M] from the destination ([remainingM]), the
     * drive goes to 1× ([slow], the view model's own speed) at once, whatever check the test is on then,
     * so the car cannot reach the destination before [run]. Ends when [done] (arrived, guidance off).
     */
    fun guardApproach(remainingM: () -> Double?, done: () -> Boolean, slow: () -> Unit): Thread = Thread {
        while (!done()) {
            if (remainingM()?.let { it <= SLOW_AT_M } == true) {
                slow()
                return@Thread
            }
            Thread.sleep(250)
        }
    }.apply {
        isDaemon = true
        name = "parking-approach"
        start()
    }

    /** At most this many taps on "+N", each after the last one missed it ([MoreTap.missed]). */
    private const val MORE_TAPS = 3

    /** The list's heading after the taps on "+N" (null: no list), and what each tap found. */
    private class Opened(val heading: UiObject2?, val taps: List<String>)

    /**
     * Taps "+N" (read at [first]) and waits for the list's heading. The callout gives way on screen
     * when it has no room or the speed pill or a hazard note needs its place (ui/HudLayout: "the
     * callout waits"), and on this approach it comes and goes: the car parks are suggested from
     * 1 000 m, yet the callout was first on screen at 720 to 745 m in every run. A tap made after "+N"
     * was read can so land where the callout no longer is (jobs 151768555524 and 151804482376: no
     * list after the tap, the callout's car park found and tapped a moment later). So "+N" is read
     * again right after the tap: when it was no longer there ([MoreTap.missed]) and no list came, the
     * tap was not on it and it is tapped again once it is back. When it was still there, the app
     * ignored a tap on its "+N": no other tap, the check fails.
     */
    private fun tapMore(first: Point, arrived: () -> Boolean): Opened {
        val taps = mutableListOf<String>()
        var at: Point = first
        repeat(MORE_TAPS) { n ->
            Device.ui.click(at.x, at.y)
            val after: Point? = read(MORE, 0) { it.visibleCenter }
            val heading = Device.find(LIST_HEADING, 5_000)
            val where = "tap ${n + 1} at ${at.x},${at.y}"
            if (heading != null) {
                taps += "$where: list open"
                return Opened(heading, taps)
            }
            if (!MoreTap.missed(at, after)) {
                taps += "$where: \"+N\" still there right after it, no list"
                return Opened(null, taps)
            }
            taps += "$where: \"+N\" ${if (after == null) "gone" else "moved to ${after.x},${after.y}"} right after it, no list"
            if (arrived()) return Opened(null, taps)
            at = read(MORE, 10_000) { it.visibleCenter } ?: return Opened(null, taps + "\"+N\" not back within 10 s")
        }
        return Opened(null, taps)
    }

    /** Taps the trip bar's simulation speed button until it says 1× (4× → 1×, 2× → 4× → 1×). */
    /**
     * The car parks on screen whole (each row is at least a 48 dp button; one shown less than 40 dp tall
     * is cut off), counted once each by their words: behind the sheet the callout's own car park is
     * still on screen, the same words as the sheet's first row.
     */
    private fun wholeCarParks(): Int {
        val minPx = 40f * Device.instrumentation.targetContext.resources.displayMetrics.density
        return runCatching {
            Device.ui.findObjects(CAR_PARK).mapNotNull { o ->
                runCatching { if (o.visibleBounds.height() >= minPx) o.contentDescription else null }.getOrNull()
            }.toSet().size
        }.getOrDefault(0)
    }

    private fun slowToOne(): Boolean {
        val one = "Simulation speed 1 times"
        repeat(3) {
            val desc = read(By.descStartsWith("Simulation speed"), 5_000) { it.contentDescription } ?: return false
            if (desc == one) return true
            val at = read(By.descStartsWith("Simulation speed"), 1_000) { it.visibleCenter } ?: return false
            Device.ui.click(at.x, at.y)
            Device.waitFor(3_000, 250) { read(By.descStartsWith("Simulation speed"), 0) { it.contentDescription } != desc }
        }
        return read(By.descStartsWith("Simulation speed"), 1_000) { it.contentDescription } == one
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

/**
 * Whether a tap on the parking callout's "+N" missed it, from where "+N" was when tapped ([tapped],
 * its centre) and where it was read right after the tap ([after], null: not on screen). Only asked
 * when no list opened. Gone or moved: the callout gave way (or moved) under the finger, so the tap
 * was not on "+N". Still there: the tap was on it. Pure, tested by ParkingMoreTapTest.
 */
object MoreTap {
    /** A centre read again this close (px) is the same place: the bounds are whole pixels, rounded the same way. */
    const val SAME_PX = 2

    fun missed(tapped: Point, after: Point?): Boolean =
        after == null || abs(after.x - tapped.x) > SAME_PX || abs(after.y - tapped.y) > SAME_PX
}
