package org.orbitmaps.app.ui.regions

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.packs.PackDownloads
import org.orbitmaps.app.packs.PackKind
import org.orbitmaps.app.packs.RegionLocator
import org.orbitmaps.app.packs.RegionPack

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
        val region = locator.at(rest.center).firstOrNull() ?: return Decision.Hide(Hidden.NO_REGION)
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
     * Whether the banner would need the region list to decide: the map rests
     * close in, outside every region on the phone, and no list is loaded yet.
     * Outside Private mode the app then loads the list once (the same file
     * for everyone; the position is not sent).
     */
    fun wantsRegionList(rest: MapRest?, navigating: Boolean, haveList: Boolean, installed: List<RegionPack>): Boolean =
        !haveList && !navigating && rest != null && rest.zoom >= MIN_ZOOM && installed.none { RegionLocator.boxContains(it.bbox, rest.center.lon, rest.center.lat) }

    /** A region on the phone holds [p]: by its border where [locator] knows it, else by its box. */
    fun covered(p: LngLat, locator: RegionLocator, installed: List<RegionPack>): Boolean = installed.any { locator.holds(it, p) }
}

/**
 * Regions the user closed the banner for, remembered on the phone (their own
 * preferences file, like every setting). Kept to the [MAX] most recent, so
 * the file stays small however much of the world is browsed.
 */
class RegionBannerDismissals(private val read: () -> String?, private val write: (String) -> Unit) {
    private val _ids = MutableStateFlow(parse(read()))
    val ids: StateFlow<Set<String>> = _ids.asStateFlow()

    fun dismiss(id: String) {
        if (id in _ids.value) return
        val next = (_ids.value.toList() + id).takeLast(MAX)
        _ids.value = LinkedHashSet(next)
        write(next.joinToString("\n"))
    }

    companion object {
        const val FILE = "orbit_region_banner"
        const val KEY = "dismissed"
        const val MAX = 200

        fun parse(raw: String?): Set<String> = LinkedHashSet(raw.orEmpty().split('\n').map(String::trim).filter(String::isNotEmpty).takeLast(MAX))

        @Volatile private var instance: RegionBannerDismissals? = null

        fun get(context: Context): RegionBannerDismissals = instance ?: synchronized(this) {
            instance ?: run {
                val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
                RegionBannerDismissals({ prefs.getString(KEY, null) }, { prefs.edit().putString(KEY, it).apply() })
            }.also { instance = it }
        }
    }
}
