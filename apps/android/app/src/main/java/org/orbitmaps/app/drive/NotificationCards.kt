package org.orbitmaps.app.drive

import org.orbitmaps.app.format.Units
import org.orbitmaps.app.nav.SpeedLimit

/**
 * What the ongoing notification shows, as plain text: the turn card while
 * navigating (arrow icon beside it, drawn by the service) or the road and
 * limit in free drive. [shortCritical] is the few characters for the status-bar
 * chip of a promoted ongoing notification (Android 16+); [progress] the share
 * of the route driven (0-100), null where there is no route.
 */
data class NotificationCard(
    val title: String,
    val text: String,
    val subText: String? = null,
    val shortCritical: String? = null,
    val progress: Int? = null,
    /** What the large icon shows: a change always posts at once, a text change only after the throttle gap. */
    val iconKey: String = "",
    /** [text] is the trip's destination (the first card, the arrival): kept off a locked screen that hides private content. */
    val textNamesDestination: Boolean = false,
) {
    /** Everything the user can read: two cards with the same display need no new post. */
    val display: String get() = listOf(title, text, subText.orEmpty(), shortCritical.orEmpty(), progress?.toString().orEmpty()).joinToString("\u0001")

    /**
     * The card a locked phone shows when the user chose to hide private notification content:
     * the turn, the distance and the arrival time, but not where the trip goes. The same card
     * when it does not name the destination.
     */
    fun lockScreen(): NotificationCard = if (textNamesDestination && text.isNotEmpty()) copy(text = "", textNamesDestination = false) else this
}

object NotificationCards {
    /** Arrival text under this distance to the last maneuver. */
    const val ARRIVING_M = 30.0

    /**
     * The turn card: "400 m · Turn right" / "onto Main Street" / "12 km · Arrive 14:32".
     *
     * @param maneuverType OSRM type ("arrive" shows "Arriving" when close).
     * @param verb the maneuver's driver-facing verb (`Maneuver.verb()`).
     * @param target the second line (`Maneuver.target()`: "onto X" / "towards X" / the destination).
     * @param arriveAtMs wall-clock arrival time.
     * @param totalM the route's length when the trip began, for the progress; 0 when unknown.
     */
    fun turn(
        maneuverType: String,
        verb: String,
        iconKey: String,
        target: String,
        distanceToNextM: Double,
        remainingM: Double,
        arriveAtMs: Long,
        totalM: Double,
        units: Units,
    ): NotificationCard {
        val arriving = maneuverType == "arrive" && distanceToNextM < ARRIVING_M
        val next = units.distance(distanceToNextM)
        val title = if (arriving) "Arriving" else "$next · $verb"
        val trip = "${units.distance(remainingM)} · Arrive ${units.clock(arriveAtMs)}"
        val progress = if (totalM > 0) (((totalM - remainingM) / totalM) * 100).toInt().coerceIn(0, 100) else null
        return NotificationCard(
            title = title,
            text = target.trim(),
            subText = trip,
            shortCritical = if (arriving) null else next.toString(),
            progress = progress,
            iconKey = iconKey,
            // The arrival's second line is the destination's name (Maneuver.target).
            textNamesDestination = maneuverType == "arrive",
        )
    }

    /** The card before the first turn is known: "Navigating" and the destination's name. */
    fun starting(title: String, destination: String?): NotificationCard =
        NotificationCard(title, destination.orEmpty().trim(), textNamesDestination = true)

    /** Free drive: the road and the limit ("Main Street" / "Limit 50 km/h"). */
    fun freeDrive(road: String, limit: SpeedLimit?): NotificationCard {
        val name = road.trim()
        val lim = limit?.let { (if (it.inferred) "Limit about " else "Limit ") + "${it.value} ${it.unit}" }
        return NotificationCard(
            title = name.ifEmpty { "Free drive" },
            text = lim ?: if (name.isEmpty()) "Driving without a destination" else "No speed limit known",
            subText = if (name.isEmpty()) null else "Free drive",
            shortCritical = limit?.value?.toString(),
            iconKey = "free",
        )
    }
}

/**
 * Decides when the notification is posted again: only when what it shows
 * changed, and at most every [minGapMs] unless the large icon changed (a new
 * maneuver). The first card always posts. Not thread-safe: one collector.
 */
class NotificationThrottle(private val minGapMs: Long = MIN_GAP_MS) {
    private var shown: String? = null
    private var iconKey: String? = null
    private var postedAt = 0L

    fun reset() {
        shown = null
        iconKey = null
        postedAt = 0L
    }

    /** True when [card] should be posted at [nowMs]; remembers it then. */
    fun shouldPost(card: NotificationCard, nowMs: Long): Boolean {
        val changedIcon = card.iconKey != iconKey
        val changedText = card.display != shown
        if (shown == null || (changedIcon && changedText) || (changedText && nowMs - postedAt >= minGapMs)) {
            shown = card.display
            iconKey = card.iconKey
            postedAt = nowMs
            return true
        }
        return false
    }

    companion object {
        /** The distance countdown posts at most this often (docs/battery.md). */
        const val MIN_GAP_MS = 4_000L
    }
}
