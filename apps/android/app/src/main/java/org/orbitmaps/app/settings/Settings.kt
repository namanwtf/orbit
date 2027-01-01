package org.orbitmaps.app.settings

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.orbitmaps.app.BuildConfig
import org.orbitmaps.app.format.UnitsMode

/**
 * AUTO (default): dark when it is night where you are (sunset to sunrise) or
 * the phone is in dark mode, light otherwise. DAY and NIGHT are only ever set
 * by the user.
 */
enum class ThemeMode {
    AUTO,
    DAY,
    NIGHT;

    companion object {
        /** Stored name to mode. Older builds stored "SYSTEM" (device dark mode only), which Auto now covers. */
        fun parse(stored: String?): ThemeMode = when (stored) {
            "DAY" -> DAY
            "NIGHT" -> NIGHT
            else -> AUTO
        }
    }
}

data class OrbitSettings(
    /** Where packs.json and the pack files live (GitHub release of the project by default). */
    val packsBaseUrl: String = DEFAULT_PACKS_URL,
    /**
     * Online Valhalla server: routes no downloaded region covers (unless
     * [privateMode]), and every route with Routing set to Online server.
     */
    val valhallaUrl: String = DEFAULT_VALHALLA_URL,
    /**
     * Private mode: nothing online at all, whatever the switches below say;
     * only downloaded regions. Off by default. Even with it off Orbit stays
     * offline unless the user taps something that says it goes online or turns
     * one of the switches below on (privacy/OnlinePolicy, [OnlineAccess]).
     */
    val privateMode: Boolean = false,
    /** Online map tiles ([tilesUrl]) where no downloaded region covers the map; off: the built-in world map there. */
    val onlineMap: Boolean = false,
    /** Search [searchUrl] as you type outside the downloaded regions; off: only when "Search online" is tapped. */
    val searchAsYouType: Boolean = false,
    /** Ask [valhallaUrl] by itself when no offline route is possible; off: only when "Get this route online" is tapped. */
    val autoOnlineRouting: Boolean = false,
    /** TileJSON of the online world map (OpenMapTiles schema); blank = no online map. */
    val tilesUrl: String = DEFAULT_TILES_URL,
    /** Photon geocoder endpoint for online search; blank = no online search. */
    val searchUrl: String = DEFAULT_SEARCH_URL,
    /** MOTIS/Transitous server for live transit times, used only on an explicit tap; blank = no live times. */
    val transitUrl: String = DEFAULT_TRANSIT_URL,
    /** Glyph PBF URL template with {fontstack} and {range}; blank = the small set bundled in the app. */
    val glyphsUrl: String = "",
    val theme: ThemeMode = ThemeMode.AUTO,
    /** The map style's id (map/MapLooks); Auto by default, and for an older install or a removed look. */
    val mapLook: String = org.orbitmaps.app.map.MapLooks.AUTO_ID,
    val units: UnitsMode = UnitsMode.AUTO,
    /**
     * Voice, Alerts only or Mute (nav/SoundMode): the drive screen's speaker button, the car screen,
     * the notification and Settings › Voice guidance all set this one, kept across trips.
     */
    val sound: org.orbitmaps.app.nav.SoundMode = org.orbitmaps.app.nav.SoundMode.VOICE,
    /** "after the HDFC Bank" in spoken and written directions (named places from the pack's features). */
    val landmarks: Boolean = true,
    /** "Speed breaker ahead" while driving with a route: the sign and the alert (nav/SpeedBreakerWatch). */
    val speedBreakers: Boolean = true,
    /** Drive the route with a simulated position instead of GPS. */
    val simulate: Boolean = false,
    /** Lower frame cap and slower location updates. Also follows the system battery saver. */
    val batterySaver: Boolean = false,
    /** 3D car sprite while navigating (falls back to the arrow when sprites are missing). */
    val car3d: Boolean = true,
    /** 3D buildings while navigating and driving (flat footprints when off); off while battery saver is on (map/Buildings). */
    val buildings3d: Boolean = true,
    /** The browse map in 3D: buildings stand up and the camera leans in when zoomed in close (map/Map3d); off in battery saver. */
    val map3d: Boolean = org.orbitmaps.app.map.Map3d.DEFAULT,
    /** While navigating, a thin straight line from the car to the destination ("as the crow flies"). */
    val lineToDestination: Boolean = true,
    /** How far over the limit the speed warning (red bubble, edge glow, chime) comes on. */
    val speedWarning: SpeedWarning = SpeedWarning.DEFAULT,
    /**
     * Remember where the car was left at the end of a drive (trip/ParkedCar); never in [privateMode].
     * Off by default: the phone cannot tell the user's own car from a taxi, so only the user turns it on.
     */
    val autoSaveParking: Boolean = false,
    /** The gentle "take a break" prompt on a long drive (trip/BreakTimer). */
    val breakReminder: BreakReminder = BreakReminder.DEFAULT,
    val activeRegion: String? = null,
    /**
     * Release builds only (BuildConfig.UPDATER): look for a newer build at most
     * once a day, at app start or when the app comes back (update/Updates). Off
     * until the user turns it on; never in Private mode; Check now in Settings
     * works with this off.
     */
    val checkUpdates: Boolean = false,
    /**
     * update.json to check (the build's channel feed by default). A test channel build can set
     * another, or blank for no update check (also no Check now); the official build always reads
     * the official feed ([effectiveUpdatesUrl]) and has no field for it: [checkUpdates] is its off switch.
     */
    val updatesUrl: String = DEFAULT_UPDATES_URL,
    /** Open short map links without asking first (never in Private mode); off = ask each time. */
    val alwaysOpenShortLinks: Boolean = false,
    /**
     * While the GPS has no fix on the browse map, ask the phone's network location (Wi-Fi and cell
     * towers) by itself, at most once a minute (location/NetworkAuto); never in [privateMode]. Off by
     * default: the "No GPS yet" bar's Always turns it on.
     */
    val networkWhenNoGps: Boolean = false,
    /**
     * The app's language as a BCP 47 tag ("es", "pt-BR", "hi"), or blank to follow the
     * system language. English is the default and the fallback for any UI string or
     * spoken phrase not yet translated. Applied process-wide by ui/AppLocale, which also
     * makes the navigation voice and guidance phrasing follow it.
     */
    val uiLanguage: String = "",
) {
    companion object {
        const val DEFAULT_PACKS_URL = "https://github.com/namanwtf/orbit/releases/download/packs-latest/"
        const val DEFAULT_VALHALLA_URL = "https://valhalla1.openstreetmap.de"
        /** OpenFreeMap: open-source, self-hostable, no key, no tracking (openfreemap.org). */
        const val DEFAULT_TILES_URL = "https://tiles.openfreemap.org/planet"
        /** Photon: open-source, OSM-based, self-hostable geocoder (photon.komoot.io, fair use). */
        const val DEFAULT_SEARCH_URL = "https://photon.komoot.io/api"
        /** Transitous: community-run MOTIS instance (open source, self-hostable) for live transit times. */
        const val DEFAULT_TRANSIT_URL = "https://api.transitous.org/api"
        /** The official releases feed: releases/latest resolves to the latest non-prerelease
         *  release, so an installed official build updates in place to the next official release. */
        const val OFFICIAL_UPDATES_URL = "https://github.com/namanwtf/orbit/releases/latest/download/update.json"
        /** The beta / test-signed channel: the rolling android-test-latest pre-release, update.json next to the test APKs. */
        const val BETA_UPDATES_URL = "https://github.com/namanwtf/orbit/releases/download/android-test-latest/update.json"

        /** The default update feed for a build channel: the official releases feed when there is
         *  no channel (the official build), the test pre-release feed for beta / test-signed. */
        fun defaultUpdatesUrl(channel: String): String = if (channel.isBlank()) OFFICIAL_UPDATES_URL else BETA_UPDATES_URL

        /**
         * The update feed this build reads, given the saved one. The official build (blank
         * channel) ALWAYS reads the official feed and ignores whatever is saved, so a stray
         * or stale preference can never point it at the test feed. A beta / test-signed
         * build keeps a saved override (a custom feed, or blank to turn checks off), except
         * the official feed, which it swaps for its own default; nothing saved is its default.
         */
        fun effectiveUpdatesUrl(saved: String?, channel: String): String {
            val own = defaultUpdatesUrl(channel)
            if (channel.isBlank()) return own
            return when {
                saved == null -> own
                saved.trim() == OFFICIAL_UPDATES_URL -> own
                else -> saved
            }
        }

        /**
         * "Check for updates" on the official build when its saved feed is pinned to the official
         * one. Before the field was hidden there, "None" saved a blank feed and meant "no update
         * checks": that choice becomes "Check for updates" off, so pinning the feed never turns
         * checks back on by itself. Anything else keeps [checkUpdates]; a channel build keeps it too.
         */
        fun checkUpdatesAfterPin(savedFeed: String?, checkUpdates: Boolean, channel: String): Boolean =
            if (channel.isBlank() && savedFeed != null && savedFeed.isBlank()) false else checkUpdates

        /** This build's default update feed, from its channel (BuildConfig.ORBIT_CHANNEL). */
        val DEFAULT_UPDATES_URL: String = defaultUpdatesUrl(BuildConfig.ORBIT_CHANNEL)
        const val EMULATOR_PACKS_URL = "http://10.0.2.2:8080/packs/"
        const val EMULATOR_VALHALLA_URL = "http://10.0.2.2:8002"
    }
}

