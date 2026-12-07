package org.orbitmaps.app.places

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * A pure, dependency-free reader of a place's OpenStreetMap `opening_hours`
 * string that answers one question: is the place open right now, and if not,
 * when does it next open. It is deliberately conservative — it models only the
 * common subset of the `opening_hours` grammar, and the moment it meets a
 * construct it cannot interpret with certainty it answers [Status.Unknown]
 * rather than guess. A wrong "open now" is worse than saying nothing, so
 * coverage is always traded for correctness.
 *
 * No Android or framework types are used, so the whole thing is unit-testable
 * on the host JVM with a fixed clock and zone. The caller supplies the instant
 * (epoch millis) and the [ZoneId] to read the hours in, so the result never
 * depends on the device's default zone.
 *
 * What is modelled:
 *  - `24/7` — always open.
 *  - Weekday selectors: single days (`Mo`), ranges including wrap-around
 *    (`Mo-Fr`, `Sa-Su`, `Fr-Mo`) and lists (`Mo,We,Fr`, `Mo-Fr,Su`).
 *  - A rule with no weekday selector applies to every day.
 *  - Time ranges, several per day and across midnight: `09:00-17:00`,
 *    `08:00-12:00,13:00-18:00`, `22:00-02:00` (spills into the next day).
 *  - Several rules separated by `;`, with later rules overriding earlier ones
 *    for the days they name (standard `opening_hours` override semantics).
 *  - `off` / `closed` on a day selector clears those days.
 *  - `PH off` / `PH closed` (public holidays closed): recognised and treated as
 *    carrying no weekly hours, so it never adds a wrong open time. Combined with
 *    an ordinary weekday rule, the weekday rule still answers.
 *
 * What yields [Status.Unknown] (not an exhaustive list — anything unmodelled
 * does): month/week/year/date selectors, `sunrise`/`sunset`, quoted comments,
 * `PH`/`SH` that would *add* hours, open-ended `open` with no times, a weekday
 * after a time inside one rule (a missing `;`), and any token that is neither a
 * recognised weekday, time range nor keyword.
 */
object OpeningHours {

    /** The computed at-a-glance status of a place for a given instant. */
    sealed interface Status {
        /** The place is open at the instant asked about. */
        data object Open : Status

        /**
         * The place is closed. [nextOpen] is the next instant it opens within
         * the coming seven days, in the supplied zone, or null when that cannot
         * be computed with certainty inside the modelled subset.
         */
        data class Closed(val nextOpen: ZonedDateTime?) : Status

        /** The hours string could not be read confidently; show nothing new. */
        data object Unknown : Status
    }

    /** Minutes since midnight: [start] in `[0,1440)`, [end] in `(start, start+1440]` (end > 1440 spills past midnight). */
    private data class Interval(val start: Int, val end: Int)

    private const val DAY = 24 * 60
    private const val WEEK = 7

    private val WEEKDAYS: Map<String, Int> = mapOf(
        "mo" to 0, "tu" to 1, "we" to 2, "th" to 3, "fr" to 4, "sa" to 5, "su" to 6,
    )

