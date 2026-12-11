package org.orbitmaps.app.ui

import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.settings.OrbitSettings

/**
 * The words of the offline-first switches (pure, unit-tested): each one
 * names the server it opens and what that server gets.
 */
object OnlineSwitchText {
    const val MAP = "Online map outside downloaded regions"
    const val SEARCH = "Also search online as you type"
    const val ROUTING = "Use online routing automatically"
    const val UPDATES = "Check for updates automatically"

    /** The host of [url], or a plain stand-in when no server is set. */
    fun host(url: String): String =
        runCatching { java.net.URI(url.trim()).host }.getOrNull()?.removePrefix("www.")?.takeIf { it.isNotBlank() } ?: "the server in Advanced (none set)"

    fun mapHint(s: OrbitSettings): String =
        "Sends which part of the map you look at (map tiles) to ${host(s.tilesUrl)}. Off: the built-in world map there; download a region for full detail."

    fun searchHint(s: OrbitSettings): String =
        "Sends what you type and the map's rough area to ${host(s.searchUrl)} while you type, outside your regions. Off: only when you tap Search online."

    fun routingHint(s: OrbitSettings): String =
        "When no offline route is possible, sends your start and destination to ${host(s.valhallaUrl)}. Off: only when you tap Get this route online."

    fun updatesHint(s: OrbitSettings): String =
        "At most once a day, a plain request for the public update file on ${host(s.updatesUrl)}; nothing about you is sent, nothing installs without your OK. Off: only Check now."

    const val PRIVATE = "Off in Private mode: nothing goes online."
}

/**
 * Settings › Privacy: the switches that let a service go online without a
 * tap each time, all off by default (privacy/OnlinePolicy). Private mode
 * wins over all of them, so they read off while it is on.
 */
internal fun onlineSwitchEntries(s: OrbitSettings, vm: AppViewModel): List<SettingsEntry> = listOf(
    SettingsEntry(listOf(OnlineSwitchText.MAP, "online map", "tiles", "openfreemap", "world map", "outside")) {
        Toggle(OnlineSwitchText.MAP, s.onlineMap && !s.privateMode) { v -> vm.updateSettings { it.copy(onlineMap = v) } }
        Hint(if (s.privateMode) OnlineSwitchText.PRIVATE else OnlineSwitchText.mapHint(s))
    },
    SettingsEntry(listOf(OnlineSwitchText.SEARCH, "online search", "photon", "search", "as you type")) {
        Toggle(OnlineSwitchText.SEARCH, s.searchAsYouType && !s.privateMode) { v -> vm.updateSettings { it.copy(searchAsYouType = v) } }
        Hint(if (s.privateMode) OnlineSwitchText.PRIVATE else OnlineSwitchText.searchHint(s))
    },
    SettingsEntry(listOf(OnlineSwitchText.ROUTING, "online routing", "valhalla", "route", "automatic")) {
        Toggle(OnlineSwitchText.ROUTING, s.autoOnlineRouting && !s.privateMode) { v -> vm.updateSettings { it.copy(autoOnlineRouting = v) } }
        Hint(if (s.privateMode) OnlineSwitchText.PRIVATE else OnlineSwitchText.routingHint(s))
    },
)
