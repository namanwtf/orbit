package org.orbitmaps.app.ui.regions

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.packs.DownloadJob
import org.orbitmaps.app.packs.PackDownloads
import org.orbitmaps.app.packs.PackKind
import org.orbitmaps.app.packs.RegionLocator
import org.orbitmaps.app.packs.RegionPack
import org.orbitmaps.app.packs.RegionSuggest

/** Where the browse map came to rest: its centre and zoom. */
data class MapRest(val center: LngLat, val zoom: Double)

/** "Overijssel · 123 MB": the region under the map and what downloading it costs. */
data class BannerOffer(val region: RegionPack, val downloadBytes: Long) {
    val text: String get() = "${region.name} · ${PackDownloads.formatSize(downloadBytes)}"
}

/**
 * "Download this region?": the compact banner at the bottom of the browse
 * map when it rests over a region of the region list that is not on the
 * phone, as Organic Maps and OsmAnd offer it. Worked out on the phone from
 * the list already downloaded and the camera; nothing is sent. Plain Kotlin,
 * unit-tested.
 */
object RegionBanner {
    /** Closer than a whole country: from here on the view is about one region. */
    const val MIN_ZOOM = 8.0

    /** Why no banner shows, first match wins (the order of [decide]). */
    enum class Hidden {
        /** Guidance is running: nothing but the trip on screen. */
        NAVIGATING,

        /** A search, a place card, the route sheet or the first-start card holds the bottom of the screen. */
        PANEL_OPEN,

        /** The map has not come to rest yet. */
        NO_CAMERA,
        ZOOMED_OUT,

        /** No region of the list holds the map centre (open sea, or no list yet). */
        NO_REGION,

        /** A region on the phone already holds the map centre. */
        INSTALLED,

        /** The region is downloading, waiting for its checks, or half-downloaded. */
        DOWNLOADING,

        /** The user closed the banner for this region before. */
        DISMISSED,
    }

    sealed interface Decision {
        data class Show(val offer: BannerOffer) : Decision

        data class Hide(val reason: Hidden) : Decision
    }

    /**
     * The banner for the map resting at [rest]: the smallest region of
     * [locator] holding the map centre, unless one of the rules of [Hidden]
     * applies. [installed] are the regions on the phone (they may be missing
     * from the list), [busy] the ids of downloads that are queued, running,
     * being checked or stopped half-way, [dismissed] the ids the user closed
     * the banner for.
     */
    fun decide(
        rest: MapRest?,
        navigating: Boolean,
        panelOpen: Boolean,
        locator: RegionLocator,
        installed: List<RegionPack>,
        busy: Set<String>,
        dismissed: Set<String>,
    ): Decision {
        if (navigating) return Decision.Hide(Hidden.NAVIGATING)
        if (panelOpen) return Decision.Hide(Hidden.PANEL_OPEN)
        if (rest == null) return Decision.Hide(Hidden.NO_CAMERA)
        if (rest.zoom < MIN_ZOOM) return Decision.Hide(Hidden.ZOOMED_OUT)
        if (covered(rest.center, locator, installed)) return Decision.Hide(Hidden.INSTALLED)
        // A superseded region (split into smaller ones) is never offered: its part holding the centre is.
        // The smallest region whose border (or box) holds the centre; else the nearest downloadable
        // region whose box the centre is in or close to ([nearest]), so a city still gets its pack
        // where no border is drawn, where a hand-made region's border is tighter than the data its
        // pack holds (Noida is in Delhi NCR's box and pack but outside the Delhi NCT border), or
        // where only a region nearby covers it.
        val region = locator.at(rest.center).firstOrNull { !it.superseded }
            ?: boxCovering(rest.center, locator, installed)
            ?: return Decision.Hide(Hidden.NO_REGION)
        if (region.id in busy) return Decision.Hide(Hidden.DOWNLOADING)
        if (region.id in dismissed) return Decision.Hide(Hidden.DISMISSED)
        return Decision.Show(BannerOffer(region, region.downloadBytesFor(PackKind.DEFAULT)))
    }

    /** The offer of [decide], or null. */
    fun offer(
        rest: MapRest?,
        navigating: Boolean,
        panelOpen: Boolean,
        locator: RegionLocator,
        installed: List<RegionPack>,
        busy: Set<String>,
        dismissed: Set<String>,
    ): BannerOffer? = (decide(rest, navigating, panelOpen, locator, installed, busy, dismissed) as? Decision.Show)?.offer

    /**
     * The region to offer for the location at [p], or null when none should
     * be: the smallest non-superseded region of [locator] whose border (or
     * box) holds [p], else the nearest downloadable region whose box covers
     * [p] ([boxCovering], so Noida still gets Delhi NCR where a hand-made
     * border is tighter than the pack's data). Null when a region on the phone
     * already covers [p], when the offered region is downloading ([busy]) or
     * was dismissed, or when no region of the list holds it (open sea, or an
     * area only a superseded region once covered).
     *
     * This is the position-only core the browse banner ([decide], which also
     * reports why nothing shows) and the in-drive coverage card
     * ([org.orbitmaps.app.ui.regions.DriveCoverageHost]) share, so a point
     * resolves to the same region and size whether browsing or driving.
     */
    fun offerAt(
        p: LngLat,
        locator: RegionLocator,
        installed: List<RegionPack>,
        busy: Set<String>,
        dismissed: Set<String>,
    ): BannerOffer? {
        if (covered(p, locator, installed)) return null
        val region = locator.at(p).firstOrNull { !it.superseded }
            ?: boxCovering(p, locator, installed)
            ?: return null
        if (region.id in busy || region.id in dismissed) return null
        return BannerOffer(region, region.downloadBytesFor(PackKind.DEFAULT))
    }

