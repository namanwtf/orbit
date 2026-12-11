package org.orbitmaps.app.settings

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Which online services went online by themselves before Orbit became
 * offline-first: what "Keep them on as before" on the one-time card turns
 * back on. Each one is now off until the user turns it on.
 */
data class OnlineBefore(
    val onlineMap: Boolean = false,
    val searchAsYouType: Boolean = false,
    val autoRouting: Boolean = false,
    val autoUpdateCheck: Boolean = false,
) {
    /** Something changed for this user, so the card has something to say. */
    val any: Boolean get() = onlineMap || searchAsYouType || autoRouting || autoUpdateCheck

    /** [s] with every service that was on before turned on again; nothing else changes. */
    fun restore(s: OrbitSettings): OrbitSettings = s.copy(
        onlineMap = s.onlineMap || onlineMap,
        searchAsYouType = s.searchAsYouType || searchAsYouType,
        autoOnlineRouting = s.autoOnlineRouting || autoRouting,
        checkUpdates = s.checkUpdates || autoUpdateCheck,
    )

    /** "map,search,routing,updates" (the ones that were on), as kept until the card is closed. */
    fun encode(): String = listOfNotNull(
        MAP.takeIf { onlineMap },
        SEARCH.takeIf { searchAsYouType },
        ROUTING.takeIf { autoRouting },
        UPDATES.takeIf { autoUpdateCheck },
    ).joinToString(",")

    companion object {
        private const val MAP = "map"
        private const val SEARCH = "search"
        private const val ROUTING = "routing"
        private const val UPDATES = "updates"

        /** The value [encode] wrote; null for none or nothing that was on. */
        fun decode(stored: String?): OnlineBefore? {
            val parts = stored?.split(',')?.map { it.trim() }?.toSet() ?: return null
            return OnlineBefore(MAP in parts, SEARCH in parts, ROUTING in parts, UPDATES in parts).takeIf { it.any }
        }
    }
}

/**
 * The move to offline-first, worked out once from what an older version
 * left in the preferences (pure, unit-tested).
 */
object OfflineFirstUpgrade {
    /**
     * What went online by itself before, or null for a new install
     * ([hadSettings] false: nothing stored yet, the onboarding never closed).
     * The old defaults were: the online map where no region is downloaded,
     * search as you type there, online routes where the phone has none (each
     * with its server set, the default), and the daily update check in a
     * build that has the updater. Private mode had them all off.
     */
    fun before(
        hadSettings: Boolean,
        privateMode: Boolean,
        tilesUrl: String?,
        searchUrl: String?,
        valhallaUrl: String?,
        checkUpdates: Boolean,
        updater: Boolean,
    ): OnlineBefore? {
        if (!hadSettings) return null
        if (privateMode) return OnlineBefore()
        fun set(url: String?, default: String) = (url ?: default).isNotBlank()
        return OnlineBefore(
            onlineMap = set(tilesUrl, OrbitSettings.DEFAULT_TILES_URL),
            searchAsYouType = set(searchUrl, OrbitSettings.DEFAULT_SEARCH_URL),
            autoRouting = set(valhallaUrl, OrbitSettings.DEFAULT_VALHALLA_URL),
            autoUpdateCheck = updater && checkUpdates,
        )
    }

    /** Whether the one-time card shows: something was on before, and the first-run onboarding is not in front. */
    fun showCard(before: OnlineBefore?, onboardingSeen: Boolean): Boolean = before?.any == true && onboardingSeen
}

/**
 * The one-time "Orbit now stays offline unless you ask" card's state, in the
 * settings' own preferences. On the first start of this version the old
 * values are read ([OfflineFirstUpgrade.before]) before anything else; an
 * existing install that had something online by itself gets the card
 * ([pending]) until Done or "Keep them on as before" is tapped. A new install
 * gets the new defaults and no card.
 */
class OfflineFirstNotice(
    private val prefs: SharedPreferences,
    onboardingSeen: Boolean,
    updater: Boolean,
    channel: String,
) {
    private val _pending: MutableStateFlow<OnlineBefore?>

    /** What was on before, while the card is still to be answered; null once it is (or for a new install). */
    val pending: StateFlow<OnlineBefore?>

    init {
        if (!prefs.contains(K_DONE)) {
            val savedFeed = prefs.getString(K_OLD_FEED, null)
            val oldCheck = OrbitSettings.checkUpdatesAfterPin(savedFeed, prefs.getBoolean(K_OLD_CHECK_UPDATES, true), channel)
            val before = OfflineFirstUpgrade.before(
                hadSettings = prefs.all.isNotEmpty() || onboardingSeen,
                privateMode = prefs.getBoolean(K_OLD_PRIVATE, false),
                tilesUrl = prefs.getString(K_OLD_TILES, null),
                searchUrl = prefs.getString(K_OLD_SEARCH, null),
                valhallaUrl = prefs.getString(K_OLD_VALHALLA, null),
                checkUpdates = oldCheck,
                updater = updater,
            )
            val edit = prefs.edit().putBoolean(K_DONE, true).remove(K_OLD_CHECK_UPDATES)
            if (before?.any == true) edit.putString(K_CARD, before.encode())
            edit.apply()
        }
        _pending = MutableStateFlow(OnlineBefore.decode(prefs.getString(K_CARD, null)))
        pending = _pending.asStateFlow()
    }

    /** Done or "Keep them on as before": the card never shows again. */
    fun close() {
        prefs.edit().remove(K_CARD).apply()
        _pending.value = null
    }

    private companion object {
        const val K_DONE = "offline_first_v1"
        const val K_CARD = "offline_first_card"

        // Keys of the settings as older versions stored them (settings/Settings.kt).
        const val K_OLD_CHECK_UPDATES = "check_updates"
        const val K_OLD_FEED = "updates_url"
        const val K_OLD_PRIVATE = "private_mode"
        const val K_OLD_TILES = "tiles_url"
        const val K_OLD_SEARCH = "search_url"
        const val K_OLD_VALHALLA = "valhalla_url"
    }
}
