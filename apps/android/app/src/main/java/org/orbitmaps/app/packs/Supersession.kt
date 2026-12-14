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
 *
 * [switchActive] also keeps the active region off a state or country extract
 * where a region cut to its box holds the position ([RegionPack.fillsBox]):
 * the extract's box covers its neighbours, where it has no data.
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
     * another of them replaces comes last, then a region cut to its box
     * ([RegionPack.fillsBox]: its map has data at the point) before an
     * extract whose box only bounds it, then the smallest box first (a city
     * before its province before its country).
     */
    fun prefer(holding: List<RegionPack>): List<RegionPack> {
        if (holding.size < 2) return holding
        val replaced = replacedAmong(holding)
        return holding.sortedWith(compareBy<RegionPack>({ it.id in replaced }, { !it.fillsBox }, { RegionSuggest.areaKm2(it) }))
    }

    /**
     * Which installed region to make active at a position [at]: [holding] are
     * the installed regions (with a map) whose box holds it. Null keeps
     * [current]: it still holds the position, no region of [holding] replaces
     * it, and either it is cut to its box, or no region cut to its box holds
     * [at] by [ENTER_BOX_CUT_M] or more, or the user picked it ([chosen], see
     * below). Else the best of [holding] ([prefer]), unless that is [current]
     * already.
     *
     * A state's extract is cut to the state, not to its box: Haryana's box
     * holds Noida and East Delhi, where its map, places, road features and
     * timetables have nothing. With it active there, offline search, the
     * category chips, speed limits and cameras, free drive and transit read
     * Haryana's empty data while Delhi NCR, which has it, is on the phone. So
     * a region cut to its box that holds the position takes over, as the map
     * already draws it in full there (map/MapStacking.atCentre). Back outside
     * its box the state becomes active again (it is the only one holding the
     * position). [ENTER_BOX_CUT_M] keeps a position wandering along the box's
     * edge from switching to and fro: each switch reloads the road features.
     *
     * [chosen]: the user made [current] active ("Show on map" in Offline
     * regions). As before, it stays while its box holds the position (unless a
     * part replaces it); the switch to a region cut to its box waits until the
     * active region changes on its own. [at] null skips the edge margin.
     */
    fun switchActive(current: RegionPack?, holding: List<RegionPack>, at: LngLat? = null, chosen: Boolean = false): RegionPack? {
        if (holding.isEmpty()) return null
        if (current != null && holding.any { it.id == current.id } && holding.none { replaces(it, current) }) {
            if (chosen || current.fillsBox) return null
            val boxCut = holding.filter { it.fillsBox && (at == null || insideBy(it.bbox, at) >= ENTER_BOX_CUT_M) }
            if (boxCut.isEmpty()) return null
            return prefer(boxCut).first()
        }
        return prefer(holding).first().takeIf { it.id != current?.id }
    }

    /** How far inside its box a region cut to its box must hold the position to take over from an active extract (metres). */
    const val ENTER_BOX_CUT_M = 300.0

    /** Metres from [p] to the nearest edge of box [b] (west, south, east, north); 0 or less outside. Plain arithmetic, no polygon. */
    fun insideBy(b: List<Double>, p: LngLat): Double {
        // A box across the antimeridian (west > east): measured on its own side of it.
        val across = b[0] > b[2]
        val east = if (across) b[2] + 360 else b[2]
        val lon = if (across && p.lon < b[0]) p.lon + 360 else p.lon
        val dLon = minOf(lon - b[0], east - lon) * METRES_PER_DEGREE * Math.cos(Math.toRadians(p.lat))
        val dLat = minOf(p.lat - b[1], b[3] - p.lat) * METRES_PER_DEGREE
        return minOf(dLon, dLat)
    }

    private const val METRES_PER_DEGREE = 111_195.0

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
