package org.orbitmaps.app.transit

import org.orbitmaps.app.format.Units
import org.orbitmaps.transit.PackTimeZoneException
import org.orbitmaps.transit.UnsupportedPackVersionException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs

/** The transit screen's words that depend on what happened, kept apart so they are unit-tested. */
object TransitText {
    /** The timetable file has a format this version of the app does not read yet. */
    const val NEEDS_APP_UPDATE = "These timetables need a newer version of Orbit. Update the app to use them."

    /** The timetable file is of an older format; the same file again would fail the same way. */
    const val NEEDS_PACK_UPDATE =
        "These timetables are in an older format that this version of Orbit cannot read. The region's timetables need an update; downloading the same file again will not help."

    /** The timetable file does not say which time zone its times are in. */
    const val NO_TIME_ZONE =
        "These timetables do not say which time zone their times are in, so their times cannot be shown correctly. The region's timetables need an update; downloading the same file again will not help."

    /** The decoded timetables do not fit in the memory the app may use. */
    const val TOO_LARGE = "This region's timetables are too large to open on this phone. Closing other apps may help; then open public transport again."

    /** "Try again" found the very file that could not be read on the pack server. */
    const val SAME_FILE = "The pack server still has the same timetable file, so downloading it again will not help. Check again later for an update of the region's timetables."

    /** These timetables use a time zone the phone's time-zone data does not have yet. */
    fun unknownZone(zone: String?): String =
        "These timetables use the time zone ${zone ?: "of the region"}, which this phone does not know yet. A system update of the phone may add it."

    /**
     * What the screen says when the timetable file could not be opened, and
     * which button it offers. Only failures that a new download can fix offer
     * one that leads to a download; the rest say what needs updating.
     */
    fun loadFailure(e: Throwable): PackState.Failed = when (e) {
        is OutOfMemoryError -> PackState.Failed(TOO_LARGE, FailAction.NONE)
        is UnsupportedPackVersionException ->
            if (e.newerThanReader) PackState.Failed(NEEDS_APP_UPDATE, FailAction.NONE) else PackState.Failed(NEEDS_PACK_UPDATE, FailAction.CHECK_FOR_UPDATE)
        is PackTimeZoneException ->
            if (e.unknownHere) PackState.Failed(unknownZone(e.zone), FailAction.NONE) else PackState.Failed(NO_TIME_ZONE, FailAction.CHECK_FOR_UPDATE)
        else -> PackState.Failed(TransitController.READ_FAILED, FailAction.TRY_AGAIN)
    }

    /**
     * Why there is no transit option, when the reason is that no stop is
     * within [reach] (e.g. "1 km") of the start or the destination; null when
     * stops were in reach on both sides (the timetables were searched).
     */
    fun noStopNear(stopNearStart: Boolean, stopNearDestination: Boolean, reach: String): String? = when {
        !stopNearStart && !stopNearDestination -> "No stop within $reach of the start or the destination."
        !stopNearStart -> "No stop within $reach of the start."
        !stopNearDestination -> "No stop within $reach of the destination."
        else -> null
    }

    /** "1 km", "0.6 mi": a walking reach as the user's units show it, without a needless ".0". */
    fun reach(units: Units, meters: Double): String = units.distance(meters).let { "${it.value.removeSuffix(".0")} ${it.unit}" }

    /**
     * The day marker after a clock time: "" on the same day as [referenceEpochSec]
     * in [zone], "+1" the next day (a journey after midnight), "-1" the day before.
     */
    fun dayMarker(epochSec: Long, referenceEpochSec: Long, zone: ZoneId): String {
        val days = ChronoUnit.DAYS.between(
            Instant.ofEpochSecond(referenceEpochSec).atZone(zone).toLocalDate(),
            Instant.ofEpochSecond(epochSec).atZone(zone).toLocalDate(),
        )
        return when {
            days == 0L -> ""
            days > 0 -> "+$days"
            else -> "$days"
        }
    }

    /** [clock]'s text for [epochSec] with its day marker: "00:05 +1". */
    fun time(epochSec: Long, referenceEpochSec: Long, zone: ZoneId, clock: (Long) -> String): String {
        val marker = dayMarker(epochSec, referenceEpochSec, zone)
        return if (marker.isEmpty()) clock(epochSec) else "${clock(epochSec)} $marker"
    }

    /**
     * The name of the region's zone to show next to its times when the phone
     * keeps another time at [atEpochSec] ("EAT", else "UTC+3", "UTC+5:30"); null
     * when both show the same clock time, so nothing needs saying.
     */
    fun zoneLabel(region: ZoneId, device: ZoneId, atEpochSec: Long): String? {
        val instant = Instant.ofEpochSecond(atEpochSec)
        val offset = region.rules.getOffset(instant)
        if (offset == device.rules.getOffset(instant)) return null
        val short = runCatching { DateTimeFormatter.ofPattern("zzz", Locale.ENGLISH).format(instant.atZone(region)) }.getOrNull()
        // Abbreviations only when they are letters ("CET", "EAT"); "GMT+03:00" and the like read better as a UTC offset.
        if (short != null && short.length in 2..5 && short.all { it in 'A'..'Z' } && short != "GMT" && short != "UTC") return short
        val total = offset.totalSeconds
        val h = abs(total) / 3600
        val m = abs(total) % 3600 / 60
        return when {
            total == 0 -> "UTC"
            m == 0 -> "UTC${if (total < 0) "-" else "+"}$h"
            else -> "UTC${if (total < 0) "-" else "+"}$h:${"%02d".format(Locale.ROOT, m)}"
        }
    }
}

/** What the screen offers after a failure. */
enum class FailAction {
    /** "Try again": ask the pack server again (it may offer a download). */
    TRY_AGAIN,

    /** "Check for an update": the same file would fail again, a newer one may not. */
    CHECK_FOR_UPDATE,

    /** Nothing in this screen helps (the app or the phone needs an update). */
    NONE,
}
