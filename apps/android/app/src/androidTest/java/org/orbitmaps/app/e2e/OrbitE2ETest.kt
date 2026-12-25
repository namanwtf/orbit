package org.orbitmaps.app.e2e

import android.Manifest
import android.content.Intent
import android.net.TrafficStats
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.MainActivity
import org.orbitmaps.app.OrbitApp
import org.orbitmaps.app.map.MapTrace
import org.orbitmaps.app.nav.TravelMode
import org.orbitmaps.app.routing.RoutingMode
import org.orbitmaps.app.routing.RoutingPrefs
import org.orbitmaps.app.packs.PackKind
import org.orbitmaps.app.settings.OrbitSettings
import org.orbitmaps.app.settings.ThemeMode
import org.orbitmaps.app.settings.TravelPrefs
import java.util.Locale
import java.util.regex.Pattern

/**
 * Orbit end to end on an emulator, the way a person uses it, with the
 * measurements the privacy charter and the battery rules promise:
 *
 *  first start → Offline regions → download the test region from the pack
 *  server → map (day, night) → offline search → route options → simulated
 *  drive with the turn card (night, day) → parking callout on the final
 *  approach → arrival → leave navigation → home.
 *
 * Along the way:
 *  - battery: map frames (MapLibre's own counter) and UI frames (dumpsys
 *    gfxinfo) over [E2eArgs.idleSeconds] while browsing idle and while the car
 *    is stopped at the destination, which must stay at about zero; frame
 *    rate while driving (reported); after navigation: no wake locks, no
 *    pending alarms, the guidance service stopped, screen-on flag cleared;
 *    no map frames in the background;
 *  - privacy: the app's sockets are sampled for the whole run and may only
 *    reach the pack server's and routing server's IPs or loopback; bytes the
 *    app sends while driving offline (TrafficStats) must stay below
 *    [E2eArgs.maxDriveTxBytes]; the route request body is saved.
 *
 * Routing: by default on the device, over the pack's Valhalla tiles, exactly
 * as for users (no routing server at all). With `-e routing online` the app's
 * Online server mode is used instead, against `routeUrl` or a recorded
 * Valhalla response (assets/e2e/route-amsterdam.json) served on 127.0.0.1.
 *
 * Screenshots and metrics.json go to [E2eArgs.outDir] (default
 * /sdcard/orbit-e2e). One test method: the steps depend on each other.
 */
@RunWith(AndroidJUnit4::class)
@LargeTest
class OrbitE2ETest {
    private val args = E2eArgs.fromInstrumentation()
    private val report = E2eReport()
    private val app: OrbitApp get() = OrbitApp.instance
    private val pkg: String get() = app.packageName
    private val uid = Process.myUid()
    private val ui get() = Device.ui
    private var routeServer: FixtureRouteServer? = null
    private var monitor: SocketMonitor? = null
    private var frames: MapFrames? = null
    private var shot = 0

    @Before
    fun setUp() {
        Device.prepareOutput(args.outDir)
        val perms = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        for (p in perms) {
            if (Build.VERSION.SDK_INT >= 28) Device.instrumentation.uiAutomation.grantRuntimePermission(pkg, p)
            else Device.sh("pm grant $pkg $p")
        }

        val online = args.routing == "online"
        RoutingPrefs(app).set(if (online) RoutingMode.ONLINE else RoutingMode.ON_DEVICE)
        val routeUrl = if (!online) args.routeUrl else args.routeUrl.ifBlank {
            val body = Device.instrumentation.context.assets.open(args.routeFixture).use { it.readBytes() }
            FixtureRouteServer(body).also { routeServer = it }.url
        }
        // A clean first start: no regions, defaults except the servers, a fixed
        // theme for comparable screenshots, and no voice on a CI machine.
        for (r in app.packs.stored()) app.packs.delete(r.pack.id)
        // Drive, whatever an earlier run (ScenarioE2ETest's walk) left as the remembered travel mode.
        TravelPrefs(app).setMode(TravelMode.DRIVE)
        app.settings.update {
            // Private mode keeps the online world map, online search and the online routing fallback off,
            // so the socket check below still means "only the test pack server". The online-routing
            // variant routes through its local server only: no online map, no online search.
            OrbitSettings(
                packsBaseUrl = args.packsUrl,
                valhallaUrl = routeUrl.ifBlank { OrbitSettings().valhallaUrl },
                privateMode = !online,
                tilesUrl = "",
                searchUrl = "",
                theme = ThemeMode.DAY,
                sound = org.orbitmaps.app.nav.SoundMode.MUTE,
                simulate = false,
            )
        }
        report.metric("device", "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.SUPPORTED_ABIS.firstOrNull()}")
        report.metric("app_locale", Locale.getDefault().toLanguageTag())
        report.metric("units", app.units().system.name)
        report.metric("packs_url", args.packsUrl)
        report.metric(
            "route_source",
            when {
                !online -> "on device (pack routing tiles)"
                routeServer != null -> "fixture ${args.routeFixture} on $routeUrl"
                else -> routeUrl
            },
        )
        report.metric("allowed_ips", args.allowedIps.sorted().joinToString(", ") + " + loopback")

        monitor = SocketMonitor(uid, args.allowedIps).also { it.start() }
    }

