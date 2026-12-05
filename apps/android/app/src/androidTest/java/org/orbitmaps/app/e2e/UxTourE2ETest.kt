package org.orbitmaps.app.e2e

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Until
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.orbitmaps.app.MainActivity
import org.orbitmaps.app.OrbitApp
import org.orbitmaps.app.nav.TravelMode
import org.orbitmaps.app.packs.PackKind
import org.orbitmaps.app.routing.RoutingMode
import org.orbitmaps.app.routing.RoutingPrefs
import org.orbitmaps.app.settings.OrbitSettings
import org.orbitmaps.app.settings.ThemeMode
import org.orbitmaps.app.settings.TravelPrefs

/**
 * A screenshot tour of the whole app in day and night, for a design review:
 * first run, map, search, place card, route sheet, simulated navigation,
 * settings, region manager and the other pages, plus short screen recordings
 * of the moments where motion matters (a sheet opening, a route appearing,
 * navigation starting, a settings group opening). Nothing here asserts; every
 * step records what it can and the run goes on.
 */
@RunWith(AndroidJUnit4::class)
@LargeTest
class UxTourE2ETest {
    private val args = E2eArgs.fromInstrumentation()
    private val report = E2eReport()
    private val app: OrbitApp get() = OrbitApp.instance
    private val pkg: String get() = app.packageName
    private val ui get() = Device.ui
    private lateinit var s: E2eUi
    private val query = "Rijksmuseum"

    @Before
    fun setUp() {
        s = E2eUi(report, args.outDir, "ux")
        Device.prepareOutput(args.outDir)
        Device.sh("mkdir -p ${args.outDir}/video")
        val perms = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        for (p in perms) Device.instrumentation.uiAutomation.grantRuntimePermission(pkg, p)
        RoutingPrefs(app).set(RoutingMode.ON_DEVICE)
        TravelPrefs(app).setMode(TravelMode.DRIVE)
        for (r in app.packs.stored()) app.packs.delete(r.pack.id)
        app.settings.update {
            OrbitSettings(packsBaseUrl = args.packsUrl, privateMode = true, tilesUrl = "", searchUrl = "", theme = ThemeMode.DAY, voice = false, simulate = false)
        }
        // Real animations: the CI emulator is started with them off.
        for (k in listOf("animator_duration_scale", "transition_animation_scale", "window_animation_scale")) Device.sh("settings put global $k 1.0")
    }

    private fun step(name: String, block: () -> Unit) {
        Log.i(Device.TAG, "UX step $name")
        try {
            block()
        } catch (t: Throwable) {
            Log.w(Device.TAG, "UX step $name failed: $t")
            report.note("step $name failed: $t")
            runCatching { s.screenshot("fail-$name", "failed: $t") }
            runCatching { s.dumpUi("fail-$name") }
        }
    }

    private fun theme(t: ThemeMode, styleChange: Boolean = true) {
        app.settings.update { it.copy(theme = t) }
        s.settle(true)
        Thread.sleep(2500)
    }

    /** One screenshot per theme of the current screen. */
    private fun both(name: String, caption: String, settle: () -> Unit = { s.settle() }) {
        settle()
        s.screenshot("$name-day", caption)
        theme(ThemeMode.NIGHT, false); settle()
        s.screenshot("$name-night", caption)
        theme(ThemeMode.DAY, false)
    }

    /** Types [q] into the focused search box (set-text, else the keyboard). */
    private fun typeQuery(q: String) {
        val box = ui.wait(Until.findObject(By.desc("Search places")), 10_000) ?: return
        val ok = runCatching { box.text = q }.isSuccess && ui.wait(Until.findObject(By.text(q)), 2_000) != null
        if (!ok) { box.click(); Thread.sleep(300); Device.sh("input text $q") }
        Thread.sleep(1200)
    }

    /** A fresh activity on the map (region stays installed). */
    private fun restart() {
        val intent = Intent(Device.instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        Device.instrumentation.targetContext.startActivity(intent)
        ui.wait(Until.findObject(By.desc("Offline regions")), 30_000)
        Device.resumedActivity()?.let { s.frames = MapFrames.attach(it) }
        s.settle()
    }

    private fun has(sel: BySelector) = ui.hasObject(sel)

    private fun tap(sel: BySelector, what: String) = s.click(sel, what)

    /** Records the screen for [seconds] while [action] runs (started 0.8 s in). */
    private fun record(name: String, seconds: Int, action: () -> Unit) {
        val path = "${args.outDir}/video/$name.mp4"
        val pfd = Device.instrumentation.uiAutomation.executeShellCommand("screenrecord --time-limit $seconds --bit-rate 4000000 --size 720x1600 $path")
        Thread.sleep(800)
        val t0 = SystemClock.uptimeMillis()
        try {
            action()
        } finally {
            Log.i(Device.TAG, "UX record $name action took ${SystemClock.uptimeMillis() - t0} ms")
            ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes() }
        }
    }

