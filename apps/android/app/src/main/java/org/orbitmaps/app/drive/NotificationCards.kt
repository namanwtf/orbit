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
    /**
     * Metres to the next maneuver, for the throttle's cadence only ([NotificationThrottle]): the
     * countdown refreshes quickly on the final approach to a turn and rarely on a long straight run
     * between turns. Not part of [display], so it never by itself triggers a new post. Null off a turn
     * card (free drive, rerouting, the starting card), which use the middle cadence.
     */
    val approachM: Double? = null,
    /**
     * What a locked phone shows instead when the user hides sensitive notification content: the card
     * without road names or the destination. Null when the card names neither (it is shown as it is).
     */
    val locked: NotificationCard? = null,
) {
    /** Everything the user can read: two cards with the same display need no new post. */
    val display: String get() = listOf(title, text, subText.orEmpty(), shortCritical.orEmpty(), progress?.toString().orEmpty()).joinToString("\u0001")

    /**
     * The card a locked phone shows when the user chose to hide sensitive notification content:
     * the turn, the distance and the arrival time while navigating, "Free drive" and the limit in
     * free drive, but no road name and not where the trip goes. The same card when it names neither.
     */
    fun lockScreen(): NotificationCard = locked ?: this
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
        val card = NotificationCard(
            title = title,
            text = target.trim(),
            subText = trip,
            shortCritical = if (arriving) null else next.toString(),
            progress = progress,
            iconKey = iconKey,
            approachM = distanceToNextM,
        )
        // The second line names a road ("onto Main Street") or, at the arrival, the destination: not on a locked screen.
        return if (card.text.isEmpty()) card else card.copy(locked = card.copy(text = ""))
    }

    /**
     * While rerouting: [line] ("Rerouting…", or that no route was found) and the destination's name,
     * with no turn, distance or arrival time: those were for the route the car has left. Its own
     * [NotificationCard.iconKey], so it posts at once, and so does the new route's first turn.
     */
    fun rerouting(line: String, destination: String?): NotificationCard {
        val card = NotificationCard(title = line, text = destination.orEmpty().trim(), iconKey = REROUTE_ICON)
        return if (card.text.isEmpty()) card else card.copy(locked = card.copy(text = ""))
    }

    /** [NotificationCard.iconKey] of the [rerouting] card (no maneuver arrow). */
    const val REROUTE_ICON = "reroute"

    /** The card before the first turn is known: "Navigating" and the destination's name. */
    fun starting(title: String, destination: String?): NotificationCard {
        val card = NotificationCard(title, destination.orEmpty().trim())
        return if (card.text.isEmpty()) card else card.copy(locked = NotificationCard(title, ""))
    }

    /** Free drive: the road and the limit ("Main Street" / "Limit 50 km/h"). */
    fun freeDrive(road: String, limit: SpeedLimit?): NotificationCard {
        val name = road.trim()
        val lim = limit?.let { (if (it.inferred) "Limit about " else "Limit ") + "${it.value} ${it.unit}" }
        val unnamed = NotificationCard(
            title = "Free drive",
            text = lim ?: "Driving without a destination",
            shortCritical = limit?.value?.toString(),
            iconKey = "free",
        )
        if (name.isEmpty()) return unnamed
        // The road the car is on is where the user is: on a locked screen, the card without it.
        return NotificationCard(
            title = name,
            text = lim ?: "No speed limit known",
            subText = "Free drive",
            shortCritical = limit?.value?.toString(),
            iconKey = "free",
            locked = unnamed,
        )
    }
}

/**
 * Decides when the notification is posted again: only when what it shows
 * changed, and no sooner than a gap that follows how near the next turn is,
 * unless the large icon changed (a new maneuver), which always posts at once.
 * The first card always posts. Not thread-safe: one collector.
 *
 * The gap is short on the final approach to a turn ([NEAR_M] or less, [nearGapMs])
 * so the lock-screen countdown stays accurate just where the driver needs it, the
 * middle [minGapMs] on the run-up to a turn, and long on a straight stretch far
 * from the next turn ([FAR_M] or more, [farGapMs]) to spare the battery when no
 * turn is near. A card off a turn ([NotificationCard.approachM] null: free drive,
 * rerouting, the starting card) uses the middle gap (docs/battery.md).
 */
class NotificationThrottle(
    private val minGapMs: Long = MIN_GAP_MS,
    private val nearGapMs: Long = NEAR_GAP_MS,
    private val farGapMs: Long = FAR_GAP_MS,
) {
    private var shown: String? = null
    private var iconKey: String? = null
    private var postedAt = 0L

    fun reset() {
        shown = null
        iconKey = null
        postedAt = 0L
    }

    /** The smallest gap before [card] may post again, by how near its next turn is. */
    fun gapFor(card: NotificationCard): Long {
        val m = card.approachM ?: return minGapMs
        return when {
            m <= NEAR_M -> nearGapMs
            m >= FAR_M -> farGapMs
            else -> minGapMs
        }
    }

    /** True when [card] should be posted at [nowMs]; remembers it then. */
    fun shouldPost(card: NotificationCard, nowMs: Long): Boolean {
        val changedIcon = card.iconKey != iconKey
        val changedText = card.display != shown
        if (shown == null || (changedIcon && changedText) || (changedText && nowMs - postedAt >= gapFor(card))) {
            shown = card.display
            iconKey = card.iconKey
            postedAt = nowMs
            return true
        }
        return false
    }

    companion object {
        /** The distance countdown posts at most this often on the run-up to a turn (docs/battery.md). */
        const val MIN_GAP_MS = 4_000L

        /** Within this many metres of the next turn the countdown posts at most every [NEAR_GAP_MS]. */
        const val NEAR_M = 150.0

        /** The quick final-approach gap: about the GPS fix rate, so the close countdown is not stale. */
        const val NEAR_GAP_MS = 1_000L

        /** From this many metres out the countdown posts at most every [FAR_GAP_MS] to spare the battery. */
        const val FAR_M = 2_000.0

        /** The lazy gap used far from any turn, where nothing the driver must act on is changing. */
        const val FAR_GAP_MS = 8_000L
    }
}
