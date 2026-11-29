package org.orbitmaps.app.packs

import org.orbitmaps.app.geo.LngLat
import java.text.Collator
import java.util.Locale

/**
 * Regions the world catalog has split into smaller ones (the Netherlands into
 * its twelve provinces, Mexico into its states): the manifest marks the old
 * region "superseded_by" its parts once every part is published
 * ([RegionPack.supersededBy]), and each part names the old region as its
 * "parent". Plain Kotlin, unit-tested; nothing here touches the network.
 *
 * The rules:
 *  - A superseded region is never offered for a new download or an update
 *    ([offered]; the catalogue, Near you, the map banner, the route sheet,
 *    [UpdateSummary] and [DownloadRequests] leave it out).
 *  - An installed copy keeps working and is never deleted by the app: Offline
 *    regions shows it as replaced, with Switch ([plan]) to download the parts
 *    the user picks, and offers to remove it only once the parts are installed
 *    and verified ([SwitchPlan.canRemoveOld]).
 *  - Where an old region and a part that replaces it both hold a point, the
 *    part is used ([prefer], [switchActive]): it is smaller and newer. The old
 *    region still serves everywhere no part on the phone covers.
 */
object Supersession {
    /** The regions that can be offered for download: every region not [RegionPack.superseded]. */
    fun offered(regions: List<RegionPack>): List<RegionPack> = regions.filter { !it.superseded }

    /**
     * True when [part] replaces [old]: [old]'s manifest entry lists it, or
     * [part]'s parent group is [old] or lies inside it ("netherlands" for
     * "netherlands-utrecht", as the pipeline derives the mark). The second
     * rule needs no manifest: installed copies written before the mark (or
     * read in Private mode, with no region list) still know their parts.
     */
    fun replaces(part: RegionPack, old: RegionPack): Boolean {
        if (part.id == old.id) return false
        if (part.id in old.supersededBy) return true
        val parent = part.parent ?: return false
        return parent == old.id || parent.startsWith(old.id + "-")
    }

    /** Ids of the regions of [regions] that another of [regions] replaces. */
    fun replacedAmong(regions: List<RegionPack>): Set<String> {
        if (regions.size < 2) return emptySet()
        return regions.filter { old -> regions.any { replaces(it, old) } }.mapTo(HashSet()) { it.id }
    }

    /**
     * [holding] (regions that all hold one point) best first: a region that
     * another of them replaces comes last, then the smallest box first (a
     * city before its province before its country).
     */
    fun prefer(holding: List<RegionPack>): List<RegionPack> {
        if (holding.size < 2) return holding
        val replaced = replacedAmong(holding)
        return holding.sortedWith(compareBy<RegionPack> { it.id in replaced }.thenBy { RegionSuggest.areaKm2(it) })
    }

    /**
     * Which installed region to make active at a position: [holding] are the
     * installed regions (with a map) that hold it. Null keeps [current]: it
     * still holds the position and no region of [holding] replaces it. Else
     * the best of [holding] ([prefer]), unless that is [current] already.
     */
    fun switchActive(current: RegionPack?, holding: List<RegionPack>): RegionPack? {
        if (holding.isEmpty()) return null
        val ranked = prefer(holding)
        if (current != null && holding.any { it.id == current.id } && holding.none { replaces(it, current) }) return null
        return ranked.first().takeIf { it.id != current?.id }
    }

    /**
     * What Switch offers for [installed], a region the manifest now marks
     * superseded: [marked] is its manifest entry (with [RegionPack.supersededBy]),
     * [remote] the manifest by id. Every part the manifest lists, with its
     * size; parts [onPhone] or [busy] (queued, running, checked, stopped
     * half-way) are shown but not offered again. A part is preselected when it
     * holds [here] (the GPS position) or one of [places] (saved places and
     * recents); with none of them inside a part nothing is preselected and
     * the user picks. [holds] is the region test (border when known, else box).
     */
    fun plan(
        installed: RegionPack,
        marked: RegionPack,
        remote: Map<String, RegionPack>,
        onPhone: Set<String>,
        busy: Set<String>,
        here: LngLat?,
        places: List<LngLat>,
        holds: (RegionPack, LngLat) -> Boolean = { r, p -> RegionLocator.boxContains(r.bbox, p.lon, p.lat) },
        locale: Locale = Locale.ENGLISH,
    ): SwitchPlan {
        val parts = marked.supersededBy.mapNotNull { remote[it] }.filter { it.id != installed.id }.map { r ->
            val reason = when {
                here != null && holds(r, here) -> SwitchPart.HERE
                places.any { holds(r, it) } -> SwitchPart.PLACES
                else -> null
            }
            SwitchPart(
                region = r,
                downloadBytes = r.downloadBytesFor(PackKind.DEFAULT),
                installedBytes = r.bytesFor(PackKind.DEFAULT),
                onPhone = r.id in onPhone,
                busy = r.id !in onPhone && r.id in busy,
                reason = reason,
            )
        }
        val collator = Collator.getInstance(locale).apply { strength = Collator.PRIMARY }
        val order = compareBy<SwitchPart>({ it.reason != SwitchPart.HERE }, { it.reason == null })
            .then { a, b -> collator.compare(a.region.name, b.region.name) }
        return SwitchPlan(installed, parts.sortedWith(order))
    }
}

/** A part of a split region, as Switch lists it. */
data class SwitchPart(
    val region: RegionPack,
    val downloadBytes: Long,
    val installedBytes: Long,
    /** Installed and verified. */
    val onPhone: Boolean,
    /** Queued, running, being checked, or a first download stopped half-way. */
    val busy: Boolean,
    /** Why it is preselected ([HERE], [PLACES]); null when it is not. */
    val reason: String?,
) {
    /** Can be ticked: not on the phone, not downloading. */
    val selectable: Boolean get() = !onPhone && !busy

    companion object {
        const val HERE = "You are here"
        const val PLACES = "Your places"
    }
}

/** Switch for one installed superseded region: its parts and what is already done. */
data class SwitchPlan(val old: RegionPack, val parts: List<SwitchPart>) {
    /** The parts ticked when the list opens (see [Supersession.plan]). */
    val preselected: Set<String> get() = parts.filter { it.selectable && it.reason != null }.mapTo(LinkedHashSet()) { it.region.id }

    /** The regions of [selected] that can be downloaded, in list order. */
    fun chosen(selected: Set<String>): List<RegionPack> = parts.filter { it.selectable && it.region.id in selected }.map { it.region }

    fun downloadBytes(selected: Set<String>): Long = parts.filter { it.selectable && it.region.id in selected }.sumOf { it.downloadBytes }

    fun installedBytes(selected: Set<String>): Long = parts.filter { it.selectable && it.region.id in selected }.sumOf { it.installedBytes }

    /** The parts installed and verified. */
    val onPhone: List<RegionPack> get() = parts.filter { it.onPhone }.map { it.region }

    /** Some part is still downloading or stopped half-way. */
    val busy: Boolean get() = parts.any { it.busy }

    /**
     * Removing the old region is offered once at least one part is installed
     * and verified and none is still downloading or half-done: what the user
     * chose to download is all in.
     */
    val canRemoveOld: Boolean get() = onPhone.isNotEmpty() && !busy

    /** Every part is on the phone: removing the old region loses nothing. */
    val complete: Boolean get() = parts.isNotEmpty() && parts.all { it.onPhone }
}
