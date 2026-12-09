package org.orbitmaps.app.e2e

/**
 * What the system holds on the app's behalf, read from dumpsys. Parsing is
 * tolerant of format changes between Android versions: it only looks for the
 * app's uid or package name inside the relevant section.
 */
object SystemState {
    /** Lines of `dumpsys power`'s "Wake Locks" section held by [uid] (directly or through a WorkSource). */
    fun wakeLocks(dumpsysPower: String, uid: Int): List<String> {
        val lines = dumpsysPower.lines()
        val start = lines.indexOfFirst { it.trim().startsWith("Wake Locks:") }
        if (start < 0) return emptyList()
        val held = ArrayList<String>()
        val uidRe = Regex("""(?<![0-9])$uid(?![0-9])""")
        for (line in lines.drop(start + 1)) {
            if (line.isBlank() || !line.startsWith(" ")) break
            if (uidRe.containsMatchIn(line)) held.add(line.trim())
        }
        return held
    }

    /** True when `dumpsys power` has a Wake Locks section at all (so an empty result means something). */
    fun hasWakeLockSection(dumpsysPower: String): Boolean = dumpsysPower.lines().any { it.trim().startsWith("Wake Locks:") }

    /** Pending alarms set by [pkg] (`Alarm{… <pkg>}` entries of `dumpsys alarm`). */
    fun pendingAlarms(dumpsysAlarm: String, pkg: String): List<String> {
        val re = Regex("""Alarm\{[^}]*\s${Regex.escape(pkg)}\}""")
        return dumpsysAlarm.lines().filter { re.containsMatchIn(it) }.map { it.trim() }
    }

    /** True when `dumpsys activity services <component>` lists a running ServiceRecord. */
    fun serviceRunning(dumpsysServices: String): Boolean = dumpsysServices.contains("ServiceRecord{")

    /** Lines of `dumpsys location` that mention [pkg] next to a request (informational; formats vary). */
    fun locationRequests(dumpsysLocation: String, pkg: String): List<String> =
        dumpsysLocation.lines().filter { it.contains(pkg) && (it.contains("Request[") || it.contains("request", ignoreCase = true)) }
            .map { it.trim() }

    /**
     * The intervals (ms) of the location requests [pkg] has registered now, from the lines of
     * `dumpsys location` naming it: a registration prints its request as `Request[@+5s0ms …]`
     * (LocationRequest.toString, the interval in TimeUtils.formatDuration's form). Passive
     * requests (`Request[PASSIVE …]`) carry no interval and are left out, and so is the provider's merged
     * request (`ProviderRequest[…]`, every app's together, naming the app in its WorkSource). So are
     * the lines of the event log (`+registration … -> Request[…]`): the system keeps those after a
     * request has ended, from earlier app processes too.
     */
    fun locationIntervalsMs(dumpsysLocation: String, pkg: String): List<Long> =
        currentRequestLines(dumpsysLocation, pkg).flatMap { line ->
            Regex("""(?<![A-Za-z])Request\[@\+?((?:\d+(?:ms|d|h|m|s))+)""").findAll(line).mapNotNull { durationMs(it.groupValues[1]) }.toList()
        }

    /** The lines [locationIntervalsMs] reads: [pkg]'s live registrations, not the event log's history. */
    fun currentRequestLines(dumpsysLocation: String, pkg: String): List<String> =
        dumpsysLocation.lines().filter { it.contains(pkg) && it.contains("Request[") && !it.contains("registration") && !it.contains("->") }.map { it.trim() }

    /** "5s0ms", "1m0s0ms", "500ms" (TimeUtils.formatDuration without its sign) in milliseconds, or null. */
    fun durationMs(text: String): Long? {
        val parts = Regex("""(\d+)(ms|d|h|m|s)""").findAll(text).toList()
        if (parts.isEmpty() || parts.sumOf { it.value.length } != text.length) return null
        return parts.sumOf { p ->
            val n = p.groupValues[1].toLong()
            when (p.groupValues[2]) {
                "d" -> n * 86_400_000L
                "h" -> n * 3_600_000L
                "m" -> n * 60_000L
                "s" -> n * 1_000L
                else -> n
            }
        }
    }
}
