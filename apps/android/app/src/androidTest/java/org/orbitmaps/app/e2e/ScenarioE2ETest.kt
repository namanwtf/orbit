package org.orbitmaps.app.e2e

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.graphics.RectF
import android.net.TrafficStats
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.style.layers.BackgroundLayer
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
import org.orbitmaps.app.features.HighwayProfile
import org.orbitmaps.app.features.HighwaySeam
import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.features.RoadStretch
import org.orbitmaps.app.features.RouteFeature
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.location.GpsRequests
import org.orbitmaps.app.ui.NoGpsText
import org.orbitmaps.app.geo.pointAlong
import org.orbitmaps.app.geo.projectOnLine
import org.orbitmaps.app.map.StopMarkers
import org.orbitmaps.app.stops.AheadDetour
import org.orbitmaps.app.stops.AheadStop
import org.orbitmaps.app.ui.HighwayText
import org.orbitmaps.app.ui.OverviewText
import org.orbitmaps.app.geo.bearing
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.geo.inBbox
import org.orbitmaps.app.lanes.LaneDrawing
import org.orbitmaps.app.lanes.LaneView
import org.orbitmaps.app.lanes.ManeuverLanes
import org.orbitmaps.app.map.BorderPrefs
import org.orbitmaps.app.map.CategoryPinMarkers
import org.orbitmaps.app.map.BorderView
import org.orbitmaps.app.map.Borders
import org.orbitmaps.app.map.LaneLayers
import org.orbitmaps.app.map.MapGate
import org.orbitmaps.app.map.MapLook
import org.orbitmaps.app.map.MapLooks
import org.orbitmaps.app.map.MapTheme
import org.orbitmaps.app.map.MapTrace
import org.orbitmaps.app.map.MapWorldPaint
import org.orbitmaps.app.map.MapWorlds
import org.orbitmaps.app.map.RouteLevel
import org.orbitmaps.app.map.TurnArrowLayers
import org.orbitmaps.app.map.TurnArrowRoute
import org.orbitmaps.app.map.TurnArrows
import org.orbitmaps.app.nav.TravelMode
import org.orbitmaps.app.packs.InstalledRegion
import org.orbitmaps.app.packs.PackKind
import org.orbitmaps.app.packs.RegionDownloads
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
 *    names the place → Directions → route options, routed on the phone; then
 *    the link again with the screen out of touch mode (a key event first, as
 *    with a hardware keyboard or a D-pad): the place card, with the search box
 *    unfocused, no keyboard and no search panel;
 *  - [walkWithTurnCard]: Walk picked in the route sheet → simulated walk with
 *    the turn card, the arrow puck and no speed-limit sign;
 *  - [rerouteOnDevice]: real (not simulated) guidance on GPS fixes the test
 *    feeds through the platform's test provider ([MockGps]); the fixes leave
 *    the route and a new route must be computed on the phone, with no byte
 *    sent, and the map must draw it from the car with none of the old route
 *    left (read back from MapLibre, [RouteOnMap]; `-e reroute false` skips it);
 *  - [mapStylesAndBorders]: street and place names on the day map at street
 *    zoom (placed by MapLibre and drawn on screen), a category chip drawing
 *    its places as pins with no list and a map at rest, Settings › Map › Map style
 *    (the gallery, top and scrolled, a look picked there), the browse map in Ink, Paper, Blueprint
 *    and High Contrast (each checked by its colours, [LookOnScreen]), then
 *    Settings › Map › Borders set to India view and the map at zoom 4 over
 *    South Asia with India view's lines drawn; the look and the view are put
 *    back afterwards;
 *  - [mapWorlds]: the gallery's Worlds group, then each world on the browse
 *    map at a city overview (zoom 12) and on the street (zoom 16), each frame
 *    checked by the world's layers and textures in the live style and by its
 *    colours on screen ([WorldOnScreen]); Auto is put back afterwards;
 *  - [addStopAhead]: guidance on fed GPS standing at the start of the route, with
 *    one petrol station seeded just off the route about 1 km ahead on a motorway
 *    stretch laid over the city route (features/HighwaySeam, debug builds only):
 *    the highway-ahead sheet with its "Add stop" chip, the choice with the detour
 *    worked out on the phone, Add as stop (one stop, the marker on the map, the
 *    ETA bar on the new route) and Undo (back to no stop).
 *  - [signBoardOnMap]: guidance on fed GPS to Schiphol, the car stopped short
 *    of the first junction whose destination sign the lane view draws, and
 *    the signboard rendered there (read back from MapLibre), by day and night.
 *  - [routeBadge]: route options to a place with other routes than the selected
 *    one: each other route's time badge rendered as a rounded pill (read back
 *    from MapLibre and from the screen's pixels), by day and night.
 *  - [regionCutToItsBoxDrawnInFull]: a wider extract with nothing at the Dam
 *    ([WideRegion]) as the active region; the app makes the test region active
 *    there (its search, road features and transit), and the tilted, turned
 *    street-zoom map still draws the test region's buildings, street names and
 *    points of interest, by day and night.
 *  - [stalePosition]: fed GPS, then none (indoors): the browse dot turns into
 *    the grey old-position dot within about a minute (read back from the puck's
 *    source and the screen's pixels), by day and night; "Show my position" says
 *    how old it is; fixes again and the dot is blue.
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
 * where the fed GPS starts for the reroute and signboard tests), `signLink`
 * and `signLinkName` (the destination of the signboard test).
 */