/** SharedPreferences-backed settings exposed as a StateFlow. No cloud backup, no sync. */
class SettingsStore(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("orbit", Context.MODE_PRIVATE)

    /** The one-time offline-first card; worked out from what an older version stored, before [read]. */
    val offlineFirst = OfflineFirstNotice(
        prefs,
        onboardingSeen = context.getSharedPreferences(DownloadPrefs.FILE, Context.MODE_PRIVATE).getBoolean(DownloadPrefs.KEY_ONBOARDING_SEEN, false),
        updater = BuildConfig.UPDATER,
        channel = BuildConfig.ORBIT_CHANNEL,
    )
    private val state = MutableStateFlow(read())
    val settings: StateFlow<OrbitSettings> = state.asStateFlow()

    val value: OrbitSettings get() = state.value

    fun update(change: (OrbitSettings) -> OrbitSettings) {
        val next = change(state.value)
        if (next == state.value) return
        prefs.edit()
            .putString(K_PACKS, next.packsBaseUrl)
            .putString(K_VALHALLA, next.valhallaUrl)
            .putString(K_GLYPHS, next.glyphsUrl)
            .putBoolean(K_PRIVATE, next.privateMode)
            .putBoolean(K_ONLINE_MAP, next.onlineMap)
            .putBoolean(K_SEARCH_TYPING, next.searchAsYouType)
            .putBoolean(K_AUTO_ROUTING, next.autoOnlineRouting)
            .putString(K_TILES, next.tilesUrl)
            .putString(K_SEARCH, next.searchUrl)
            .putString(K_TRANSIT, next.transitUrl)
            .putString(K_THEME, next.theme.name)
            .putString(K_MAP_LOOK, next.mapLook)
            .putString(K_UNITS, next.units.name)
            .putString(K_SOUND, next.sound.name)
            .putBoolean(K_LANDMARKS, next.landmarks)
            .putBoolean(K_SPEED_BREAKERS, next.speedBreakers)
            .putBoolean(K_SIMULATE, next.simulate)
            .putBoolean(K_SAVER, next.batterySaver)
            .putBoolean(K_CAR3D, next.car3d)
            .putBoolean(K_BUILDINGS3D, next.buildings3d)
            .putBoolean(K_MAP3D, next.map3d)
            .putBoolean(K_LINE_TO_DESTINATION, next.lineToDestination)
            .putString(K_SPEED_WARNING, next.speedWarning.name)
            .putBoolean(K_AUTO_PARKING, next.autoSaveParking)
            .putString(K_BREAK_REMINDER, next.breakReminder.name)
            .putString(K_REGION, next.activeRegion)
            .putBoolean(K_CHECK_UPDATES, next.checkUpdates)
            .putString(K_UPDATES, next.updatesUrl)
            .putBoolean(K_SHORT_LINKS, next.alwaysOpenShortLinks)
            .putBoolean(K_NETWORK_NO_GPS, next.networkWhenNoGps)
            .putString(K_UI_LANGUAGE, next.uiLanguage)
            .apply()
        state.value = next
    }

    private fun read(): OrbitSettings {
        val d = OrbitSettings()
        val channel = BuildConfig.ORBIT_CHANNEL
        val savedFeed = prefs.getString(K_UPDATES, null)
        val checkUpdates = OrbitSettings.checkUpdatesAfterPin(savedFeed, prefs.getBoolean(K_CHECK_UPDATES, d.checkUpdates), channel)
        // The official build self-corrects a stale saved feed for good; a saved "None" becomes Check for updates off.
        if (channel.isBlank() && savedFeed != OrbitSettings.OFFICIAL_UPDATES_URL) {
            prefs.edit().putString(K_UPDATES, OrbitSettings.OFFICIAL_UPDATES_URL).putBoolean(K_CHECK_UPDATES, checkUpdates).apply()
        }
        return OrbitSettings(
            packsBaseUrl = prefs.getString(K_PACKS, null) ?: d.packsBaseUrl,
            valhallaUrl = prefs.getString(K_VALHALLA, null) ?: d.valhallaUrl,
            glyphsUrl = prefs.getString(K_GLYPHS, null) ?: d.glyphsUrl,
            privateMode = prefs.getBoolean(K_PRIVATE, d.privateMode),
            onlineMap = prefs.getBoolean(K_ONLINE_MAP, d.onlineMap),
            searchAsYouType = prefs.getBoolean(K_SEARCH_TYPING, d.searchAsYouType),
            autoOnlineRouting = prefs.getBoolean(K_AUTO_ROUTING, d.autoOnlineRouting),
            tilesUrl = prefs.getString(K_TILES, null) ?: d.tilesUrl,
            searchUrl = prefs.getString(K_SEARCH, null) ?: d.searchUrl,
            transitUrl = prefs.getString(K_TRANSIT, null) ?: d.transitUrl,
            theme = ThemeMode.parse(prefs.getString(K_THEME, null)),
            mapLook = org.orbitmaps.app.map.MapLooks.byId(prefs.getString(K_MAP_LOOK, null)).id,
            units = runCatching { UnitsMode.valueOf(prefs.getString(K_UNITS, null) ?: "") }.getOrDefault(d.units),
            sound = readSound(),
            landmarks = prefs.getBoolean(K_LANDMARKS, d.landmarks),
            speedBreakers = prefs.getBoolean(K_SPEED_BREAKERS, d.speedBreakers),
            simulate = prefs.getBoolean(K_SIMULATE, d.simulate),
            batterySaver = prefs.getBoolean(K_SAVER, d.batterySaver),
            car3d = prefs.getBoolean(K_CAR3D, d.car3d),
            buildings3d = prefs.getBoolean(K_BUILDINGS3D, d.buildings3d),
            map3d = prefs.getBoolean(K_MAP3D, d.map3d),
            lineToDestination = prefs.getBoolean(K_LINE_TO_DESTINATION, d.lineToDestination),
            speedWarning = SpeedWarning.parse(prefs.getString(K_SPEED_WARNING, null)),
            autoSaveParking = readAutoSaveParking(d.autoSaveParking),
            breakReminder = BreakReminder.parse(prefs.getString(K_BREAK_REMINDER, null)),
            activeRegion = prefs.getString(K_REGION, null),
            checkUpdates = checkUpdates,
            updatesUrl = OrbitSettings.effectiveUpdatesUrl(savedFeed, channel),
            alwaysOpenShortLinks = prefs.getBoolean(K_SHORT_LINKS, d.alwaysOpenShortLinks),
            networkWhenNoGps = prefs.getBoolean(K_NETWORK_NO_GPS, d.networkWhenNoGps),
            uiLanguage = prefs.getString(K_UI_LANGUAGE, null) ?: d.uiLanguage,
        )
    }

    /**
     * "Remember where I parked" lives under a new key: the old one was written with every settings
     * change, so its stored "on" cannot tell a choice from the old default. Everyone starts off once
     * (the old key is dropped), and turning it on again is kept from then on.
     */
    private fun readAutoSaveParking(default: Boolean): Boolean {
        if (prefs.contains(K_AUTO_PARKING_OLD)) prefs.edit().remove(K_AUTO_PARKING_OLD).apply()
        return prefs.getBoolean(K_AUTO_PARKING, default)
    }

    /**
     * The sound mode. Before the three modes only "Voice guidance" on or off was kept (under [K_VOICE]):
     * off becomes Mute, on Voice, once; the old key is then dropped, so it is never read again.
     */
    private fun readSound(): org.orbitmaps.app.nav.SoundMode {
        val stored = prefs.getString(K_SOUND, null)
        if (!prefs.contains(K_VOICE)) return org.orbitmaps.app.nav.SoundMode.read(stored, legacyVoice = null)
        val mode = org.orbitmaps.app.nav.SoundMode.read(stored, legacyVoice = prefs.getBoolean(K_VOICE, true))
        prefs.edit().putString(K_SOUND, mode.name).remove(K_VOICE).apply()
        return mode
    }

    private companion object {
        const val K_PACKS = "packs_base_url"
        const val K_VALHALLA = "valhalla_url"
        const val K_GLYPHS = "glyphs_url"
        const val K_PRIVATE = "private_mode"
        const val K_TILES = "tiles_url"
        const val K_SEARCH = "search_url"
        const val K_TRANSIT = "transit_url"
        const val K_THEME = "theme"
        const val K_MAP_LOOK = "map_look"
        const val K_UNITS = "units"
        /** Before the sound modes: "Voice guidance" on or off (see [readSound]). */
        const val K_VOICE = "voice"
        const val K_SOUND = "sound_mode"
        const val K_LANDMARKS = "landmarks"
        const val K_SPEED_BREAKERS = "speed_breakers"
        const val K_SIMULATE = "simulate"
        const val K_SAVER = "battery_saver"
        const val K_CAR3D = "car3d"
        const val K_BUILDINGS3D = "buildings3d"
        const val K_MAP3D = "map3d"
        const val K_LINE_TO_DESTINATION = "line_to_destination"
        const val K_SPEED_WARNING = "speed_warning"
        const val K_AUTO_PARKING = "auto_save_parking_v2"
        /** Before automatic saving was off by default (see [readAutoSaveParking]). */
        const val K_AUTO_PARKING_OLD = "auto_save_parking"
        const val K_BREAK_REMINDER = "break_reminder"
        const val K_REGION = "active_region"
        /**
         * "Check for updates automatically". Under a new key: the old one ("check_updates") was written with
         * every settings change while on was the default, so it cannot tell a choice from that default. It is
         * read once for the offline-first card (settings/OfflineFirstUpgrade) and dropped.
         */
        const val K_CHECK_UPDATES = "check_updates_v2"
        const val K_ONLINE_MAP = "online_map_outside_regions"
        const val K_SEARCH_TYPING = "online_search_as_you_type"
        const val K_AUTO_ROUTING = "online_routing_automatic"
        const val K_UPDATES = "updates_url"
        const val K_SHORT_LINKS = "always_open_short_links"
        const val K_NETWORK_NO_GPS = "network_when_no_gps"

        /**
         * The app language (BCP 47, blank = follow system). Read here and also directly in
         * attachBaseContext (OrbitApp, MainActivity, ui/AppLocale) before this store exists,
         * so the literal must stay in step with [org.orbitmaps.app.ui.AppLocale.KEY].
         */
        const val K_UI_LANGUAGE = "ui_language"
    }
}
