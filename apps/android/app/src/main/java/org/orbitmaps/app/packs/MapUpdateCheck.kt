package org.orbitmaps.app.packs

import java.security.MessageDigest
import java.util.Locale

/**
 * One installed region that has a newer pack on the server, and what the update would download: [files], the
 * changed or missing files as the server lists them now, and [downloadBytes] for them.
 */
data class MapUpdate(val region: RegionPack, val downloadBytes: Long, val files: Map<PackKind, PackFile> = emptyMap())

/**
 * The weekly "Check for map updates" rules, plain Kotlin and unit-tested. The check fetches nothing but the
 * regions list (packs.json, the same file the Offline regions screen loads) and compares it with the
 * installed packs on the phone; no region id, version or any other detail is sent. It never downloads a
 * pack: the notification only says that updates exist, and the update is started from Offline regions.
 */
object MapUpdateCheck {
    /** At most one check a week. */
    const val INTERVAL_MS = 7L * 24 * 60 * 60 * 1000

    /** A little under a week, so a job that fires a few hours early (the system batches them) still counts. */
    const val MIN_GAP_MS = INTERVAL_MS - 12L * 60 * 60 * 1000

    /** Due when the last check was long enough ago; a last check "in the future" (the clock was set back) is due. */
    fun due(nowMs: Long, lastCheckMs: Long): Boolean =
        lastCheckMs <= 0 || nowMs < lastCheckMs || nowMs - lastCheckMs >= MIN_GAP_MS

    /** Whether a check may go online at all: switched on, and never in Private mode. */
    fun mayCheck(enabled: Boolean, privateMode: Boolean): Boolean = org.orbitmaps.app.privacy.OnlinePolicy.allows(
        org.orbitmaps.app.privacy.OnlineService.MAP_UPDATE_CHECK,
        org.orbitmaps.app.privacy.OnlineSwitches(privateMode = privateMode, autoMapUpdateCheck = enabled),
    )

    /**
     * The installed regions the manifest has newer files for, in the order of [installed]. What counts is
     * what the Offline regions screen counts ([StorageCheck.filesToFetch]): a file whose hash differs, or
     * that is missing, for the kinds the region has (the default ones, plus terrain when installed). A
     * region the manifest no longer lists, or marks superseded (split into smaller regions: that is a
     * switch the user decides, [Supersession]), is not an update.
     */
    fun updates(installed: List<InstalledRegion>, manifest: PackManifest): List<MapUpdate> {
        val remote = manifest.regions.associateBy { it.id }
        return installed.filter { it.complete }.mapNotNull { i ->
            val r = remote[i.pack.id]?.takeIf { !it.superseded } ?: return@mapNotNull null
            val files = StorageCheck.filesToFetch(r, kinds(i), i)
            if (files.isEmpty()) null else MapUpdate(r, files.values.sumOf { it.downloadBytes }, files)
        }
    }

    /**
     * The kinds an update of a region fetches (and a Download of it, when it is stored): the default ones,
     * plus terrain when the phone has it. The notification, the sizes on Offline regions and the queued
     * update all count with it, so they agree.
     */
    fun kinds(stored: InstalledRegion?): Set<PackKind> =
        PackKind.DEFAULT + stored?.pack?.files?.keys.orEmpty().filter { it in PackKind.TERRAIN_SET }

    /** "Map updates available for Delhi NCR (12 MB)"; several regions are counted by name up to two, then by number. */
    fun notificationText(updates: List<MapUpdate>, format: (Long) -> String = ::megabytes): String {
        val size = format(updates.sumOf { it.downloadBytes })
        val names = updates.map { it.region.name }
        val who = when {
            names.size <= 2 -> names.joinToString(" and ")
            else -> "${names.size} regions"
        }
        return "Map updates available for $who ($size)"
    }

    fun megabytes(bytes: Long): String = "${((bytes + 500_000) / 1_000_000).coerceAtLeast(1)} MB"

