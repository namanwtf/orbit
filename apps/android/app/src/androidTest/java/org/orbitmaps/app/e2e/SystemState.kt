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
}
