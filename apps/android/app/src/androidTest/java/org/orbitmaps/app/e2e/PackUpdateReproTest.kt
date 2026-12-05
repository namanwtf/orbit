package org.orbitmaps.app.e2e

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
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
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestName
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.MainActivity
import org.orbitmaps.app.OrbitApp
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.nav.TravelMode
import org.orbitmaps.app.packs.PackKind
import org.orbitmaps.app.packs.RegionDownloads
import org.orbitmaps.app.routing.RoutingMode
import org.orbitmaps.app.routing.RoutingPrefs
import org.orbitmaps.app.settings.OrbitSettings
import org.orbitmaps.app.settings.ThemeMode
import org.orbitmaps.app.settings.TravelPrefs
import java.io.File

/**
 * Reproduction of "a region updated in place shows no roads and finds no
 * route". Three phases, each its own instrumentation (see
 * tools/e2e/run-repro.sh):
 *
 *  - a1Fresh: wipe, install the published pack (packs-latest) on a clean
 *    app, then look at Noida and at central Delhi: map and a drive route.
 *  - b1Update: wipe, install an old pack under the same region id and file
 *    names (another city's data), look at it, then update the region to the
 *    published pack through the app's own update path (RegionDownloads) with
 *    the app and the map still running, and look again.
 *  - c1Relaunch: a new app process on what b1Update left; look again.
 *
 * Nothing here asserts: it records what the screen and the router did.
 */
