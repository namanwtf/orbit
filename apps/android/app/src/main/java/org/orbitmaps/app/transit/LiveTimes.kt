package org.orbitmaps.app.transit

import org.json.JSONObject
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import kotlin.math.abs
import kotlin.math.roundToLong

/** How a ride is running against its scheduled time, once live data is folded in. */
enum class LiveKind {
    /** Running to the timetable (within [LiveTimes.ON_TIME_SLACK_SEC] of it). */
    ON_TIME,

    /** Running late. */
    LATE,

    /** Running ahead of the timetable. */
    EARLY,

    /** This trip has been cancelled. */
    CANCELLED,

    /** No live information for this ride (no match, or the feed has no real-time data for it). */
    UNKNOWN,
}

/**
 * A ride's live status: its kind, how far off the timetable it is ([delaySec],
 * signed — positive is late), and the real-time boarding time ([liveDepSec],
 * null when unknown or cancelled). [label] is the chip's words.
 */
data class LiveStatus(
    val kind: LiveKind,
    val delaySec: Long = 0,
    val liveDepSec: Long? = null,
) {
    /** Whole minutes of [delaySec], rounded to the nearest, at least one. */
    private val delayMin: Long get() = (abs(delaySec).toDouble() / 60.0).roundToLong().coerceAtLeast(1)

    /** "On time", "+3 min", "4 min early", "Cancelled"; "" when unknown (no chip is shown). */
    val label: String
        get() = when (kind) {
            LiveKind.ON_TIME -> "On time"
            LiveKind.LATE -> "+$delayMin min"
            LiveKind.EARLY -> "$delayMin min early"
            LiveKind.CANCELLED -> "Cancelled"
            LiveKind.UNKNOWN -> ""
        }

    /** True when there is something worth drawing (anything but [LiveKind.UNKNOWN]). */
    val known: Boolean get() = kind != LiveKind.UNKNOWN

    companion object {
        val UNKNOWN = LiveStatus(LiveKind.UNKNOWN)
    }
}

/**
 * One ride as a MOTIS/Transitous real-time plan reports it: its line, the stops
 * it runs between and both the scheduled and the live departure/arrival times
 * (epoch seconds). Walk legs are not kept — only rides carry live status.
 */
data class LiveRide(
    val line: String,
    val headsign: String,
    val fromName: String,
    val toName: String,
    val scheduledDepSec: Long,
    val scheduledArrSec: Long,
    val liveDepSec: Long,
    val liveArrSec: Long,
    val realTime: Boolean,
    val cancelled: Boolean,
) {
    /** How late the departure is against the schedule (seconds; negative is early). */
    val depDelaySec: Long get() = liveDepSec - scheduledDepSec
}

/**
 * The live result for one journey option: a [LiveStatus] for each of the
 * option's rides, in order, and whether any real-time data was found at all.
 * [fetchedAtSec] is when the data was retrieved (for "as of …" wording).
 */
data class LiveJourney(
    val statuses: List<LiveStatus>,
    val anyRealTime: Boolean,
    val fetchedAtSec: Long,
) {
    val rideCount: Int get() = statuses.size
}

/**
 * Pure parsing and merging for live transit times — no Android, no network, no
 * I/O, so every branch is unit-tested. A MOTIS/Transitous `/v5/plan` response
 * (the same shape apps/web/src/transit/motis.ts reads) is parsed into
 * [LiveRide]s, which are then matched onto the offline journey's scheduled
 * rides to produce a [LiveJourney]. With no live data the journey simply keeps
 * its scheduled times and every ride reads [LiveKind.UNKNOWN] — the schedule is
 * never hidden or replaced.
 */
object LiveTimes {
    /** A ride within this many seconds of the timetable counts as "on time". */
    const val ON_TIME_SLACK_SEC = 60L

    /** How far a live ride's scheduled departure may sit from the offline leg's for them to be the same ride. */
    const val MATCH_WINDOW_SEC = 45L * 60L

    /**
     * Every ride leg of a MOTIS `/v5/plan` response, across all of its
     * itineraries (the pool the merge draws candidates from). Walk legs are
     * dropped. A damaged document, or one with no itineraries, yields an empty
     * list rather than throwing.
     */
    fun parsePlanLegs(body: String): List<LiveRide> {
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return emptyList()
        val itineraries = root.optJSONArray("itineraries") ?: return emptyList()
        val out = ArrayList<LiveRide>()
        for (i in 0 until itineraries.length()) {
            val legs = itineraries.optJSONObject(i)?.optJSONArray("legs") ?: continue
            for (j in 0 until legs.length()) {
                val leg = legs.optJSONObject(j) ?: continue
                parseLeg(leg)?.let(out::add)
            }
        }
        return out
    }

