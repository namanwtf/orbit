package org.orbitmaps.app.privacy

import org.orbitmaps.app.settings.OrbitSettings

/** Every way Orbit can go online (docs/privacy-charter.md, "Network calls"). */
enum class OnlineService {
    /** Online map tiles, and their label glyphs, outside the downloaded regions. */
    MAP_TILES,

    /** Place search on a server (Photon), after the search on the phone. */
    SEARCH,

    /** A route or a reroute from an online routing server (Valhalla). */
    ROUTING,

    /** The check for a newer Orbit (update.json). */
    UPDATE_CHECK,

    /** The weekly "Check for map updates" (packs.json). */
    MAP_UPDATE_CHECK,

    /** The region list (packs.json): read when Offline regions opens, or a download or Refresh is tapped. */
    REGION_LIST,

    /** Region and timetable downloads and an update's APK: started by a tap. */
    DOWNLOAD,

    /** A short map link looked up to see where it points. */
    SHORT_LINK,

    /** A map report or a map answer sent as an OpenStreetMap note. */
    MAP_REPORT,

    /** Live transit times (departures and journey delays), fetched when the user taps to check. */
    TIMETABLES_LIVE,
}

/**
 * The settings that let a service go online without a tap each time. All
 * off by default ([DEFAULT]): Orbit stays offline unless the user taps
 * something that says it goes online, or turns one of these on.
 */
data class OnlineSwitches(
    val privateMode: Boolean = false,
    /** Settings › Privacy › Online map outside downloaded regions. */
    val onlineMap: Boolean = false,
    /** Settings › Privacy › Also search online as you type. */
    val searchAsYouType: Boolean = false,
    /** Settings › Privacy › Use online routing automatically (when no offline route is possible). */
    val autoRouting: Boolean = false,
    /** Settings › Navigation › Routing › Always online. */
    val alwaysOnlineRouting: Boolean = false,
    /** Settings › Updates › Check for updates automatically. */
    val autoUpdateCheck: Boolean = false,
    /** Settings › Offline maps › Check for map updates (weekly). */
    val autoMapUpdateCheck: Boolean = false,
    /** Settings › Privacy › Always open short links. */
    val autoShortLinks: Boolean = false,
) {
    companion object {
        val DEFAULT = OnlineSwitches()

        /** The switches of [s]; the two kept in their own preference files are passed in. */
        fun of(s: OrbitSettings, alwaysOnlineRouting: Boolean = false, autoMapUpdateCheck: Boolean = false): OnlineSwitches = OnlineSwitches(
            privateMode = s.privateMode,
            onlineMap = s.onlineMap,
            searchAsYouType = s.searchAsYouType,
            autoRouting = s.autoOnlineRouting,
            alwaysOnlineRouting = alwaysOnlineRouting,
            autoUpdateCheck = s.checkUpdates,
            autoMapUpdateCheck = autoMapUpdateCheck,
            autoShortLinks = s.alwaysOpenShortLinks,
        )
    }
}

/**
 * Whether a service may go online now (pure, unit-tested): the one rule
 * behind every online call, in the practice of offline-first map apps.
 *
 * - Private mode closes everything, whatever else is on.
 * - [userTapped]: the user tapped something that says it goes online
 *   ("Search online", "Get this route online", Check now, Download, Send,
 *   opening Offline regions), or the trip in progress was started online
 *   that way. A tap opens every service except the online map, which has
 *   no tap of its own: only its switch opens it.
 * - Without a tap only a switch the user turned on opens a service.
 * - [insideDownloadedRegion]: the map and search as you type never go
 *   online there; the phone has the answer.
 */
object OnlinePolicy {
    fun allows(
        service: OnlineService,
        switches: OnlineSwitches,
        userTapped: Boolean = false,
        insideDownloadedRegion: Boolean = false,
    ): Boolean {
        if (switches.privateMode) return false
        return when (service) {
            OnlineService.MAP_TILES -> switches.onlineMap && !insideDownloadedRegion
            OnlineService.SEARCH -> userTapped || (switches.searchAsYouType && !insideDownloadedRegion)
            OnlineService.ROUTING -> userTapped || switches.alwaysOnlineRouting || switches.autoRouting
            OnlineService.UPDATE_CHECK -> userTapped || switches.autoUpdateCheck
            OnlineService.MAP_UPDATE_CHECK -> userTapped || switches.autoMapUpdateCheck
            OnlineService.SHORT_LINK -> userTapped || switches.autoShortLinks
            // Live times only ever go out on an explicit tap: never automatically, whatever the switches.
            OnlineService.TIMETABLES_LIVE -> userTapped
            OnlineService.REGION_LIST, OnlineService.DOWNLOAD, OnlineService.MAP_REPORT -> userTapped
        }
    }

    /** The services that may go online with no tap at all under [switches]: none by default. */
    fun withoutTap(switches: OnlineSwitches, insideDownloadedRegion: Boolean = false): Set<OnlineService> =
        OnlineService.entries.filterTo(LinkedHashSet()) { allows(it, switches, userTapped = false, insideDownloadedRegion = insideDownloadedRegion) }
}