    /**
     * Identifies this set of updates by what would be downloaded (each region's changed files and their
     * sha256), so the same ones are not announced again next week. Not by the region's version: that is the
     * date of its OpenStreetMap data, and a region republished from the same data (new search places, a fixed
     * routing file) keeps it, so an update announced once under that version would never be announced again.
     * A SHA-256 of the list, so the stored value stays short however many regions are installed.
     */
    fun fingerprint(updates: List<MapUpdate>): String {
        val text = updates.sortedBy { it.region.id }.joinToString("\n") { u ->
            u.region.id + ":" + u.files.entries.sortedBy { it.key.key }.joinToString(",") { (kind, f) -> "${kind.key}=${f.sha256}" }
        }
        return MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    /**
     * The fingerprint as versions up to 1.1.13 stored it: the regions' "id:version" list. Still stored on a
     * phone that upgraded after an announcement; the same updates are then not announced a second time.
     */
    fun legacyFingerprint(updates: List<MapUpdate>): String =
        updates.sortedBy { it.region.id }.joinToString(",") { "${it.region.id}:${it.region.version}" }

    /** Notify when there are updates that were not announced yet (by either fingerprint). */
    fun shouldNotify(updates: List<MapUpdate>, lastFingerprint: String?): Boolean =
        updates.isNotEmpty() && fingerprint(updates) != lastFingerprint && legacyFingerprint(updates) != lastFingerprint

    /**
     * What to keep stored after a check that did not notify: an old "id:version" fingerprint of these same
     * updates becomes the current one, so a later republish under the same version is still news.
     */
    fun migrated(updates: List<MapUpdate>, lastFingerprint: String?): String? =
        if (updates.isNotEmpty() && lastFingerprint == legacyFingerprint(updates)) fingerprint(updates) else lastFingerprint
}

/** A pack's version (YYYYMMDD, the date of its OpenStreetMap data) shown as a date. */
object PackDate {
    private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    /** "20261202" gives "2 Dec 2026"; anything that is not a date gives null. */
    fun format(version: String): String? {
        if (!Regex("[0-9]{8}").matches(version)) return null
        val y = version.substring(0, 4).toInt()
        val m = version.substring(4, 6).toInt()
        val d = version.substring(6, 8).toInt()
        if (m !in 1..12 || d !in 1..daysIn(y, m)) return null
        return String.format(Locale.ROOT, "%d %s %d", d, MONTHS[m - 1], y)
    }

    /** "Map data from 2 Dec 2026", or the raw version when it is not a date. */
    fun line(version: String): String = format(version)?.let { "Map data from $it" } ?: "Version $version"

    private fun daysIn(y: Int, m: Int): Int = when (m) {
        2 -> if (y % 4 == 0 && (y % 100 != 0 || y % 400 == 0)) 29 else 28
        4, 6, 9, 11 -> 30
        else -> 31
    }
}

/**
 * The line under an installed region on Offline regions that says what an update brings (the size follows it).
 * A later OpenStreetMap date is "Newer data (6 Dec 2026)". A region republished from the same data keeps its
 * version (the data date), and "Newer data" with the date already installed reads like no change at all, so it
 * says what changed instead, with the day it was built when the manifest has one ([RegionPack.builtAt]):
 * "Updated place search (built 6 Dec 2026)".
 */
object UpdateNote {
    fun line(installed: RegionPack, remote: RegionPack, changed: Set<PackKind>): String {
        if (newerData(installed.version, remote.version)) return "Newer data (${PackDate.format(remote.version) ?: remote.version})"
        val labels = changed.sortedBy { it.ordinal }.map(::label).distinct()
        val what = when (labels.size) {
            1 -> labels[0]
            2 -> "${labels[0]} and ${labels[1]}"
            else -> "region data"
        }
        return "Updated $what" + (remote.builtDate?.let { " (built $it)" } ?: "")
    }

    /**
     * A later data date; for versions that are not dates (test builds), any other version. A blank
     * remote version (the built-in region index has none) says nothing about the data: not newer.
     */
    internal fun newerData(installed: String, remote: String): Boolean {
        if (remote.isBlank() || remote == installed) return false
        val dates = PackDate.format(installed) != null && PackDate.format(remote) != null
        return !dates || remote > installed
    }

    private fun label(kind: PackKind): String = when (kind) {
        PackKind.MAP -> "map"
        PackKind.SEARCH, PackKind.SEARCH_INDEX -> "place search"
        PackKind.FEATURES -> "road features"
        PackKind.ROUTING -> "routing"
        PackKind.TERRAIN, PackKind.CONTOURS -> "terrain"
    }
}
