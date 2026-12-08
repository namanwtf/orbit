package org.orbitmaps.app.e2e

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.TrafficStats
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestName
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.MainActivity
import org.orbitmaps.app.OrbitApp
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.bearing
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.geo.inBbox
import org.orbitmaps.app.map.MapGate
import org.orbitmaps.app.map.MapTrace
import org.orbitmaps.app.nav.TravelMode
import org.orbitmaps.app.packs.InstalledRegion
import org.orbitmaps.app.packs.PackKind
import org.orbitmaps.app.routing.RoutingMode
import org.orbitmaps.app.routing.RoutingPrefs
import org.orbitmaps.app.settings.OrbitSettings
import org.orbitmaps.app.settings.ThemeMode
import org.orbitmaps.app.settings.TravelPrefs
import uniffi.ferrostar.Route
import java.util.Locale
import java.util.regex.Pattern

/**
 * Shorter end-to-end scenarios next to [OrbitE2ETest]'s full drive, each on
 * its own and from a known state, in the test region (Amsterdam by default):
 *
 *  - [placeFromMapLink]: another app opens a `geo:` link → the place card
 *    names the place → Directions → route options, routed on the phone;
 *  - [walkWithTurnCard]: Walk picked in the route sheet → simulated walk with
 *    the turn card, the arrow puck and no speed-limit sign;
 *  - [rerouteOnDevice]: real (not simulated) guidance on GPS fixes the test
 *    feeds through the platform's test provider ([MockGps]); the fixes leave
 *    the route and a new route must be computed on the phone, with no byte
 *    sent, and the map must draw it from the car with none of the old route
 *    left (read back from MapLibre, [RouteOnMap]; `-e reroute false` skips it).
 *
 * Each test installs the region through PackStore when it is missing (the
 * drive test normally installed it already through the UI), resets the
 * settings, travel mode and routing mode, and writes its own
 * `metrics-<test>.json` and `<test>-NN-*.png` screenshots to the output folder.
 * apps/android/tools/e2e/run-e2e.sh runs each in its own instrumentation (a
 * fresh app process). They are written to run together in one process too
 * (each resets its own state), but only the one-per-process path is what CI
 * runs.
 *
 * Arguments (besides [E2eArgs]): `link` (geo: URI), `linkName` (the label the
 * card must show), `walkSeconds`, `reroute` (true/false), `start` ("lat,lon"
 * where the fed GPS starts for the reroute test).
 */