    /** One MOTIS leg as a [LiveRide], or null for a walk leg or one without usable times. */
    fun parseLeg(leg: JSONObject): LiveRide? {
        val mode = leg.optString("mode")
        if (mode.isEmpty() || mode.equals("WALK", ignoreCase = true)) return null
        val from = leg.optJSONObject("from")
        val to = leg.optJSONObject("to")

        // Live (predicted) times, then scheduled; MOTIS versions differ, so several field names are tried.
        val liveDep = time(leg.optString("startTime")) ?: time(from?.optString("departure")) ?: return null
        val liveArr = time(leg.optString("endTime")) ?: time(to?.optString("arrival")) ?: return null
        val schedDep = time(leg.optString("scheduledStartTime"))
            ?: time(from?.optString("scheduledDeparture")) ?: liveDep
        val schedArr = time(leg.optString("scheduledEndTime"))
            ?: time(to?.optString("scheduledArrival")) ?: liveArr

        val line = leg.optString("displayName").ifBlank { leg.optString("routeShortName") }
        return LiveRide(
            line = line,
            headsign = leg.optString("headsign"),
            fromName = from?.optString("name").orEmpty(),
            toName = to?.optString("name").orEmpty(),
            scheduledDepSec = schedDep,
            scheduledArrSec = schedArr,
            liveDepSec = liveDep,
            liveArrSec = liveArr,
            realTime = leg.optBoolean("realTime", false),
            cancelled = leg.optBoolean("cancelled", false),
        )
    }

    /**
     * [option]'s rides with live status folded in, matched against [live] (the
     * rides parsed from a plan response). Each offline ride takes the live ride
     * of the same line whose scheduled departure is nearest (within
     * [MATCH_WINDOW_SEC]); each live ride is used at most once. Rides with no
     * match, and lines whose feed carries no real-time data, read
     * [LiveKind.UNKNOWN], so the scheduled time stands.
     */
    fun merge(option: TransitOption, live: List<LiveRide>, fetchedAtSec: Long): LiveJourney {
        val rides = option.rides
        val used = HashSet<Int>()
        val statuses = rides.map { ride ->
            val best = bestMatch(ride, live, used)
            if (best < 0) return@map LiveStatus.UNKNOWN
            used.add(best)
            statusFor(ride, live[best])
        }
        return LiveJourney(
            statuses = statuses,
            anyRealTime = statuses.any { it.known },
            fetchedAtSec = fetchedAtSec,
        )
    }

    /** The index in [live] of the ride best matching [ride], or -1 when none is close enough. */
    private fun bestMatch(ride: TransitLegUi.Ride, live: List<LiveRide>, used: Set<Int>): Int {
        val wantLine = normalize(ride.lineName)
        var best = -1
        var bestGap = Long.MAX_VALUE
        for (i in live.indices) {
            if (i in used) continue
            val cand = live[i]
            val candLine = normalize(cand.line)
            // Match on the line when both name it; otherwise fall back to the boarding stop's name.
            val same = if (wantLine.isNotEmpty() && candLine.isNotEmpty()) {
                wantLine == candLine
            } else {
                val a = normalize(ride.fromName)
                val b = normalize(cand.fromName)
                a.isNotEmpty() && a == b
            }
            if (!same) continue
            val gap = abs(cand.scheduledDepSec - ride.startEpochSec)
            if (gap <= MATCH_WINDOW_SEC && gap < bestGap) {
                bestGap = gap
                best = i
            }
        }
        return best
    }

    /** [ride]'s status given the matched live ride [cand]. */
    private fun statusFor(ride: TransitLegUi.Ride, cand: LiveRide): LiveStatus {
        if (cand.cancelled) return LiveStatus(LiveKind.CANCELLED)
        // The feed matched the trip but has no prediction for it: keep the schedule, show no chip.
        if (!cand.realTime) return LiveStatus.UNKNOWN
        val delay = cand.depDelaySec
        // Apply the live delay to the scheduled time the user already sees, so the clock stays consistent.
        val liveDep = ride.startEpochSec + delay
        val kind = when {
            delay >= ON_TIME_SLACK_SEC -> LiveKind.LATE
            delay <= -ON_TIME_SLACK_SEC -> LiveKind.EARLY
            else -> LiveKind.ON_TIME
        }
        return LiveStatus(kind, delay, liveDep)
    }

    /** Lower-case, trimmed, inner whitespace collapsed: for comparing line and stop names. */
    private fun normalize(s: String): String = s.trim().lowercase().replace(WHITESPACE, " ")

    private val WHITESPACE = Regex("\\s+")

    /**
     * An ISO-8601 instant ("2026-03-02T08:04:00+02:00", "…Z") as epoch seconds,
     * or null when [raw] is blank or unparseable. The offset is honoured, so a
     * time in any zone lands on the right instant.
     */
    fun time(raw: String?): Long? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return null
        return try {
            OffsetDateTime.parse(s).toEpochSecond()
        } catch (e: DateTimeParseException) {
            null
        }
    }
}