@RunWith(AndroidJUnit4::class)
@LargeTest
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class PackUpdateReproTest {
    @get:Rule
    val testName = TestName()

    private val args = E2eArgs.fromInstrumentation()
    private val extra = InstrumentationRegistry.getArguments()
    private val realUrl = extra.getString("realUrl") ?: "https://github.com/namanwtf/orbit/releases/download/packs-latest/"
    private val regionId = "delhi-ncr"
    private val report = E2eReport()
    private val app: OrbitApp get() = OrbitApp.instance
    private val pkg: String get() = app.packageName
    private val ui get() = Device.ui
    private lateinit var name: String
    private lateinit var s: E2eUi
    private var vm: AppViewModel? = null
    private var gps: MockGps? = null
    private var frames: MapFrames? = null

    private val noidaStart = LngLat(77.4100, 28.5000)
    private val noidaDest = Triple(28.5355, 77.3910, "Noida Sector 18")
    private val delhiStart = LngLat(77.2167, 28.6315)
    private val delhiDest = Triple(28.6129, 77.2295, "India Gate")
    private val amsStart = LngLat(4.90096, 52.37743)
    private val amsDest = Triple(52.3600, 4.8852, "Rijksmuseum")

    @Before
    fun setUp() {
        name = testName.methodName
        s = E2eUi(report, args.outDir, name)
        Device.sh("mkdir -p ${args.outDir}/screenshots")
        val perms = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        for (p in perms) Device.instrumentation.uiAutomation.grantRuntimePermission(pkg, p)
        RoutingPrefs(app).set(RoutingMode.ON_DEVICE)
        TravelPrefs(app).setMode(TravelMode.DRIVE)
        settings(args.packsUrl)
    }

    @After
    fun tearDown() {
        gps?.close()
        gps = null
        Device.writeFile("${args.outDir}/metrics-$name.json", report.toJson())
        Device.anyActivity()?.let { a -> Device.instrumentation.runOnMainSync { a.finish() } }
    }

    private fun settings(base: String) {
        app.settings.update { old ->
            OrbitSettings(packsBaseUrl = base, privateMode = true, theme = ThemeMode.DAY, voice = false, simulate = false, activeRegion = old.activeRegion)
        }
    }

    // ---- phases -------------------------------------------------------------

    @Test
    fun a1Fresh() = run {
        wipe()
        install(realUrl)
        status("after fresh install")
        launch()
        probe("fresh", noida = true, delhi = true)
    }

    @Test
    fun b1Update() = run {
        wipe()
        install(args.packsUrl)
        status("old pack installed")
        launch()
        probeAmsterdam("old")
        // The update, through the same call the Update button makes, with the app running.
        settings(realUrl)
        val before = app.packs.installed(regionId)
        val pack = runBlocking { app.packs.fetchManifest(realUrl) }.regions.first { it.id == regionId }
        report.metric("update_from", before?.pack?.version)
        report.metric("update_to", pack.version)
        val downloads = RegionDownloads.get(app)
        downloads.request(pack)
        val done = Device.waitFor(600_000, 1_000) {
            downloads.prompt.value?.let { downloads.answerMobileData(true) }
            val r = app.packs.installed(regionId)
            r != null && r.pack.files[PackKind.MAP]?.sha256 == pack.files[PackKind.MAP]?.sha256 &&
                r.pack.files[PackKind.ROUTING]?.sha256 == pack.files[PackKind.ROUTING]?.sha256
        }
        report.metric("update_done", done)
        if (!done) throw StepFailed("the update did not finish in 10 minutes")
        Thread.sleep(5_000)
        status("after in-app update, no restart")
        probe("updated", noida = true, delhi = true)
    }

    @Test
    fun c1Relaunch() = run {
        status("after relaunch")
        launch()
        probe("relaunch", noida = true, delhi = true)
    }

    private fun run(block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            report.metric("fatal", t.toString())
            android.util.Log.e(TAG, "stopped: $t", t)
            runCatching { s.screenshot("failure", "stopped: $t") }
        }
    }

    // ---- steps --------------------------------------------------------------

    private fun wipe() = report.step("wipe") {
        runBlocking { for (r in app.packs.stored()) app.packs.delete(r.pack.id) }
        app.settings.update { it.copy(activeRegion = null) }
    }

    private fun install(base: String) = report.step("install from $base") {
        val started = System.currentTimeMillis()
        val inst = runBlocking {
            withTimeout(900_000) {
                val manifest = app.packs.fetchManifest(base)
                val pack = manifest.regions.first { it.id == regionId }
                app.packs.install(base, pack, PackKind.DEFAULT)
            }
        }
        report.metric("install_s_$name", (System.currentTimeMillis() - started) / 1000.0)
        report.metric("installed_version_$name", inst.pack.version)
        app.settings.update { it.copy(activeRegion = regionId) }
    }

    /** Version, files, sizes and mtimes as they are on the phone now. */
    private fun status(label: String) {
        val r = app.packs.stored(regionId)
        val sb = StringBuilder("status [$label] ")
        if (r == null) sb.append("no region") else {
            sb.append("version ${r.pack.version} bbox ${r.pack.bbox} complete ${r.complete}; ")
            r.dir.listFiles()?.sortedBy { it.name }?.forEach { sb.append("${it.name}=${it.length()}B@${it.lastModified()} ") }
        }
        android.util.Log.i(TAG, sb.toString())
        report.metric("status_${name}_${label.replace(' ', '_')}", sb.toString())
    }

    private fun launch() = report.step("launch") {
        val ctx = Device.instrumentation.targetContext
        ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        if (ui.wait(Until.findObject(By.text("Welcome to Orbit")), 8_000) != null) {
            // The button reads "Skip for now", or "Choose an area" (then the regions screen opens) or "Continue to the map".
            val skip = ui.wait(Until.findObject(By.text(java.util.regex.Pattern.compile("Skip for now|Choose an area|Continue to the map"))), 10_000)
                ?: throw StepFailed("no way past the onboarding")
            val toRegions = skip.text == "Choose an area"
            skip.click()
            if (toRegions) {
                s.need(By.desc("Back"), 10_000, "Back on the regions screen")
                s.click(By.desc("Back"), "Back")
            }
        }
        attach()
        Thread.sleep(2_000)
    }

    private fun attach() {
        val activity = Device.waitFor(30_000, 250) { Device.resumedActivity() != null }.let { Device.resumedActivity() } ?: throw StepFailed("no resumed activity")
        val f = MapFrames.attach(activity) ?: throw StepFailed("no map view")
        frames = f
        s.frames = f
        var m: AppViewModel? = null
        Device.instrumentation.runOnMainSync { m = ViewModelProvider(activity as ComponentActivity)[AppViewModel::class.java] }
        vm = m
    }

    private fun standAt(p: LngLat) {
        val g = gps ?: MockGps(Device.instrumentation.targetContext).also {
            gps = it
            val err = it.start(TestFix(p, null, 0.0))
            if (err != null) throw StepFailed("GPS cannot be fed: $err")
        }
        g.follow(listOf(TestFix(p, null, 0.0)))
        val m = vm ?: throw StepFailed("no view model")
        Device.waitFor(20_000, 250) { m.location.value?.let { haversine(LngLat(it.longitude, it.latitude), p) < 100 } == true }
    }

    private fun cameraTo(lat: Double, lon: Double, zoom: Double) {
        val f = frames ?: return
        Device.instrumentation.runOnMainSync {
            f.view.getMapAsync { map -> map.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(lat, lon), zoom)) }
        }
    }

    private fun clearRoute() {
        val m = vm ?: return
        Device.instrumentation.runOnMainSync { m.clearDestination() }
        Thread.sleep(1_000)
    }

    private fun mapShot(tag: String, lat: Double, lon: Double, zoom: Double, caption: String) = report.step("map $tag") {
        clearRoute()
        cameraTo(lat, lon, zoom)
        Thread.sleep(3_000)
        frames?.waitUntilIdle(2_500, 45_000)
        Thread.sleep(2_000)
        s.screenshot(tag, caption)
    }

    /** One drive route request through the link and Directions; records the outcome and a screenshot. */
    private fun route(tag: String, start: LngLat, dest: Triple<Double, Double, String>): String {
        val m = vm ?: throw StepFailed("no view model")
        var outcome = "?"
        try {
            report.step("route $tag") {
                standAt(start)
                val (lat, lon, label) = dest
                val link = "geo:$lat,$lon?q=$lat,$lon($label)"
                val ctx = Device.instrumentation.targetContext
                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)).setClass(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                s.need(By.text(label), 30_000, "the place card for $label")
                s.click(By.text("Directions"), "Directions")
                val got = Device.waitFor(90_000, 500) { m.routing.value.let { it.routes.isNotEmpty() || it.error != null } }
                val r = m.routing.value
                outcome = if (r.routes.isNotEmpty()) "ROUTE ${(r.routes.first().length / 100).toInt() / 10.0} km" else "ERROR ${r.error ?: "none within 90 s"}"
                android.util.Log.i(TAG, "route [$tag] got=$got $outcome mode=${app.navigation.mode}")
                report.metric("route_${name}_$tag", outcome)
                Thread.sleep(2_000)
                s.screenshot("$tag", "Route $tag: $outcome")
            }
        } catch (t: Throwable) {
            android.util.Log.w(TAG, "route [$tag] failed: $t")
            report.metric("route_${name}_$tag", "STEP FAILED $t")
        }
        return outcome
    }

    private fun probe(label: String, noida: Boolean, delhi: Boolean) {
        if (noida) {
            standAt(noidaStart)
            mapShot("$label-noida-map", 28.50, 77.41, 14.0, "$label: map at Noida 28.50 77.41 z14")
            route("$label-noida-route", noidaStart, noidaDest)
        }
        if (delhi) {
            clearRoute()
            standAt(delhiStart)
            mapShot("$label-delhi-map", 28.6315, 77.2167, 14.0, "$label: map at Connaught Place 28.6315 77.2167 z14")
            route("$label-delhi-route", delhiStart, delhiDest)
        }
    }

    private fun probeAmsterdam(label: String) {
        standAt(amsStart)
        mapShot("$label-ams-map", 52.3728, 4.9, 14.0, "$label: old pack, map at Amsterdam z14")
        route("$label-ams-route", amsStart, amsDest)
    }

    companion object {
        const val TAG = "OrbitRepro"
    }
}