@RunWith(AndroidJUnit4::class)
@LargeTest
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class ScenarioE2ETest {
    @get:Rule
    val testName = TestName()

    private val args = E2eArgs.fromInstrumentation()
    private val extra: Bundle = InstrumentationRegistry.getArguments()
    private val link = extra.getString("link") ?: "geo:52.3600,4.8852?q=52.3600,4.8852(Rijksmuseum)"
    private val linkName = extra.getString("linkName") ?: "Rijksmuseum"
    private val linkPoint: LngLat = Regex("""q=(-?[\d.]+),(-?[\d.]+)""").find(link)?.let { LngLat(it.groupValues[2].toDouble(), it.groupValues[1].toDouble()) }
        ?: LngLat(4.8852, 52.3600)
    private val walkSeconds = extra.getString("walkSeconds")?.toIntOrNull() ?: 20

    /** Amsterdam Centraal, where run-e2e.sh puts the emulator's GPS (GEO_FIX) and where the fed GPS starts. */
    private val start: LngLat = extra.getString("start")?.split(',')?.mapNotNull { it.trim().toDoubleOrNull() }?.takeIf { it.size == 2 }
        ?.let { LngLat(it[1], it[0]) } ?: LngLat(4.90096, 52.37743)

    private val report = E2eReport()
    private val app: OrbitApp get() = OrbitApp.instance
    private val pkg: String get() = app.packageName
    private val uid = Process.myUid()
    private val ui get() = Device.ui
    private lateinit var name: String
    private lateinit var s: E2eUi
    private var monitor: SocketMonitor? = null
    private var gps: MockGps? = null
    private var vm: AppViewModel? = null
    private var downloadedHere = false
    private val phases = LinkedHashSet<String>()

    @Before
    fun setUp() {
        name = testName.methodName
        s = E2eUi(report, args.outDir, name)
        Device.sh("mkdir -p ${args.outDir}/screenshots")
        Device.sh("rm -f ${args.outDir}/metrics-$name.json")
        val perms = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        for (p in perms) {
            if (Build.VERSION.SDK_INT >= 28) Device.instrumentation.uiAutomation.grantRuntimePermission(pkg, p)
            else Device.sh("pm grant $pkg $p")
        }
        // Routing on the phone over the pack, Drive (the last mode picked is remembered), default
        // settings apart from the pack server, a fixed theme for comparable screenshots and no voice.
        RoutingPrefs(app).set(RoutingMode.ON_DEVICE)
        TravelPrefs(app).setMode(TravelMode.DRIVE)
        app.settings.update { old ->
            // Private mode: no online map, search or routing fallback; only the test pack server is reached.
            OrbitSettings(packsBaseUrl = args.packsUrl, privateMode = true, theme = ThemeMode.DAY, voice = false, simulate = false, activeRegion = old.activeRegion)
        }
        report.metric("test", name)
        report.metric("device", "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.SUPPORTED_ABIS.firstOrNull()}")
        report.metric("app_locale", Locale.getDefault().toLanguageTag())
        report.metric("units", app.units().system.name)
        report.metric("route_source", "on device (pack routing tiles)")
        monitor = SocketMonitor(uid, args.allowedIps).also { it.start() }
    }

    @After
    fun tearDown() {
        // A failed step can leave guidance running; end it so the next test starts from the map.
        vm?.let { m -> if (m.nav.value.active) Device.instrumentation.runOnMainSync { m.stopNavigation() } }
        gps?.close()
        gps = null
        // Animations are a device setting that outlives the test: always back to the run's 0.
        runCatching { Device.animations(false) }
        monitor?.stop()
        TravelPrefs(app).setMode(TravelMode.DRIVE)
        Device.anyActivity()?.let { a -> Device.instrumentation.runOnMainSync { a.finish() } }
        vm = null
    }

    // ---- 1. Map link --------------------------------------------------------------

    /** A `geo:` link from another app opens the place card; Directions gives route options computed on the phone. */
    @Test
    fun placeFromMapLink() = scenario {
        report.step("link filter") {
            val resolved = Device.instrumentation.targetContext.packageManager
                .queryIntentActivities(Intent(Intent.ACTION_VIEW, Uri.parse(link)), 0)
                .any { it.activityInfo.packageName == pkg }
            report.check("app", "geo: links are offered to Orbit", resolved, resolved, "true", "intent filter in the manifest")
        }
        ensureRegion()
        openLink()
        placeCard(screenshot = true)
        routeOptions(screenshot = true)
    }

    // ---- 2. Walking ---------------------------------------------------------------

    /** Walk in the route sheet, then a simulated walk: turn card, arrow puck (not the car), no speed-limit sign. */
    @Test
    fun walkWithTurnCard() = scenario {
        ensureRegion()
        openLink()
        placeCard(screenshot = false)
        routeOptions(screenshot = false)
        val m = model()

        report.step("walk mode") {
            val tapped = SystemClock.uptimeMillis()
            s.click(By.desc(TravelMode.WALK.label), "the Walk tab in the route sheet")
            // The note under the option cards follows the mode the shown routes were asked for.
            s.need(By.textStartsWith("Walking routes"), 60_000, "walking route options (pedestrian routing failed?)")
            val r = m.routing.value
            report.check("app", "routes asked for on foot", r.choice.mode == TravelMode.WALK && r.routes.isNotEmpty(), "${r.choice.mode.label}, ${r.routes.size} routes", "Walk, ≥ 1")
            report.check("app", "Walk remembered as the travel mode", m.travel.value.mode == TravelMode.WALK, m.travel.value.mode.label, "Walk")
            r.routes.firstOrNull()?.let { report.metric("walk_route_m", it.length.toInt()) }
            routeShown("walk_options", tapped)
            s.screenshot("walk-options", "Walking route options to $linkName")
        }

        report.step("simulated walk") {
            s.click(By.text("Simulate"), "Simulate")
            s.need(By.descStartsWith("In "), 30_000, "the turn card")
            val began = System.currentTimeMillis()
            var samples = 0
            var limitSeen = ""
            var cameraSeen = false
            var shotTaken = false
            while (System.currentTimeMillis() - began < walkSeconds * 1000L) {
                Thread.sleep(2_500)
                if (ui.findObject(By.text("You have arrived")) != null) break
                samples++
                val limit = ui.findObject(By.descStartsWith("Speed limit")) ?: ui.findObject(By.descStartsWith("Estimated speed limit"))
                if (limit != null && limitSeen.isEmpty()) limitSeen = limit.contentDescription ?: "sign"
                if (ui.findObject(By.desc("Speed camera alert")) != null) cameraSeen = true
                if (!shotTaken && System.currentTimeMillis() - began >= walkSeconds * 500L) {
                    s.screenshot("walking", "Simulated walk to $linkName: turn card, arrow puck, no speed-limit sign")
                    shotTaken = true
                }
            }
            if (!shotTaken) s.screenshot("walking", "Simulated walk to $linkName")
            val nav = m.nav.value
            report.metric("walk_simulated_s", (System.currentTimeMillis() - began) / 1000)
            report.metric("walk_travelled_m", nav.hud?.travelled?.toInt())
            report.check("app", "navigation on foot", nav.active && nav.mode == TravelMode.WALK, if (nav.active) nav.mode.label else "not navigating", "Walk")
            report.check("ui", "turn card while walking", ui.findObject(By.descStartsWith("In ")) != null || ui.findObject(By.text("You have arrived")) != null,
                "after ${samples} samples", "shown")
            report.check("ui", "no speed-limit sign while walking", limitSeen.isEmpty(), limitSeen.ifEmpty { "none" }, "none", "$samples samples, 2.5 s apart")
            report.check("ui", "no speed-camera alert while walking", !cameraSeen, cameraSeen, "false")
            checkArrowPuck()
        }

        endNavigation()
    }

    /**
     * The car sprite is an Image (64 dp, ImageView to accessibility); the arrow
     * a 44 dp drawing. Both are described "Your position" (ui/NavHud.kt).
     */
    private fun checkArrowPuck() {
        val puck = ui.findObject(By.desc("Your position"))
        if (puck == null) {
            report.check("ui", "arrow puck, not the car sprite", false, "no puck found", "arrow")
            return
        }
        val density = Device.instrumentation.targetContext.resources.displayMetrics.density
        val widthDp = puck.visibleBounds.width() / density
        // By class: the bounds of a rotated drawing grow (a 44 dp arrow at 45° measures ~62 dp).
        val sprite = puck.className == "android.widget.ImageView"
        report.check("ui", "arrow puck, not the car sprite", !sprite, String.format(Locale.ROOT, "%s, %.0f dp", puck.className, widthDp), "arrow (44 dp)")
    }

    // ---- 3. Reroute ---------------------------------------------------------------

    /**
     * Guidance on GPS (not the simulator), on fixes this test feeds: along the
     * route for a few hundred metres, then a wrong turn straight away from it.
     * Ferrostar must notice and the phone must compute a new route from the
     * pack (OfflineRouteProvider), without any network traffic.
     */
    @Test
    fun rerouteOnDevice() {
        if (extra.getString("reroute") == "false") {
            report.note("skipped (-e reroute false)")
            Device.writeFile("${args.outDir}/metrics-$name.json", report.toJson())
            assumeTrue("reroute test switched off", false)
        }
        scenario {
            ensureRegion()
            report.step("mock gps") {
                val g = MockGps(Device.instrumentation.targetContext)
                gps = g
                val err = g.start(TestFix(start, null, 0.0))
                report.check("app", "test GPS provider", err == null, err ?: "on", "on", "LocationManager test provider for \"gps\"")
                if (err != null) throw StepFailed("GPS fixes cannot be fed: $err")
            }
            openLink()
            placeCard(screenshot = false)
            routeOptions(screenshot = false, fixNear = start)
            val m = model()
            val engine = app.navigation

            lateinit var original: Route
            lateinit var plan: OffRoutePlan
            report.step("start guidance") {
                // Stand where the chosen route starts (the road next to the GPS point it was asked from),
                // so the first fixes of the trip are on the route.
                val chosen = m.routing.value.let { it.routes.getOrNull(it.selected) } ?: throw StepFailed("no route selected")
                val first = chosen.line.first()
                val heading = if (chosen.line.size > 1) bearing(first, chosen.line[1]) else null
                gps!!.follow(listOf(TestFix(first, heading, 0.0)))
                Thread.sleep(2_000)
                s.click(By.text("Start"), "Start (guidance on GPS)")
                s.need(By.descStartsWith("In "), 45_000, "the turn card")
                report.check("app", "guidance follows GPS (not the simulator)", !engine.isSimulating.value && !m.nav.value.simulating, engine.isSimulating.value, "false")
                original = engine.route.value ?: throw StepFailed("no route in the navigation engine")
                val line = original.geometry.map { LngLat(it.lng, it.lat) }
                plan = OffRoute.plan(line) ?: throw StepFailed("route too short or twisted for a wrong turn (${original.distance.toInt()} m)")
                report.metric("reroute_plan", String.format(Locale.ROOT, "leave the route after %.0f m, %s turn, then %d m straight (≥ %.0f m off the route)",
                    plan.departAtM, if (plan.turnDeg > 0) "right" else "left", plan.awayM.toInt(), plan.minOffsetM))
            }

            var txAtStart = 0L
            report.step("follow the route") {
                // Close the idle keep-alive connections first (pack download), so their teardown is not counted.
                app.http.connectionPool.evictAll()
                Thread.sleep(1_000)
                phase("drive")
                txAtStart = TrafficStats.getUidTxBytes(uid)
                // Animations on from here to the last picture of the reroute, as on a phone (the car glides
                // between fixes); the other scenarios and the rest of the run keep them off.
                report.metric("animator_scale_reroute", Device.animations(true))
                gps!!.follow(plan.onRoute)
                Device.waitFor(plan.onRoute.size * 1_000L + 15_000, 500) { gps!!.remaining() == 0 }
                Thread.sleep(1_500)
                val same = engine.route.value === original
                report.check("app", "no reroute while on the route", same, if (same) "same route" else "rerouted", "same route", "${plan.onRoute.size} fixes along it")
                val hud = m.nav.value.hud
                report.check("app", "on route while following it", hud != null && !hud.offRoute, hud?.let { if (it.offRoute) "off route" else "on route" } ?: "no HUD", "on route")
                report.metric("followed_m", hud?.travelled?.toInt())
                s.screenshot("on-route", "Guidance on fed GPS fixes, on the route")
            }

            lateinit var rerouted: Route
            report.step("wrong turn") {
                phase("reroute")
                val left = System.currentTimeMillis()
                gps!!.follow(plan.away)
                val got = Device.waitFor(plan.away.size * 1_000L + 45_000, 250) { engine.route.value.let { it != null && it !== original } }
                if (!got) {
                    val hud = m.nav.value.hud
                    throw StepFailed("no new route within ${plan.away.size + 45} s of leaving the route (HUD: ${if (hud?.offRoute == true) "off route" else "on route"}, recalculating ${m.nav.value.recalculating})")
                }
                rerouted = engine.route.value!!
                val at = gps!!.position()?.position
                report.metric("reroute_after_s", (System.currentTimeMillis() - left) / 1000.0)
                report.metric("reroute_route_m", rerouted.distance.toInt())
                val first = rerouted.geometry.firstOrNull()?.let { LngLat(it.lng, it.lat) }
                val last = rerouted.geometry.lastOrNull()?.let { LngLat(it.lng, it.lat) }
                val fromHere = if (first != null && at != null) haversine(first, at) else null
                report.check("app", "new route starts where the car is", fromHere != null && fromHere <= 250, fromHere?.toInt()?.let { "$it m" } ?: "n/a", "≤ 250 m")
                val toDest = last?.let { haversine(it, linkPoint) }
                report.check("app", "new route still ends at $linkName", toDest != null && toDest <= 300, toDest?.toInt()?.let { "$it m" } ?: "n/a", "≤ 300 m")
                report.check("app", "reroute computed on the device", engine.mode == RoutingMode.ON_DEVICE, engine.mode.name, "ON_DEVICE")
            }

            report.step("rerouted") {
                // The new route as it arrives, the car still where the wrong turn left it: on the new route
                // when it carries on the way the car drives, else apart from it with a dotted link from the
                // car to where the route starts (nav/RouteLink).
                Device.waitFor(10_000, 250) { m.nav.value.let { n -> !n.recalculating && n.route?.route === rerouted && n.hud != null } }
                val line = rerouted.geometry.map { LngLat(it.lng, it.lat) }
                val oldLine = original.geometry.map { LngLat(it.lng, it.lat) }
                // For the report: the map as the new route reaches it (MapLibre may still draw the old one).
                routeOnMap("rerouted_at_once", line, oldLine)
                val apart = m.nav.value.hud?.let { h -> if (h.onRouteLine) 0.0 else OffRoute.distanceTo(line, h.position) }
                report.metric("car_apart_from_new_route_m", apart?.toInt())
                // What the map draws for the new route, read back from MapLibre: the new line, none of the old,
                // none of it grey as driven ahead of the car (the driven part is per route), and the line
                // under the car or the link to it. Waited for, not slept: on the CI emulator MapLibre draws
                // under one frame a second while the camera follows, so a source set at the reroute shows
                // seconds later (the screenshot taken 2 s after it still had the old route).
                val drawn = awaitRouteOnMap("rerouted", line, oldLine) { d, progress -> d.newRouteDrawn && d.drivenUpTo(progress) && d.reachesCar }
                val progress = m.nav.value.hud?.travelled ?: 0.0
                report.check("ui", "new route drawn after the reroute", drawn?.newRouteDrawn == true, drawn?.describe() ?: "no map", "the route source on the new route, nothing of the old")
                report.check(
                    "ui", "nothing of the new route drawn as driven", drawn?.drivenUpTo(progress) == true,
                    drawn?.drivenAlongNewM?.toInt()?.let { "$it m" } ?: "no map", "≤ ${(progress + RouteOnMap.DRIVEN_SLACK_M).toInt()} m (the car's progress on it + ${RouteOnMap.DRIVEN_SLACK_M.toInt()} m)",
                )
                report.check("ui", "new route or the link to it at the car", drawn?.reachesCar == true, drawn?.describe() ?: "no map", "route features around the car, or the dotted link drawn")
                s.screenshot("rerouted", "After the wrong turn: new route computed on the phone, drawn from the car (or linked to it while apart)")
                // Drive onto the new route so guidance settles on it.
                gps!!.follow(OffRoute.along(line, 0.0, 150.0, 10.0))
                val settled = Device.waitFor(30_000, 500) { m.nav.value.let { n -> n.hud?.offRoute == false && !n.recalculating } }
                report.check("app", "guidance back on a route after the reroute", settled, if (settled) "on route" else "off route or recalculating", "on route")
                ui.wait(Until.gone(By.text("Rerouting…")), 10_000)
                val card = Device.find(By.descStartsWith("In "), 10_000) != null
                report.check("ui", "turn card after the reroute", card, card, "true")
                val tx = TrafficStats.getUidTxBytes(uid)
                if (tx == TrafficStats.UNSUPPORTED.toLong() || txAtStart == TrafficStats.UNSUPPORTED.toLong()) {
                    report.note("TrafficStats unsupported on this device: reroute bytes not measured")
                } else {
                    report.check("privacy", "bytes sent while guiding and rerouting offline", tx - txAtStart <= args.maxDriveTxBytes, tx - txAtStart, "≤ ${args.maxDriveTxBytes} B",
                        "TrafficStats, every socket of the app's uid")
                }
                report.metric("mock_fixes_sent", gps!!.sent.get())
                // No settle(): the follow camera keeps drawing while guiding.
                Thread.sleep(2_000)
                val onLine = awaitRouteOnMap("rejoined", line, oldLine) { d, _ -> d.newRouteDrawn && d.renderedNearCar > 0 }
                report.check("ui", "new route drawn under the car", onLine != null && onLine.newRouteDrawn && onLine.renderedNearCar > 0, onLine?.describe() ?: "no map", "route features rendered around the car")
                s.screenshot("rejoined", "On the new route: the link to it faded out")
                Device.animations(false)
            }

            endNavigation()
        }
    }

    // ---- Shared steps -------------------------------------------------------------

    /** Runs [block], keeps the screen and view tree on failure, writes metrics-<test>.json and fails on any failed check. */
    private fun scenario(block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            // report.step records a failure inside a step; one outside every step is recorded here.
            if (report.failures.isEmpty()) report.failures.add(t.toString())
            runCatching { s.screenshot("failure", "Screen when the test stopped: $t") }
            runCatching { s.dumpUi("failure-ui") }
        } finally {
            finishPrivacyChecks()
            Device.writeFile("${args.outDir}/metrics-$name.json", report.toJson())
        }
        if (report.failures.isNotEmpty()) fail("Orbit e2e $name: ${report.failures.size} failed\n - " + report.failures.joinToString("\n - "))
    }

    /** The test region with every default file, installed through PackStore (not the UI) when missing. */
    private fun ensureRegion(): InstalledRegion = report.step("region") {
        fun complete(r: InstalledRegion) = PackKind.DEFAULT.all { r.file(it) != null }
        val installed = app.packs.installed().filter(::complete)
        val have = installed.firstOrNull { inBbox(it.pack.bbox, linkPoint) } ?: installed.firstOrNull()
        val region = if (have != null) {
            report.metric("region_source", "already installed")
            have
        } else {
            phase("download")
            val started = System.currentTimeMillis()
            val r = runBlocking {
                withTimeout(300_000) {
                    val manifest = app.packs.fetchManifest(args.packsUrl)
                    val pack = manifest.regions.firstOrNull { inBbox(it.bbox, linkPoint) } ?: manifest.regions.firstOrNull()
                        ?: throw StepFailed("no region in ${args.packsUrl}packs.json")
                    app.packs.install(args.packsUrl, pack, PackKind.DEFAULT)
                }
            }
            downloadedHere = true
            report.metric("region_source", "installed through PackStore from ${args.packsUrl}")
            report.metric("pack_install_s", (System.currentTimeMillis() - started) / 1000.0)
            r
        }
        if (!complete(region)) throw StepFailed("region ${region.pack.id} is missing files")
        report.metric("region", "${region.pack.name} (${region.pack.id}, version ${region.pack.version})")
        report.check("app", "$linkName inside the test region", inBbox(region.pack.bbox, linkPoint), region.pack.bbox, "contains ${linkPoint.lat},${linkPoint.lon}")
        app.settings.update { it.copy(activeRegion = region.pack.id) }
        phase("browse")
        region
    }

    /** Starts Orbit the way another app's "open in maps" does: ACTION_VIEW with the link. */
    private fun openLink(): Activity = report.step("open link") {
        val ctx = Device.instrumentation.targetContext
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link)).setClass(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        ctx.startActivity(intent)
        s.need(By.text(linkName), 30_000, "the place card for $linkName (from $link)")
        val activity = Device.resumedActivity() ?: throw StepFailed("MainActivity is not resumed")
        s.frames = MapFrames.attach(activity)
        var model: AppViewModel? = null
        Device.instrumentation.runOnMainSync { model = ViewModelProvider(activity as ComponentActivity)[AppViewModel::class.java] }
        vm = model
        activity
    }

    private fun model(): AppViewModel = vm ?: throw StepFailed("no view model (the app did not start)")

    /** The route as the map draws it now (RouteOnMap), with the guidance state, as metrics under [what]. */
    private fun routeOnMap(what: String, line: List<LngLat>, oldLine: List<LngLat>): RouteOnMap.Sample? {
        val f = s.frames ?: return null
        val n = model().nav.value
        val h = n.hud
        val sample = RouteOnMap(f).sample(line, oldLine, h?.position, n.route?.takeIf { it.line == line }?.trail)
        report.metric("${what}_map", sample?.describe())
        report.metric(
            "${what}_guidance",
            h?.let {
                String.format(
                    Locale.ROOT, "travelled %.0f m of %.0f, %s, %s, next in %.0f m, remaining %.0f m, car %.0f m from the new route, fixes queued %d, same route %b",
                    it.travelled, it.routeLength, if (it.onRouteLine) "on the line" else "apart", if (it.offRoute) "off route" else "on route",
                    it.distanceToNext, it.remainingM, OffRoute.distanceTo(line, it.position), gps?.remaining() ?: -1, n.route?.line == line,
                )
            },
        )
        if (MapTrace.enabled) {
            val now = SystemClock.uptimeMillis()
            val changes = MapTrace.between(now - 15_000, now).filter { it.what.startsWith("source:orbit-route") || it.what == MapGate.ROUTE_GRADIENT || it.what == MapGate.ROUTE_AHEAD }
            report.metric("${what}_route_changes", MapTrace.describe(changes, now))
        }
        return sample
    }

    /** [routeOnMap] until [ok] (at most [timeoutMs]); the last sample. */
    private fun awaitRouteOnMap(
        what: String,
        line: List<LngLat>,
        oldLine: List<LngLat>,
        timeoutMs: Long = 15_000,
        ok: (RouteOnMap.Sample, Double) -> Boolean,
    ): RouteOnMap.Sample? {
        val f = s.frames ?: return null
        val started = SystemClock.uptimeMillis()
        Device.waitFor(timeoutMs, 250) {
            val n = model().nav.value
            val h = n.hud
            RouteOnMap(f).sample(line, oldLine, h?.position, n.route?.takeIf { it.line == line }?.trail)?.let { ok(it, h?.travelled ?: 0.0) } == true
        }
        report.metric("${what}_wait_ms", SystemClock.uptimeMillis() - started)
        return routeOnMap(what, line, oldLine)
    }

    /** Route options on screen: fitted, drawn and wholly above the sheet (RoutePreview), then the UI at rest. */
    private fun routeShown(what: String, sinceMs: Long) {
        val f = s.frames
        if (f != null) RoutePreview(report, f, model()).await(what, linkName, sinceMs) else s.settle()
        ui.waitForIdle(3_000)
    }

    private fun placeCard(screenshot: Boolean) = report.step("place card") {
        s.need(By.text("Directions"), 10_000, "Directions on the place card")
        val coords = ui.findObject(By.descStartsWith("Coordinates "))
        report.check("ui", "place card shows the coordinates", coords != null, coords?.contentDescription ?: "none", "Coordinates …")
        val card = model().savedPlaces.card.value?.place
        val off = card?.let { haversine(it.position, linkPoint) }
        report.check("app", "place card at the link's position", off != null && off < 5, off?.let { String.format(Locale.ROOT, "%.1f m", it) } ?: "no card", "< 5 m")
        if (screenshot) {
            s.settle()
            s.screenshot("place-card", "Place card opened from $link")
        }
    }

    /**
     * Directions from the place card, from the GPS position (never the map
     * centre, which is the place itself after the link), to route options.
     */
    private fun routeOptions(screenshot: Boolean, fixNear: LngLat? = null) = report.step("route options") {
        val m = model()
        val fix = Device.waitFor(30_000, 250) {
            m.location.value?.let { l -> fixNear == null || haversine(LngLat(l.longitude, l.latitude), fixNear) < 150 } == true
        }
        if (!fix) throw StepFailed("no GPS position${fixNear?.let { " near ${it.lat},${it.lon}" } ?: ""} within 30 s (run-e2e.sh sets it with adb emu geo fix)")
        m.location.value?.let { report.metric("gps_start", String.format(Locale.ROOT, "%.5f,%.5f", it.latitude, it.longitude)) }
        app.http.connectionPool.evictAll()
        Thread.sleep(500)
        phase("route")
        val tx0 = TrafficStats.getUidTxBytes(uid)
        val started = System.currentTimeMillis()
        val tapped = SystemClock.uptimeMillis()
        s.click(By.text("Directions"), "Directions")
        s.need(By.text("Simulate"), 60_000, "route options (on-device routing failed?)")
        report.metric("route_s", (System.currentTimeMillis() - started) / 1000.0)
        val r = m.routing.value
        report.check("app", "route options to $linkName", r.destination?.name == linkName && r.routes.isNotEmpty(), "${r.routes.size} to ${r.destination?.name}", "≥ 1 to $linkName")
        report.metric("route_options", r.routes.joinToString(" / ") { "${(it.length / 100).toInt() / 10.0} km, ${(it.duration / 60).toInt()} min" })
        val end = r.routes.firstOrNull()?.line?.lastOrNull()?.let { haversine(it, linkPoint) }
        report.check("app", "route ends at $linkName", end != null && end <= 300, end?.toInt()?.let { "$it m" } ?: "n/a", "≤ 300 m")
        report.check("app", "routed on the device", app.navigation.mode == RoutingMode.ON_DEVICE, app.navigation.mode.name, "ON_DEVICE")
        val tx = TrafficStats.getUidTxBytes(uid)
        if (tx != TrafficStats.UNSUPPORTED.toLong() && tx0 != TrafficStats.UNSUPPORTED.toLong()) {
            report.check("privacy", "bytes sent while routing", tx - tx0 <= args.maxDriveTxBytes, tx - tx0, "≤ ${args.maxDriveTxBytes} B", "TrafficStats, every socket of the app's uid")
        }
        if (screenshot) {
            routeShown("route_options", tapped)
            s.screenshot("route-options", "Route options to $linkName, computed on the phone")
        }
        phase("browse")
    }

    /**
     * End navigation as a person does: Done once arrived, otherwise the trip
     * pill's red button, which asks "End navigation?" as Back does
     * (ui/NavHud.kt TripPill → AppViewModel.requestEndNavigation); the
     * question is answered with End.
     */
    private fun endNavigation() = report.step("end navigation") {
        // One lookup for both, so an arrival between two lookups cannot hide the button.
        val button = Device.find(By.desc(Pattern.compile("Done|End navigation")), 10_000)
            ?: throw StepFailed("not found within 10 s: Done or End navigation")
        report.metric("ended_with", button.contentDescription ?: "")
        button.click()
        if (Device.find(By.text("End navigation?"), 1_500) != null) {
            s.click(By.text("End"), "End in the confirmation")
        }
        // Back on the map: the route sheet keeps the destination (Directions again), or the map buttons show.
        val back = Device.waitFor(10_000, 250) { ui.findObject(By.text("Directions")) != null || ui.findObject(By.desc("Offline regions")) != null }
        if (!back) throw StepFailed("not found within 10 s: the map screen after ending guidance")
        report.check("app", "guidance ended", vm?.nav?.value?.active == false, vm?.nav?.value?.active, "false")
    }

    /** What the app is doing now, for the socket monitor; the offline phases are checked at the end. */
    private fun phase(p: String) {
        phases.add(p)
        monitor?.phase = p
    }

    private fun finishPrivacyChecks() {
        val m = monitor ?: return
        m.stop()
        report.metric("socket_samples", m.samples.get())
        for ((phase, peers) in m.peers) report.metric("peers_$phase", peers.sorted().joinToString(", "))
        val readable = m.samples.get() > 0
        report.check("privacy", "socket table readable", readable, "${m.samples.get()} samples, ${m.failedSamples.get()} failed", "> 0", m.lastError ?: "")
        if (!readable) return
        if (downloadedHere) {
            val packHost = E2eArgs.hostOf(args.packsUrl).orEmpty()
            val seen = m.selfTest(packHost)
            report.check("privacy", "monitor saw the pack server connection", seen, seen, "true", "self-test: the region was downloaded in this test")
        }
        val bad = m.violations.sorted()
        report.check("privacy", "connections to hosts other than ${args.allowedIps.sorted().joinToString("/")} or loopback", bad.isEmpty(), bad.size, "0", bad.take(10).joinToString(", "))
        for (phase in listOf("route", "drive", "reroute").filter { it in phases }) {
            val opened = m.opened(phase)
            report.check("privacy", "connections opened while offline ($phase)", opened.isEmpty(), opened.size, "0", opened.joinToString(", "))
        }
    }
}
