package org.orbitmaps.app.debugtools

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.orbitmaps.app.OrbitApp
import org.orbitmaps.app.format.UnitsMode
import org.orbitmaps.app.nav.SoundMode
import org.orbitmaps.app.settings.OrbitSettings
import org.orbitmaps.app.settings.ThemeMode

/**
 * Debug builds only: set Orbit's settings from adb, e.g. to point a test
 * install at a local pack server before opening the app.
 *
 *     adb shell am broadcast -n org.orbitmaps.app.debug/org.orbitmaps.app.debugtools.DebugConfigReceiver \
 *         -a org.orbitmaps.app.debug.CONFIGURE \
 *         --es packs_url http://10.0.2.2:8000/packs/ --es valhalla_url http://10.0.2.2:8002 \
 *         --es theme NIGHT --ez simulate true --es sound ALERTS
 *
 * Extras (all optional): packs_url, valhalla_url, glyphs_url (strings);
 * theme (AUTO, SYSTEM, NIGHT, DAY); units (AUTO, METRIC, IMPERIAL);
 * voice, simulate, battery_saver, car3d, buildings3d, map3d (booleans); reset (boolean: back to
 * the defaults first); delete_packs (boolean: remove every installed region).
 * The result line printed by `am broadcast` shows the settings now in effect.
 * Start (or restart) the app afterwards: a running screen keeps the region
 * list it already loaded.
 */
class DebugConfigReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val app = context.applicationContext as OrbitApp
        if (intent.getBooleanExtra("delete_packs", false)) {
            for (r in app.packs.stored()) app.packs.delete(r.pack.id)
            app.settings.update { it.copy(activeRegion = null) }
        }
        val reset = intent.getBooleanExtra("reset", false)
        app.settings.update { current ->
            var s = if (reset) OrbitSettings() else current
            intent.getStringExtra("packs_url")?.let { s = s.copy(packsBaseUrl = it) }
            intent.getStringExtra("valhalla_url")?.let { s = s.copy(valhallaUrl = it) }
            intent.getStringExtra("glyphs_url")?.let { s = s.copy(glyphsUrl = it) }
            intent.getStringExtra("theme")?.let { v -> enumOrNull<ThemeMode>(v)?.let { s = s.copy(theme = it) } }
            intent.getStringExtra("units")?.let { v -> enumOrNull<UnitsMode>(v)?.let { s = s.copy(units = it) } }
            // "voice" true/false (Voice or Mute, as before the sound modes) or "sound" VOICE/ALERTS/MUTE.
            if (intent.hasExtra("voice")) s = s.copy(sound = if (intent.getBooleanExtra("voice", true)) SoundMode.VOICE else SoundMode.MUTE)
            intent.getStringExtra("sound")?.let { v -> enumOrNull<SoundMode>(v)?.let { s = s.copy(sound = it) } }
            if (intent.hasExtra("simulate")) s = s.copy(simulate = intent.getBooleanExtra("simulate", s.simulate))
            if (intent.hasExtra("battery_saver")) s = s.copy(batterySaver = intent.getBooleanExtra("battery_saver", s.batterySaver))
            if (intent.hasExtra("car3d")) s = s.copy(car3d = intent.getBooleanExtra("car3d", s.car3d))
            if (intent.hasExtra("buildings3d")) s = s.copy(buildings3d = intent.getBooleanExtra("buildings3d", s.buildings3d))
            if (intent.hasExtra("map3d")) s = s.copy(map3d = intent.getBooleanExtra("map3d", s.map3d))
            s
        }
        resultData = app.settings.value.toString()
    }

    private inline fun <reified E : Enum<E>> enumOrNull(name: String): E? =
        enumValues<E>().firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }

    companion object {
        const val ACTION = "org.orbitmaps.app.debug.CONFIGURE"
    }
}