    /**
     * Reads [raw] and reports whether the place is open at [nowEpochMs] in [zone].
     * Returns [Status.Unknown] for an empty string or any construct outside the
     * modelled subset.
     */
    fun statusAt(raw: String, nowEpochMs: Long, zone: ZoneId): Status {
        val week = parse(raw) ?: return Status.Unknown
        if (week.all { it.isEmpty() }) return Status.Unknown

        val now = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowEpochMs), zone)
        val today = now.dayOfWeek.index()
        val minute = now.hour * 60 + now.minute

        // Open if a today interval covers this minute, or a previous-day interval spills into it.
        val openToday = week[today].any { minute >= it.start && minute < minOf(it.end, DAY) }
        val yesterday = (today + WEEK - 1) % WEEK
        val spillIn = week[yesterday].any { it.end > DAY && minute < it.end - DAY }
        if (openToday || spillIn) return Status.Open

        return Status.Closed(nextOpen(week, now))
    }

    /**
     * The next instant after [nowEpochMs] at which [raw] can change between open
     * and closed (an opening or a closing time), within the coming eight days, in
     * [zone]; null when the hours are unknown.
     */
    fun nextChange(raw: String, nowEpochMs: Long, zone: ZoneId): ZonedDateTime? {
        val week = parse(raw) ?: return null
        val now = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowEpochMs), zone)
        val base = now.toLocalDate()
        var best: ZonedDateTime? = null
        // From yesterday, for an interval that spills past midnight into today.
        for (offset in -1..WEEK) {
            val date = base.plusDays(offset.toLong())
            for (iv in week[date.dayOfWeek.index()]) {
                for (m in intArrayOf(iv.start, iv.end)) {
                    val at = ZonedDateTime.of(date.atStartOfDay().plusMinutes(m.toLong()), zone)
                    if (at.isAfter(now) && (best == null || at.isBefore(best))) best = at
                }
            }
        }
        return best
    }

    /** The earliest interval start strictly after [now] within the next seven days, or null if none. */
    private fun nextOpen(week: Array<List<Interval>>, now: ZonedDateTime): ZonedDateTime? {
        val base = now.toLocalDate()
        var best: ZonedDateTime? = null
        for (offset in 0..WEEK) {
            val date = base.plusDays(offset.toLong())
            val day = date.dayOfWeek.index()
            for (iv in week[day]) {
                val time = LocalTime.of(iv.start / 60, iv.start % 60)
                val candidate = ZonedDateTime.of(date, time, now.zone)
                if (candidate.isAfter(now) && (best == null || candidate.isBefore(best))) best = candidate
            }
        }
        return best
    }

    /**
     * Parses [raw] into open intervals per weekday (index 0 = Monday), applying
     * rules left to right with override semantics. Returns null the moment any
     * rule falls outside the modelled subset.
     */
    private fun parse(raw: String): Array<List<Interval>>? {
        val text = raw.trim()
        if (text.isEmpty()) return null

        val week = Array(WEEK) { mutableListOf<Interval>() }
        var sawWeekdayRule = false

        for (rawRule in text.split(';')) {
            // Collapse whitespace around commas so "Mo, We" and "08:00-12:00, 13:00-18:00" tokenise cleanly.
            val rule = rawRule.replace(Regex("\\s*,\\s*"), ",").trim().replace(Regex("\\s+"), " ")
            if (rule.isEmpty()) continue

            if (rule == "24/7") {
                val all = listOf(Interval(0, DAY))
                for (d in 0 until WEEK) week[d] = all.toMutableList()
                sawWeekdayRule = true
                continue
            }

            val days = mutableSetOf<Int>()
            var holiday = false
            var modifier: String? = null // "off" or "open"
            val intervals = mutableListOf<Interval>()

            for (token in rule.split(' ')) {
                when {
                    token.isEmpty() -> {}
                    token.equals("off", true) || token.equals("closed", true) -> modifier = "off"
                    token.equals("open", true) -> modifier = "open"
                    token.equals("PH", true) || token.equals("SH", true) -> holiday = true
                    else -> {
                        val wd = parseWeekdays(token)
                        val times = parseTimes(token)
                        when {
                            // A day after a time ("Mo-Fr 09:00-17:00 Sa 10:00-14:00", a missing ";"): which
                            // times belong to which days cannot be told, so the hours are unknown.
                            wd != null && intervals.isNotEmpty() -> return null
                            wd != null -> days.addAll(wd)
                            times != null -> intervals.addAll(times)
                            else -> return null // unrecognised token
                        }
                    }
                }
            }

            if (holiday) {
                // Only "PH off" / "PH closed" (and no added hours) is safe to ignore; anything
                // that would open on a holiday, or mixes a holiday with explicit hours, is unknown.
                if (modifier == "off" && intervals.isEmpty() && days.isEmpty()) continue
                return null
            }

            val target = if (days.isEmpty()) (0 until WEEK).toList() else days.toList()
            when {
                modifier == "off" -> {
                    for (d in target) week[d] = mutableListOf()
                    sawWeekdayRule = true
                }
                intervals.isNotEmpty() -> {
                    for (d in target) week[d] = intervals.toMutableList()
                    sawWeekdayRule = true
                }
                // A bare weekday, or "open" with no hours: hours are unknown.
                else -> return null
            }
        }

        if (!sawWeekdayRule) return null
        @Suppress("UNCHECKED_CAST")
        return week as Array<List<Interval>>
    }

    /** Parses a weekday token (`Mo`, `Mo-Fr`, `Mo,We,Fr`, `Fr-Mo`) to day indices, or null if it is not one. */
    private fun parseWeekdays(token: String): Set<Int>? {
        if (token.isEmpty()) return null
        val out = mutableSetOf<Int>()
        for (part in token.split(',')) {
            if ('-' in part) {
                val ends = part.split('-')
                if (ends.size != 2) return null
                val from = WEEKDAYS[ends[0].lowercase()] ?: return null
                val to = WEEKDAYS[ends[1].lowercase()] ?: return null
                var d = from
                while (true) {
                    out.add(d)
                    if (d == to) break
                    d = (d + 1) % WEEK
                }
            } else {
                out.add(WEEKDAYS[part.lowercase()] ?: return null)
            }
        }
        return out
    }

    /** Parses a time-range list (`09:00-17:00`, `08:00-12:00,13:00-18:00`) to intervals, or null if it is not one. */
    private fun parseTimes(token: String): List<Interval>? {
        if (':' !in token) return null
        val out = mutableListOf<Interval>()
        for (part in token.split(',')) {
            val range = part.split('-')
            if (range.size != 2) return null
            val start = minuteOfDay(range[0]) ?: return null
            val endRaw = minuteOfDay(range[1]) ?: return null
            if (start >= DAY) return null // a start of 24:00 cannot open anything
            val end = if (endRaw <= start) endRaw + DAY else endRaw // end <= start spills past midnight
            if (end == start) return null
            out.add(Interval(start, end))
        }
        return out
    }

    /** Parses `HH:MM` (minutes 0..59, hours 0..24; 24:00 allowed as an end) to minutes since midnight, or null. */
    private fun minuteOfDay(hhmm: String): Int? {
        val parts = hhmm.split(':')
        if (parts.size != 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        if (h < 0 || h > 24 || m < 0 || m > 59) return null
        if (h == 24 && m != 0) return null
        return h * 60 + m
    }

    /** Monday = 0 … Sunday = 6, to match the parsed week array. */
    private fun DayOfWeek.index(): Int = value - 1
}