    @After
    fun tearDown() {
        // Animations are a device setting that outlives the test: always back to the run's 0.
        runCatching { Device.animations(false) }
        monitor?.stop()
        routeServer?.close()
        Device.anyActivity()?.let { a -> Device.instrumentation.runOnMainSync { a.finish() } }
    }

    @Test
    fun offlineDriveEndToEnd() {
        try {
            scenario()
        } catch (t: Throwable) {
            // report.step has recorded the failure; keep what the screen showed.
            runCatching { screenshot("failure", "Screen when the run stopped: $t") }
            // The view tree too: the CI job prints it into its log.
            runCatching { Device.dumpUi(args.outDir, "failure-ui") }
        } finally {
            finishPrivacyChecks()
            if (SystemDialogs.closed.isNotEmpty()) report.metric("system_dialogs_closed", SystemDialogs.closed.joinToString(" | "))
            Device.writeFile("${args.outDir}/metrics.json", report.toJson())
        }
        if (report.failures.isNotEmpty()) fail("Orbit e2e: ${report.failures.size} failed\n - " + report.failures.joinToString("\n - "))
    }

    private fun scenario() {
        report.step("launch") {
            // Touch mode (Device.touchMode) and a clear screen: another app's "isn't responding"
            // dialog left by the emulator (its launcher, busy after boot) is closed first; Orbit's
            // own fails the step. Later ones are closed by the waits (Device.find).
            Device.touchMode()
            SystemDialogs.closeOthers()?.let { report.note("closed another app's system dialog before the launch: \"$it\"") }
            val intent = Intent(Device.instrumentation.targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            Device.instrumentation.targetContext.startActivity(intent)
            // A fresh install opens on the first-run onboarding (welcome + a one-tap download of the
            // region you are in). The map is alive underneath it.
            need(By.text("Welcome to Orbit"), 30_000, "the first-run onboarding")
            val activity = Device.resumedActivity() ?: throw StepFailed("MainActivity is not resumed")
            frames = MapFrames.attach(activity)
            report.check("app", "MapLibre map view found", frames != null, frames != null, "true")
            screenshot("first-start", "First run: welcome and the offer to download your area")
            // Skip the onboarding into the map (the download of the test region is driven from the
            // Offline regions screen below, so one Download path is exercised whatever the emulator's
            // position resolves to). "Skip for now" is the onboarding's dismiss on the welcome, while
            // detecting and when a region is offered, so it is there whether or not a fix has arrived.
            click(By.text("Skip for now"), "Skip for now")
            // Skip opens the map with the first-start card, or, when the onboarding found no area
            // within its detect window (13 s, ui/Onboarding) and asks you to choose one, Offline
            // regions directly. A slow emulator can reach the tap either side of that window.
            need(By.text(Pattern.compile("Choose a region|Offline regions")), 30_000, "the first-start card or Offline regions")
            report.metric("skip_opened", if (Device.find(By.text("Offline regions"), 0) != null) "offline regions" else "first-start card")
        }

        report.step("install region") {
            monitor?.phase = "download"
            if (Device.find(By.text("Offline regions"), 0) == null) click(By.text("Choose a region"), "the Choose a region button")
            if (Device.find(By.text("Download"), 30_000) == null) {
                // Recorded as a failed check (the list should fill by itself), then one
                // retry through the screen's Refresh button so the rest of the run can go on.
                report.check("ui", "region list filled without a refresh", false, "empty after 30 s", "filled")
                // Seen on CI: the screen shows the list but the accessibility tree still
                // says "Loading…". A small scroll makes Compose send the tree again.
                val w = ui.displayWidth
                val h = ui.displayHeight
                ui.swipe(w / 2, h * 6 / 10, w / 2, h * 5 / 10, 10)
                ui.swipe(w / 2, h * 5 / 10, w / 2, h * 6 / 10, 10)
                if (Device.find(By.text("Download"), 5_000) == null) click(By.text("Refresh"), "Refresh")
                need(By.text("Download"), 60_000, "a Download button (is the pack server at ${args.packsUrl} reachable?)")
            }
            screenshot("offline-regions", "Offline regions, from ${args.packsUrl}")
            val started = System.currentTimeMillis()
            click(By.text("Download"), "Download")
            // The region as the pack server lists it (the list on screen): its binary search index is required when it offers one.
            val offered = viewModel().packs.value.manifest?.regions.orEmpty().associateBy { it.id }
            val installed = Device.waitFor(300_000, 500) {
                app.packs.installed().any { hasRequiredFiles(it, offered[it.pack.id]) }
            }
            report.metric("pack_install_s", (System.currentTimeMillis() - started) / 1000.0)
            if (!installed) throw StepFailed("the region was not installed within 5 min")
            val region = app.packs.installed().first()
            report.metric("region", "${region.pack.name} (${region.pack.id}, version ${region.pack.version}, ${region.bytesOnDisk() / 1_000_000.0} MB)")
            // How each file is kept on the phone (plain, gzip, tiles): the drive below routes and searches over it.
            report.metric("search_index", if (region.file(PackKind.SEARCH_INDEX) != null) "on the phone" else "not offered (reads the search file)")
            // One copy of place search on the phone: the search file is not kept next to the binary index.
            report.check(
                "storage", "place search kept once", region.file(PackKind.SEARCH_INDEX) == null || region.file(PackKind.SEARCH) == null,
                region.pack.files.keys.filter { it == PackKind.SEARCH || it == PackKind.SEARCH_INDEX }.joinToString { it.key }, "one of search, search-index-v2",
            )
            report.metric("stored", PackKind.DEFAULT.joinToString { k -> "${k.name.lowercase()} ${region.pack.files[k]?.stored?.key}" })
            need(By.textContains("on the map"), 30_000, "the region marked as on the map")
            click(By.desc("Back"), "Back")
        }

        report.step("map") {
            monitor?.phase = "browse"
            val f = frames
            if (f != null) {
                val rendered = Device.waitFor(30_000, 200) { f.frames.get() > 0 }
                report.check("app", "map renders", rendered, f.frames.get(), "> 0 frames", f.errors.joinToString("; ").ifEmpty { "no render errors reported" })
                f.waitUntilIdle(2_000, 30_000)
            }
            // The "ready offline" message disappears on its own after a few seconds.
            ui.wait(Until.gone(By.textContains("ready offline")), 10_000)
            settle()
            checkThemeApplied(night = false, "day")
            screenshot("map-day", "Map, day theme")
            measureIdle("browse", "Browsing, no input")

            app.settings.update { it.copy(theme = ThemeMode.NIGHT) }
            settle(styleChange = true)
            checkThemeApplied(night = true, "night")
            screenshot("map-night", "Map, night theme")
            app.settings.update { it.copy(theme = ThemeMode.DAY) }
            settle(styleChange = true)
        }

        report.step("search") {
            val vm = viewModel()
            click(By.desc("Search places"), "the search box")
            // Focusing the box starts reading the region's place index (AppViewModel.preloadSearch);
            // until it is in memory the list says "Reading places in …". That read is its own
            // check with its own limit, and the 15 s for results below start once the app says
            // the index is ready, so they time the search, not the read.
            val focused = SystemClock.uptimeMillis()
            val ready = Device.waitFor(SEARCH_INDEX_READ_LIMIT_MS, 200) { vm.placeIndexReady() }
            val readS = (SystemClock.uptimeMillis() - focused) / 1000.0
            report.metric("search_index_read_s", readS)
            report.check(
                "app", "place index read after the search box is focused", ready, String.format(Locale.ROOT, "%.1f s", readS),
                "≤ ${SEARCH_INDEX_READ_LIMIT_MS / 1000} s", "the region's binary search index, or its whole search file parsed on the phone when the pack has none",
            )
            if (!ready) throw StepFailed("the place index was not read within ${SEARCH_INDEX_READ_LIMIT_MS / 1000} s of focusing the search box")
            // Found again after the click: the keyboard opening re-lays out the screen.
            val box = need(By.desc("Search places"), 10_000, "the search box")
            // Accessibility set-text is not offered by every text field (Compose's
            // BasicTextField reports a plain View on some versions): fall back to
            // typing through the keyboard into the focused field.
            if (!runCatching { box.text = args.query }.isSuccess || Device.find(By.text(args.query), 2_000) == null) {
                Device.sh("input text ${args.query.replace(" ", "%s")}")
            }
            val typed = SystemClock.uptimeMillis()
            need(By.text(args.destination), 15_000, "a search result named ${args.destination}")
            report.metric("search_results_s", (SystemClock.uptimeMillis() - typed) / 1000.0)
            settle()
            screenshot("search-results", "Offline search: \"${args.query}\"")
            click(By.text(args.destination), "the search result")
            need(By.text("Directions"), 10_000, "the route sheet")
        }

        report.step("route") {
            monitor?.phase = "route"
            val tapped = SystemClock.uptimeMillis()
            click(By.text("Directions"), "Directions")
            need(By.text("Simulate"), 30_000, "route options (routing request failed?)")
            // Not just a quiet map: the route fitted, drawn and wholly above the sheet (RoutePreview).
            val f = frames
            val vm = RoutePreview.viewModel()
            if (f != null && vm != null) RoutePreview(report, f, vm).await("route_preview", args.destination, tapped) else settle()
            ui.waitForIdle(3_000)
            screenshot("route-preview", "Route options")
            routeServer?.let { s ->
                report.metric("route_requests", s.requests.size)
                s.requests.firstOrNull()?.let { body ->
                    Device.writeFile("${args.outDir}/route-request.json", body)
                    val keys = runCatching { JSONObject(body).keys().asSequence().sorted().joinToString(", ") }.getOrDefault("unparsable")
                    report.metric("route_request_keys", keys)
                }
            }
        }

        var txAtStart = 0L
        var rxAtStart = 0L
        report.step("navigate") {
            app.settings.update { it.copy(theme = ThemeMode.NIGHT) }
            settle(styleChange = true)
            // Animations on for the drive and its pictures, as on a phone: the car glides between
            // fixes. Off again at the arrival (the stopped-car checks below are as before).
            report.metric("animator_scale_drive", Device.animations(true))
            click(By.text("Simulate"), "Simulate")
            need(By.descStartsWith("In "), 30_000, "the turn card")
            // Close the idle keep-alive connections left from the pack download and the
            // route request now, so their TCP teardown is not counted as drive traffic.
            app.http.connectionPool.evictAll()
            Thread.sleep(1_000)
            monitor?.phase = "drive"
            txAtStart = TrafficStats.getUidTxBytes(uid)
            rxAtStart = TrafficStats.getUidRxBytes(uid)
            // Early in the trip, still at 1×, the satellite chip on the turn card opens the satellite panel.
            // Not after the day theme: with ANGLE's slow frames the car can reach the destination by then.
            SatellitePanelCheck.run(report, "simulated drive", ::screenshot)
            // The map's names keep off the following car and its compass ring (map/LabelKeepOut). Here too, still
            // at 1× with most of the trip ahead: after the day theme's checks, with ANGLE's slow frames, the car
            // reached the destination between finding the following car and reading MapLibre's placement (and
            // arrived, the app rightly takes the car and its boxes away), so the check read nothing to judge.
            frames?.let { CarLabels.check(report, it, "navigating_night") }
            // The red Emergency button on the drive screen: the card over the drive, closed again, the trip going on (still at 1×).
            val tripVm = viewModel()
            EmergencyButtonCheck.run(report, "simulated drive", {
                val n = tripVm.nav.value
                EmergencyButtonCheck.Trip(n.active, n.arrived, n.hud?.remainingM)
            }, ::screenshot)
            // The drive's theme, label and frame rate checks run at 1×: on the emulator's slow frames they can
            // take over 4 minutes, at 4× longer than the whole trip. The drive speeds up once they are done.
            Thread.sleep(4_000)
            checkThemeApplied(night = true, "navigating_night", searchBar = false)
            screenshot("navigating-night", "Navigating, night theme, simulated at 1×")
            checkGreyAtCar("navigating_night")
            // The day checks read the street names round the car. The trip's first kilometre has too few of them
            // (water, house numbers), so they wait until the car is well into the city, still at 1×.
            val drive = viewModel()
            Device.waitFor(600_000, 500) { drive.nav.value.hud?.remainingM?.let { it <= DAY_CHECKS_AT_M } == true }
            report.metric("day_checks_at_remaining_m", drive.nav.value.hud?.remainingM?.toInt())
            app.settings.update { it.copy(theme = ThemeMode.DAY) }
            val switchedToDay = SystemClock.elapsedRealtime()
            // The app: its map style is the day style within the usual 19 s (read from MapLibre, not the screen).
            frames?.let { checkStyleSwitched(it, night = false, "navigating_day", switchedToDay, E2eArgs.NAV_DAY_THEME_LIMIT_MS) }
            Thread.sleep(maxOf(0L, 4_000 - (SystemClock.elapsedRealtime() - switchedToDay)))
            // The drawing: the map light on screen. The one longer limit of the drive, on the emulator's
            // ANGLE renderer only (E2eArgs.navDayThemeLimitMs): slow software frames, not the app.
            checkThemeApplied(night = false, "navigating_day", searchBar = false,
                timeoutMs = maxOf(0L, args.navDayThemeLimitMs - (SystemClock.elapsedRealtime() - switchedToDay)))
            report.metric("theme_navigating_day_since_switch_ms", SystemClock.elapsedRealtime() - switchedToDay)
            report.metric("theme_navigating_day_limit_ms", args.navDayThemeLimitMs)
            frames?.let { DriveLabels.check(report, it, "navigating_day", args.navLabelsLimitMs) }
            // Whether and when the day map came after the theme check (the labels check waits for it): for the report only.
            report.metric("navigating_day_labels_checked_since_switch_ms", SystemClock.elapsedRealtime() - switchedToDay)
            screenshot("navigating-day", "Navigating, day theme: street names and route arrows")
            checkGreyAtCar("navigating_day")
            // Frame rate while the car moves: MapLibre caps it at 30 fps (20 in battery saver).
            val f = frames
            if (f != null && ui.findObject(By.text("You have arrived")) == null) {
                val n = f.count { Thread.sleep(10_000) }
                report.metric("drive_map_fps", n / 10.0)
                report.check("battery", "map frame rate while driving", n <= 31 * 10, String.format(Locale.ROOT, "%.1f fps", n / 10.0), "≤ 30 fps cap")
            }
            val remainBeforeSpeedUp = drive.nav.value.hud?.remainingM
            report.metric("sim_speed_up_at_remaining_m", remainBeforeSpeedUp?.toInt())
            var speed = 1
            // Speed up to cover the dull middle of the trip fast — but only while the 1× checks above have left
            // enough road ([SPEED_UP_MIN_REMAINING_M], safely clear of the parking approach). On the emulator's
            // slowest frames those checks can drag the car near the approach already; speeding up then would race
            // it past the callout before [ParkingCalloutCheck.run] can slow it, so the test stays at 1× instead.
            if (remainBeforeSpeedUp == null || remainBeforeSpeedUp > SPEED_UP_MIN_REMAINING_M) {
                while (speed < args.simSpeed) {
                    // Matched by prefix: the accessibility description can lag one tap behind the label.
                    val pill = Device.find(By.descStartsWith("Simulation speed"), 10_000)
                    if (pill == null) {
                        // Not fatal: the drive still runs at the current speed (and the view
                        // tree goes into the report so the layout can be checked).
                        report.check("ui", "simulation speed pill shown", false, "not found at ${speed}×", "found")
                        runCatching { Device.dumpUi(args.outDir, "nav-ui", fresh = false) }
                        break
                    }
                    pill.click()
                    speed *= 2
                    Device.find(By.text("${speed}×"), 5_000)
                }
            }
            report.metric("sim_speed", speed)
            // The final approach: the car parks near the destination as the small callout bottom-left, opened into its list.
            // Nothing else between the speed-up and these: they slow the drive to 1× again before the approach.
            ParkingCalloutCheck.run(report, 900_000, { drive.nav.value.hud?.remainingM }, ::simWarp, ::screenshot)
        }

        report.step("arrive") {
            need(By.text("You have arrived"), 900_000, "arrival")
            report.metric("animator_scale_after_drive", Device.animations(false))
            monitor?.phase = "arrived"
            val tx = TrafficStats.getUidTxBytes(uid)
            val rx = TrafficStats.getUidRxBytes(uid)
            if (tx == TrafficStats.UNSUPPORTED.toLong() || txAtStart == TrafficStats.UNSUPPORTED.toLong()) {
                report.note("TrafficStats unsupported on this device: drive bytes not measured")
            } else {
                report.metric("drive_rx_bytes", rx - rxAtStart)
                report.check("privacy", "bytes sent while driving offline", tx - txAtStart <= args.maxDriveTxBytes, tx - txAtStart, "≤ ${args.maxDriveTxBytes} B",
                    "TrafficStats, every socket of the app's uid")
            }
            Thread.sleep(2_000)
            screenshot("arrived", "Arrived")
            measureIdle("arrived", "Stopped at the destination, navigation screen on")
        }

        report.step("leave navigation") {
            click(By.desc("Done"), "Done")
            need(By.desc("Offline regions"), 10_000, "the map screen")
            Thread.sleep(3_000)
            monitor?.phase = "after navigation"
            val service = "$pkg/org.orbitmaps.app.service.NavigationService"
            val stopped = Device.waitFor(10_000, 500) { !SystemState.serviceRunning(Device.sh("dumpsys activity services $service")) }
            report.check("battery", "guidance service stopped", stopped, if (stopped) "stopped" else "running", "stopped")
            val activity = Device.resumedActivity()
            var keepOn = false
            if (activity != null) Device.instrumentation.runOnMainSync {
                keepOn = activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0
            }
            report.check("battery", "keep-screen-on cleared", !keepOn, keepOn, "false")
            systemHolds("after navigation")

            ui.pressHome()
            monitor?.phase = "background"
            Thread.sleep(3_000)
            val f = frames
            if (f != null) {
                val n = f.count { Thread.sleep(5_000) }
                // At most one: a last frame can land as the surface goes away. A drawing
                // loop in the background would show up as many.
                report.check("battery", "map frames in the background (5 s)", n <= 1, n, "≤ 1")
            }
            systemHolds("in the background")
            val loc = SystemState.locationRequests(Device.sh("dumpsys location"), pkg)
            report.metric("location_lines_background", loc.size)
            if (loc.isNotEmpty()) report.note("dumpsys location lines naming the app in the background (check by hand): " + loc.take(5).joinToString(" | "))
        }
    }

    /** The speed the simulated drive really runs at (the trip bar's button can lag behind it). */
    private fun simWarp(): Int {
        var warp = 0
        Device.instrumentation.runOnMainSync { warp = app.navigation.simulator.warpFactor.toInt() }
        return warp
    }

    // ---- Measurements ----------------------------------------------------------

    /**
     * Map frames and UI frames over [E2eArgs.idleSeconds] with nothing happening,
     * from the moment the map is at rest ([MapFrames.waitUntilIdle]). When map
     * frames are counted, the check says why: when they landed, and every change
     * the app made to the map during the window and in the [IdleWindow.BEFORE_MS]
     * before it (debug builds log them, map/MapTrace), so the report names the cause.
     */
    private fun measureIdle(key: String, what: String) {
        val waitStart = SystemClock.uptimeMillis()
        val rested = frames?.waitUntilIdle(2_000, 20_000)
        val start = SystemClock.uptimeMillis()
        Device.resetUiFrames(pkg)
        val f = frames
        val seconds = args.idleSeconds
        val mapFrames = f?.count { Thread.sleep(seconds * 1000L) }
        val end = SystemClock.uptimeMillis()
        val uiFrames = Device.uiFrames(pkg)
        val changes = MapTrace.between(start, end)
        report.metric("idle_${key}_map_frames", mapFrames)
        report.metric("idle_${key}_ui_frames", uiFrames)
        report.metric("idle_${key}_wait_ms", start - waitStart)
        if (MapTrace.enabled) report.metric("idle_${key}_map_changes", changes.size)
        val ok = mapFrames != null && mapFrames <= args.maxIdleFrames
        val detail = if (ok && changes.isEmpty()) "" else IdleWindow.explain(f, rested, start, end, changes)
        report.check("battery", "$what: map frames in $seconds s", ok, mapFrames, "≤ ${args.maxIdleFrames}", detail)
        report.check("battery", "$what: UI frames in $seconds s", uiFrames != null && uiFrames <= args.maxIdleFrames, uiFrames, "≤ ${args.maxIdleFrames}", "dumpsys gfxinfo")
    }

    /**
     * Wake locks held for the app (3 samples 1 s apart; a lock counts when it
     * is in every sample, so the system's brief lock around one location
     * delivery is not reported as a hold) and alarms the app has pending.
     */
    private fun systemHolds(whenText: String) {
        val samples = (0 until 3).map { i ->
            if (i > 0) Thread.sleep(1_000)
            Device.sh("dumpsys power")
        }
        if (samples.none(SystemState::hasWakeLockSection)) {
            report.check("battery", "wake locks $whenText", false, "unreadable", "0", "no Wake Locks section in dumpsys power")
        } else {
            val held = samples.map { s -> SystemState.wakeLocks(s, uid).map(::lockName).toSet() }.reduce { a, b -> a intersect b }
            val seen = samples.flatMap { s -> SystemState.wakeLocks(s, uid) }.distinct()
            val detail = held.joinToString(" | ").ifEmpty { if (seen.isEmpty()) "" else "brief only: " + seen.take(3).joinToString(" | ") }
            report.check("battery", "wake locks $whenText", held.isEmpty(), held.size, "0", detail)
        }
        val alarms = SystemState.pendingAlarms(Device.sh("dumpsys alarm"), pkg)
        report.check("battery", "pending alarms $whenText", alarms.isEmpty(), alarms.size, "0", alarms.joinToString(" | "))
    }

    /** "PARTIAL_WAKE_LOCK 'tag' ACQ=-2s (uid=…)" → "PARTIAL_WAKE_LOCK 'tag'": the same lock across samples. */
    private fun lockName(line: String): String = line.substringBefore(" ACQ=").replace(Regex("\\s+"), " ")

    private fun finishPrivacyChecks() {
        val m = monitor ?: return
        m.stop()
        report.metric("socket_samples", m.samples.get())
        for ((phase, peers) in m.peers) report.metric("peers_$phase", peers.sorted().joinToString(", "))
        val readable = m.samples.get() > 0
        report.check("privacy", "socket table readable", readable, "${m.samples.get()} samples, ${m.failedSamples.get()} failed", "> 0", m.lastError ?: "")
        if (!readable) return
        val packHost = E2eArgs.hostOf(args.packsUrl).orEmpty()
        val seenPackServer = m.selfTest(packHost)
        report.check("privacy", "monitor saw the pack server connection", seenPackServer, seenPackServer, "true",
            "self-test: an allowed connection must show up, else the monitor sees nothing")
        val bad = m.violations.sorted()
        report.check("privacy", "connections to hosts other than ${args.allowedIps.sorted().joinToString("/")} or loopback", bad.isEmpty(), bad.size, "0", bad.take(10).joinToString(", "))
        val drive = m.opened("drive")
        report.check("privacy", "connections opened while driving offline", drive.isEmpty(), drive.size, "0",
            drive.joinToString(", ").ifEmpty { "still-open keep-alive connections from before: " + (m.peers["drive"]?.sorted()?.joinToString(", ") ?: "none") })
    }

    // ---- UI helpers ------------------------------------------------------------

    private fun need(selector: BySelector, timeoutMs: Long, what: String): UiObject2 =
        Device.find(selector, timeoutMs) ?: throw StepFailed("not found within ${timeoutMs / 1000} s: $what")

    private fun click(selector: BySelector, what: String) {
        // Compose may replace the node between finding and tapping it (a row redrawn
        // while its state changes): find it again rather than fail on a stale node.
        // Tap the node's centre as soon as it is found: reading the bounds is one call,
        // so a node replaced right after (a row redrawn) cannot fail the tap.
        repeat(4) {
            try {
                val c = need(selector, 10_000, what).visibleCenter
                ui.click(c.x, c.y)
                return
            } catch (_: androidx.test.uiautomator.StaleObjectException) {
                Thread.sleep(250)
            }
        }
        need(selector, 10_000, what).click()
    }

    /** Lets the UI and the map come to rest (camera animations, a style reload). */
    private fun settle(styleChange: Boolean = false) {
        val f = frames
        if (f != null) {
            if (styleChange) {
                val loads = f.styleLoads.get()
                Device.waitFor(10_000, 100) { f.styleLoads.get() > loads }
            }
            f.waitUntilIdle(1_500, 20_000)
        } else {
            Thread.sleep(2_000)
        }
        ui.waitForIdle(3_000)
    }

    /**
     * The theme really applied to both the map and the panels: the mean
     * luminance (0 black to 1 white) of a patch of map and of the search bar
     * must both be at most 0.3 for night (a grey panel, about 0.45, fails),
     * and at least 0.6 for day. A style takes a moment to load and draw, so
     * this waits up to 15 s ([timeoutMs]) for it (the time taken goes into
     * the report) before checking. While navigating there is no search bar
     * ([searchBar] false), so only the map is checked.
     */
    /**
     * The app switched its map to the [night] or day style within [limitMs] of
     * [since]: the live MapLibre style is fully loaded and its background is
     * dark (≤ 0.3) or light (≥ 0.6) ([StyleTheme]). Independent of how fast
     * frames reach the screen.
     */
    private fun checkStyleSwitched(f: MapFrames, night: Boolean, what: String, since: Long, limitMs: Long) {
        var last: Double? = null
        fun matches(l: Double) = if (night) l <= 0.3 else l >= 0.6
        val ok = Device.waitFor(maxOf(0L, limitMs - (SystemClock.elapsedRealtime() - since)), 100) {
            StyleTheme.backgroundLuminance(f)?.also { last = it }?.let(::matches) == true
        }
        val took = SystemClock.elapsedRealtime() - since
        report.metric("theme_${what}_style_ms", took)
        report.check(
            "ui", "$what theme: the app switched the map to the ${if (night) "night" else "day"} style", ok,
            last?.let { String.format(Locale.ROOT, "background %.2f after %.1f s", it, took / 1000.0) } ?: "no loaded style",
            String.format(Locale.ROOT, "%s within %d s of the switch", if (night) "≤ 0.3 (dark)" else "≥ 0.6 (light)", limitMs / 1000),
            "luminance of the live MapLibre style's background layer",
        )
    }

    private fun checkThemeApplied(night: Boolean, what: String, searchBar: Boolean = true, timeoutMs: Long = 15_000) {
        // The last reading that could be taken: a look whose screenshot or search bar could not be
        // read keeps the one before, so a failure reports what the screen showed, not NaN.
        var last: Pair<Double, Double>? = null
        var looks = 0
        var unread = 0
        val started = SystemClock.elapsedRealtime()
        fun matches(l: Double) = if (night) l <= 0.3 else l >= 0.6
        Device.waitFor(timeoutMs, 250) {
            looks++
            val now = themeLuminance(searchBar)
            if (now == null) unread++ else last = now
            now?.let { (map, bar) -> matches(map) && (!searchBar || matches(bar)) } == true
        }
        report.metric("theme_${what}_applied_ms", SystemClock.elapsedRealtime() - started)
        report.metric("theme_${what}_looks", looks)
        report.metric("theme_${what}_unread_looks", unread)
        val want = if (night) "≤ 0.3 (dark)" else "≥ 0.6 (light)"
        val (map, bar) = last ?: (Double.NaN to Double.NaN)
        report.check("ui", "$what theme: map is ${if (night) "dark" else "light"}", matches(map), "%.2f".format(Locale.ROOT, map), want, "mean luminance of a patch of map")
        if (searchBar) report.check("ui", "$what theme: search bar is ${if (night) "dark" else "light"}", matches(bar), "%.2f".format(Locale.ROOT, bar), want, "mean luminance of the search bar")
    }

    /**
     * The driven (grey) part of the route ends under the car: where the map's layers end it
     * (GreyOnMap) against the car, the follow camera's focal point projected on the route. The
     * closest of a few looks, so a look between a fix's camera move and its grey move does not count.
     */
    private fun checkGreyAtCar(what: String) {
        val f = frames ?: return
        val vm = RoutePreview.viewModel() ?: return
        var best: Double? = null
        val looks = ArrayList<String>()
        repeat(5) {
            Device.instrumentation.runOnMainSync {
                val m = f.map ?: return@runOnMainSync
                val style = m.style ?: return@runOnMainSync
                val route = vm.nav.value.route ?: return@runOnMainSync
                val t = m.cameraPosition.target ?: return@runOnMainSync
                val (off, along) = org.orbitmaps.app.geo.projectOnLine(route.line, route.cum, org.orbitmaps.app.geo.LngLat(t.longitude, t.latitude))
                val end = GreyOnMap.end(style, route.trail)
                looks += String.format(Locale.ROOT, "car %.1f m (%.1f m off the line), grey to %s", along, off, end?.let { String.format(Locale.ROOT, "%.1f m", it) } ?: "unread")
                if (off <= 2.0 && end != null) best = minOf(best ?: Double.MAX_VALUE, kotlin.math.abs(end - along))
            }
            Thread.sleep(300)
        }
        report.metric("${what}_grey_at_car", looks.joinToString("; "))
        val b = best
        if (b == null) {
            report.note("$what: where the grey ends was not compared (the car off the route line, or the layers not read)")
        } else {
            report.check("ui", "$what: the driven part ends under the car", b <= 3.0, String.format(Locale.ROOT, "%.1f m", b), "≤ 3 m", "the closest of 5 looks")
        }
    }

    /** Mean luminance of the map area and of the search bar on screen now; null when either cannot be read. */
    private fun themeLuminance(searchBar: Boolean = true): Pair<Double, Double>? {
        val bar = if (searchBar) ui.findObject(By.desc("Search places"))?.visibleBounds ?: return null else null
        val raw = Device.instrumentation.uiAutomation.takeScreenshot() ?: return null
        // Pixels cannot be read from a hardware bitmap.
        val shot = if (raw.config == android.graphics.Bitmap.Config.HARDWARE) raw.copy(android.graphics.Bitmap.Config.ARGB_8888, false).also { raw.recycle() } else raw
        return try {
            val w = shot.width
            val h = shot.height
            // Left of the map buttons, below the search bar and above the bottom panels.
            val map = android.graphics.Rect((w * 0.1).toInt(), (h * 0.38).toInt(), (w * 0.6).toInt(), (h * 0.55).toInt())
            meanLuminance(shot, map) to (bar?.let { meanLuminance(shot, it) } ?: Double.NaN)
        } finally {
            shot.recycle()
        }
    }

    private fun meanLuminance(b: android.graphics.Bitmap, area: android.graphics.Rect): Double {
        val r = android.graphics.Rect(area)
        if (!r.intersect(0, 0, b.width, b.height) || r.isEmpty) return Double.NaN
        val step = maxOf(1, minOf(r.width(), r.height()) / 24)
        var sum = 0.0
        var n = 0
        var y = r.top
        while (y < r.bottom) {
            var x = r.left
            while (x < r.right) {
                val p = b.getPixel(x, y)
                sum += (0.2126 * ((p shr 16) and 0xFF) + 0.7152 * ((p shr 8) and 0xFF) + 0.0722 * (p and 0xFF)) / 255.0
                n++
                x += step
            }
            y += step
        }
        return if (n == 0) Double.NaN else sum / n
    }

    private fun screenshot(name: String, caption: String) {
        shot++
        val file = "%02d-%s".format(shot, name)
        val path = Device.screenshot(args.outDir, file)
        report.screenshot(file, path, caption)
    }

    /** The app's view model, from the activity on screen. */
    private fun viewModel(): AppViewModel {
        val activity = Device.resumedActivity() as? ComponentActivity ?: throw StepFailed("MainActivity is not resumed")
        var model: AppViewModel? = null
        Device.instrumentation.runOnMainSync { model = ViewModelProvider(activity)[AppViewModel::class.java] }
        return model ?: throw StepFailed("no view model")
    }

    companion object {
        /**
         * How long reading the region's place index may take after the search box is focused. Not
         * the search's limit (15 s for results, once the index is ready). On CI the read has taken
         * about 10 to 20 s: the debug build (debuggable, so ART runs it without ahead-of-time
         * compilation) parsing the 57 MB Amsterdam file on an emulator whose CPU also draws the
         * map in software; the same read takes 1 to 1.5 s on a desktop JVM. A minute, about three
         * times the slowest seen, so only a read that really got slower (or never finishes) fails.
         */
        const val SEARCH_INDEX_READ_LIMIT_MS = 60_000L

        /**
         * The drive's day theme and label checks start once this much of the 5.6 km trip is left: about
         * 1.7 km in, among named streets, with room for the checks to take 4 minutes at 1× (10 m/s) and
         * still leave the car over 1 km out, where the parking checks begin.
         */
        const val DAY_CHECKS_AT_M = 3_900.0

        /**
         * The drive speeds up to cover the dull middle only while at least this much of the trip is left — safely
         * clear of the parking approach ([ParkingCalloutCheck.SLOW_AT_M], ~2 km). On the emulator's slowest frames
         * the 1× checks can drag the car below this; the test then skips the speed-up and approaches at 1×, with
         * road to spare, so a slow runner can never race the car past the parking callout.
         */
        const val SPEED_UP_MIN_REMAINING_M = 2_600.0
    }
}