    /**
     * Whether the banner would need the region list to decide: the map rests
     * close in, outside every region on the phone, and no list is loaded yet.
     * The list is not fetched for it (offline first): the region list built
     * into the app stands in until Offline regions is opened.
     */
    fun wantsRegionList(rest: MapRest?, navigating: Boolean, haveList: Boolean, installed: List<RegionPack>): Boolean =
        !haveList && !navigating && rest != null && rest.zoom >= MIN_ZOOM && installed.none { RegionLocator.boxContains(it.bbox, rest.center.lon, rest.center.lat) }

    /**
     * The ids [decide] and [RouteRegions.missing] count as downloading: jobs
     * still queued, running or waiting ([DownloadJob.pending]; a failed one
     * is offered again, its Download is the retry), regions waiting for their
     * storage and network checks, and first downloads stopped half-way.
     */
    fun busy(jobs: Collection<DownloadJob>, checking: Set<String>, incomplete: Collection<String>): Set<String> =
        jobs.filter { it.pending }.mapTo(LinkedHashSet()) { it.id } + checking + incomplete

    /** A region on the phone holds [p]: by its border where [locator] knows it, else by its box. */
    fun covered(p: LngLat, locator: RegionLocator, installed: List<RegionPack>): Boolean = installed.any { locator.holds(it, p) }

    /**
     * The region to offer when no border holds [p] but a region's box does:
     * the smallest non-superseded region of [locator], not already on the
     * phone, whose box contains [p]. This offers a city its covering pack
     * where the catalogue draws no border, or where a hand-made region's
     * border is tighter than the data its pack actually holds (Noida is in
     * Delhi NCR's box and pack but outside the Delhi NCT border). A point in
     * no region's box — open sea, or an area only a superseded region once
     * covered — is still offered nothing (its parts, when they exist, hold it
     * through [RegionLocator.at]; a mere neighbour is never offered in their
     * place).
     */
    fun boxCovering(p: LngLat, locator: RegionLocator, installed: List<RegionPack>): RegionPack? {
        val onPhone = installed.mapTo(HashSet()) { it.id }
        return locator.regions.asSequence()
            .filter { !it.superseded && it.id !in onPhone && it.contains(p.lon, p.lat) }
            .minByOrNull { RegionSuggest.areaKm2(it) }
    }
}

/**
 * Regions the user closed the banner for, remembered on the phone (their own
 * preferences file, like every setting). Kept to the [MAX] most recent, so
 * the file stays small however much of the world is browsed.
 *
 * Nothing is read when this is made: [load] reads the file (disk, so off the
 * main thread), and until then [ids] is null and the banner waits, so a
 * region closed before is never offered for a moment at start.
 */
class RegionBannerDismissals(private val read: () -> String?, private val write: (String) -> Unit) {
    private val lock = Any()
    private val _ids = MutableStateFlow<Set<String>?>(null)

    /** The closed regions, oldest first; null until [load] has read them. */
    val ids: StateFlow<Set<String>?> = _ids.asStateFlow()

    /** Reads the stored ids, once (later calls return at once). Disk I/O: call it off the main thread. */
    fun load() {
        if (_ids.value != null) return
        val stored = parse(read())
        synchronized(lock) {
            if (_ids.value == null) _ids.value = stored
        }
    }

    fun dismiss(id: String) {
        val next = synchronized(lock) {
            // Not read yet (the banner shows only once it is): what is stored is read first, so nothing is lost.
            val current = _ids.value ?: parse(read())
            if (id in current) {
                _ids.value = current
                return
            }
            (current.toList() + id).takeLast(MAX).also { _ids.value = LinkedHashSet(it) }
        }
        write(next.joinToString("\n"))
    }

    companion object {
        const val FILE = "orbit_region_banner"
        const val KEY = "dismissed"
        const val MAX = 200

        fun parse(raw: String?): Set<String> = LinkedHashSet(raw.orEmpty().split('\n').map(String::trim).filter(String::isNotEmpty).takeLast(MAX))

        @Volatile private var instance: RegionBannerDismissals? = null

        /** The app's instance. Touches no file: the preferences are opened by the first [load] (off the main thread). */
        fun get(context: Context): RegionBannerDismissals = instance ?: synchronized(this) {
            instance ?: run {
                val app = context.applicationContext
                val prefs by lazy { app.getSharedPreferences(FILE, Context.MODE_PRIVATE) }
                RegionBannerDismissals({ prefs.getString(KEY, null) }, { prefs.edit().putString(KEY, it).apply() })
            }.also { instance = it }
        }
    }
}