    /** Back to the plain map: one Back at most, then a fresh activity. */
    private fun toMap() {
        if (has(By.desc("Offline regions")) && has(By.desc("Search places")) && !has(By.desc("Close place card")) && !has(By.desc("Close directions"))) return
        if (has(By.pkg(pkg))) { ui.pressBack(); Thread.sleep(700) }
        if (has(By.desc("Offline regions")) && has(By.desc("Search places")) && !has(By.desc("Close place card")) && !has(By.desc("Close directions"))) return
        restart()
    }

    @Test
    fun tour() {
        try {
            run()
        } finally {
            Device.writeFile("${args.outDir}/metrics-ux.json", report.toJson())
        }
    }

    private fun run() {
        step("first run") {
            val intent = Intent(Device.instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            Device.instrumentation.targetContext.startActivity(intent)
            s.need(By.text("Welcome to Orbit"), 40_000, "onboarding")
            val act = Device.resumedActivity()
            if (act != null) s.frames = MapFrames.attach(act)
            Thread.sleep(2500)
            s.screenshot("onboarding-day", "Onboarding, day")
            theme(ThemeMode.NIGHT); Thread.sleep(500)
            s.screenshot("onboarding-night", "Onboarding, night")
            theme(ThemeMode.DAY)
            tap(By.text("Skip for now"), "Skip for now")
            s.need(By.text("Choose a region"), 30_000, "first-start card")
            both("firststart", "Map with the first-start card (no region)")
        }

        step("regions") {
            tap(By.text("Choose a region"), "Choose a region")
            Thread.sleep(1200)
            s.screenshot("regions-loading", "Offline regions, loading")
            ui.wait(Until.findObject(By.text("Download")), 40_000)
            Thread.sleep(800)
            both("regions", "Offline regions list") { Thread.sleep(500) }
            tap(By.text("Download"), "Download")
            for (i in 1..6) {
                Thread.sleep(1800)
                if (app.packs.installed().any { r -> PackKind.DEFAULT.all { r.file(it) != null } }) break
                s.screenshot("regions-downloading-$i", "Downloading, sample $i")
            }
            val ok = Device.waitFor(300_000, 500) { app.packs.installed().any { r -> PackKind.DEFAULT.all { r.file(it) != null } } }
            report.note("region installed: $ok")
            Thread.sleep(2000)
            s.screenshot("regions-installed", "Offline regions, installed")
            ui.wait(Until.findObject(By.desc("Back")), 5_000)
            ui.findObject(By.desc("Back"))?.click()
            Thread.sleep(1000)
        }
        if (app.packs.installed().isEmpty()) {
            step("region fallback") {
                runBlocking {
                    withTimeout(300_000) {
                        val m = app.packs.fetchManifest(args.packsUrl)
                        app.packs.install(args.packsUrl, m.regions.first(), PackKind.DEFAULT)
                    }
                }
            }
        }

        step("map") {
            s.settle()
            ui.wait(Until.gone(By.textContains("ready offline")), 10_000)
            both("map", "Browse map") { s.settle() }
        }

        step("search") {
            tap(By.desc("Search places"), "search box")
            Thread.sleep(1500)
            both("search-focused", "Search focused, empty") { Thread.sleep(500) }
            typeQuery("Rijks")
            ui.wait(Until.findObject(By.textContains("Rijksmuseum")), 20_000)
            both("search-results", "Search results for Rijks") { Thread.sleep(500) }
            runCatching { ui.findObject(By.desc("Search places"))?.text = "qzxqzxq" }
            Thread.sleep(1500)
            both("search-none", "No results") { Thread.sleep(300) }
            // Back behaviour probe: keyboard, then again
            ui.pressBack(); Thread.sleep(800)
            s.screenshot("search-back-1", "After Back 1 (keyboard closed?)")
            ui.pressBack(); Thread.sleep(1200)
            s.screenshot("search-back-2", "After Back 2 (still in the app?) pkg=${has(By.pkg(pkg))}")
            report.note("after two Backs from search with a query, app in foreground: ${has(By.pkg(pkg))}")
            restart()
        }

        step("categories") {
            s.screenshot("map-chips", "Browse map with chips")
            if (has(By.text("Fuel"))) {
                tap(By.text("Fuel"), "Fuel chip")
                Thread.sleep(1500)
                both("category-list", "Nearby fuel list") { Thread.sleep(300) }
                ui.pressBack()
                Thread.sleep(800)
            }
            toMap()
        }

        step("place card") {
            tap(By.desc("Search places"), "search box")
            Thread.sleep(800)
            typeQuery("Rijks")
            s.need(By.text("Rijksmuseum"), 20_000, "result")
            Thread.sleep(600)
            record("place-card-open", 4) {
                tap(By.text("Rijksmuseum"), "result")
                Thread.sleep(2600)
            }
            s.need(By.text("Directions"), 10_000, "card")
            both("place-card", "Place card") { s.settle() }
            // Save choices expand in place
            if (has(By.desc("Save place"))) {
                record("save-choices", 3) {
                    tap(By.desc("Save place"), "Save")
                    Thread.sleep(1600)
                }
                s.screenshot("place-card-save", "Place card with save choices")
                tap(By.desc("Save place"), "Save toggle"); Thread.sleep(500)
            }
        }

        step("route") {
            record("route-appears", 7) {
                tap(By.text("Directions"), "Directions")
                Thread.sleep(5800)
            }
            ui.wait(Until.findObject(By.text("Simulate")), 40_000)
            both("route", "Route sheet") { s.settle() }
            if (has(By.desc("Walk"))) {
                tap(By.desc("Walk"), "Walk")
                ui.wait(Until.findObject(By.textStartsWith("Walking routes")), 30_000)
                s.settle()
                s.screenshot("route-walk-day", "Route sheet, walking")
                tap(By.desc("Drive"), "Drive")
                ui.wait(Until.findObject(By.textStartsWith("Route colours")), 30_000)
                s.settle()
            }
            if (has(By.desc("Search along route")) || has(By.text("Search along route"))) {
                runCatching { tap(By.text("Search along route"), "along route") }
                Thread.sleep(1500)
                s.screenshot("route-along", "Search along route panel")
                ui.pressBack(); Thread.sleep(800)
            }
        }

        step("navigation") {
            theme(ThemeMode.NIGHT)
            record("nav-start", 8) {
                tap(By.text("Simulate"), "Simulate")
                Thread.sleep(7000)
            }
            ui.wait(Until.findObject(By.descStartsWith("In ")), 30_000)
            s.screenshot("nav-0-night", "Navigation start, night")
            Thread.sleep(6000)
            s.screenshot("nav-1-night", "Navigation +6 s, night (satellite panel?)")
            theme(ThemeMode.DAY)
            Thread.sleep(3000)
            s.screenshot("nav-day", "Navigation, day")
            theme(ThemeMode.NIGHT)
            if (has(By.desc("Route overview"))) {
                record("overview", 4) {
                    tap(By.desc("Route overview"), "overview")
                    Thread.sleep(3000)
                }
                s.screenshot("nav-overview", "Overview sheet, night")
                tap(By.desc("Back to guidance"), "back to guidance"); Thread.sleep(1200)
            }
            if (has(By.desc("Search along route"))) {
                tap(By.desc("Search along route"), "search along route")
                Thread.sleep(1500)
                s.screenshot("nav-along", "Search along route over HUD")
                ui.pressBack(); Thread.sleep(900)
            }
            // speed to 4x
            repeat(2) { runCatching { ui.findObject(By.descStartsWith("Simulation speed"))?.click(); Thread.sleep(600) } }
            // End navigation? dialog
            ui.pressBack(); Thread.sleep(1200)
            s.screenshot("nav-end-confirm", "End navigation dialog")
            if (has(By.text("Keep going"))) tap(By.text("Keep going"), "Keep going")
            Thread.sleep(600)
            var i = 0
            val end = SystemClock.uptimeMillis() + 420_000
            while (SystemClock.uptimeMillis() < end && !has(By.text("You have arrived"))) {
                Thread.sleep(14_000)
                i++
                if (i <= 9) s.screenshot("nav-drive-$i", "Navigation drive sample $i")
            }
            Thread.sleep(2500)
            s.screenshot("arrived-night", "Arrival, night")
            theme(ThemeMode.DAY)
            Thread.sleep(1500)
            s.screenshot("arrived-day", "Arrival, day")
            if (has(By.desc("Done"))) tap(By.desc("Done"), "Done")
            Thread.sleep(1500)
        }
        toMap()

        step("settings") {
            tap(By.desc("Settings"), "Settings")
            ui.wait(Until.findObject(By.text("Search settings")), 10_000)
            Thread.sleep(800)
            both("settings", "Settings, top") { Thread.sleep(400) }
            for (g in listOf("Navigation", "Vehicle and trips", "Voice & sound", "Privacy", "About", "Advanced")) {
                val hdr = ui.findObject(By.desc("$g, collapsed")) ?: run {
                    ui.swipe(540, 1700, 540, 700, 12); Thread.sleep(500); ui.findObject(By.desc("$g, collapsed"))
                }
                if (hdr != null) {
                    if (g == "Navigation") {
                        record("settings-section-open", 3) { hdr.click(); Thread.sleep(2000) }
                    } else hdr.click()
                    Thread.sleep(700)
                    s.screenshot("settings-$g".replace(' ', '-').replace("&", "and"), "Settings, $g expanded")
                    ui.swipe(540, 1700, 540, 500, 15); Thread.sleep(500)
                    s.screenshot("settings-${g.take(6)}-b".replace(' ', '-').replace("&", "and"), "Settings, $g, scrolled")
                }
            }
            // search settings
            ui.swipe(540, 600, 540, 2000, 30); Thread.sleep(400); ui.swipe(540, 600, 540, 2000, 30); Thread.sleep(400); ui.swipe(540, 600, 540, 2000, 30); Thread.sleep(400)
            runCatching { ui.findObject(By.desc("Search settings"))?.text = "batt" }
            Thread.sleep(1000)
            s.screenshot("settings-search", "Settings search 'batt'")
            runCatching { ui.findObject(By.desc("Search settings"))?.text = "zzzz" }
            Thread.sleep(800)
            s.screenshot("settings-search-none", "Settings search, no match")
            runCatching { ui.findObject(By.desc("Clear search"))?.click() }
            Thread.sleep(500)
            // About
            for (k in 0..6) { if (has(By.text("About Orbit and licences"))) break; ui.swipe(540, 1800, 540, 600, 15); Thread.sleep(400) }
            if (has(By.text("About Orbit and licences"))) {
                tap(By.text("About Orbit and licences"), "About")
                Thread.sleep(1200)
                both("about", "About screen") { Thread.sleep(300) }
                ui.swipe(540, 1800, 540, 500, 15); Thread.sleep(500)
                s.screenshot("about-b", "About, scrolled")
                ui.pressBack(); Thread.sleep(800)
            }
            // Reset dialog
            for (k in 0..8) { if (has(By.text("Reset to defaults"))) break; ui.swipe(540, 1800, 540, 600, 15); Thread.sleep(400) }
            if (has(By.text("Reset to defaults"))) {
                tap(By.text("Reset to defaults"), "Reset")
                Thread.sleep(900)
                s.screenshot("settings-reset-dialog", "Reset dialog")
                ui.pressBack(); Thread.sleep(600)
            }
            ui.findObject(By.desc("Back"))?.click()
            Thread.sleep(1000)
        }
        toMap()

        step("regions screen") {
            tap(By.desc("Offline regions"), "Offline regions")
            Thread.sleep(1500)
            s.screenshot("regions2", "Offline regions with a region installed")
            ui.swipe(540, 1800, 540, 700, 15); Thread.sleep(500)
            s.screenshot("regions2-b", "Offline regions scrolled")
            ui.findObject(By.desc("Back"))?.click(); Thread.sleep(800)
        }
        toMap()

        step("tracks") {
            tap(By.desc("Tracks"), "Tracks")
            Thread.sleep(1200)
            both("tracks", "Tracks page") { Thread.sleep(300) }
            if (has(By.text("Trips"))) {
                tap(By.text("Trips"), "Trips")
                Thread.sleep(1200)
                s.screenshot("trips", "Trips page")
                ui.findObject(By.desc("Back"))?.click(); Thread.sleep(600)
            }
            ui.findObject(By.desc("Back"))?.click(); Thread.sleep(800)
        }
        toMap()

        step("saved") {
            if (has(By.text("Saved"))) {
                tap(By.text("Saved"), "Saved chip")
                Thread.sleep(1200)
                both("saved", "Saved places") { Thread.sleep(300) }
                ui.findObject(By.desc("Back"))?.click(); Thread.sleep(800)
            }
        }
        toMap()

        step("emergency") {
            tap(By.desc("Emergency"), "Emergency")
            Thread.sleep(1500)
            s.screenshot("emergency", "Emergency page")
            ui.pressBack(); Thread.sleep(800)
        }
        toMap()

        step("transit") {
            tap(By.desc("Public transport"), "Transit")
            Thread.sleep(2000)
            s.screenshot("transit", "Public transport")
            ui.pressBack(); Thread.sleep(800)
        }
        toMap()

        step("free drive") {
            tap(By.desc("Drive without a destination"), "free drive")
            Thread.sleep(5000)
            s.screenshot("free-drive", "Drive without a destination")
            ui.pressBack(); Thread.sleep(1200)
            if (has(By.text("End"))) tap(By.text("End"), "End")
            Thread.sleep(800)
        }
        toMap()

        step("online search offer") {
            app.settings.update { it.copy(privateMode = false, searchUrl = OrbitSettings.DEFAULT_SEARCH_URL) }
            Thread.sleep(1500)
            tap(By.desc("Search places"), "search box")
            Thread.sleep(800)
            typeQuery("qzxqzxq")
            Thread.sleep(1500)
            s.screenshot("search-none-online", "No results, online offered")
            runCatching { ui.findObject(By.desc("Clear search"))?.click() }
            ui.pressBack()
        }
    }
}