@RunWith(AndroidJUnit4::class)
@LargeTest
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class ScenarioE2ETest {
    @get:Rule
    val testName = TestName()

    private val args = E2eArgs.fromInstrumentation()
    private val extra: Bundle = InstrumentationRegistry.getArguments()
    // The place a scenario routes to; [signBoardOnMap] picks another (JUnit makes one instance per test).
    private var link = extra.getString("link") ?: "geo:52.3600,4.8852?q=52.3600,4.8852(Rijksmuseum)"
    private var linkName = extra.getString("linkName") ?: "Rijksmuseum"
    private val linkPoint: LngLat get() = Regex("""q=(-?[\d.]+),(-?[\d.]+)""").find(link)?.let { LngLat(it.groupValues[2].toDouble(), it.groupValues[1].toDouble()) }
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
    private var net: MockNetworkLocation? = null
    private var vm: AppViewModel? = null
    private var downloadedHere = false
    private val phases = LinkedHashSet<String>()

    /** Set while a test may have changed the map style or the Borders view: both go back in [tearDown]. */
    private var restoreLookAndBorders = false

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
            OrbitSettings(packsBaseUrl = args.packsUrl, privateMode = true, theme = ThemeMode.DAY, sound = org.orbitmaps.app.nav.SoundMode.MUTE, simulate = false, activeRegion = old.activeRegion)
        }
        // Past the first-run onboarding, as after the drive test: on a fresh install (CI gives the
        // scenarios an emulator of their own) the app would otherwise open on the welcome screen.
        RegionDownloads.get(app).prefs.finishOnboarding()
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
        // The network test provider first: removing it needs the mock-location permission MockGps gives back.
        net?.close()
        net = null
        gps?.close()
        gps = null
        // Animations are a device setting that outlives the test: always back to the run's 0.
        runCatching { Device.animations(false) }
        monitor?.stop()
        TravelPrefs(app).setMode(TravelMode.DRIVE)
        // The map style and the Borders view are kept on the phone: back to Auto and the phone's default.
        if (restoreLookAndBorders) {
            runCatching { app.settings.update { it.copy(mapLook = MapLooks.AUTO_ID) } }
            runCatching { BorderPrefs.get(app).reset() }
            restoreLookAndBorders = false
        }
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
        report.step("route options at rest") {
            IdleBudget.measure(report, s.frames, pkg, "route_options", "Route options on screen, no input", args.idleSeconds, args.maxIdleFrames)
        }
        // A key event takes the screen out of touch mode, as on a phone used with a hardware keyboard
        // or a D-pad: the window's first focus must not go to the search box (ui/SearchFocusGate).
        report.step("key event") { Device.sh("input keyevent KEYCODE_DPAD_DOWN") }
        linkOutOfTouchMode(openLink(touchMode = false))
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
            // The sheet comes to rest first, so the first tap lands where the tab is.
            s.settle()
            val tapped = SystemClock.uptimeMillis()
            // The tap must reach the app: Walk becomes the travel mode (also checked below), then routes on foot follow.
            s.clickUntil(By.desc(TravelMode.WALK.label), "the Walk tab in the route sheet") { m.travel.value.mode == TravelMode.WALK }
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
                // A real trip opens the satellite panel by itself once, under the turn card, and it closes
                // itself after its countdown (ui/SatelliteAutoOpen); looked for at once, before that runs out.
                val autoSat = Device.find(By.desc("Close satellite positioning"), 15_000) != null
                report.check("ui", "satellite panel opens by itself when a trip on GPS starts", autoSat, if (autoSat) "open" else "not shown", "open")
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
                // The car stops where the wrong turn left it as soon as the new route is there, for the
                // checks of the route as it arrives. Driving on, the rest of the straight line off the roads
                // takes it away from the new route it already stands on (drawn on the line, so no dotted
                // link: nav/RouteLink), up to 50 m within the seconds the CI emulator takes to draw the new
                // route, and past 50 m into a second reroute.
                report.metric("away_fixes_left_at_reroute", gps!!.remaining())
                gps!!.stop()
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
                // The route checked under the car is the one guidance follows now: should it have rerouted
                // again meanwhile, the newest route must be drawn there (and none of the one it replaced).
                val now = m.nav.value.route?.line?.takeIf { it.size >= 2 && it != line }
                report.metric("rerouted_again_before_rejoin", now != null)
                val onLine = awaitRouteOnMap("rejoined", now ?: line, if (now != null) line else oldLine) { d, _ -> d.newRouteDrawn && d.renderedNearCar > 0 }
                report.check("ui", "new route drawn under the car", onLine != null && onLine.newRouteDrawn && onLine.renderedNearCar > 0, onLine?.describe() ?: "no map", "route features rendered around the car")
                s.screenshot("rejoined", "On the new route: the link to it faded out")
                Device.animations(false)
            }

            report.step("standing on the trip") { standingOnTrip(m) }

            // The turn arrow at a real turn ahead, by night and by day (not part of the numbered main drive).
            report.step("turn arrow") { turnArrowShots(m) }

            // Guidance on GPS, as on a phone: the satellite chip opens the panel with its table.
            report.step("satellite panel") {
                SatellitePanelCheck.run(report, "guidance on GPS") { n, caption -> s.screenshot(n, caption) }
            }

            endNavigation()
        }
    }

    /**
     * The car stands still in the middle of a trip (a red light, a jam), guidance on GPS, the camera
     * following, animations on as on a phone: the fed GPS holds the last position at speed 0, one fix a
     * second. Once the follow camera has settled the map must draw (almost) nothing, and the panels
     * too: no frame per fix while nothing on screen changes. The app's GPS request during guidance is
     * read from `dumpsys location`: one fix a second (two on foot), never faster.
     */
    private fun standingOnTrip(m: AppViewModel) {
        val g = gps ?: throw StepFailed("no fed GPS")
        Device.waitFor(20_000, 250) { g.remaining() == 0 }
        report.metric("animator_scale_standing", Device.animations(true))
        try {
            // A few fixes at the same spot first: the car stops there (location/fusion/StationaryDeadband).
            val stopped = Device.waitFor(20_000, 250) { m.nav.value.speed < 0.5 }
            Thread.sleep(3_000)
            report.metric("standing_speed_mps", m.nav.value.speed)
            report.metric("standing_held", m.nav.value.hud?.held)
            if (!stopped) report.note("the trip's speed did not drop under 0.5 m/s within 20 s of the last moving fix")
            val before = g.sent.get()
            IdleBudget.measure(
                report, s.frames, pkg, "standing_on_trip", "Car standing still during guidance (fixes still arriving)",
                args.idleSeconds, args.maxIdleFrames, restTimeoutMs = 30_000,
            )
            report.metric("standing_fixes_sent", g.sent.get() - before)
            val dump = Device.sh("dumpsys location")
            val intervals = SystemState.locationIntervalsMs(dump, pkg)
            report.metric("guidance_gps_intervals_ms", intervals.joinToString(","))
            report.check(
                "battery", "GPS during guidance no faster than one fix a second", intervals.isNotEmpty() && intervals.all { it >= 1_000L },
                intervals.joinToString(", ") { "$it ms" }.ifEmpty { "no request read" }, "≥ 1000 ms each",
                "dumpsys location, the app's requests: " + SystemState.currentRequestLines(dump, pkg).joinToString(" | ").take(1_500),
            )
        } finally {
            Device.animations(false)
        }
    }

    /**
     * The turn arrow (map/TurnArrows) at the next real turn on the route being guided: the car
     * driven on fed fixes to [ARROW_AHEAD_M] before a turn (not the arrival) and held there, the
     * map by night, then by day, each once the arrow is drawn on screen. Pictures for the eye;
     * nothing fails when the route has no turn far enough ahead (noted instead).
     */
    private fun turnArrowShots(m: AppViewModel) {
        val g = gps
        val route = m.nav.value.route
        val from = m.nav.value.hud?.travelled
        if (g == null || route == null || from == null) {
            report.note("turn arrow: no guidance on fed GPS to drive on (GPS ${g != null}, route ${route != null}, HUD ${from != null})")
            return
        }
        val plan = TurnArrowRoute.of(route)
        val candidates = plan.maneuvers.indices.filter { i ->
            val t = plan.maneuvers[i]
            t.turn && t.along - ARROW_AHEAD_M >= from + 20 && TurnArrows.arrow(plan, i) != null
        }
        // Preferably a turn whose maneuver point is its corner (no bend mapped before it), so the
        // whole arrow, head and all, is in the follow camera's view.
        val turn = candidates.firstOrNull { TurnArrows.bendBefore(plan, plan.maneuvers[it].along) == null } ?: candidates.firstOrNull()
        report.metric("turn_arrow_candidates", candidates.joinToString(" ") { i ->
            val t = plan.maneuvers[i]
            "$i@${t.along.toInt()}" + (TurnArrows.bendBefore(plan, t.along)?.let { b -> "(bend ${b.toInt()})" } ?: "")
        })
        if (turn == null) {
            report.note("turn arrow: no turn more than ${ARROW_AHEAD_M.toInt() + 20} m ahead on the route (${route.lineLength.toInt()} m long, at ${from.toInt()} m)")
            return
        }
        val at = plan.maneuvers[turn].along
        g.follow(OffRoute.along(route.line, from, at - ARROW_AHEAD_M, 10.0))
        Device.waitFor(g.remaining() * 1_000L + 20_000, 500) { g.remaining() == 0 }
        Device.waitFor(10_000, 250) { m.nav.value.hud?.let { at - it.travelled <= ARROW_AHEAD_M + 15 } == true }
        try {
            // By day first (the theme the scenario runs in: no style load), then by night.
            for ((theme, label) in listOf(ThemeMode.DAY to "day", ThemeMode.NIGHT to "night")) {
                if (app.settings.value.theme != theme) app.settings.update { it.copy(theme = theme) }
                Thread.sleep(2_000)
                val drawn = Device.waitFor(20_000, 500) { arrowOnScreen() != null }
                Thread.sleep(1_500)
                val hud = m.nav.value.hud
                val ahead = hud?.let { at - it.travelled }
                val shown = plan.target(hud?.travelled ?: from)
                val where = arrowOnScreen()
                val shape = TurnArrows.arrow(plan, turn)
                report.metric(
                    "turn_arrow_${label}_map",
                    String.format(Locale.ROOT, "arrow %.0f…%.0f m (turn at %.0f, car at %.0f, cut at %.0f); ", shape?.start ?: -1.0, shape?.end ?: -1.0, at, hud?.travelled ?: -1.0,
                        TurnArrows.cut(plan, turn, hud?.travelled ?: from)) + arrowOnMap()?.describe,
                )
                report.metric("turn_arrow_${label}_where", arrowPlaces(route, at, shape, hud?.position))
                report.metric(
                    "turn_arrow_$label",
                    String.format(
                        Locale.ROOT, "maneuver %d %.0f m ahead (next step: %s %s in %.0f m), arrow for maneuver %d, head on screen at %s",
                        turn, ahead ?: -1.0, hud?.maneuver?.type ?: "?", hud?.maneuver?.modifier ?: "", hud?.distanceToNext ?: -1.0, shown, where ?: "none",
                    ),
                )
                if (!drawn || shown != turn || ahead == null || ahead !in 50.0..200.0) {
                    report.note("turn arrow ($label): wanted on screen for the turn 50…200 m ahead, got ${where ?: "not drawn"}, maneuver $shown, ${ahead?.toInt()} m")
                }
                s.screenshot("turn-arrow-$label", "The turn arrow at the next turn, ${ahead?.toInt() ?: "?"} m ahead (${if (label == "night") "night" else "day"} theme)")
                if (shape != null) {
                    // One frame of its light sweep, as it runs when the arrow shows: the band near the head, the head lighting up.
                    val cut = TurnArrows.cut(plan, turn, hud?.travelled ?: from)
                    fun sweepData(json: String) = Device.instrumentation.runOnMainSync {
                        s.frames?.map?.style?.getSourceAs<org.maplibre.android.style.sources.GeoJsonSource>(TurnArrowLayers.SWEEP_SOURCE)?.setGeoJson(json)
                    }
                    sweepData(org.orbitmaps.app.map.TurnArrowSweep.geoJson(plan, shape, 0.75, cut))
                    Thread.sleep(800)
                    s.screenshot("turn-arrow-$label-sweep", "The turn arrow's light sweep reaching its head ($label theme)")
                    sweepData(TurnArrows.EMPTY)
                }
            }
        } finally {
            app.settings.update { it.copy(theme = ThemeMode.DAY) }
        }
    }

    /**
     * For the report: on screen (pixels) and against the route line, the car, the turn, the arrow's
     * ends as the test works them out, and the head and tail as the map's arrow data has them.
     */
    private fun arrowPlaces(route: org.orbitmaps.app.nav.RouteInfo, turnAt: Double, shape: org.orbitmaps.app.map.TurnArrow?, car: LngLat?): String {
        val f = s.frames ?: return "no map"
        var out = "no map"
        Device.instrumentation.runOnMainSync {
            val map = f.map ?: return@runOnMainSync
            val style = map.style ?: return@runOnMainSync
            fun px(p: LngLat): String = map.projection.toScreenLocation(LatLng(p.lat, p.lon)).let { "(${it.x.toInt()},${it.y.toInt()})" }
            fun on(d: Double) = org.orbitmaps.app.geo.pointAlong(route.line, route.cum, d).first
            fun along(p: LngLat): Double {
                var best = 0.0
                var bestD = Double.MAX_VALUE
                for (i in route.line.indices) {
                    val d = haversine(route.line[i], p)
                    if (d < bestD) { bestD = d; best = route.cum[i] }
                }
                return best
            }
            val parts = ArrayList<String>()
            car?.let { parts += "car ${px(it)} ~${along(it).toInt()} m" }
            parts += "turn ${px(on(turnAt))} ${turnAt.toInt()} m"
            shape?.let { parts += "test arrow ${px(on(it.start))}…${px(on(it.end))}" }
            val feats = style.getSourceAs<org.maplibre.android.style.sources.GeoJsonSource>(TurnArrowLayers.SOURCE)?.querySourceFeatures(null).orEmpty()
            for (ft in feats) {
                val k = ft.getStringProperty(TurnArrows.KIND)
                when (val g = ft.geometry()) {
                    is org.maplibre.geojson.Point -> LngLat(g.longitude(), g.latitude()).let { parts += "data $k ${px(it)} ~${along(it).toInt()} m" }
                    is org.maplibre.geojson.LineString -> g.coordinates().let { c ->
                        val a = LngLat(c.first().longitude(), c.first().latitude())
                        val b = LngLat(c.last().longitude(), c.last().latitude())
                        parts += "data $k ${px(a)}~${along(a).toInt()}…${px(b)}~${along(b).toInt()} m"
                    }
                    else -> {}
                }
            }
            out = parts.joinToString("; ")
        }
        return out
    }

    /** Where the turn arrow's head is drawn on screen (rounded pixels), or null when none of its body is rendered in view. */
    private fun arrowOnScreen(): String? = arrowOnMap()?.takeIf { it.body > 0 }?.head

    /** What the map draws of the turn arrow now: its body's rendered features, its head's place on screen, and for the report how its layers and data stand. */
    private class ArrowOnMap(val body: Int, val head: String, val describe: String)

    private fun arrowOnMap(): ArrowOnMap? {
        val f = s.frames ?: return null
        var out: ArrowOnMap? = null
        Device.instrumentation.runOnMainSync {
            val map = f.map ?: return@runOnMainSync
            val style = map.style ?: return@runOnMainSync
            val levels = listOf(RouteLevel.GROUND, RouteLevel.RAISED, RouteLevel.TUNNEL)
            val v = f.view
            val all = RectF(0f, 0f, v.width.toFloat(), v.height.toFloat())
            val bodyIds = levels.flatMap { listOf(TurnArrowLayers.core(it), TurnArrowLayers.coreTail(it)) }.filter { style.getLayer(it) != null }
            val headIds = levels.map(TurnArrowLayers::head).filter { style.getLayer(it) != null }
            val body = if (bodyIds.isEmpty()) 0 else map.queryRenderedFeatures(all, *bodyIds.toTypedArray()).size
            val heads = if (headIds.isEmpty()) emptyList() else map.queryRenderedFeatures(all, *headIds.toTypedArray())
            val head = (heads.firstOrNull()?.geometry() as? org.maplibre.geojson.Point)?.let { p ->
                val px = map.projection.toScreenLocation(LatLng(p.latitude(), p.longitude()))
                "(${px.x.toInt()}, ${px.y.toInt()}) of ${v.width}×${v.height}"
            } ?: "not rendered"
            // For the report: the source's features (kind/level), the layers' order next to the route's and the buildings', the zoom.
            val data = style.getSourceAs<org.maplibre.android.style.sources.GeoJsonSource>(TurnArrowLayers.SOURCE)?.querySourceFeatures(null).orEmpty()
                .groupingBy { "${it.getStringProperty(TurnArrows.KIND)}/${it.getStringProperty(TurnArrows.LEVEL)}" }.eachCount()
            val order = style.layers.map { it.id }
            fun at(id: String) = order.indexOf(id)
            val perLayer = (bodyIds + headIds).joinToString(" ") { id -> "${id.removePrefix(TurnArrowLayers.SOURCE)}@${at(id)}:${map.queryRenderedFeatures(all, id).size}" }
            val describe = String.format(
                Locale.ROOT, "zoom %.1f pitch %.0f; data %s; rendered %s; chevrons@%d xray@%d buildings@%d",
                map.cameraPosition.zoom, map.cameraPosition.tilt, data, perLayer,
                at(org.orbitmaps.app.map.RouteExtras.CHEVRONS), at(org.orbitmaps.app.map.OrbitStyle.ROUTE_XRAY), at(org.orbitmaps.app.map.Buildings.EXTRUDED),
            )
            out = ArrowOnMap(body, head, describe)
        }
        return out
    }

    // ---- 3b. Add a stop from the highway ahead -------------------------------------

    /**
     * The city test route has no motorway, so a stretch over the whole route and one petrol station
     * just off it (~1 km ahead, [SEED_OFFSET_M] to the right) are laid on whatever route is guided
     * (features/HighwaySeam, read only in debug builds), fed into the same HighwayAhead the motorway
     * uses, in place of the pack's own stations (a charging point 950 m along this route would come
     * first). Guidance runs on fed GPS that holds the car at the start of the route, so the place stays
     * ahead however slowly the emulator draws. Then: the card, the sheet with the "Add stop" chip, the
     * choice with the detour, Add as stop (stops 0 → 1), the route overview with the stop marker, and
     * Undo there (1 → 0, the route to the one destination again). The phone's accessibility
     * "Time to take action" is raised for the run, which the Undo confirmation honours, so the
     * pictures can wait for the map to settle; it is put back afterwards.
     */
    @Test
    fun addStopAhead() = scenario {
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
        try {
            addStopAheadSteps(m)
        } finally {
            HighwaySeam.lay = null
            runCatching { Device.sh("settings delete secure $A11Y_TIMEOUT_KEY") }
        }
        endNavigation()
    }

    private fun addStopAheadSteps(m: AppViewModel) {
        val stops = { m.routing.value.stops.size to m.nav.value.trip.remaining.size }
        lateinit var place: LngLat
        report.step("seed a place ahead") {
            val chosen = m.routing.value.let { it.routes.getOrNull(it.selected) } ?: throw StepFailed("no route selected")
            val along = minOf(SEED_AHEAD_M, chosen.lineLength * 0.45)
            val (foot, heading) = pointAlong(chosen.line, chosen.cum, along)
            place = offsetBy(foot, heading + 90, SEED_OFFSET_M)
            val seeded = place
            val feature = RoadFeature("fuel", seeded, SEED_NAME, "")
            HighwaySeam.lay = { line, cum ->
                if (line.size < 2 || cum.size != line.size) {
                    null
                } else {
                    val (offset, at) = projectOnLine(line, cum, seeded)
                    HighwaySeam.Lay(HighwayProfile(listOf(RoadStretch(0.0, cum.last()))), listOf(RouteFeature(feature, at, offset)))
                }
            }
            report.metric("seeded_place", String.format(Locale.ROOT, "%.5f,%.5f, %.0f m along the route, %.0f m to its right", seeded.lat, seeded.lon, along, SEED_OFFSET_M))
            // "Time to take action" (Settings › Accessibility): the Undo confirmation stays at least this long.
            Device.sh("settings put secure $A11Y_TIMEOUT_KEY $A11Y_TIMEOUT_MS")
            val am = app.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
            val flags = android.view.accessibility.AccessibilityManager.FLAG_CONTENT_ICONS or
                android.view.accessibility.AccessibilityManager.FLAG_CONTENT_TEXT or android.view.accessibility.AccessibilityManager.FLAG_CONTENT_CONTROLS
            val longer = Build.VERSION.SDK_INT >= 29 && Device.waitFor(10_000, 250) { am.getRecommendedTimeoutMillis(AheadStop.UNDO_MS.toInt(), flags) >= A11Y_TIMEOUT_MS }
            report.metric("undo_timeout_ms", if (Build.VERSION.SDK_INT >= 29) am.getRecommendedTimeoutMillis(AheadStop.UNDO_MS.toInt(), flags) else AheadStop.UNDO_MS)
            if (!longer) report.note("the accessibility timeout did not take: the Undo confirmation keeps its ${AheadStop.UNDO_MS / 1000} s")
            report.check("app", "no stops before", stops() == (0 to 0), stops(), "0 stops")
        }

        report.step("start guidance") {
            val chosen = m.routing.value.let { it.routes.getOrNull(it.selected) } ?: throw StepFailed("no route selected")
            val first = chosen.line.first()
            val heading = if (chosen.line.size > 1) bearing(first, chosen.line[1]) else null
            // The car stands where the route starts; MockGps repeats that fix every second.
            gps!!.follow(listOf(TestFix(first, heading, 0.0)))
            Device.waitFor(15_000, 250) { m.location.value?.let { haversine(LngLat(it.longitude, it.latitude), first) < 20 } == true }
            s.click(By.text("Start"), "Start (guidance on GPS)")
            s.need(By.descStartsWith("In "), 45_000, "the turn card")
            // A real trip opens the satellite panel by itself; closed, as a driver would, so it covers nothing in the pictures.
            Device.find(By.desc("Close satellite positioning"), 10_000)?.let { s.click(By.desc("Close satellite positioning"), "close the satellite panel") }
            phase("drive")
            s.need(By.descStartsWith("$SEED_NAME,"), 60_000, "the seeded petrol station on the highway card")
        }

        val etaBefore = m.nav.value.hud?.remainingS
        val lengthBefore = m.nav.value.route?.length

        report.step("highway sheet") {
            // The card shows only the station: its tap opens the choice, whose "All places ahead" opens the sheet.
            s.settle()
            s.clickUntil(By.descStartsWith("$SEED_NAME,"), "the petrol station on the highway card") { m.aheadStops.choice.value != null }
            report.check("app", "choice opened from the card", m.aheadStops.choice.value?.fromCard == true, m.aheadStops.choice.value?.fromCard, "true")
            s.clickUntil(By.text("All places ahead"), "All places ahead") { m.aheadStops.choice.value == null && Device.find(By.text(HighwayText.TITLE), 0) != null }
            // The row is one TalkBack item (its "Add stop" chip is drawn, not a node of its own): the row, wide, in the sheet.
            s.need(By.descStartsWith("$SEED_NAME,"), 15_000, "the station row in the sheet")
            s.settle()
            drawnForPicture()
            s.screenshot("highway-sheet", "Details of the highway ahead: the seeded petrol station with its \"Add stop\" chip, on the solid sheet")
        }

        report.step("choice with the detour") {
            tapWidest(By.descStartsWith("$SEED_NAME,"), "the station row in the sheet") { m.aheadStops.choice.value?.fromCard == false }
            val ready = Device.waitFor(60_000, 250) { m.aheadStops.choice.value?.detour.let { it != null && it != AheadDetour.Working } }
            val detour = m.aheadStops.choice.value?.detour
            report.check("app", "detour worked out on the phone", ready && detour is AheadDetour.Ready, detour, "Ready")
            s.need(By.textStartsWith("Detour: "), 15_000, "the detour line")
            report.metric("choice_where", m.aheadStops.choice.value?.let { AheadStop.where(it.aheadM, it.side, app.units()) })
            report.metric("choice_detour", (detour as? AheadDetour.Ready)?.let { AheadStop.detour(it.extraS, it.extraM, app.units()) })
            s.settle()
            drawnForPicture()
            s.screenshot("add-stop-choice", "The choice: name, distance ahead and side, the detour worked out on the phone, Add as stop / Show on map / Cancel")
        }

        report.step("add as stop") {
            val old = m.nav.value.route
            s.clickUntil(By.text("Add as stop"), "Add as stop") { m.aheadStops.choice.value == null }
            val added = Device.waitFor(90_000, 250) { stops() == (1 to 1) && m.nav.value.route.let { it != null && it !== old && it.stops.size == 1 } }
            report.check("app", "one stop after Add as stop", added, stops(), "1 stop", "routing stops to trip stops")
            report.check("app", "guidance kept running", m.nav.value.active && !m.nav.value.arrived, m.nav.value.active, "true")
            s.need(By.desc("Undo: remove $SEED_NAME"), 20_000, "the \"Stop added\" confirmation with Undo")
            s.need(By.text(AheadStop.added(SEED_NAME)), 5_000, "\"Stop added\" on the confirmation")
            s.need(By.textStartsWith("Next stop"), 20_000, "the next stop on the trip bar")
            val etaAfter = m.nav.value.hud?.remainingS
            report.metric("eta_s_before_after_add", "${etaBefore?.toInt()} → ${etaAfter?.toInt()}")
            report.metric("route_m_before_after_add", "${lengthBefore?.toInt()} → ${m.nav.value.route?.length?.toInt()}")
            s.settle()
            drawnForPicture()
            val still = m.aheadStops.undo.value != null
            report.check("ui", "Undo still offered when the picture is taken", still, still, "true")
            s.screenshot("stop-added", "After Add as stop: \"Stop added\" with Undo above the trip bar, which now shows the next stop and the new arrival time")
        }

        report.step("stop on the route") {
            // Following at street zoom the stop is ~1 km ahead, off screen (and its tiles not drawn, so the map
            // has no marker to report): the route overview shows the whole route. Pinned ("Stay in overview")
            // so it does not go back to guidance on its own while Undo runs.
            s.clickUntil(By.desc("Route overview"), "Route overview") { Device.find(By.desc("Back to guidance"), 0) != null }
            // Pinned, the back button no longer says it returns by itself (the checked state is on the toggle's row, not its label).
            s.clickUntil(By.text("Stay in overview"), "Stay in overview") { Device.find(By.desc(OverviewText.backDescription(null)), 0) != null }
            val marker = Device.waitFor(30_000, 500) { stopMarkersOnMap() == 1 }
            report.check("ui", "stop marker on the map", marker, stopMarkersOnMap(), "1", "the ${StopMarkers.SOURCE} source, in the route overview")
            s.need(By.desc("Undo: remove $SEED_NAME"), 5_000, "Undo, above the route overview")
            s.settle()
            drawnForPicture()
            s.screenshot("stop-on-route", "The route overview: the added stop's marker on the route, \"Stop added\" with Undo above the overview")
        }

        report.step("undo") {
            val old = m.nav.value.route
            s.clickUntil(By.desc("Undo: remove $SEED_NAME"), "Undo") { m.aheadStops.undo.value == null }
            val back = Device.waitFor(90_000, 250) { stops() == (0 to 0) && m.nav.value.route.let { it != null && it !== old && it.stops.isEmpty() } }
            report.check("app", "no stop after Undo", back, stops(), "0 stops")
            report.check("app", "guidance kept running after Undo", m.nav.value.active && !m.nav.value.arrived, m.nav.value.active, "true")
            val gone = Device.waitFor(30_000, 500) { stopMarkersOnMap() == 0 }
            report.check("ui", "no stop marker after Undo", gone, stopMarkersOnMap(), "0")
            report.metric("eta_s_after_undo", m.nav.value.hud?.remainingS?.toInt())
            s.settle()
            drawnForPicture()
            s.screenshot("undone", "After Undo, in the route overview: the route goes straight to the one destination again")
            s.clickUntil(By.desc("Back to guidance"), "Back to guidance") { Device.find(By.desc("Route overview"), 0) != null }
        }
    }

    /** The screen shows what the view tree holds (a frame drawn after the last change); noted when it never came. */
    private fun drawnForPicture() {
        if (!Device.windowDrawn()) report.note("no frame drawn within 20 s before the picture: it may show the screen before the last change")
    }

    /** Taps the widest node [sel] finds (a sheet row, not the narrower card under the sheet) until [took]. */
    private fun tapWidest(sel: androidx.test.uiautomator.BySelector, what: String, took: () -> Boolean) {
        repeat(3) { n ->
            if (n > 0) s.settle()
            s.need(sel, 15_000, what)
            val target = runCatching { ui.findObjects(sel).maxByOrNull { it.visibleBounds.width() } }.getOrNull()
            val c = target?.let { runCatching { it.visibleCenter }.getOrNull() }
            if (c != null) {
                ui.click(c.x, c.y)
                if (Device.waitFor(5_000, 100) { took() }) return
            }
        }
        throw StepFailed("tapped 3 times, the app never acted on it: $what")
    }

    /**
     * Stops marked in the map's stop source now (map/StopMarkers), by their number; -1 without a map.
     * The source gives a feature once for each drawn tile that holds it (a tile's buffer reaches into
     * its neighbours), so one stop in the zoomed-out overview can come back several times.
     */
    private fun stopMarkersOnMap(): Int {
        var n = -1
        Device.instrumentation.runOnMainSync {
            val style = s.frames?.map?.style ?: return@runOnMainSync
            val features = style.getSourceAs<org.maplibre.android.style.sources.GeoJsonSource>(StopMarkers.SOURCE)?.querySourceFeatures(null) ?: return@runOnMainSync
            n = features.map { f -> f.getNumberProperty("n")?.toInt() ?: f.geometry()?.toJson() }.toSet().size
        }
        return n
    }

    /** [p] moved [m] metres toward [bearingDeg]. */
    private fun offsetBy(p: LngLat, bearingDeg: Double, m: Double): LngLat {
        val r = Math.toRadians(bearingDeg)
        val dLat = m * Math.cos(r) / 110_540.0
        val dLon = m * Math.sin(r) / (111_320.0 * Math.cos(Math.toRadians(p.lat)))
        return LngLat(p.lon + dLon, p.lat + dLat)
    }

    // ---- 4. Map styles and borders ------------------------------------------------

    /**
     * First the day map at street zoom must show street and place names
     * ([labelsOnDayMap]). Then:
     * Settings › Map › Map style lists every look, from the top and scrolled to
     * the end; Use on High Contrast makes it In use. The browse map then in High
     * Contrast, Ink, Paper and Blueprint, each checked by its colours
     * ([LookOnScreen]), and in Auto again. Last, Settings › Map › Borders on
     * India view, and the map at zoom 4 over South Asia drawing India view's
     * lines from the bundled world base (read back from MapLibre). The look and
     * the view also go back in [tearDown], whatever happens here.
     */
    @Test
    fun mapStylesAndBorders() = scenario {
        restoreLookAndBorders = true
        ensureRegion()
        openLink()
        report.step("browse map") {
            s.click(By.desc("Close place card"), "Close on the place card")
            s.need(By.desc("Search places"), 10_000, "the search box on the map")
            placeCamera(linkPoint, LOOK_ZOOM)
        }
        labelsOnDayMap()
        categoryPinsOnMap()

        report.step("map style gallery") {
            openSettings()
            s.click(By.text("Map style"), "the Map style row in Settings › Map")
            // The Worlds group comes first, so its first card is what shows when the gallery opens.
            s.need(By.desc("Use ${MapLooks.WORLDS.first().name}"), 10_000, "the map style gallery")
            ui.waitForIdle(3_000)
            var page = settledLookNames()
            val seen = LinkedHashSet(page)
            fun autoShownInUse() = Device.find(By.desc("${MapLooks.AUTO.name}, in use"), 0) != null
            var autoInUse = autoShownInUse()
            s.screenshot("style-gallery-top", "Settings › Map › Map style: the gallery from the top, the Worlds group first")
            // A page at a time through the list's own scroll action (no fling), to the footnote under the last card;
            // each page read only once the screen shows it and has come to rest ([nextGalleryPage]).
            var pages = 0
            while (pages < 12 && !(Device.find(By.desc("Use ${MapLooks.HIGH_CONTRAST.name}"), 0) != null && Device.find(By.textStartsWith(GALLERY_FOOTNOTE_START), 0) != null)) {
                page = nextGalleryPage(page) ?: break
                pages++
                seen += page
                autoInUse = autoInUse || autoShownInUse()
            }
            report.check("ui", "gallery: the look in use shows In use", autoInUse, if (autoInUse) "Auto, in use" else "not shown", "Auto, in use", "the Auto card, before any pick")
            report.metric("gallery_pages", pages)
            val names = MapLooks.ALL.map { it.name }
            val missing = names.filter { it !in seen }
            report.check("ui", "gallery lists every look", names.size == 18 && missing.isEmpty(), "${names.size - missing.size} of ${names.size}", "18 styles by name (6 worlds, 12 colour looks)",
                if (missing.isEmpty()) seen.joinToString(", ") else "missing: " + missing.joinToString(", "))
            s.click(By.desc("Use ${MapLooks.HIGH_CONTRAST.name}"), "Use on the High Contrast card")
            val inUse = Device.find(By.desc("${MapLooks.HIGH_CONTRAST.name}, in use"), 10_000) != null
            val saved = app.settings.value.mapLook
            report.check("ui", "gallery: Use makes High Contrast In use", inUse && saved == MapLooks.HIGH_CONTRAST.id,
                "${if (inUse) "In use" else "not In use"}, saved $saved", "In use, saved ${MapLooks.HIGH_CONTRAST.id}")
            ui.waitForIdle(3_000)
            s.screenshot("style-gallery-scrolled", "The gallery scrolled to its last cards: High Contrast picked with Use, now In use")
        }

        report.step("back to the map") {
            // Gallery → Settings → map (the map was restyled underneath while Settings was open).
            s.click(By.desc("Back"), "Back from the gallery")
            s.need(By.text("Units"), 10_000, "Settings (its Units row)")
            s.click(By.desc("Back"), "Back from Settings")
            s.need(By.desc("Search places"), 10_000, "the map")
        }
        lookOnMap(MapLooks.HIGH_CONTRAST, set = false)
        for (look in listOf(MapLooks.INK, MapLooks.PAPER, MapLooks.BLUEPRINT)) lookOnMap(look, set = true)

        report.step("auto again") {
            app.settings.update { it.copy(mapLook = MapLooks.AUTO_ID) }
            s.settle(styleChange = true)
            var last: Patch? = null
            val light = Device.waitFor(15_000, 250) { ScreenColours.mapNow()?.first?.also { last = it }?.let { it.luminance >= 0.6 } == true }
            val saved = app.settings.value.mapLook
            report.check("ui", "Auto again: the day map (Theme is Day)", light && saved == MapLooks.AUTO_ID, "${last?.describe() ?: "unread"}, saved $saved",
                "luminance ≥ 0.6, saved ${MapLooks.AUTO_ID}")
        }

        report.step("borders setting") {
            openSettings()
            val india = BorderView.INDIA.label
            if (Device.find(By.text(india), 3_000) == null) {
                scrollForward()
                ui.waitForIdle(2_000)
            }
            s.click(By.text(india), "$india in Settings › Map › Borders")
            val on = Device.waitFor(5_000, 250) { segmentOn(india) }
            val saved = BorderPrefs.get(app).view.value
            report.check("ui", "Borders: India view picked", on && saved == BorderView.INDIA, "${if (on) "selected" else "not selected"}, saved ${saved.id}", "selected, saved ${BorderView.INDIA.id}")
            val note = Device.find(By.textContains("India point of view"), 5_000) != null
            report.check("ui", "Borders: the note says where India view's lines come from", note, note, "true", bordersNoteIndia())
            s.screenshot("borders-setting", "Settings › Map › Borders: India view")
        }

        report.step("borders on the map") {
            s.click(By.desc("Back"), "Back from Settings")
            s.need(By.desc("Search places"), 10_000, "the map")
            placeCamera(SOUTH_ASIA, BORDERS_ZOOM)
            var last: BordersDrawn? = null
            val drawn = Device.waitFor(20_000, 500) { bordersDrawn()?.also { last = it }?.indiaView == true }
            report.metric("borders_india_view_map", last?.describe())
            report.check("ui", "India view: its lines drawn at zoom ${BORDERS_ZOOM.toInt()} over South Asia", drawn, last?.describe() ?: "no map",
                "India view's layers visible and rendered, country lines visible, local lines hidden")
            s.screenshot("borders-india-view-z4", "The map at zoom ${BORDERS_ZOOM.toInt()} over South Asia, Borders on India view (bundled world base)")
        }
    }

    // ---- 5. Map worlds ----------------------------------------------------------------

    /**
     * The gallery's Worlds group (its top and one page down), then each world
     * on the browse map at the city overview and on the street, around the
     * linked place.
     */
    @Test
    fun mapWorlds() = scenario {
        restoreLookAndBorders = true
        ensureRegion()
        openLink()
        report.step("browse map") {
            s.click(By.desc("Close place card"), "Close on the place card")
            s.need(By.desc("Search places"), 10_000, "the search box on the map")
            placeCamera(linkPoint, WORLD_CITY_ZOOM)
        }

        report.step("browsing GPS") {
            // Browsing asks the GPS for a fix every 5 s (10 s in battery saver), never navigation's 1 s.
            var dump = ""
            var intervals = emptyList<Long>()
            Device.waitFor(15_000, 500) {
                dump = Device.sh("dumpsys location")
                intervals = SystemState.locationIntervalsMs(dump, pkg)
                intervals.isNotEmpty()
            }
            report.metric("browse_gps_intervals_ms", intervals.joinToString(","))
            report.check(
                "battery", "GPS while browsing: one fix every 5 s or slower", intervals.isNotEmpty() && intervals.all { it >= BROWSE_GPS_MIN_MS },
                intervals.joinToString(", ") { "$it ms" }.ifEmpty { "no request read" }, "≥ $BROWSE_GPS_MIN_MS ms each",
                "dumpsys location, the app's requests: " + SystemState.currentRequestLines(dump, pkg).joinToString(" | ").take(1_500),
            )
        }

        report.step("worlds in the gallery") {
            openSettings()
            s.click(By.text("Map style"), "the Map style row in Settings › Map")
            s.need(By.desc("Use ${MapLooks.WORLDS.first().name}"), 10_000, "the map style gallery's first world")
            ui.waitForIdle(3_000)
            val header = Device.find(By.text(WORLDS_HEADER), 2_000) != null
            var page = settledLookNames()
            val seen = LinkedHashSet(page)
            s.screenshot("worlds-gallery-top", "Settings › Map › Map style: the Worlds group at the top of the gallery")
            nextGalleryPage(page)?.let {
                page = it
                seen += it
                s.screenshot("worlds-gallery-more", "The Worlds group one page down: the rest of the worlds")
            }
            var pages = 1
            while (pages < 4 && MapLooks.WORLDS.any { it.name !in seen }) {
                page = nextGalleryPage(page) ?: break
                pages++
                seen += page
            }
            val worlds = MapLooks.WORLDS.map { it.name }
            val missing = worlds.filter { it !in seen }
            report.check(
                "ui", "gallery: the Worlds group comes first and lists every world", header && missing.isEmpty(),
                "${if (header) "Worlds header shown" else "no Worlds header"}, ${worlds.size - missing.size} of ${worlds.size}",
                "Worlds at the top, 6 worlds", if (missing.isEmpty()) worlds.joinToString(", ") else "missing: " + missing.joinToString(", "),
            )
            s.click(By.desc("Back"), "Back from the gallery")
            s.need(By.text("Units"), 10_000, "Settings (its Units row)")
            s.click(By.desc("Back"), "Back from Settings")
            s.need(By.desc("Search places"), 10_000, "the map")
        }

        for (look in MapLooks.WORLDS) worldOnMap(look)
    }

    /** The browse map in world [look]: the city overview and the street, each checked and photographed. */
    private fun worldOnMap(look: MapLook) = report.step("world ${look.name}") {
        val started = SystemClock.elapsedRealtime()
        app.settings.update { it.copy(mapLook = look.id) }
        s.settle(styleChange = true)
        val want = WorldOnScreen.WANT.getValue(look.id)
        for ((zoom, frame) in listOf(WORLD_CITY_ZOOM to "city", WORLD_STREET_ZOOM to "street")) {
            placeCamera(linkPoint, zoom)
            val inStyle = worldInStyle(look)
            val day = look.base == MapTheme.DAY
            var last: Triple<Patch, Patch, Shares>? = null
            val ok = Device.waitFor(15_000, 250) { worldNow()?.also { last = it }?.let { (p, a, sh) -> want.ok(p, a, sh) } == true }
            val seen = last?.let { (p, a, sh) -> "${p.describe()}; map ${a.describe()}; ${sh.describe()}" } ?: "unread"
            report.metric("world_${look.id}_$frame", seen)
            report.check(
                "ui", "${look.name}, $frame (zoom ${zoom.toInt()}): its layers and textures in the map style", inStyle.first, inStyle.second,
                "the layers the world adds and every texture it draws with",
            )
            report.check(
                "ui", "${look.name}, $frame (zoom ${zoom.toInt()}): the map in its look", ok && app.settings.value.mapLook == look.id, seen, want.text,
                "a patch of map, most of the map and shares of its pixels",
            )
            // The map's surface opaque everywhere (a see-through pixel shows the black behind it), and
            // in a light world no black at all, past the tiles' edge too. Taken as the display shows it.
            var whole: Shares? = null
            val clean = Device.waitFor(10_000, 250) {
                worldWhole()?.also { whole = it }?.let { it.seeThrough <= 0.002 && (!day || it.black <= 0.002) } == true
            }
            report.check(
                "ui", "${look.name}, $frame: the map drawn opaque under the whole screen${if (day) ", no black past the tiles' edge" else ""}", clean,
                whole?.let { String.format(Locale.ROOT, "%.2f %% see-through, %.2f %% pure black", it.seeThrough * 100, it.black * 100) } ?: "unread",
                if (day) "≤ 0.2 % see-through and ≤ 0.2 % pure black" else "≤ 0.2 % see-through",
                "the map from under the chips to above the navigation bar, edge to edge",
            )
            // The controls as on the base theme: the frosted search bar light by day, dark at night.
            var bar: Patch? = null
            val panel = Device.waitFor(10_000, 250) { searchPanel()?.also { bar = it }?.let { if (day) it.luminance >= 0.85 else it.luminance <= 0.25 } == true }
            report.check(
                "ui", "${look.name}, $frame: the controls as on the ${if (day) "day" else "night"} map", panel, bar?.describe() ?: "unread",
                if (day) "search bar luminance ≥ 0.85 (white frosted panel)" else "search bar luminance ≤ 0.25 (dark frosted panel)",
                "the empty right part of the search bar",
            )
            s.screenshot("world-${look.id}-$frame", "${look.name} at zoom ${zoom.toInt()} (${if (frame == "city") "city overview" else "street"}) around $linkName")
            // The map stands still in a world: the default style's budget. A world frame takes seconds
            // on the CI emulator, so the rest wait (MapFrames.idle) also waits for a frame under way.
            if (frame == "street") {
                IdleBudget.measure(
                    report, s.frames, pkg, "world_${look.id}", "${look.name} at street zoom, no input",
                    args.idleSeconds, args.maxIdleFrames, restTimeoutMs = 30_000,
                )
            }
        }
        report.metric("world_${look.id}_ms", SystemClock.elapsedRealtime() - started)
    }

    /** Does the live style carry [look]'s world: its extra layers and its texture images? */
    private fun worldInStyle(look: MapLook): Pair<Boolean, String> {
        val f = s.frames ?: return false to "no map view"
        val world = look.world ?: return false to "not a world"
        var result = false to "no style"
        Device.instrumentation.runOnMainSync {
            val style = f.map?.style ?: return@runOnMainSync
            val layers = style.layers.map { it.id }.filter { MapWorldPaint.isExtra(it) }
            val images = world.patternIds.filter { style.getImage(it) != null }
            // The background keeps a solid colour (no pattern), the ground texture is its own layer.
            val bg = style.getLayer("background") as? BackgroundLayer
            val solid = bg != null && bg.backgroundPattern.value.isNullOrEmpty() && bg.backgroundColor.value != null
            val ground = world.ground == null || style.getLayer(MapWorldPaint.GROUND) != null
            result = (layers.isNotEmpty() && images.size == world.patternIds.size && solid && ground) to
                "${layers.size} world layer(s) (${layers.take(4).joinToString(", ")}${if (layers.size > 4) ", …" else ""}), " +
                "${images.size} of ${world.patternIds.size} texture(s), background ${if (solid) "solid" else "not solid"}" +
                if (world.ground != null) ", ground layer ${if (ground) "in" else "missing"}" else ""
        }
        return result
    }

    /** Shares of the whole map now (black where nothing is drawn); null when no screenshot could be taken. */
    private fun worldWhole(): Shares? {
        val shot = ScreenColours.grab() ?: return null
        return try {
            Shares.measure(shot, ScreenColours.wholeMap(shot.width, shot.height), MapWorlds.PIXEL_COLOURS)
        } finally {
            shot.recycle()
        }
    }

    /** The frosted search bar's own fill now; null when the bar or a screenshot cannot be read. */
    private fun searchPanel(): Patch? {
        val bar = Device.find(By.desc("Search places"), 0)?.visibleBounds ?: return null
        val shot = ScreenColours.grab() ?: return null
        return try {
            ScreenColours.measure(shot, ScreenColours.panelPart(bar), step = 1)
        } finally {
            shot.recycle()
        }
    }

    /** Colour figures of the map now for the worlds' rules; null when no screenshot could be taken. */
    private fun worldNow(): Triple<Patch, Patch, Shares>? {
        val shot = ScreenColours.grab() ?: return null
        return try {
            val area = ScreenColours.mapArea(shot.width, shot.height)
            Triple(
                ScreenColours.measure(shot, ScreenColours.mapPatch(shot.width, shot.height)),
                ScreenColours.measure(shot, area, step = 3),
                Shares.measure(shot, area, MapWorlds.PIXEL_COLOURS),
            )
        } finally {
            shot.recycle()
        }
    }

    /** The browse map in [look] (set through the settings store when [set], else already picked in the gallery), checked and photographed. */
    private fun lookOnMap(look: MapLook, set: Boolean) = report.step("look ${look.name}") {
        val started = SystemClock.elapsedRealtime()
        if (set) {
            app.settings.update { it.copy(mapLook = look.id) }
            s.settle(styleChange = true)
        } else {
            s.settle()
        }
        val want = LookOnScreen.WANT.getValue(look.id)
        var last: Pair<Patch, Patch>? = null
        val ok = Device.waitFor(15_000, 250) { ScreenColours.mapNow()?.also { last = it }?.let { (p, a) -> want.ok(p, a) } == true }
        report.metric("look_${look.id}_ms", SystemClock.elapsedRealtime() - started)
        val seen = last?.let { (p, a) -> "${p.describe()}; map yellow ${String.format(Locale.ROOT, "%.2f%%", a.yellow * 100)}" } ?: "unread"
        report.check("ui", "${look.name}: the map in its colours", ok && app.settings.value.mapLook == look.id, seen, want.text,
            "a patch of map (luminance, blue − red cast); yellow over most of the map")
        s.screenshot("look-${look.id}", "The map in ${look.name} (Settings › Map › Map style)")
    }

    /**
     * Street and place names on the day map (Auto, Theme Day) at street zoom
     * around the linked place: MapLibre placed symbol features (their glyphs
     * and icons loaded and laid out, [LabelsDrawn]) and the screen shows label
     * ink ([LabelInk]), so labels that are placed but never drawn fail too.
     */
    private fun labelsOnDayMap() = report.step("labels on the day map") {
        placeCamera(linkPoint, LABEL_ZOOM)
        val f = s.frames ?: throw StepFailed("no map view")
        var labels: LabelsDrawn? = null
        val placed = Device.waitFor(15_000, 250) { LabelsDrawn.read(f)?.also { labels = it }?.let { it.placed >= LABELS_PLACED } == true }
        report.metric("labels_day_map", labels?.describe())
        // Glyphs, sprites and shaders MapLibre reported since the map was found (each kind once, with its count).
        report.metric("labels_map_resources", f.resources.groupingBy { it }.eachCount().entries.joinToString("; ") { "${it.key} ×${it.value}" }.ifEmpty { "none reported" })
        report.check(
            "ui", "Day map, zoom ${LABEL_ZOOM.toInt()}: street and place names placed", placed, labels?.describe() ?: "no style",
            "≥ $LABELS_PLACED symbol features placed in view", "MapLibre's rendered symbol features around $linkName",
        )
        var ink: Double? = null
        val drawn = Device.waitFor(10_000, 250) { LabelInk.now()?.also { ink = it }?.let { it >= LABEL_INK } == true }
        val inkText = ink?.let { String.format(Locale.ROOT, "%.3f %% label ink", it * 100) } ?: "unread"
        report.metric("labels_day_map_ink", inkText)
        report.check(
            "ui", "Day map, zoom ${LABEL_ZOOM.toInt()}: the names drawn on screen", drawn, inkText,
            String.format(Locale.ROOT, "≥ %.2f %% of the map in the labels' grey", LABEL_INK * 100), "most of the map, below the search bar",
        )
        s.screenshot("labels-day-z${LABEL_ZOOM.toInt()}", "The day map at zoom ${LABEL_ZOOM.toInt()} around $linkName: street and place names")
        // Back to the looks' zoom for the rest of the scenario.
        placeCamera(linkPoint, LOOK_ZOOM)
    }

    /**
     * A category chip on the browse map ([PIN_CHIP]) draws that category's
     * places as pins (read back from MapLibre: symbols of the pin layer placed
     * on screen) and opens no list over the map; with the pins on, the map
     * comes to rest (no frames); the same chip again clears them. The pins are
     * cleared and the camera put back whatever happens, for the looks after.
     */
    private fun categoryPinsOnMap() = report.step("category pins") {
        val chip = PIN_CHIP
        try {
            s.click(By.text(chip.label), "the ${chip.label} chip")
            // The first tap builds the region's places from its place index, which may still be read (see the drive test's limit).
            var drawn = 0
            val shown = Device.waitFor(PINS_LIMIT_MS, 250) { pinsDrawn().also { drawn = it } > 0 }
            report.metric("category_pins_drawn", drawn)
            report.metric("category_pins_note", Device.find(By.textContains(" in view"), 0)?.text ?: "none")
            report.check("ui", "${chip.label} chip: its places drawn as pins on the map", shown, drawn, "> 0 pins placed", "the ${CategoryPinMarkers.LAYER} layer's rendered symbols")
            val list = Device.find(By.text("${chip.label} nearby"), 0) != null
            report.check("ui", "${chip.label} chip: no list over the map", !list, if (list) "the nearby list opened" else "map only", "map only")
            // Compose gives a selected button (not a tab) to accessibility as checked, with the state "Selected".
            var state = "not found"
            val selected = Device.waitFor(5_000, 250) {
                runCatching {
                    // The chip's own node, or the clickable node around its label.
                    val label = Device.find(By.text(chip.label), 0)
                    val node = if (label != null && !label.isCheckable && label.parent?.isCheckable == true) label.parent else label
                    state = if (node == null) "not found" else "selected ${node.isSelected}, checked ${node.isChecked}"
                    node != null && (node.isSelected || node.isChecked)
                }.getOrDefault(false)
            }
            report.check("ui", "${chip.label} chip: shown as selected to TalkBack", selected, state, "selected or checked", "the chip's selected state")
            s.screenshot("category-pins", "The ${chip.label} chip: its places as pins on the map, no list")
            IdleBudget.measure(report, s.frames, pkg, "category_pins", "Category pins on the map, no input", args.idleSeconds, args.maxIdleFrames)
            s.click(By.text(chip.label), "the ${chip.label} chip again")
            val cleared = Device.waitFor(10_000, 250) { pinsDrawn() == 0 }
            report.check("ui", "${chip.label} chip again: the pins cleared", cleared, if (cleared) "none" else "${pinsDrawn()} left", "0 pins")
        } finally {
            vm?.let { m -> Device.instrumentation.runOnMainSync { m.categoryPins.clear() } }
            placeCamera(linkPoint, LOOK_ZOOM)
        }
    }

    /** Category pins MapLibre placed on screen now ([CategoryPinMarkers.LAYER]); 0 without a map. */
    private fun pinsDrawn(): Int {
        val f = s.frames ?: return 0
        var n = 0
        Device.instrumentation.runOnMainSync {
            val m = f.map ?: return@runOnMainSync
            if (m.style?.getLayer(CategoryPinMarkers.LAYER) == null) return@runOnMainSync
            n = m.queryRenderedFeatures(RectF(0f, 0f, f.view.width.toFloat(), f.view.height.toFloat()), CategoryPinMarkers.LAYER).size
        }
        return n
    }

    /** Settings from the map's More menu, with Settings › Map open. */
    private fun openSettings() {
        s.click(By.descStartsWith("More:"), "the More button on the map")
        s.click(By.text("Settings"), "Settings in the More menu")
        // Map is open by default; a group closed on this phone opens with a tap on its header.
        if (Device.find(By.text("Map style"), 5_000) == null) s.click(By.text("Map"), "the Map group in Settings")
        s.need(By.text("Map style"), 10_000, "Settings › Map (the Map style row)")
    }

    /** The look names the gallery shows now. */
    private fun visibleLookNames(): List<String> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Device.instrumentation.uiAutomation.clearCache()
        return MapLooks.ALL.map { it.name }.filter { ui.findObject(By.text(it)) != null }
    }

    /**
     * The look names the gallery shows once it has come to rest: two reads
     * [GALLERY_SETTLE_MS] apart agree.
     */
    private fun settledLookNames(): List<String> {
        var last = visibleLookNames()
        val end = SystemClock.elapsedRealtime() + 8_000
        while (SystemClock.elapsedRealtime() < end) {
            Thread.sleep(GALLERY_SETTLE_MS)
            val now = visibleLookNames()
            if (now == last) return now
            last = now
        }
        return last
    }

    /**
     * One page down the gallery ([scrollForward]) and the names it shows
     * there; null at the end of the list. Read only once the screen shows a
     * different page than [before] and has come to rest: a read of the page
     * before (the accessibility tree not yet updated after the scroll) would
     * count that page as the new one, and the next scroll would skip a page
     * of cards unseen.
     */
    private fun nextGalleryPage(before: List<String>): List<String>? {
        if (!scrollForward()) return null
        ui.waitForIdle(2_000)
        var last = visibleLookNames()
        val end = SystemClock.elapsedRealtime() + 8_000
        while (SystemClock.elapsedRealtime() < end) {
            Thread.sleep(GALLERY_SETTLE_MS)
            val now = visibleLookNames()
            if (now == last && now != before) return now
            last = now
        }
        // The list's last short scroll can leave the same cards in view.
        return settledLookNames()
    }

    /**
     * One page further down the screen's scrolling list, through its accessibility scroll action
     * (what a screen reader does): no fling, so no card is skipped. False when nothing scrolled.
     */
    private fun scrollForward(): Boolean {
        val ua = Device.instrumentation.uiAutomation
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) ua.clearCache()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        ua.rootInActiveWindow?.let { queue.add(it) }
        while (queue.isNotEmpty()) {
            val n = queue.removeFirst()
            if (n.isScrollable) return n.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        return false
    }

    /** The segment labelled [label] is the chosen one (a radio button: checked, or selected on older Compose). */
    private fun segmentOn(label: String): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Device.instrumentation.uiAutomation.clearCache()
        return ui.findObject(By.checked(true).hasDescendant(By.text(label))) != null ||
            ui.findObject(By.selected(true).hasDescendant(By.text(label))) != null
    }

    private fun bordersNoteIndia(): String = "\"${BorderView.INDIA.detail} Lines from Natural Earth's India point of view.\""

    /** The camera on [p] at [zoom], north up and flat unless [bearing] and [tilt] say otherwise, as a person would pan and zoom there; then the map at rest. */
    private fun placeCamera(p: LngLat, zoom: Double, bearing: Double = 0.0, tilt: Double = 0.0) {
        val f = s.frames ?: throw StepFailed("no map view")
        if (!Device.waitFor(10_000, 100) { f.map != null }) throw StepFailed("the map was not handed over within 10 s")
        Device.instrumentation.runOnMainSync {
            f.map?.moveCamera(
                CameraUpdateFactory.newCameraPosition(CameraPosition.Builder().target(LatLng(p.lat, p.lon)).zoom(zoom).bearing(bearing).tilt(tilt).build()),
            )
        }
        s.settle()
    }

    /** What the map draws of the border layers now ([Borders]): which are shown, and India view's lines rendered on screen. */
    private class BordersDrawn(val india: Int, val indiaShown: Boolean, val countryShown: Boolean, val localHidden: Boolean, val rendered: Int, val zoom: Double) {
        val indiaView: Boolean get() = india > 0 && indiaShown && countryShown && localHidden && rendered > 0

        fun describe(): String = String.format(
            Locale.ROOT, "zoom %.1f; %d India view layer(s) %s, %d India view line(s) rendered; country lines %s; local lines %s",
            zoom, india, if (indiaShown) "shown" else "hidden", rendered, if (countryShown) "shown" else "hidden", if (localHidden) "hidden" else "shown",
        )
    }

    private fun bordersDrawn(): BordersDrawn? {
        val f = s.frames ?: return null
        var result: BordersDrawn? = null
        Device.instrumentation.runOnMainSync {
            val m = f.map ?: return@runOnMainSync
            val style = m.style ?: return@runOnMainSync
            val layers = style.layers.filter { Borders.templateId(it.id) in Borders.IDS }
            fun shown(l: org.maplibre.android.style.layers.Layer) = l.visibility.value != "none"
            val india = layers.filter { Borders.templateId(it.id) == Borders.INDIA }
            val country = layers.filter { Borders.templateId(it.id) == Borders.COUNTRY }
            val local = layers.filter { Borders.templateId(it.id) in Borders.LOCAL_IDS }
            val ids = india.map { it.id }.toTypedArray()
            val rendered = if (ids.isEmpty()) 0 else m.queryRenderedFeatures(RectF(0f, 0f, f.view.width.toFloat(), f.view.height.toFloat()), *ids).size
            result = BordersDrawn(
                india = india.size,
                indiaShown = india.isNotEmpty() && india.all(::shown),
                countryShown = country.isNotEmpty() && country.all(::shown),
                localHidden = local.none(::shown),
                rendered = rendered,
                zoom = m.cameraPosition.zoom,
            )
        }
        return result
    }

    // ---- 6. 3D: decks, underpasses and the city -----------------------------------------

    /**
     * The 3D map where it read flat or blocky: the tilted city, a flyover deck from the side, a
     * drive that first passes at ground under Piet Heinkade's bridge and then rides it (the route
     * on the deck, the car lifted with it), and one through the IJ-tunnel under that bridge. Each
     * picture by day and by night, as this build draws it and then with the paint as it was
     * before, set back on the same map ([Decks3d.oldPaint]).
     */
    @Test
    fun map3dDecksAndCity() = scenario {
        ensureRegion()
        report.step("mock gps") {
            val g = MockGps(Device.instrumentation.targetContext)
            gps = g
            val err = g.start(TestFix(Decks3d.FLYOVER_FROM, 90.0, 0.0))
            report.check("app", "test GPS provider", err == null, err ?: "on", "on", "LocationManager test provider for \"gps\"")
            if (err != null) throw StepFailed("GPS fixes cannot be fed: $err")
        }
        goTo(Decks3d.FLYOVER_LINK, Decks3d.FLYOVER_NAME)
        openLink()
        report.step("browse map") {
            s.click(By.desc("Close place card"), "Close on the place card")
            s.need(By.desc("Search places"), 10_000, "the search box on the map")
        }
        val city = BrowseView("city", "The city around the Dam, tilted (3D map on)") { t ->
            placeCamera(Decks3d.CITY, Decks3d.CITY_ZOOM, Decks3d.CITY_BEARING, org.orbitmaps.app.map.Map3d.MAX_PITCH)
            if (t != null) {
                onMap { it.map?.cameraPosition?.tilt }?.let { report.metric("city_tilt_$t", it) }
                val n = drawnSoon(org.orbitmaps.app.map.Buildings.EXTRUDED)
                report.check("ui", "city by $t: the buildings stand up", n > 0, n, "> 0 building-3d features drawn")
            }
        }
        val deck = BrowseView("deck", "Piet Heinkade's bridge from the south, tilted") { t ->
            placeCamera(Decks3d.DECK, Decks3d.DECK_ZOOM, Decks3d.DECK_BEARING, org.orbitmaps.app.map.Map3d.MAX_PITCH)
            if (t != null) {
                val n = drawnSoon(org.orbitmaps.app.map.Buildings.DECK)
                report.check("ui", "deck by $t: drawn", n > 0, n, "> 0 flyover-deck features drawn")
                report.metric("deck_pillars_$t", drawn(org.orbitmaps.app.map.Buildings.PILLAR))
                report.metric("deck_shadow_$t", drawn(org.orbitmaps.app.map.Buildings.DECK_SHADOW))
            }
        }
        browseBeforeAfter(listOf(city, deck))

        openLink()
        val over = startGuidance(Decks3d.FLYOVER_FROM)
        val bridge = report.step("the flyover on the route") {
            over.levels.filter { it.bridge && it.level == org.orbitmaps.app.map.RouteLevel.RAISED && it.end - it.start >= Decks3d.MIN_BRIDGE_M }.maxByOrNull { it.end - it.start }
                ?.also { report.metric("flyover_bridge", "${it.start.toInt()}-${it.end.toInt()} m of ${over.lineLength.toInt()} m") }
                ?: throw StepFailed("no bridge of ${Decks3d.MIN_BRIDGE_M.toInt()} m or more on the route: " + over.levels.joinToString { "${it.level} ${it.start.toInt()}-${it.end.toInt()}${if (it.bridge) " bridge" else ""}" })
        }
        // The tunnel under-point sits squarely within the full-height deck, so the car there must read as
        // beneath it (asserted). The street under-point's under-ness depends on the exact snapped car
        // position against this pack's deck footprints, so it is captured for the record but not asserted.
        underDeck(over, "street", "the street by Piet Heinkade's bridge", Decks3d.UNDER_STREET, expectUnder = null, before = bridge.start)
        report.step("over the flyover") {
            holdAt(over, (bridge.start + bridge.end) / 2)
            beforeAfter("flyover", "Driving over Piet Heinkade's bridge, the car held mid-deck", " (the car's lift is this build's)") { t ->
                val n = drawnSoon(org.orbitmaps.app.map.RouteRibbon.LAYER)
                report.check("ui", "flyover by $t: the route rides on the deck (its ribbon drawn)", n > 0, n, "> 0 ribbon features drawn")
            }
        }
        endNavigation()

        goTo(Decks3d.UNDER_LINK, Decks3d.UNDER_NAME)
        report.step("to the underpass drive's start") { gps!!.follow(listOf(TestFix(Decks3d.UNDER_FROM, 45.0, 0.0))) }
        openLink()
        val under = startGuidance(Decks3d.UNDER_FROM)
        underDeck(under, "tunnel", "the IJ-tunnel under Piet Heinkade's bridge", Decks3d.UNDER_TUNNEL, expectUnder = true)
        endNavigation()
    }

    /**
     * The car held [Decks3d.BEFORE_DECK_M] before where [route] passes under a deck at [p] (within
     * its first [before] metres), and the before/after pictures there as `under-[name]`; then the
     * car held directly under the point, where the follow car must ([expectUnder]) or must not read
     * as beneath an overhead deck (map/CarUnderDeck). The follow car is a Compose overlay over the 3D
     * map, not a map layer, so a deck can never occlude it: the controller's under-deck decision
     * (MapController.lastUnderDeck) is the signal, read back and checked, with a picture of the car.
     */
    private fun underDeck(route: org.orbitmaps.app.nav.RouteInfo, name: String, what: String, p: LngLat, expectUnder: Boolean?, before: Double = Double.POSITIVE_INFINITY) = report.step("under: $what") {
        val (at, off) = Decks3d.along(route.line, route.cum, p, before)
        if (off > 40) throw StepFailed("the route does not pass $what (${off.toInt()} m from it)")
        val level = route.levels.firstOrNull { at >= it.start && at <= it.end }
        report.metric("under_${name}_route_level", level?.let { "${it.level}${if (it.bridge) " bridge" else ""}" } ?: "unknown")
        report.metric("under_${name}_at_m", at.toInt())
        holdAt(route, at - Decks3d.BEFORE_DECK_M)
        beforeAfter("under-$name", "The route through $what, the car ${Decks3d.BEFORE_DECK_M.toInt()} m before the deck") { t ->
            val n = drawnSoon(org.orbitmaps.app.map.Buildings.DECK)
            report.check("ui", "$what by $t: the deck drawn over the route", n > 0, n, "> 0 flyover-deck features drawn")
            val plain = onMap { f -> f.map?.let(Decks3d::tunnelContinuous) }
            report.check("ui", "$what by $t: the route in a tunnel is one continuous line", plain != false, plain ?: "no tunnel layer", "no dashes")
        }
        // Now drive the car right under the point and read the follow car's under-deck decision
        // (feature in map/CarUnderDeck). The follow car is a Compose overlay over the 3D map, not the
        // map-puck layer, so a deck can never occlude it: the controller decides whether the car is
        // beneath an overhead deck and the overlay fades itself, so that decision is the signal.
        holdAt(route, at)
        // holdAt waits for the map to come to rest; the decision is set from the per-fix effect
        // (MainScreen.setFollowCar) once the car reaches its held position, so give it a moment to
        // settle on the expected value, then read it back.
        // Wait for the decision to settle on the expected value (when asserting), then read it back.
        // expectUnder == null means this site is informational (its under-ness depends on the exact
        // snapped car position vs the pack's deck footprints): capture state + picture, assert nothing.
        if (expectUnder != null) Device.waitFor(8_000, 250) { org.orbitmaps.app.map.MapController.lastUnderDeck == expectUnder }
        report.metric("under_${name}_state", org.orbitmaps.app.map.MapController.lastUnderDeck)
        report.metric("under_${name}_fade_dbg", org.orbitmaps.app.map.MapController.lastFadeDebug ?: "never-called")
        if (expectUnder != null) {
            report.check(
                "ui",
                if (expectUnder) "$what: the follow car dims under the deck above it"
                else "$what: the follow car is not dimmed (not under a deck)",
                org.orbitmaps.app.map.MapController.lastUnderDeck == expectUnder,
                org.orbitmaps.app.map.MapController.lastUnderDeck.toString(),
                expectUnder.toString(),
            )
        }
        // ---- Diagnostic (metrics only; the check above is the signal and is left untouched) ----
        // Replicate the app's detection from the LIVE map to tell a positioning miss (the car is not
        // inside any deck polygon) from a detection miss (the deck lookup or surface failing). No
        // production code is added or changed; this only reads the map and reports what it finds.
        report.metric("under_${name}_offset_m", off.toInt())
        // The car point the app fades from: the live puck source's car feature (OrbitStyle.PUCK, a
        // Point whose kind is "car"). Falls back to a tiny local interpolation of the route line by
        // its cum array to the held distance `at` when the puck feature cannot be read.
        val puck: LngLat? = onMap { f ->
            runCatching {
                val src = f.map?.style?.getSourceAs<org.maplibre.android.style.sources.GeoJsonSource>(org.orbitmaps.app.map.OrbitStyle.PUCK)
                src?.querySourceFeatures(null)?.firstOrNull { ft ->
                    ft.geometry() is org.maplibre.geojson.Point &&
                        ft.hasProperty(org.orbitmaps.app.map.OrbitStyle.PUCK_KIND) &&
                        ft.getStringProperty(org.orbitmaps.app.map.OrbitStyle.PUCK_KIND) == org.orbitmaps.app.map.OrbitStyle.PUCK_KIND_CAR
                }?.let { it.geometry() as? org.maplibre.geojson.Point }?.let { LngLat(it.longitude(), it.latitude()) }
            }.getOrNull()
        }
        val carPoint: LngLat = puck ?: run {
            val line = route.line
            val cum = route.cum
            when {
                line.isEmpty() -> LngLat(Double.NaN, Double.NaN)
                line.size == 1 || at <= 0.0 -> line.first()
                at >= (cum.lastOrNull() ?: 0.0) -> line.last()
                else -> {
                    var i = 1
                    while (i < cum.size && cum[i] < at) i++
                    val a = line[i - 1]
                    val b = line[i]
                    val span = cum[i] - cum[i - 1]
                    val t = if (span > 0) (at - cum[i - 1]) / span else 0.0
                    LngLat(a.lon + (b.lon - a.lon) * t, a.lat + (b.lat - a.lat) * t)
                }
            }
        }
        report.metric("under_${name}_car_point_src", if (puck != null) "puck" else "route")
        report.metric("under_${name}_car_lon", carPoint.lon)
        report.metric("under_${name}_car_lat", carPoint.lat)
        // Replicate MapController.deckOutlines in the test: the flyover-deck layer, its VectorSource,
        // its source features parsed into RouteRibbon.Deck polygons, exactly as the app does.
        val decks: List<org.orbitmaps.app.map.RouteRibbon.Deck>? = onMap { f ->
            runCatching {
                val style = f.map?.style ?: return@runCatching null
                val layer = style.getLayerAs<org.maplibre.android.style.layers.FillExtrusionLayer>(org.orbitmaps.app.map.Buildings.DECK)
                    ?: return@runCatching null
                val source = style.getSourceAs<org.maplibre.android.style.sources.VectorSource>(layer.sourceId)
                    ?: return@runCatching null
                val out = ArrayList<org.orbitmaps.app.map.RouteRibbon.Deck>()
                for (ft in source.querySourceFeatures(arrayOf(layer.sourceLayer), null)) {
                    val cls = if (ft.hasProperty("class")) runCatching { ft.getStringProperty("class") }.getOrNull() else null
                    val level = if (ft.hasProperty("level")) runCatching { ft.getNumberProperty("level").toInt() }.getOrDefault(1) else 1
                    val ramp = if (ft.hasProperty("ramp")) runCatching { ft.getNumberProperty("ramp").toInt() }.getOrDefault(org.orbitmaps.app.map.DeckHeight.RAMP_UNITS) else org.orbitmaps.app.map.DeckHeight.RAMP_UNITS
                    val top = org.orbitmaps.app.map.DeckHeight.topM(cls, level, ramp)
                    val key = "$cls/$level"
                    val polygons = when (val g = ft.geometry()) {
                        is org.maplibre.geojson.Polygon -> listOf(g.coordinates())
                        is org.maplibre.geojson.MultiPolygon -> g.coordinates()
                        else -> emptyList()
                    }
                    for (rings in polygons) {
                        val flat = rings.map { r -> DoubleArray(r.size * 2) { k -> if (k % 2 == 0) r[k / 2].longitude() else r[k / 2].latitude() } }
                        if (flat.isNotEmpty()) out.add(org.orbitmaps.app.map.RouteRibbon.Deck(flat, top, key))
                    }
                }
                out
            }.getOrNull()
        }
        if (decks == null) {
            // Missing/unreadable deck layer or source: a clear sentinel instead of a crash.
            report.metric("under_${name}_deck_features", -1)
            report.metric("under_${name}_decks_containing", -1)
            report.metric("under_${name}_max_top_over_car", -1)
            report.metric("under_${name}_nearest_deck_m", -1)
        } else {
            report.metric("under_${name}_deck_features", decks.size)
            val lon = carPoint.lon
            val lat = carPoint.lat
            val bad = lon.isNaN() || lat.isNaN()
            val containing = if (bad) emptyList() else decks.filter { it.contains(lon, lat) }
            report.metric("under_${name}_decks_containing", containing.size)
            report.metric("under_${name}_max_top_over_car", containing.maxOfOrNull { it.topM } ?: 0.0)
            // Nearest deck ring vertex to the car (metres, haversine) to tell "just outside" from "far".
            var nearest = Double.POSITIVE_INFINITY
            if (!bad) {
                for (d in decks) for (r in d.rings) {
                    var i = 0
                    while (i + 1 < r.size) {
                        val dist = haversine(carPoint, LngLat(r[i], r[i + 1]))
                        if (dist < nearest) nearest = dist
                        i += 2
                    }
                }
            }
            report.metric("under_${name}_nearest_deck_m", if (nearest.isFinite()) nearest.toInt() else -1)
        }
        s.screenshot(
            "under-$name-beneath",
            if (expectUnder == true) "The car directly under $what, dimmed so the bridge reads as overhead"
            else if (expectUnder == false) "The car at $what, beside the deck (not under it), at full strength"
            else "The car at $what",
        )
    }

    /** A browse-map view of the 3D scenario: [show] places the camera and, given "day" or "night", checks the map. */
    private class BrowseView(val name: String, val what: String, val show: (String?) -> Unit)

    /**
     * The browse-map [views] as this build draws them, by day then by night, and only then with the
     * old paint ([Decks3d.oldPaint]), by night then by day. A style load straight after the old paint
     * was set back can draw the new style's extrusions black on the emulator (its first frames reuse
     * what the old paint laid out), so this build's pictures all come first, from clean style loads;
     * the scenario then opens the map anew (a fresh map and style) for the drives.
     */
    private fun browseBeforeAfter(views: List<BrowseView>) {
        for (night in listOf(false, true)) {
            val t = if (night) "night" else "day"
            report.step("browse by $t: this build") {
                theme(night)
                for (v in views) {
                    v.show(t)
                    s.screenshot("${v.name}-$t-after", "${v.what}, by $t: this build")
                }
            }
        }
        for (night in listOf(true, false)) {
            val t = if (night) "night" else "day"
            report.step("browse by $t: the old paint") {
                theme(night)
                for (v in views) {
                    v.show(null)
                    val changed = onMap { f -> f.map?.let { Decks3d.oldPaint(it, night) } } ?: 0
                    // The browse map at rest draws a new frame for the change: a nudge of the camera too
                    // (a hundredth of a degree), so the picture cannot be the frame from before it.
                    onMap { f -> f.map?.let { m -> m.moveCamera(CameraUpdateFactory.bearingTo(m.cameraPosition.bearing + 0.01)) } }
                    s.settle()
                    Thread.sleep(1_000)
                    report.metric("old_paint_layers_${v.name}_$t", changed)
                    s.screenshot("${v.name}-$t-before", "${v.what}, by $t: the paint as it was before, set back on the same map in the test")
                }
            }
        }
    }

    /** The place the next [openLink] opens and [routeOptions] routes to. */
    private fun goTo(geo: String, name: String) {
        if (Regex("""q=(-?[\d.]+),(-?[\d.]+)""").find(geo) == null) throw StepFailed("no q=lat,lon in $geo")
        link = geo
        linkName = name
    }

    /** From the place card: route options from the fed GPS near [from], then Start (guidance on GPS) and the route it guides on. */
    private fun startGuidance(from: LngLat): org.orbitmaps.app.nav.RouteInfo {
        placeCard(screenshot = false)
        routeOptions(screenshot = false, fixNear = from)
        return report.step("start guidance") {
            val m = model()
            val chosen = m.routing.value.let { it.routes.getOrNull(it.selected) } ?: throw StepFailed("no route selected")
            val first = chosen.line.first()
            gps!!.follow(listOf(TestFix(first, if (chosen.line.size > 1) bearing(first, chosen.line[1]) else null, 0.0)))
            Thread.sleep(2_000)
            s.click(By.text("Start"), "Start (guidance on GPS)")
            s.need(By.descStartsWith("In "), 45_000, "the turn card")
            // The satellite panel a trip on GPS may open by itself: closed, so the map shows.
            Device.find(By.desc("Close satellite positioning"), 5_000)?.click()
            if (!Device.waitFor(10_000, 250) { m.nav.value.route != null }) throw StepFailed("no route in guidance")
            m.nav.value.route!!
        }
    }

    /** The car driven on fed fixes from where it is to [toM] metres along [route]'s line, then held there; the map at rest. */
    private fun holdAt(route: org.orbitmaps.app.nav.RouteInfo, toM: Double) {
        val from = model().nav.value.hud?.travelled ?: 0.0
        val fixes = OffRoute.along(route.line, from, toM, Decks3d.DRIVE_MPS)
        gps!!.follow(fixes)
        Device.waitFor(fixes.size * 1_000L + 15_000, 500) { gps!!.remaining() == 0 }
        Thread.sleep(3_000)
        s.settle()
        report.metric("held_at_m", String.format(Locale.ROOT, "%.0f (asked %.0f)", model().nav.value.hud?.travelled ?: Double.NaN, toM))
    }

    /**
     * The drive map as it is by day, then by night: [check] (given "day" or "night"), this build's
     * picture, then the old paint ([Decks3d.oldPaint]) and its picture; the day map again at the end
     * (a style load puts this build's paint back; the drive camera redraws the map every frame).
     */
    private fun beforeAfter(name: String, what: String, beforeNote: String = "", check: (String) -> Unit) {
        for (night in listOf(false, true)) {
            theme(night)
            val t = if (night) "night" else "day"
            check(t)
            s.screenshot("$name-$t-after", "$what, by $t: this build")
            val changed = onMap { f -> f.map?.let { Decks3d.oldPaint(it, night) } } ?: 0
            s.settle()
            Thread.sleep(1_000)
            report.metric("old_paint_layers_${name}_$t", changed)
            s.screenshot("$name-$t-before", "$what, by $t: the paint as it was before, set back on the same map in the test$beforeNote")
        }
        theme(false)
    }

    /** The Theme setting on Night or Day, and the map restyled. */
    private fun theme(night: Boolean) {
        val want = if (night) ThemeMode.NIGHT else ThemeMode.DAY
        val reload = app.settings.value.theme != want
        app.settings.update { it.copy(theme = want) }
        s.settle(styleChange = reload)
    }

    /** [read] on the main thread with the map frames, or null without a map. */
    private fun <T> onMap(read: (MapFrames) -> T?): T? {
        val f = s.frames ?: return null
        var out: T? = null
        Device.instrumentation.runOnMainSync { out = read(f) }
        return out
    }

    /** Features of [template]'s layers drawn on screen now. */
    private fun drawn(template: String): Int = onMap { f -> f.map?.let { Decks3d.rendered(it, f.view.width, f.view.height, template) } } ?: 0

    /** [drawn], waiting up to 15 s for the first. */
    private fun drawnSoon(template: String): Int {
        var n = 0
        Device.waitFor(15_000, 500) { drawn(template).also { n = it } > 0 }
        return n
    }

    // ---- Shared steps -------------------------------------------------------------

    /** Runs [block], keeps the screen and view tree on failure, writes metrics-<test>.json and fails on any failed check. */
    // ---- 5b. A region cut to its box under a wider extract -------------------------

    /** Template layers that draw street names, points of interest and house numbers (never in an edge source's set). */
    private val nameLayers = listOf(
        "road-label", "road-label-major", "waterway-label", "water-label", "housenumber",
        "poi-drive-z13", "poi-z14", "poi-drive-z14", "poi-z15", "poi-drive-z15", "poi-z16", "poi-drive-z16", "poi-z17",
    )

    /** Street names, points of interest and house numbers drawn on screen now, waiting up to 15 s for the first. */
    private fun namesSoon(): Int {
        var n = 0
        Device.waitFor(15_000, 500) { nameLayers.sumOf { drawn(it) }.also { n = it } > 0 }
        return n
    }

    /**
     * The owner's map in Noida, on the test region: a second downloaded region whose box holds the
     * whole test region but whose map has nothing there ([WideRegion], as Haryana's box holds Noida
     * while its map has no data there) is the active region. The browse map, tilted and turned at
     * street zoom as in the owner's picture, by day and by night, must still draw the test region in
     * full: buildings standing up, street names and points of interest (read back from MapLibre),
     * from the test region's source. Before the fix the wide extract was drawn in full and the test
     * region as an edge source: roads and water only. With the link's place and the position inside
     * the test region, which is cut to its box, the app also makes the test region the active one
     * (packs/Supersession.switchActive: offline search, road features and transit read its data, not
     * the wide extract's empty one). The wide extract is removed afterwards.
     */
    @Test
    fun regionCutToItsBoxDrawnInFull() = scenario {
        val region = ensureRegion()
        val root = app.packs.directory
        try {
            report.step("wide extract") {
                if (!WideRegion.holds(Decks3d.CITY)) throw StepFailed("the wide extract's box does not hold ${Decks3d.CITY}")
                val wide = WideRegion.install(root)
                val listed = app.packs.installed().any { it.pack.id == wide.id && it.file(PackKind.MAP) != null }
                report.check("app", "the wide extract is installed with its map", listed, listed, "true")
                report.metric("test_region_box", region.pack.bbox.joinToString(","))
                // The active region, as the owner's state pack was.
                app.settings.update { it.copy(activeRegion = wide.id) }
            }
            openLink()
            report.step("browse map") {
                s.click(By.desc("Close place card"), "Close on the place card")
                s.need(By.desc("Search places"), 10_000, "the search box on the map")
                report.metric("active_region", model().activeRegion.value?.pack?.id ?: "none")
            }
            report.step("active region") {
                // The link's place, else the next position fix, switches it (the regions are read at the start).
                val m = model()
                val switched = Device.waitFor(30_000, 500) { m.activeRegion.value?.pack?.id == region.pack.id }
                val now = m.activeRegion.value?.pack?.id ?: "none"
                report.metric("active_region_after_switch", now)
                report.check("app", "the test region, cut to its box, is made active over the wide extract", switched, now, region.pack.id)
            }
            for (night in listOf(false, true)) {
                val t = if (night) "night" else "day"
                report.step("the city by $t") {
                    theme(night)
                    placeCamera(Decks3d.CITY, STREET_ZOOM, Decks3d.CITY_BEARING, org.orbitmaps.app.map.Map3d.MAX_PITCH)
                    val buildings = drawnSoon(org.orbitmaps.app.map.Buildings.EXTRUDED)
                    val names = namesSoon()
                    val full = onMap { f -> (f.map?.style?.getLayer(org.orbitmaps.app.map.Buildings.EXTRUDED) as? org.maplibre.android.style.layers.FillExtrusionLayer)?.sourceId }
                    report.metric("city_${t}_full_source", full ?: "none")
                    report.metric("city_${t}_style_layers", onMap { f -> f.map?.style?.layers?.size } ?: 0)
                    report.metric("city_${t}_style_sources", onMap { f -> f.map?.style?.sources?.size } ?: 0)
                    s.screenshot("city-$t", "The Dam at street zoom, tilted and turned, by $t, with a wider extract active whose map has nothing here")
                    report.check("ui", "city by $t: buildings drawn", buildings > 0, buildings, "> 0 building-3d features drawn")
                    report.check("ui", "city by $t: street names and points of interest drawn", names > 0, names, "> 0 name, point of interest or house number features drawn")
                    report.check("app", "city by $t: drawn in full from the test region", full != null && !full.contains(WideRegion.ID), full ?: "none", "the test region's source, not ${WideRegion.ID}'s")
                }
            }
        } finally {
            WideRegion.remove(root)
            app.settings.update { it.copy(activeRegion = region.pack.id) }
            vm?.refreshRegions()
        }
    }

    // ---- 6. Signboard ------------------------------------------------------------

    /**
     * The direction signboard the map draws at a signed junction (map/LaneLayers SIGN, its panel from
     * map/SignPanel): guidance on fed GPS from Centraal to the first of [SIGN_DESTINATIONS] inside the
     * test region whose route has a maneuver the lane view draws a signboard for (OSM destination tags:
     * the A10 exits on the way to Schiphol in the full Amsterdam pack; the S-roads' signs at Westerpark
     * and Wibautstraat in the small centre clip CI builds when packs-latest has no Amsterdam). The car is
     * driven along the route and stopped [SIGN_STOP_BEFORE_M] short of that maneuver; then the board must
     * be rendered on screen (read back from MapLibre), by day and, after the theme changes (a style
     * reload, so the panels are added again), by night. Skipped, with a note, when no route to those
     * places has such a sign.
     */
    @Test
    fun signBoardOnMap() {
        var found = false
        scenario {
            val region = ensureRegion()
            report.step("mock gps") {
                val g = MockGps(Device.instrumentation.targetContext)
                gps = g
                val err = g.start(TestFix(start, null, 0.0))
                report.check("app", "test GPS provider", err == null, err ?: "on", "on", "LocationManager test provider for \"gps\"")
                if (err != null) throw StepFailed("GPS fixes cannot be fed: $err")
            }
            val candidates = (extra.getString("signLink")?.let { listOf(it to (extra.getString("signLinkName") ?: "Destination")) } ?: SIGN_DESTINATIONS)
                .filter { (l, _) -> inBbox(region.pack.bbox, pointOf(l)) }
            report.metric("sign_candidates", candidates.joinToString(" / ") { it.second })
            for ((l, n) in candidates) {
                link = l
                linkName = n
                openLink()
                placeCard(screenshot = false)
                routeOptions(screenshot = false, fixNear = start)
                val r = model().routing.value
                val chosen = r.routes.getOrNull(r.selected) ?: continue
                val signed = signedManeuvers(chosen)
                report.metric("sign_probe_" + n.lowercase(Locale.ROOT).replace(' ', '_'), signed.ifEmpty { "no signboard on the route (${(chosen.length / 100).toInt() / 10.0} km)" })
                if (signed.isNotEmpty()) {
                    found = true
                    break
                }
            }
            if (!found) {
                report.note("no route from Centraal to ${candidates.joinToString(", ") { it.second }} has a junction whose destination sign the map draws: no signboard to show in this test region")
                return@scenario
            }

            lateinit var line: List<LngLat>
            lateinit var target: ManeuverLanes
            report.step("start guidance") {
                val mm = model()
                val chosen = mm.routing.value.let { it.routes.getOrNull(it.selected) } ?: throw StepFailed("no route selected")
                val first = chosen.line.first()
                val heading = if (chosen.line.size > 1) bearing(first, chosen.line[1]) else null
                gps!!.follow(listOf(TestFix(first, heading, 0.0)))
                Thread.sleep(2_000)
                s.click(By.text("Start"), "Start (guidance on GPS)")
                s.need(By.descStartsWith("In "), 45_000, "the turn card")
                val route = mm.nav.value.route ?: throw StepFailed("no route being navigated")
                line = route.line
                // The maneuvers whose lane view draws a signboard, as MainScreen builds it.
                val view = LaneView.of(route)
                val signed = view.maneuvers.indices.filter { i -> view.maneuvers[i]?.sign != null && view.geoJson(i, LaneDrawing()).contains("\"k\":\"sign\"") }
                report.metric("sign_maneuvers", signedManeuvers(route))
                report.check("app", "a junction on the route to $linkName has a signboard", signed.isNotEmpty(), signed.size, "≥ 1", "destination signs (OSM destination tags via the route's steps)")
                if (signed.isEmpty()) throw StepFailed("no maneuver on the guided route to $linkName carries a destination sign the map can draw")
                target = view.maneuvers[signed.first()]!!
            }

            report.step("drive to the junction") {
                val mm = model()
                val stopAt = (target.along - SIGN_STOP_BEFORE_M).coerceAtLeast(0.0)
                val fixes = OffRoute.along(line, 0.0, stopAt, SIGN_DRIVE_MPS)
                report.metric("sign_drive", "${fixes.size} fixes to ${stopAt.toInt()} m along the route")
                gps!!.follow(fixes)
                Device.waitFor(fixes.size * 1_000L + 30_000, 1_000) { gps!!.remaining() == 0 }
                // Standing still: the follow camera at its stopped zoom (18, more near a maneuver).
                Device.waitFor(20_000, 250) { mm.nav.value.speed < 0.5 }
                Thread.sleep(3_000)
                val hud = mm.nav.value.hud
                report.metric("sign_stop_travelled_m", hud?.travelled?.toInt())
                report.check("app", "on the route short of the junction", hud != null && !hud.offRoute, hud?.let { if (it.offRoute) "off route" else "on route, ${it.distanceToNext.toInt()} m to the maneuver" } ?: "no HUD", "on route")
            }

            report.step("signboard by day") { signBoardShot("signboard-day", "day") }

            report.step("signboard by night") {
                app.settings.update { it.copy(theme = ThemeMode.NIGHT) }
                val f = s.frames
                val dark = f != null && Device.waitFor(60_000, 500) { StyleTheme.backgroundLuminance(f)?.let { it <= 0.3 } == true }
                report.check("ui", "night map for the signboard", dark, dark, "true", "the live style's background luminance ≤ 0.3")
                signBoardShot("signboard-night", "night")
            }

            endNavigation()
        }
        assumeTrue("no junction with a destination sign on the routes tried in this test region", found)
    }

    // ---- Route options' time badges ------------------------------------------------

    /**
     * Route options with other routes than the selected one, each with its time badge ("+3 min",
     * map/RouteBadges) as a pill on its line: rendered by MapLibre, with its pill added to the style
     * on the load, and its shape read back from the screen ([RouteBadgeCheck]), by day and by night
     * (a theme switch loads a new style, and the pill is added to it again). The trip is the first
     * of [BADGE_DESTINATIONS] (inside the test region) for which the phone's router, asked as the
     * route sheet asks it, gives more than one route; none fails the test, naming each one's count.
     */
    @Test
    fun routeBadge() = scenario {
        val region = ensureRegion()
        val candidates = BADGE_DESTINATIONS.filter { (l, _) -> inBbox(region.pack.bbox, pointOf(l)) }
        report.metric("badge_candidates", candidates.joinToString(" / ") { it.second })
        if (candidates.isEmpty()) throw StepFailed("none of the badge trips' destinations is inside ${region.pack.id}")
        link = candidates.first().first
        linkName = candidates.first().second
        var since = SystemClock.uptimeMillis()
        openLink()
        val chosen = report.step("a trip with other routes") {
            val m = model()
            if (!Device.waitFor(30_000, 250) { m.location.value != null }) throw StepFailed("no GPS position within 30 s (run-e2e.sh sets it with adb emu geo fix)")
            val from = m.location.value!!.let { LngLat(it.longitude, it.latitude) }
            phase("route")
            // The app's router as the route sheet asks it (NavigationEngine.routes: Valhalla's best plus alternates).
            val counts = candidates.map { (l, n) ->
                val t0 = SystemClock.uptimeMillis()
                var found: Int? = null
                Device.waitFor(20_000, 1_000) {
                    found = runCatching { runBlocking { withTimeout(60_000) { app.navigation.routes(from, null, pointOf(l)) } }.size }.getOrNull()
                    found != null
                }
                report.metric("badge_probe_" + n.lowercase(Locale.ROOT).replace(' ', '_'), "${found ?: "no answer"} route(s) in ${SystemClock.uptimeMillis() - t0} ms")
                Triple(l, n, found ?: 0)
            }
            phase("browse")
            val best = counts.firstOrNull { it.third >= 2 }
            report.check(
                "app", "a trip from Centraal with other route options", best != null, best?.let { "${it.third} routes to ${it.second}" } ?: "one route each",
                "≥ 2 routes to one of them", counts.joinToString(", ") { "${it.second}: ${it.third}" },
            )
            best ?: throw StepFailed("no trip from Centraal to ${candidates.joinToString(", ") { it.second }} has another route option: no time badge to show")
        }
        if (chosen.first != link) {
            link = chosen.first
            linkName = chosen.second
            since = SystemClock.uptimeMillis()
            openLink()
        }
        placeCard(screenshot = false)
        val tapped = SystemClock.uptimeMillis()
        routeOptions(screenshot = false)
        report.step("route options with badges") {
            val r = model().routing.value
            report.check("app", "other route options shown to $linkName", r.routes.size >= 2, r.routes.size, "≥ 2 routes", r.routes.joinToString(" / ") { "${(it.length / 100).toInt() / 10.0} km, ${(it.duration / 60).toInt()} min" })
            if (r.routes.size < 2) throw StepFailed("the route sheet shows ${r.routes.size} route to $linkName, the router gave ${chosen.third}")
            routeShown("route_badge_preview", tapped)
        }
        val f = s.frames ?: throw StepFailed("no map view")
        report.step("badge by day") {
            RouteBadgeCheck.run(report, f, "day", night = false, styleSinceMs = since, sheetTop = { RoutePreview(report, f, model()).sheetTop(linkName) }, shot = s::screenshot, shotName = "preview-day")
        }
        report.step("badge by night") {
            val switched = SystemClock.uptimeMillis()
            theme(night = true)
            val dark = Device.waitFor(60_000, 500) { StyleTheme.backgroundLuminance(f)?.let { it <= 0.3 } == true }
            report.check("ui", "night map for the badge", dark, dark, "true", "the live style's background luminance ≤ 0.3")
            RouteBadgeCheck.run(report, f, "night", night = true, styleSinceMs = switched, sheetTop = { RoutePreview(report, f, model()).sheetTop(linkName) }, shot = s::screenshot, shotName = "preview-night")
        }
    }

    // ---- 9. The position when the GPS goes quiet -----------------------------------

    /**
     * The blue dot after the GPS goes quiet, as indoors: fed GPS at Centraal ([MockGps]), then no fix
     * at all ([MockGps.silence]). Within about a minute of the last fix the browse dot turns into the
     * old-position dot: grey, no direction (the app's state, the puck's source and the screen's pixels
     * where the dot is, [StaleDotCheck]), by day and by night. "Show my position" still goes there and
     * says how old the position is. A fix again and the dot is live (blue) again.
     */
    @Test
    fun stalePosition() = scenario {
        ensureRegion()
        report.step("mock gps") {
            val g = MockGps(Device.instrumentation.targetContext)
            gps = g
            val err = g.start(TestFix(start, null, 0.0))
            report.check("app", "test GPS provider", err == null, err ?: "on", "on", "LocationManager test provider for \"gps\"")
            if (err != null) throw StepFailed("GPS fixes cannot be fed: $err")
        }
        openLink()
        report.step("browse map") {
            s.click(By.desc("Close place card"), "Close on the place card")
            s.need(By.desc("Search places"), 10_000, "the search box on the map")
        }
        val m = model()
        val f = s.frames ?: throw StepFailed("no map view")
        val at = report.step("live dot") {
            if (!Device.waitFor(30_000, 250) { m.location.value != null }) throw StepFailed("no GPS position within 30 s from the fed GPS")
            val here = m.location.value!!.let { LngLat(it.longitude, it.latitude) }
            placeCamera(here, STALE_ZOOM)
            val live = StaleDotCheck.readUntil(f, here) { it.live }
            report.check("app", "the dot is current while fixes come", !m.positionStale.value, m.positionStale.value, "false")
            report.check("ui", "the live dot is blue on screen", live?.result?.live == true, live?.result?.describe() ?: "no screenshot", "≥ 60 % blue", "screen pixels at the dot's core${live?.let { "; " + it.describeWait() } ?: ""}")
            gpsFrom = GpsRequests.counts()
            here
        }
        report.step("GPS goes quiet") {
            gps!!.silence()
            val quiet = SystemClock.uptimeMillis()
            val old = Device.waitFor(STALE_WAIT_MS, 1_000) { m.positionStale.value }
            report.metric("stale_after_ms", SystemClock.uptimeMillis() - quiet)
            report.check(
                "app", "the dot turns old without fixes", old, if (old) "after ${(SystemClock.uptimeMillis() - quiet) / 1000} s" else "still current",
                "within ${STALE_WAIT_MS / 1000} s of the last fix", "location/PositionAge: a minute without a fix",
            )
            if (!old) throw StepFailed("the dot never turned old although no fix came for ${STALE_WAIT_MS / 1000} s")
        }
        report.step("grey dot by day") { staleDotOnScreen(f, at, "day", "dot") }
        report.step("Show my position") {
            s.click(By.desc("Show my position"), "Show my position")
            val said = Device.find(By.textStartsWith(STALE_MESSAGE_START), 10_000)?.text
            report.check("ui", "Show my position says how old the position is", said != null, said ?: "no message", "\"$STALE_MESSAGE_START … ago. …\"")
            s.screenshot("message", "Show my position on an old position: the map goes there and says how old it is: ${said ?: "no message"}")
            if (said == null) throw StepFailed("no message saying how old the position is")
        }
        report.step("grey dot by night") {
            theme(night = true)
            val dark = Device.waitFor(60_000, 500) { StyleTheme.backgroundLuminance(f)?.let { it <= 0.3 } == true }
            report.check("ui", "night map for the old dot", dark, dark, "true", "the live style's background luminance ≤ 0.3")
            staleDotOnScreen(f, at, "night", "dot-night")
        }
        report.step("GPS back") {
            gps!!.resume()
            val back = Device.waitFor(30_000, 500) { !m.positionStale.value }
            report.check("app", "the dot is current again with the first fix", back, if (back) "current" else "still old", "within 30 s of fixes again")
            placeCamera(at, STALE_ZOOM)
            val live = StaleDotCheck.readUntil(f, at) { it.live }
            report.check("ui", "the dot is blue again on screen", live?.result?.live == true, live?.result?.describe() ?: "no screenshot", "≥ 60 % blue", "screen pixels at the dot's core${live?.let { "; " + it.describeWait() } ?: ""}")
            s.screenshot("dot-live-again", "Fixes again: the dot is current and blue")
            gpsHeldAllAlong("current → old → current")
        }
    }

    // ---- 10. A rough position from the network: the "No GPS yet" bar, Once and Always ---------

    /**
     * No GPS, and the phone's network location (location/NetworkAuto, ui/NoGpsBar): fed GPS at Centraal, then
     * none ([MockGps.silence]) until the dot is old. The phone has a network location ([MockNetworkLocation],
     * silent until asked). In Private mode "Show my position" only says how old the position is, as before, and
     * no bar shows. Private mode off: the slim "No GPS yet" bar shows by itself, clear of the map buttons, with
     * **Once**, **Always** and the (i) note; nothing is asked of the network before a tap. **Once**: one request,
     * the network answers ±150 m about 140 m away, and the map shows the live (blue) dot there with a circle as
     * wide as that on the ground, the bar now "Rough position ±150 m · network". By night, the dot old again:
     * the bar again; × hides it and "Show my position" brings it back. **Always**: the setting on and a position
     * at once; then, the GPS still silent and no tap, Orbit asks by itself a minute later (not sooner), shows that
     * answer and leaves the map where it is. GPS back: the bar goes.
     */
    @Test
    fun networkOnAsk() = scenario {
        ensureRegion()
        report.step("mock gps") {
            val g = MockGps(Device.instrumentation.targetContext)
            gps = g
            val err = g.start(TestFix(start, null, 0.0))
            report.check("app", "test GPS provider", err == null, err ?: "on", "on", "LocationManager test provider for \"gps\"")
            if (err != null) throw StepFailed("GPS fixes cannot be fed: $err")
        }
        openLink()
        report.step("browse map") {
            s.click(By.desc("Close place card"), "Close on the place card")
            s.need(By.desc("Search places"), 10_000, "the search box on the map")
        }
        val m = model()
        val f = s.frames ?: throw StepFailed("no map view")
        report.step("live dot") {
            if (!Device.waitFor(30_000, 250) { m.location.value != null }) throw StepFailed("no GPS position within 30 s from the fed GPS")
            // Indoors: no GPS fix from now on, until the last step.
            gps!!.silence()
            gpsFrom = GpsRequests.counts()
        }
        report.step("network location on the phone") {
            val n = MockNetworkLocation(Device.instrumentation.targetContext)
            net = n
            val err = n.start()
            report.check("app", "test network location provider", err == null, err ?: "on", "on", "LocationManager test provider for \"network\", silent until asked")
            if (err != null) throw StepFailed("no network location provider: $err")
        }
        report.step("Private mode: no bar") {
            // The scenarios run in Private mode (setUp): the network is never offered there.
            if (!Device.waitFor(STALE_WAIT_MS, 1_000) { m.positionStale.value }) throw StepFailed("the dot never turned old without GPS fixes")
            s.click(By.desc("Show my position"), "Show my position")
            val said = Device.find(By.textStartsWith(STALE_MESSAGE_START), 10_000)?.text
            report.check("ui", "in Private mode the old position is said as before", said != null, said ?: "no message", "\"$STALE_MESSAGE_START … ago. Waiting for GPS …\"")
            val bar = Device.find(By.textStartsWith(NoGpsText.TITLE), 2_000) != null
            report.check("ui", "no network bar in Private mode", !bar, bar, "false")
            report.check("app", "nothing asked of the network in Private mode", net!!.sent.get() == 0 && m.networkAuto.autoAsks.value == 0, "${net!!.sent.get()} fixes, ${m.networkAuto.autoAsks.value} requests", "0, 0")
            gpsRequestRegistered("the dot old")
            s.screenshot("private-message", "Private mode: the old position is said as before, and no network bar: ${said ?: "no message"}")
        }
        report.step("bar by day") {
            app.settings.update { it.copy(privateMode = false) }
            val title = Device.find(By.textStartsWith(NoGpsText.TITLE), 10_000)?.text
            report.check("ui", "the bar shows by itself while the dot is old", title != null, title ?: "no bar", "\"${NoGpsText.TITLE}\"")
            val age = Device.find(By.textContains("min old"), 2_000)?.text
            report.check("ui", "the bar says how old the position is", age != null, age ?: "no age", "\"… min old\"")
            val once = Device.find(By.text(NoGpsText.ONCE), 5_000)
            val always = Device.find(By.text(NoGpsText.ALWAYS), 2_000)
            report.check("ui", "the bar offers Once and Always", once != null && always != null, listOfNotNull(once?.text, always?.text).joinToString(" | ").ifEmpty { "no buttons" }, "\"${NoGpsText.ONCE}\" | \"${NoGpsText.ALWAYS}\"")
            barClearOfButtons("day")
            report.check("app", "no network fix before a tap", net!!.sent.get() == 0, net!!.sent.get(), "0", "network fixes sent by the test provider")
            s.screenshot("bar-day", "Waiting for GPS indoors, day map: the slim bar, ${title ?: "no bar"} · ${age ?: "no age"}, with Once and Always, beside Show my position")
            s.click(By.textStartsWith(NoGpsText.TITLE), "the bar's (i)")
            val note = Device.find(By.textContains("Orbit sends nothing"), 5_000)?.text
            report.check("ui", "the (i) opens the note that says who goes online", note?.contains(org.orbitmaps.app.location.NetworkFix.NOTE) == true, note ?: "no note", "\"…${org.orbitmaps.app.location.NetworkFix.NOTE}…\"")
            // What the GPS is doing (location/GpsStatusLine): searching since the last fix, more than a minute by
            // now (the dot turned old meanwhile and the search time went on through it).
            val status = Device.find(By.textStartsWith(GPS_STATUS_START), 5_000)?.text
            val searching = status != null && status.startsWith("$GPS_STATUS_START searching") && !status.contains("under 1 min") && status.contains("last GPS fix")
            report.check("ui", "the note says what the GPS is doing", searching, status ?: "no status line", "\"$GPS_STATUS_START searching N min · last GPS fix … · …\"", "location/GpsStatusLine")
            s.screenshot("bar-note-day", "The bar's (i) open: ${status ?: "no status line"} | ${note ?: "no note"}")
            s.screenshot("gps-status-day", "The GPS status line in the No GPS bar's note, day map: ${status ?: "no status line"}")
            s.click(By.textStartsWith(NoGpsText.TITLE), "the bar's (i) again")
            if (once == null) throw StepFailed("no \"${NoGpsText.ONCE}\" on the bar")
        }
        // Centraal's east side, ±150 m: where a phone indoors near the station might be put by Wi-Fi.
        val netAt = LngLat(4.9025, 52.3783)
        report.step("Once: one network position (day)") {
            s.click(By.text(NoGpsText.ONCE), NoGpsText.ONCE)
            // The network answers only now, to the app's one request.
            net!!.answer(netAt, NETWORK_ACCURACY_M)
            networkShown(m, f, netAt, "day", "approx-day")
            gpsRequestRegistered("a network position shown")
        }
        report.step("night, the dot old again") {
            // No more network fixes (the passive listener kept the dot fresh on them): a minute and it is old.
            net!!.quiet()
            theme(night = true)
            val dark = Device.waitFor(60_000, 500) { StyleTheme.backgroundLuminance(f)?.let { it <= 0.3 } == true }
            report.check("ui", "night map", dark, dark, "true", "the live style's background luminance ≤ 0.3")
            val old = Device.waitFor(STALE_WAIT_MS, 1_000) { m.positionStale.value }
            report.check("app", "the network's position turns old like any fix", old, if (old) "old" else "still current", "within ${STALE_WAIT_MS / 1000} s", "location/PositionAge")
            if (!old) throw StepFailed("the network's position never turned old")
        }
        report.step("bar by night, × and Show my position") {
            val once = Device.find(By.text(NoGpsText.ONCE), 10_000)
            report.check("ui", "the bar offers the network again (night)", once != null, once?.text ?: "no bar", "\"${NoGpsText.ONCE}\"")
            barClearOfButtons("night")
            s.screenshot("bar-night", "Waiting for GPS again, night map: the slim bar with Once and Always")
            s.click(By.desc(NoGpsText.CLOSE), "× on the bar")
            val gone = Device.waitFor(10_000, 250) { Device.find(By.textStartsWith(NoGpsText.TITLE), 0) == null }
            report.check("ui", "× hides the bar", gone, gone, "true")
            s.click(By.desc("Show my position"), "Show my position")
            val back = Device.find(By.text(NoGpsText.ALWAYS), 10_000) != null
            report.check("ui", "Show my position brings the bar back", back, back, "true")
            if (!back) throw StepFailed("no bar after Show my position")
        }
        val alwaysAt = LngLat(4.9021, 52.3781)
        var alwaysTapped = 0L
        report.step("Always: the setting on and a position at once (night)") {
            val asks = m.networkAuto.autoAsks.value
            s.click(By.text(NoGpsText.ALWAYS), NoGpsText.ALWAYS)
            alwaysTapped = SystemClock.uptimeMillis()
            net!!.answer(alwaysAt, NETWORK_ACCURACY_M)
            val on = Device.waitFor(5_000, 100) { app.settings.value.networkWhenNoGps }
            report.check("app", "Always turns the setting on", on, on, "true", "Settings › Privacy › ${NoGpsText.SETTING}")
            networkShown(m, f, alwaysAt, "night", "approx-night")
            report.check("app", "Always's first position is the tap's own request", m.networkAuto.autoAsks.value == asks, m.networkAuto.autoAsks.value - asks, "0", "requests Orbit made by itself")
        }
        report.step("by itself a minute later (night)") {
            // The network stays silent until Orbit asks; the GPS stays silent; nobody taps.
            net!!.quiet()
            val asks = m.networkAuto.autoAsks.value
            val focus = m.networkFocus.value?.serial ?: 0
            val asked = Device.waitFor(100_000, 250) { m.networkAuto.autoAsks.value > asks }
            val after = SystemClock.uptimeMillis() - alwaysTapped
            report.metric("network_auto_after_ms", after)
            report.check("app", "Orbit asks the network by itself while there is no GPS", asked, if (asked) "after ${after / 1000} s" else "no request", "within 100 s of Always", "location/NetworkAutoWatch")
            report.check("app", "not sooner than a minute after the last request", after >= 58_000, "${after / 1000} s", "≥ 58 s (once a minute at most)")
            if (!asked) throw StepFailed("no request by itself within 100 s")
            val autoAt = LngLat(4.9017, 52.3779)
            net!!.answer(autoAt, NETWORK_ACCURACY_M)
            val shown = Device.waitFor(30_000, 250) { m.location.value?.let { haversine(LngLat(it.longitude, it.latitude), autoAt) < 2.0 } == true }
            val loc = m.location.value
            report.check("app", "the answer is shown", shown, loc?.let { String.format(Locale.ROOT, "%.5f,%.5f ±%.0f m", it.latitude, it.longitude, it.accuracy) } ?: "none", String.format(Locale.ROOT, "%.5f,%.5f", autoAt.lat, autoAt.lon))
            val label = Device.find(By.textStartsWith("Rough position"), 10_000)?.text
            report.check("ui", "the bar is the rough-position label", label?.contains("±150 m") == true, label ?: "no label", "\"${NoGpsText.rough("150 m")}\"")
            val buttons = Device.find(By.text(NoGpsText.ONCE), 500) != null
            report.check("ui", "no buttons on the label", !buttons, buttons, "false")
            val moved = (m.networkFocus.value?.serial ?: 0) != focus
            report.check("app", "the map is not re-centred on a position by itself", !moved, if (moved) "moved" else "stayed", "stayed", "location/NetworkAuto.focuses: only the first of a stretch, Always's was the tap's")
            s.screenshot("auto-night", "A minute on, no GPS, no tap: Orbit asked the network by itself and shows its rough position; the bar is the label: ${label ?: "no label"}")
            gpsRequestRegistered("Always: a network position by itself")
            if (!shown) throw StepFailed("the position asked by itself was not shown within 30 s")
        }
        report.step("GPS back: the bar goes") {
            gps!!.resume()
            val current = Device.waitFor(30_000, 500) { !m.positionStale.value && m.networkAuto.bar.value == org.orbitmaps.app.location.NoGpsBar.Hidden }
            report.check("app", "a GPS fix ends it", current, m.networkAuto.bar.value, "Hidden", "location/NetworkAuto.bar")
            val gone = Device.waitFor(10_000, 250) { Device.find(By.textStartsWith("Rough position"), 0) == null && Device.find(By.textStartsWith(NoGpsText.TITLE), 0) == null }
            report.check("ui", "the bar is gone with the GPS fix", gone, gone, "true")
            s.screenshot("gps-back", "GPS again: the bar has gone")
            gpsHeldAllAlong("old → network → old → network by itself → GPS")
        }
    }

    /** Orbit's GPS requests when the sequence began ([gpsHeldAllAlong]). */
    private var gpsFrom: GpsRequests.Counts? = null

    /**
     * The browse map's one GPS request held all along since [gpsFrom] (location/BrowseRequest): no request
     * registered anew, none removed, never a moment without one, through the position turning old and
     * current again. Counted by the app itself (location/GpsRequests: the test runs in the app's process).
     */
    private fun gpsHeldAllAlong(what: String) {
        val from = gpsFrom ?: throw StepFailed("no GPS request count at the start")
        val now = GpsRequests.counts()
        val change = "registered +${now.starts - from.starts}, removed +${now.removals - from.removals}, without any +${now.stops - from.stops}, changed in place +${now.retunes - from.retunes}; held now ${now.active}"
        report.metric("gps_requests_$name", change)
        val held = now.starts == from.starts && now.removals == from.removals && now.stops == from.stops && now.active >= 1 && now.activeSinceMs == from.activeSinceMs
        report.check(
            "battery", "one GPS request all along, never dropped or asked for again ($what)", held, change,
            "+0 registered, +0 removed, held since the start", "location/GpsRequests (before this fix: a new request each time the dot turned old or current)",
        )
        if (!held) throw StepFailed("the GPS request was dropped or asked for again: $change")
    }

    /** The app's GPS request as the system holds it now ([SystemState.locationIntervalsMs]): the browse map's 5 s (10 s in battery saver). */
    private fun gpsRequestRegistered(what: String) {
        val dump = Device.sh("dumpsys location")
        val intervals = SystemState.locationIntervalsMs(dump, pkg)
        report.check(
            "battery", "the browse GPS request is registered ($what)", intervals.any { it in 5_000L..10_000L },
            intervals.joinToString(", ") { "$it ms" }.ifEmpty { "no request read" }, "a 5 s request (10 s in battery saver)",
            "dumpsys location, the app's requests: " + SystemState.currentRequestLines(dump, pkg).joinToString(" | ").take(1_500),
        )
    }

    /** The bar's × (its right end) left of the map buttons, not under them ([NoGpsBar] beside "Show my position"). */
    private fun barClearOfButtons(what: String) {
        val close = Device.find(By.desc(NoGpsText.CLOSE), 5_000)?.visibleBounds
        val locate = Device.find(By.desc("Show my position"), 5_000)?.visibleBounds
        val clear = close != null && locate != null && close.right <= locate.left && close.bottom > locate.top
        report.check("ui", "the bar sits beside Show my position, clear of it ($what)", clear, "bar ends at ${close?.right}, button at ${locate?.left}..${locate?.right}", "bar right ≤ button left, same row")
    }

    /**
     * The network's position at [at] shown after a request: the live position (within 2 m, ±150 m), current,
     * the bar's label, the accuracy circle on screen, the blue dot, then the frame [shot].
     */
    private fun networkShown(m: AppViewModel, f: MapFrames, at: LngLat, what: String, shot: String) {
        val shown = Device.waitFor(30_000, 250) {
            m.location.value?.let { haversine(LngLat(it.longitude, it.latitude), at) < 2.0 && it.hasAccuracy() && kotlin.math.abs(it.accuracy - NETWORK_ACCURACY_M) < 1f } == true
        }
        val loc = m.location.value
        report.check("app", "the network's position is shown ($what)", shown, loc?.let { String.format(Locale.ROOT, "%.5f,%.5f ±%.0f m", it.latitude, it.longitude, it.accuracy) } ?: "none", String.format(Locale.ROOT, "%.5f,%.5f ±%.0f m", at.lat, at.lon, NETWORK_ACCURACY_M))
        report.check("app", "it is current, not old ($what)", !m.positionStale.value, m.positionStale.value, "false")
        val label = Device.find(By.textStartsWith("Rough position"), 15_000)?.text
        val searching = Device.find(By.textContains(NoGpsText.ROUGH_SUB), 2_000) != null
        report.check("ui", "the bar says how rough it is ($what)", label?.contains("±150 m") == true && searching, "${label ?: "no label"}${if (searching) " / " + NoGpsText.ROUGH_SUB else ""}", "\"${NoGpsText.rough("150 m")}\" / \"${NoGpsText.ROUGH_SUB}\"")
        if (!shown) throw StepFailed("the network's position was not shown within 30 s")
        // The app has moved the map there itself (location/NetworkFix.Focus, zoom 15 for ±150 m): read and
        // photograph that; only if the circle is not drawn there in 10 s is the camera put on it by the test.
        var ring = Ring(0, 0, 0f)
        val circle = { ring = ringAt(f, at, NETWORK_ACCURACY_M.toDouble()); ring.inside > 0 && ring.beyond == 0 }
        val drawn = Device.waitFor(10_000, 250, circle) || run {
            placeCamera(at, NETWORK_ZOOM)
            Device.waitFor(30_000, 500, circle)
        }
        report.check(
            "ui", "the accuracy circle is drawn, ±150 m wide ($what)", drawn, "hit at 0.85 r: ${ring.inside}, at 1.25 r: ${ring.beyond}", "hit inside, none beyond",
            String.format(Locale.ROOT, "rendered %s features, r = %.0f px", org.orbitmaps.app.map.OrbitStyle.PUCK_ACCURACY, ring.radiusPx),
        )
        val live = StaleDotCheck.readUntil(f, at) { it.live }
        report.check("ui", "the dot is the live blue one ($what)", live?.result?.live == true, live?.result?.describe() ?: "no screenshot", "≥ 60 % blue", "screen pixels at the dot's core${live?.let { "; " + it.describeWait() } ?: ""}")
        s.screenshot(shot, "The network's rough position as the live dot with its ±150 m circle, $what map; the bar: ${label ?: "no label"}")
    }

    /** Hits on the accuracy circle's layer at 0.85 and 1.25 of [accuracyM]'s radius east of [at], and that radius on screen (px). */
    private class Ring(val inside: Int, val beyond: Int, val radiusPx: Float)

    private fun ringAt(f: MapFrames, at: LngLat, accuracyM: Double): Ring {
        var out = Ring(0, 0, 0f)
        Device.instrumentation.runOnMainSync {
            val map = f.map ?: return@runOnMainSync
            val c = map.projection.toScreenLocation(LatLng(at.lat, at.lon))
            val eastLon = at.lon + accuracyM / (111_320.0 * kotlin.math.cos(Math.toRadians(at.lat)))
            val e = map.projection.toScreenLocation(LatLng(at.lat, eastLon))
            val r = e.x - c.x
            fun hits(k: Float) = runCatching { map.queryRenderedFeatures(android.graphics.PointF(c.x + k * r, c.y), org.orbitmaps.app.map.OrbitStyle.PUCK_ACCURACY).size }.getOrDefault(0)
            out = Ring(hits(0.85f), hits(1.25f), r)
        }
        return out
    }

    /** The old-position dot at [at] on the [what] map: in the puck's source, grey on screen, then the frame [shot]. */
    private fun staleDotOnScreen(f: MapFrames, at: LngLat, what: String, shot: String) {
        placeCamera(at, STALE_ZOOM)
        var inSource = -1
        Device.instrumentation.runOnMainSync {
            inSource = f.map?.style?.getSourceAs<org.maplibre.android.style.sources.GeoJsonSource>(org.orbitmaps.app.map.OrbitStyle.PUCK)
                ?.querySourceFeatures(org.maplibre.android.style.expressions.Expression.eq(org.maplibre.android.style.expressions.Expression.get(org.orbitmaps.app.map.OrbitStyle.STALE), true))?.size ?: -1
        }
        report.check("app", "the puck is the old-position dot ($what)", inSource >= 1, inSource, "≥ 1", "puck source features with ${org.orbitmaps.app.map.OrbitStyle.STALE}=true")
        // Read once MapLibre has drawn the old dot: a frame can take seconds on the emulator (StaleDotCheck.readUntil).
        val read = StaleDotCheck.readUntil(f, at) { it.stale }
        report.check(
            "ui", "the old dot is grey on screen, no blue ($what)", read?.result?.stale == true, read?.result?.describe() ?: "no screenshot", "≥ 60 % grey, no blue",
            read?.let { String.format(Locale.ROOT, "screen pixels at the dot's core, %.0f,%.0f px; %s", it.at.x, it.at.y, it.describeWait()) } ?: "",
        )
        s.screenshot(shot, "No GPS fix for a minute: the position drawn as an old one, a grey dot with no direction, on the $what map")
    }

    private fun pointOf(geo: String): LngLat = Regex("""q=(-?[\d.]+),(-?[\d.]+)""").find(geo)?.let { LngLat(it.groupValues[2].toDouble(), it.groupValues[1].toDouble()) }
        ?: LngLat(0.0, 0.0)

    /** The maneuvers of [route] whose lane view draws a signboard, described ("" for none). */
    private fun signedManeuvers(route: org.orbitmaps.app.nav.RouteInfo): String {
        val view = LaneView.of(route)
        return view.maneuvers.indices.filter { i -> view.maneuvers[i]?.sign != null && view.geoJson(i, LaneDrawing()).contains("\"k\":\"sign\"") }
            .joinToString(" / ") { i -> view.maneuvers[i]!!.let { "step $i at ${it.along.toInt()} m: ${it.sign}" } }
    }

    /** Waits for the signboard to be rendered on screen (read back from MapLibre), then takes a screenshot. */
    private fun signBoardShot(shot: String, theme: String) {
        var zoom = 0.0
        var texts = emptyList<String>()
        val drawn = Device.waitFor(30_000, 500) {
            Device.instrumentation.runOnMainSync {
                val f = s.frames ?: return@runOnMainSync
                val map = f.map ?: return@runOnMainSync
                zoom = map.cameraPosition.zoom
                val box = RectF(0f, 0f, f.view.width.toFloat(), f.view.height.toFloat())
                texts = runCatching { map.queryRenderedFeatures(box, LaneLayers.SIGN) }.getOrDefault(emptyList())
                    .mapNotNull { runCatching { it.getStringProperty("text") }.getOrNull()?.replace('\n', '/') }
            }
            texts.isNotEmpty()
        }
        report.metric("signboard_${theme}_zoom", String.format(Locale.ROOT, "%.2f", zoom))
        report.check("ui", "signboard drawn on the map ($theme)", drawn, texts.joinToString(" | ").ifEmpty { "none rendered" }, "the SIGN layer rendered on screen")
        Thread.sleep(1_500)
        s.screenshot(shot, "The direction signboard at the junction ahead, $theme map: ${texts.joinToString(" | ")}")
    }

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
            if (SystemDialogs.closed.isNotEmpty()) report.metric("system_dialogs_closed", SystemDialogs.closed.joinToString(" | "))
            Device.writeFile("${args.outDir}/metrics-$name.json", report.toJson())
        }
        if (report.failures.isNotEmpty()) fail("Orbit e2e $name: ${report.failures.size} failed\n - " + report.failures.joinToString("\n - "))
    }

    /** The test region with every required default file ([requiredKinds]), installed through PackStore (not the UI) when missing. */
    private fun ensureRegion(): InstalledRegion = report.step("region") {
        fun complete(r: InstalledRegion) = hasRequiredFiles(r)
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
    private fun openLink(touchMode: Boolean = true): Activity = report.step(if (touchMode) "open link" else "open link out of touch mode") {
        // Touch mode (Device.touchMode) unless the test is about the other case, and a clear screen:
        // another app's "isn't responding" dialog left by the emulator is closed first; Orbit's own fails the step.
        if (touchMode) Device.touchMode()
        SystemDialogs.closeOthers()?.let { report.note("closed another app's system dialog before the launch: \"$it\"") }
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
     * The link's place card with the screen out of touch mode: the search box
     * unfocused, no keyboard and no search panel (Home, Work and recents) over
     * the card. Checked once the window's first focus and the keyboard, which
     * come a moment after the activity starts, would have arrived.
     */
    private fun linkOutOfTouchMode(activity: Activity) = report.step("place card out of touch mode") {
        var touch = true
        Device.instrumentation.runOnMainSync { touch = activity.window.decorView.isInTouchMode }
        report.check("ui", "screen out of touch mode as the link opened", !touch, if (touch) "touch mode" else "out of touch mode", "out of touch mode", "input keyevent KEYCODE_DPAD_DOWN before the link")
        s.need(By.text("Directions"), 10_000, "Directions on the place card")
        s.settle()
        Thread.sleep(1_000)
        val card = model().savedPlaces.card.value?.place
        val off = card?.let { haversine(it.position, linkPoint) }
        val directions = ui.findObject(By.text("Directions")) != null
        val cardValue = if (!directions) "no Directions on screen" else off?.let { String.format(Locale.ROOT, "card %.1f m from the link", it) } ?: "no card"
        report.check("ui", "place card shown out of touch mode", directions && off != null && off < 5, cardValue, "Directions, < 5 m")
        val box = ui.findObject(By.desc("Search places"))
        val boxValue = when {
            box == null -> "no search box"
            box.isFocused -> "focused"
            else -> "not focused"
        }
        report.check("ui", "search box not focused after the link", boxValue == "not focused", boxValue, "not focused")
        var ime = false
        Device.instrumentation.runOnMainSync {
            ime = ViewCompat.getRootWindowInsets(activity.window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) == true
        }
        report.check("ui", "no keyboard after the link", !ime, if (ime) "keyboard shown" else "no keyboard", "no keyboard", "window insets: IME")
        val panel = ui.findObject(By.text("All saved places and recents")) != null
        report.check("ui", "search panel not shown after the link", !panel, if (panel) "search panel shown" else "not shown", "not shown")
        s.screenshot("place-card-keys", "Place card opened from $link out of touch mode: no keyboard, no search panel")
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
     * bar's End button, which asks "End navigation?" as Back does
     * (ui/DriveTripBar.kt → AppViewModel.requestEndNavigation); the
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

    private companion object {
        /** The seeded place of [addStopAhead]: a name that says it is test data. */
        const val SEED_NAME = "Test petrol station"

        /** How far along the route it is seeded (at most 45 % of the route), and how far to its right. */
        const val SEED_AHEAD_M = 1_000.0
        const val SEED_OFFSET_M = 100.0

        /** Settings.Secure "Time to take action", raised during [addStopAhead] and deleted after it. */
        const val A11Y_TIMEOUT_KEY = "accessibility_interactive_ui_timeout_ms"
        const val A11Y_TIMEOUT_MS = 120_000

        /**
         * Where the signboard test stops the car: this far short of the signed maneuver. Inside the lane
         * view's window (LaneView.SHOW_FAST_M), and near enough for the stopped camera (zoom 18 and more)
         * to show the board, which stands at the gore just past the maneuver.
         */
        const val SIGN_STOP_BEFORE_M = 130.0

        /** The signboard test's fed GPS speed along the route: about 110 km/h, a few minutes to the A10. */
        const val SIGN_DRIVE_MPS = 30.0

        /**
         * Where the signboard test routes from Centraal, tried in order (those inside the test region):
         * Schiphol over the A10 (exit signs, full Amsterdam pack); then two places in the centre clip just
         * past ways with OSM destination signs: Nieuwe Hemweg off Spaarndammerdijk at Westerpark
         * ("Haarlem; Utrecht; Rotterdam", "Zaanstad", S102) and Amstelstation down Wibautstraat (A10).
         */
        val SIGN_DESTINATIONS = listOf(
            "geo:52.3105,4.7683?q=52.3105,4.7683(Schiphol)" to "Schiphol",
            "geo:52.3946,4.8630?q=52.3946,4.8630(Nieuwe Hemweg)" to "Nieuwe Hemweg",
            "geo:52.3467,4.9178?q=52.3467,4.9178(Amstelstation)" to "Amstelstation",
        )

        /**
         * Where the route badge test routes from Centraal, tried in order (those inside the test region):
         * trips across the centre with more than one sensible way, the first one a recorded Valhalla
         * answer gave three routes for (assets/e2e/route-amsterdam.json, to Vondelpark's Van Eeghenstraat).
         */
        val BADGE_DESTINATIONS = listOf(
            "geo:52.3572,4.8686?q=52.3572,4.8686(Van Eeghenstraat)" to "Van Eeghenstraat",
            "geo:52.3606,4.9311?q=52.3606,4.9311(Muiderpoort)" to "Muiderpoort",
            "geo:52.3543,4.8963?q=52.3543,4.8963(Sarphatipark)" to "Sarphatipark",
            "geo:52.3777,4.8575?q=52.3777,4.8575(Erasmuspark)" to "Erasmuspark",
            "geo:52.3488,4.8680?q=52.3488,4.8680(Olympiaplein)" to "Olympiaplein",
            "geo:52.3660,4.9166?q=52.3660,4.9166(Artis)" to "Artis",
        )

        /** The browse map's zoom for the look pictures: streets, parks and water around the link's place. */
        const val LOOK_ZOOM = 14.0

        /** The turn arrow's pictures are taken this far before the turn: far enough back for the whole arrow at the standing car's zoom. */
        const val ARROW_AHEAD_M = 100.0

        /** The chip of the category pins check: the first in the row, and every pack answers it (road features). */
        val PIN_CHIP = org.orbitmaps.app.search.categories.SearchCategory.FUEL

        /** How long the first chip tap may take to show pins: it may read the region's place index first (about a minute on CI at worst). */
        const val PINS_LIMIT_MS = 90_000L

        /** Street zoom for the labels check: street names, POIs and house numbers around the linked place. */
        const val LABEL_ZOOM = 16.0

        /** Symbol features the day map must place there (central Amsterdam has dozens). */
        const val LABELS_PLACED = 5

        /** Share of the map in the labels' grey there (the day map without labels has none). */
        const val LABEL_INK = 0.0005

        /** Zoomed out over South Asia for India view's lines (the bundled world base). */
        const val BORDERS_ZOOM = 4.0
        val SOUTH_ASIA = LngLat(80.0, 24.0)

        /** The start of the gallery's footnote, under its last card (ui/MapStyleScreen). */
        const val GALLERY_FOOTNOTE_START = "Auto follows sunset"

        /** Between two reads of the gallery that must agree before a page counts as shown. */
        const val GALLERY_SETTLE_MS = 400L

        /** The gallery's Worlds header as shown (section labels are upper case). */
        const val WORLDS_HEADER = "WORLDS"

        /** The worlds' city overview and street frames. */
        const val WORLD_CITY_ZOOM = 12.0
        const val WORLD_STREET_ZOOM = 16.0

        /** [regionCutToItsBoxDrawnInFull]: the owner's close view in Noida (street zoom, tilted and turned). */
        const val STREET_ZOOM = 17.5

        /** The stale position test's map zoom: streets round the dot. */
        const val STALE_ZOOM = 16.0

        /** How long the stale position test waits for the dot to turn old after the last fix: a minute (PositionAge) and some. */
        const val STALE_WAIT_MS = 100_000L

        /** How the No GPS bar's GPS status line starts (location/GpsStatusLine). */
        const val GPS_STATUS_START = "GPS:"

        /** The start of what "Show my position" says on an old position (location/LocateFeedback.stale). */
        const val STALE_MESSAGE_START = "Showing where you were"

        /** [networkOnAsk]: the network's accuracy (m), and the zoom its circle is read at (the app's own, location/NetworkFix.zoomFor). */
        const val NETWORK_ACCURACY_M = 150f
        const val NETWORK_ZOOM = 15.0

        /** The browsing GPS interval (location/GpsLocationProvider.BROWSE_INTERVAL_MS). */
        const val BROWSE_GPS_MIN_MS = 5_000L
    }
}
