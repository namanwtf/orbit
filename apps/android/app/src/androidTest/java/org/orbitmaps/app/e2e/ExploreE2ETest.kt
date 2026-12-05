package org.orbitmaps.app.e2e

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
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
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.MainActivity
import org.orbitmaps.app.OrbitApp
import org.orbitmaps.app.Screen
import org.orbitmaps.app.geo.inBbox
import org.orbitmaps.app.nav.TravelMode
import org.orbitmaps.app.packs.PackKind
import org.orbitmaps.app.places.PlusCode
import org.orbitmaps.app.routing.RoutingMode
import org.orbitmaps.app.routing.RoutingPrefs
import org.orbitmaps.app.settings.OrbitSettings
import org.orbitmaps.app.settings.ThemeMode
import org.orbitmaps.app.settings.TravelPrefs
import java.io.ByteArrayOutputStream

/**
 * Exploration, not assertion: walks the app the way a hurried or confused user does, with mistakes, and
 * records what it saw (a compact view tree, the app's state, a screenshot) into
 * `explore-<test>.log` and `screenshots/<test>-NN-*.png` in the output folder. A step that throws is
 * logged and the test goes on; the test only fails when the app process dies. One test per instrumentation
 * (run-explore.sh), in name order, so a crash in one flow does not hide the others.
 */
@RunWith(AndroidJUnit4::class)
@LargeTest
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class ExploreE2ETest {
    @get:Rule
    val testName = TestName()

    private val args = E2eArgs.fromInstrumentation()
    private val extra = androidx.test.platform.app.InstrumentationRegistry.getArguments()
    private val app: OrbitApp get() = OrbitApp.instance
    private val pkg: String get() = app.packageName
    private val ui get() = Device.ui
    private lateinit var name: String
    private val log = StringBuilder()
    private var shots = 0
    private var vm: AppViewModel? = null
    private var gps: MockGps? = null

    // Places of the test region (Amsterdam centre).
    private val rijks = "geo:52.3600,4.8852?q=52.3600,4.8852(Rijksmuseum)"
    private val dam = "geo:52.3731,4.8922?q=52.3731,4.8922(Dam)"

    // ---- Set-up -------------------------------------------------------------------

    @Before
    fun setUp() {
        name = testName.methodName
        Device.sh("mkdir -p ${args.outDir}/screenshots")
        say("=== $name on ${Build.MODEL}, API ${Build.VERSION.SDK_INT}, locale ${java.util.Locale.getDefault().toLanguageTag()} ===")
        if (extra.getString("denyLocation") != "true") {
            val perms = buildList {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
                if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            }
            for (p in perms) Device.instrumentation.uiAutomation.grantRuntimePermission(pkg, p)
        }
        RoutingPrefs(app).set(RoutingMode.ON_DEVICE)
        TravelPrefs(app).setMode(TravelMode.DRIVE)
        val priv = extra.getString("private") != "false"
        app.settings.update { old ->
            OrbitSettings(packsBaseUrl = args.packsUrl, privateMode = priv, theme = ThemeMode.DAY, voice = false, simulate = false, activeRegion = old.activeRegion)
        }
    }

    @After
    fun tearDown() {
        runCatching { vm?.let { m -> if (m.nav.value.active) Device.instrumentation.runOnMainSync { m.stopNavigation() } } }
        runCatching { gps?.close() }
        runCatching { ui.unfreezeRotation() }
        runCatching { ui.setOrientationNatural() }
        Device.sh("settings put system font_scale 1.0")
        Device.sh("cmd uimode night no")
        Device.sh("cmd connectivity airplane-mode disable")
        Device.sh("svc wifi enable")
        flush()
        Device.anyActivity()?.let { a -> runCatching { Device.instrumentation.runOnMainSync { a.finish() } } }
    }

    // ---- Logging helpers -----------------------------------------------------------

    private fun say(s: String) {
        Log.i("Explore", s)
        log.append(s).append('\n')
    }

    private fun flush() {
        runCatching { Device.writeFile("${args.outDir}/explore-$name.log", log.toString()) }
    }

    private class Node(val text: String, val desc: String, val cls: String, val pkg: String, val bounds: String, val clickable: Boolean, val enabled: Boolean, val selected: Boolean, val checked: Boolean, val focused: Boolean)

    private fun unescape(s: String) = s.replace("&#10;", "\\n").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&")

    private fun nodes(): List<Node> {
        val bos = ByteArrayOutputStream()
        try {
            ui.dumpWindowHierarchy(bos)
        } catch (e: Throwable) {
            say("  (dump failed: $e)")
            return emptyList()
        }
        val xml = bos.toString("UTF-8")
        val attr = Regex("""([\w-]+)="([^"]*)"""")
        return Regex("<node [^>]*>").findAll(xml).map { m ->
            val a = attr.findAll(m.value).associate { it.groupValues[1] to unescape(it.groupValues[2]) }
            Node(
                a["text"].orEmpty(), a["content-desc"].orEmpty(), a["class"].orEmpty().substringAfterLast('.'), a["package"].orEmpty(), a["bounds"].orEmpty(),
                a["clickable"] == "true", a["enabled"] != "false", a["selected"] == "true", a["checked"] == "true", a["focused"] == "true",
            )
        }.toList()
    }

    /** What is on screen as one line per node that has a text or a description. */
    private fun dump(label: String) {
        val list = nodes().filter { (it.text.isNotEmpty() || it.desc.isNotEmpty()) && it.pkg != "com.android.systemui" && !it.pkg.endsWith(".latin") && !it.pkg.contains("launcher") }
        say("  -- screen [$label]: ${list.size} nodes")
        for (n in list) {
            val flags = (if (n.clickable) "C" else "") + (if (!n.enabled) "d" else "") + (if (n.selected) "S" else "") + (if (n.checked) "K" else "") + (if (n.focused) "F" else "")
            val p = if (n.pkg != pkg) " <${n.pkg.substringAfterLast('.')}>" else ""
            say("    ${n.cls.take(12).padEnd(12)} ${flags.padEnd(2)} t='${n.text.take(200)}' d='${n.desc.take(200)}' ${n.bounds}$p")
        }
    }

    private fun state(): String {
        val m = vm ?: return "vm=null"
        val card = m.savedPlaces.card.value?.place
        val r = m.routing.value
        val n = m.nav.value
        return "state: screen=${m.screen.value} card=${card?.let { "'${it.name}'@${"%.5f".format(it.position.lat)},${"%.5f".format(it.position.lon)}" }} " +
            "query='${m.query.value.take(60)}'(${m.query.value.length}) results=${m.results.value.size} dest=${r.destination?.name} stops=${r.stops.map { it.name }} " +
            "routes=${r.routes.size} loading=${r.loading} err=${r.error} msg='${m.message.value}' nav=${n.active}/arrived=${n.arrived}/sim=${n.simulating}/recalc=${n.recalculating} " +
            "confirmEnd=${m.confirmEnd.value} stopPick=${m.stopPick.value} free=${m.freeDrive.active} loc=${m.location.value?.let { "%.4f,%.4f".format(it.latitude, it.longitude) }} travel=${m.travel.value.mode} priv=${m.settings.value.privateMode}"
    }

    /** A screenshot plus the screen's text, the app's state and the time. */
    private val shotDir: java.io.File by lazy {
        java.io.File(Device.instrumentation.targetContext.getExternalFilesDir(null), "shots").also { it.mkdirs() }
    }

    private fun snap(label: String, shot: Boolean = true) {
        shots++
        val file = "%s-%02d-%s".format(name, shots, label)
        if (shot) {
            runCatching { Device.screenshot(args.outDir, file) }
            runCatching { ui.takeScreenshot(java.io.File(shotDir, "$file.png"), 0.4f, 60) }
        }
        say("[$file] ${state()}")
        dump(label)
        flush()
    }

    /** A step that must not stop the test. */
    private fun step(title: String, block: () -> Unit) {
        say(">> $title")
        try {
            block()
        } catch (t: Throwable) {
            say("   STEP FAILED: $t")
            runCatching { snap("fail", shot = true) }
        }
        flush()
    }

    // ---- UI helpers -----------------------------------------------------------------

    private fun idle(ms: Long = 800) {
        Thread.sleep(ms)
        ui.waitForIdle(3_000)
    }

    private fun has(sel: BySelector): Boolean = ui.findObject(sel) != null

    private fun hasText(s: String): Boolean = nodes().any { it.text.contains(s, ignoreCase = true) || it.desc.contains(s, ignoreCase = true) }

    /** Taps the first match of [sel] within [timeoutMs]; false (and a log line) when there is none. */
    private fun tap(sel: BySelector, what: String, timeoutMs: Long = 6_000): Boolean {
        repeat(3) {
            try {
                val o = ui.wait(Until.findObject(sel), timeoutMs) ?: run { say("   (not found: $what) visible: " + visibleSummary()); return false }
                val c = o.visibleCenter
                ui.click(c.x, c.y)
                say("   tapped $what at ${c.x},${c.y}")
                return true
            } catch (_: androidx.test.uiautomator.StaleObjectException) {
                Thread.sleep(200)
            }
        }
        return false
    }

    private fun visibleSummary(): String = nodes()
        .filter { it.pkg == pkg && (it.text.isNotEmpty() || it.desc.isNotEmpty()) }
        .take(40).joinToString(" | ") { it.text.ifEmpty { it.desc }.take(40) }

    private fun doubleTap(sel: BySelector, what: String): Boolean {
        val o = ui.wait(Until.findObject(sel), 6_000) ?: run { say("   (not found: $what)"); return false }
        val c = o.visibleCenter
        ui.click(c.x, c.y)
        ui.click(c.x, c.y)
        say("   double-tapped $what")
        return true
    }

    private fun back(why: String = "") {
        ui.pressBack()
        say("   BACK $why")
        idle(700)
    }

    private fun appVisible(): Boolean = ui.hasObject(By.pkg(pkg))

    private fun main(block: () -> Unit) = Device.instrumentation.runOnMainSync { block() }

    /** Starts the app from scratch (new task) or with [intent]; waits for the first screen and attaches the view model. */
    private fun launch(intent: Intent? = null) {
        val ctx = Device.instrumentation.targetContext
        val i = (intent ?: Intent(ctx, MainActivity::class.java)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        ctx.startActivity(i)
        Device.waitFor(25_000, 250) { Device.resumedActivity() != null && appVisible() }
        attach()
        idle(1_500)
    }

    private fun attach() {
        val a = Device.resumedActivity() ?: Device.anyActivity() ?: return
        main { vm = ViewModelProvider(a as ComponentActivity)[AppViewModel::class.java] }
    }

    /** The region installed through the store when missing; the active region is set. */
    private fun ensureRegion() {
        fun complete(r: org.orbitmaps.app.packs.InstalledRegion) = PackKind.DEFAULT.all { r.file(it) != null }
        val have = app.packs.installed().firstOrNull { complete(it) }
        if (have == null) {
            say("installing the test region from ${args.packsUrl}")
            runBlocking {
                withTimeout(300_000) {
                    val manifest = app.packs.fetchManifest(args.packsUrl)
                    val pack = manifest.regions.firstOrNull { inBbox(it.bbox, org.orbitmaps.app.geo.LngLat(4.89, 52.37)) } ?: manifest.regions.first()
                    app.packs.install(args.packsUrl, pack, PackKind.DEFAULT)
                }
            }
        }
        val r = app.packs.installed().first { complete(it) }
        app.settings.update { it.copy(activeRegion = r.pack.id) }
        say("region ${r.pack.id} ready")
    }

    /** Opens [uri] the way another app's link does (ACTION_VIEW). Returns what happened. */
    private fun view(uri: String): String {
        val ctx = Device.instrumentation.targetContext
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val offered = ctx.packageManager.queryIntentActivities(intent, 0).any { it.activityInfo.packageName == pkg }
        return try {
            ctx.startActivity(intent)
            if (offered) "started" else "started (but the filter query did not list Orbit)"
        } catch (e: ActivityNotFoundException) {
            "NOT OFFERED to Orbit: no intent filter matches"
        } catch (e: Throwable) {
            "start failed: $e"
        }
    }

    private fun send(text: String?, subject: String? = null): String {
        val ctx = Device.instrumentation.targetContext
        val intent = Intent(Intent.ACTION_SEND).setType("text/plain").setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (text != null) intent.putExtra(Intent.EXTRA_TEXT, text)
        if (subject != null) intent.putExtra(Intent.EXTRA_SUBJECT, subject)
        return try { ctx.startActivity(intent); "started" } catch (e: Throwable) { "failed: $e" }
    }

    /** Back to the plain map without touching the system Back (so the app stays alive). */
    private fun resetMap() {
        val m = vm ?: return
        main {
            if (m.nav.value.active) m.stopNavigation()
            m.stopFreeDrive()
            m.savedPlaces.close()
            m.savedPlaces.closePage()
            m.tracks.closePage()
            m.clearDestination()
            m.setQuery("")
            m.show(Screen.MAP)
            m.dismissMessage()
            m.cancelShortLink()
        }
        ui.findObject(By.desc("Close emergency"))?.let { runCatching { it.click() } }
        idle(500)
    }

    private fun typeSearch(text: String): Boolean {
        // Start from an empty field: the "Clear search" button empties it and drops the focus.
        ui.findObject(By.desc("Clear search"))?.let { runCatching { it.click() }; idle(500) }
        val box = ui.wait(Until.findObject(By.desc("Search places")), 8_000) ?: run { say("   (search box not found)"); return false }
        val c = box.visibleCenter
        ui.click(c.x, c.y)
        idle(500)
        var how = "setText"
        try {
            val field = ui.findObject(By.clazz("android.widget.EditText")) ?: box
            field.text = text
        } catch (e: Throwable) {
            how = "setText failed: $e"
        }
        idle(400)
        val got = vm?.query?.value
        if (got != text) {
            how += "; query is '${got?.take(40)}', typing it with the keyboard instead"
            if (text.all { it.code in 32..126 }) {
                ui.findObject(By.clazz("android.widget.EditText"))?.let { runCatching { it.text = "" } }
                Device.sh("input text ${text.replace(" ", "%s")}")
                idle(600)
                how += "; query now '${vm?.query?.value?.take(40)}'"
            }
        }
        say("   typed (${text.length} chars) via $how")
        return true
    }

    private fun clearSearch() {
        ui.findObject(By.desc("Clear search"))?.let { runCatching { it.click() } }
        idle(300)
    }

    // =====================================================================================
    // 1. First run: welcome, skip, region download with mistakes
    // =====================================================================================

    @Test
    fun t01_firstRun() {
        for (r in app.packs.stored()) app.packs.delete(r.pack.id)
        launch()
        snap("welcome")
        step("rotate during onboarding") {
            ui.setOrientationLeft(); idle(1500); snap("welcome-landscape")
            ui.setOrientationNatural(); idle(1500); snap("welcome-portrait-again")
        }
        step("font scale 1.3 on the welcome") {
            Device.sh("settings put system font_scale 1.3"); idle(2500); attach(); snap("welcome-font13")
            Device.sh("settings put system font_scale 1.0"); idle(2500); attach()
        }
        step("Back on the welcome") {
            back("on the welcome card")
            say("   app visible after Back: ${appVisible()}, activity: ${Device.anyActivity()}")
            snap("after-back-welcome")
            if (!appVisible()) { launch(); snap("relaunched") }
        }
        step("skip, then try everything without a region") {
            tap(By.text("Skip for now"), "Skip for now")
            idle(1000)
            snap("after-skip")
            // search needs a region
            tap(By.desc("Search places"), "search box without a region")
            idle(500)
            snap("search-without-region")
            tap(By.desc("Drive without a destination"), "Drive button without a region")
            idle(1500)
            snap("drive-without-region")
            resetMap()
            tap(By.desc("Emergency"), "Emergency without a region")
            idle(1000)
            snap("emergency-without-region")
            back("close emergency")
        }
        step("open a link with no region downloaded") {
            say("   " + view(rijks)); idle(2000); snap("link-without-region")
            say("   " + view("geo:0,0?q=Vondelpark")); idle(2000); snap("link-search-without-region")
            resetMap()
        }
        step("region download with a double tap and Back") {
            tap(By.text("Choose a region"), "Choose a region")
            if (ui.wait(Until.findObject(By.text("Download")), 45_000) == null) say("   (no Download button within 45 s)")
            snap("regions-list")
            doubleTap(By.text("Download"), "Download")
            idle(1200)
            snap("download-started")
            back("leave the regions page while downloading")
            snap("map-while-downloading")
            ui.setOrientationLeft(); idle(1500); snap("map-downloading-landscape")
            ui.setOrientationNatural(); idle(1500)
            tap(By.desc("Offline regions"), "Offline regions")
            idle(1000)
            snap("regions-while-downloading")
            val done = Device.waitFor(300_000, 1000) { app.packs.installed().any { r -> PackKind.DEFAULT.all { r.file(it) != null } } }
            say("   installed: $done; stored=${app.packs.stored().map { it.pack.id }}")
            idle(1500)
            snap("regions-installed")
        }
        step("delete the region from the list and confirm text") {
            tap(By.descStartsWith("Delete "), "Delete region")
            idle(800)
            snap("delete-confirm")
            tap(By.text("Keep"), "Keep")
            idle(500)
            back("leave regions")
            snap("map-with-region")
        }
    }

    // =====================================================================================
    // 2. Search with bad input
    // =====================================================================================

    @Test
    fun t02_search() {
        ensureRegion(); launch()
        tap(By.text("Skip for now"), "skip welcome", 3_000)
        idle(1500)
        snap("map")
        val code = PlusCode.encode(52.3731, 4.8922)
        val queries = listOf(
            "" to "empty", "   " to "spaces", "a" to "one-letter", "Vo" to "two-letters", "Vondelpark" to "vondelpark", "vondelpak" to "typo-vondelpak",
            "  vondelpark  " to "padded", "VONDELPARK" to "caps", "Rijksmuseun" to "typo-rijksmuseun", "Amsterdam Centraal" to "centraal",
            "Centraal Staton" to "typo-staton", "Damrak 1" to "address-damrak", "1012" to "digits-only", "🍕" to "emoji", "🍕🍕🍕 pizza" to "emoji-pizza",
            "xqzjkwv" to "gibberish", "<script>alert(1)</script>" to "html", "%s%d%n" to "format", "' OR 1=1 --" to "sql",
            "52.3731, 4.8922" to "coord-decimal", "52,3731 4,8922" to "coord-comma-decimal", "4.8922, 52.3731" to "coord-swapped", "95, 200" to "coord-out-of-range",
            "52°22'23\"N 4°53'32\"E" to "coord-dms", "N 52.3731 E 4.8922" to "coord-hemi", "geo:52.3731,4.8922" to "geo-text",
            (code ?: "9F469J7J+XX") to "pluscode-full", "XXXXXXXX+XX" to "pluscode-invalid", "9F46+" to "pluscode-short-bad", "7J7J+XX Amsterdam" to "pluscode-short",
            "https://maps.app.goo.gl/abc" to "short-link-text", "https://www.google.com/maps/place/Dam" to "gmaps-link-text",
            "a".repeat(3000) to "long-3000",
        )
        for ((q, label) in queries) {
            step("search '${q.take(40)}' ($label)") {
                typeSearch(q)
                idle(1400)
                val results = vm?.results?.value.orEmpty()
                say("   results(${results.size}): " + results.take(8).joinToString(" | ") { "${it.name} [${it.kind}]" })
                val interesting = label in setOf("empty", "spaces", "one-letter", "typo-vondelpak", "emoji", "gibberish", "coord-decimal", "coord-swapped", "coord-out-of-range", "pluscode-full", "pluscode-invalid", "long-3000", "address-damrak", "html")
                snap("q-$label", shot = interesting)
            }
        }
        step("clear button and result tap, double tap") {
            typeSearch("Vondelpark"); idle(1500)
            val first = vm?.results?.value?.firstOrNull()?.name
            say("   first result: $first")
            tap(By.desc("Clear search"), "Clear search"); idle(600); snap("cleared")
            typeSearch("Vondelpark"); idle(1500)
            if (first != null) {
                doubleTap(By.text(first), "result '$first'")
                idle(1500)
                snap("result-double-tapped")
            }
            back("close the place card")
            snap("after-back-from-card")
        }
        step("Back with results showing") {
            resetMap()
            typeSearch("Rijks"); idle(1500)
            snap("results-before-back")
            back("with results listed (keyboard may take it)")
            snap("results-after-back-1")
            back("second Back with results listed")
            say("   app visible after second Back: ${appVisible()}")
            snap("results-after-back-2")
            if (!appVisible()) launch()
        }
        step("rotate with a query typed") {
            resetMap(); typeSearch("Vonde"); idle(1200)
            ui.setOrientationLeft(); idle(1500); snap("query-landscape")
            ui.setOrientationNatural(); idle(1500); snap("query-portrait")
        }
        step("category chips and saved chips") {
            resetMap()
            snap("chips")
            tap(By.textStartsWith("Food"), "Food chip", 3_000) || tap(By.textStartsWith("Restaurant"), "Restaurant chip", 3_000)
            idle(1500); snap("category-list")
            back("close category list"); snap("after-category-back")
        }
        step("private mode off: search online offer") {
            app.settings.update { it.copy(privateMode = false) }
            resetMap(); idle(500)
            typeSearch("Vondelpark"); idle(2000); snap("online-offer")
            typeSearch("zzzzqqq"); idle(2500); snap("online-offer-nomatch")
            val hasOnline = hasText("Search online")
            say("   'Search online' offered: $hasOnline")
            if (hasOnline) { tap(By.textContains("Search online"), "Search online"); idle(4000); snap("online-searched") }
        }
    }

    // =====================================================================================
    // 3. Opening links (geo:, Google, OSM, others, shared text)
    // =====================================================================================

    @Test
    fun t03_links() {
        ensureRegion(); launch()
        tap(By.text("Skip for now"), "skip welcome", 3_000)
        val links = listOf(
            "geo:52.3731,4.8922", "geo:52.3731,4.8922?z=15", "geo:0,0?q=52.3731,4.8922(Dam)", "geo:0,0?q=Vondelpark", "geo:52.3731,4.8922?q=coffee",
            "geo:95,200", "geo:52.3731", "geo:", "geo:abc,def", "geo:52,3731,4,8922", "geo:0,0", "geo:52.3731,4.8922;u=20", "geo:0,0?q=", "geo:0,0?q=%E0%A5",
            "geo:52.37,4.89?q=%F0%9F%8D%95+pizza", "geo:52.3731,4.8922?q=52.3731,4.8922(Name+with+%26+amp)", "geo:-91,0", "geo:52.3731,181",
            "google.navigation:q=52.3731,4.8922", "google.navigation:q=Rijksmuseum", "google.navigation:q=", "google.navigation:q=Rijksmuseum&mode=w",
            "https://www.google.com/maps/place/Vondelpark/@52.3579946,4.8686484,15z",
            "https://www.google.com/maps/@52.3731,4.8922,14z", "https://www.google.com/maps/@52.3731,4.8922", "https://www.google.com/maps?q=52.3731,4.8922",
            "https://www.google.com/maps/search/?api=1&query=Rijksmuseum", "https://www.google.com/maps/dir/?api=1&destination=52.3731,4.8922",
            "https://www.google.com/maps/place/", "https://www.google.com/maps", "https://www.google.com/maps/place/Amsterdam+Centraal/data=!4m2!3m1!1s0x47c609c3db87e4bb:0x6600fd4cb7c0af8d",
            "https://www.google.com/maps/place/Dam+Square/@52.3731,4.8922,17z/data=!3m1!4b1!4m6!3m5!1s0x0:0x0!7e2!8m2!3d52.3731!4d4.8922",
            "https://maps.google.com/?q=52.3731,4.8922", "https://maps.google.com/?ll=95,200", "https://www.google.com/maps/place/%ZZ/@52.3,4.9,15z",
            "https://www.google.com/maps/place/Vondelpark/@abc,def,15z", "https://www.google.com/maps/place/52.3731,+4.8922", "https://www.google.com/maps?q=52,3731,4,8922",
            "https://www.google.com/maps/place/Amsterdam/@52.3731,4.8922,17z/data=!4m5!3m4!1s0x0:0x1!8m2!3d99.0!4d4.8922",
            "https://goo.gl/maps/abcdef", "https://maps.app.goo.gl/abc123",
            "https://www.openstreetmap.org/#map=17/52.3731/4.8922", "https://www.openstreetmap.org/node/123", "https://osm.org/go/0EEQjE--",
            "om://map?ll=52.3731,4.8922&n=Dam", "https://maps.apple.com/?ll=52.3731,4.8922", "https://waze.com/ul?ll=52.3731,4.8922",
            "https://www.google.com/maps/place/Eiffel+Tower/@48.8584,2.2945,17z", "geo:48.8566,2.3522", "geo:-33.8688,151.2093",
            "https://example.com/maps", "mailto:a@b.c", "geo:52.3731,4.8922?z=99", "geo:52.3731,4.8922?z=-3",
        )
        for (u in links) {
            step("view $u") {
                val r = view(u)
                idle(1300)
                say("   -> $r")
                say("   " + state())
                val t = nodes().filter { it.pkg == pkg && it.text.isNotEmpty() }.map { it.text.take(120) }
                say("   texts: " + t.take(14).joinToString(" | "))
                val shot = u.contains("95") || u.endsWith("geo:") || u.contains("%ZZ") || u.contains("goo.gl") || u.contains("Eiffel") || u.contains("52,3731,4") || u.contains("node") || u.contains("geo:0,0?q=Vondel") || u.contains("api=1")
                if (shot) snap("link", shot = true)
                resetMap()
            }
        }
        step("shared text") {
            val texts = listOf(
                "Meet me at 52.3731, 4.8922 tonight", "Dinner at 7.30, 8.45 pm", "Rijksmuseum, Museumstraat 1, Amsterdam", "https://maps.app.goo.gl/xyz Cafe Foo",
                "Check this out: https://www.google.com/maps/place/Dam+Square/@52.3731,4.8922,17z", "lat 52.3731 lon 4.8922", "52.37N 4.89E", "🍕", "   ",
                "a".repeat(20000), "Here: " + (PlusCode.encode(52.3731, 4.8922) ?: ""),
            )
            for (t in texts) {
                step("send '${t.take(50)}'") {
                    say("   -> " + send(t)); idle(1700); say("   " + state()); snap("shared", shot = t.startsWith("Meet") || t.startsWith("Dinner") || t.length > 1000 || t.startsWith("https://maps"))
                    resetMap()
                }
            }
            step("send nothing") { say("   -> " + send(null)); idle(1200); snap("shared-empty") }
        }
        step("short link, private mode on") {
            say("   " + view("https://maps.app.goo.gl/abc123")); idle(1500); snap("short-private")
        }
        step("short link, private mode off: question, cancel, then open") {
            app.settings.update { it.copy(privateMode = false) }
            resetMap()
            say("   " + view("https://maps.app.goo.gl/abc123")); idle(1500); snap("short-question")
            tap(By.text("Cancel"), "Cancel"); idle(800); snap("short-cancelled")
            say("   " + view("https://maps.app.goo.gl/abc123")); idle(1500)
            tap(By.text("Open"), "Open"); idle(6000); snap("short-opened")
        }
        step("a link while a trip is running") {
            app.settings.update { it.copy(privateMode = true) }
            resetMap()
            say("   " + view(rijks)); idle(2000)
            tap(By.text("Directions"), "Directions"); idle(500)
            if (ui.wait(Until.findObject(By.text("Simulate")), 90_000) != null) {
                tap(By.text("Simulate"), "Simulate"); idle(5000); snap("trip-running")
                say("   " + view(dam)); idle(2000); snap("link-during-trip")
                say("   " + view("geo:0,0?q=Vondelpark")); idle(2000); snap("search-link-during-trip")
                say("   " + send("Meet me at 52.3731, 4.8922")); idle(2000); snap("share-during-trip")
            } else say("   no route options")
        }
    }

    // =====================================================================================
    // 4. Place card: save, share, long press, parked here
    // =====================================================================================

    @Test
    fun t04_placeCard() {
        ensureRegion(); launch()
        tap(By.text("Skip for now"), "skip welcome", 3_000)
        say(view(rijks)); idle(2500)
        snap("place-card")
        step("Save place: choices, Home, change, remove") {
            tap(By.desc("Save place"), "Save"); idle(800); snap("save-choices")
            tap(By.textStartsWith("Home"), "Home choice", 3_000); idle(900); snap("saved-home")
            tap(By.descStartsWith("Saved as"), "Saved as (change)"); idle(800); snap("change-choices")
            tap(By.textStartsWith("Work"), "Work choice", 3_000); idle(900); snap("saved-work-over-home")
        }
        step("Share place") {
            tap(By.desc("Share place"), "Share"); idle(2500); snap("share-sheet")
            say("   app visible: ${appVisible()}")
            back("close share sheet"); snap("after-share-back")
        }
        step("Back closes save choices, then card") {
            tap(By.descStartsWith("Saved as"), "Saved as"); idle(500)
            back("choices"); snap("back-1")
            back("card"); snap("back-2")
        }
        step("long press on the map drops a pin") {
            resetMap()
            val w = ui.displayWidth; val h = ui.displayHeight
            ui.swipe(w / 2, h / 2, w / 2, h / 2, 140) // long press
            idle(2500); snap("dropped-pin")
            say("   Parked here button present: ${has(By.desc("Remember this spot as where the car is parked"))}")
            tap(By.desc("Remember this spot as where the car is parked"), "Parked here"); idle(1000); snap("parked-here")
        }
        step("my position long press") {
            resetMap()
            val loc = ui.wait(Until.findObject(By.desc("Show my position")), 5_000)
            if (loc != null) {
                val c = loc.visibleCenter
                ui.swipe(c.x, c.y, c.x, c.y, 140); idle(1500); snap("my-location-card")
            }
        }
        step("saved places page") {
            resetMap()
            tap(By.textStartsWith("Saved"), "Saved chip", 3_000); idle(1000); snap("saved-page")
            back("close saved"); snap("after-saved-back")
        }
        step("saved places: empty rename and long name") {
            tap(By.textStartsWith("Saved"), "Saved chip", 3_000); idle(800)
            tap(By.descStartsWith("More for"), "More for"); idle(800); snap("saved-more")
            tap(By.text("Rename"), "Rename", 3_000); idle(800)
            val f = ui.findObject(By.desc("Place name"))
            if (f != null) {
                runCatching { f.text = "" }; idle(400); snap("rename-empty")
                runCatching { f.text = "Very long name ".repeat(12) + "🏠" }; idle(400); snap("rename-long")
                tap(By.text("Save"), "Save rename", 2_000); idle(800); snap("renamed")
            }
        }
    }

    // =====================================================================================
    // 5. Directions: modes, options, double tap, Back mid-calculation, no route
    // =====================================================================================

    @Test
    fun t05_directions() {
        ensureRegion(); launch()
        tap(By.text("Skip for now"), "skip welcome", 3_000)
        say(view(rijks)); idle(2500)
        step("double tap Directions") {
            doubleTap(By.text("Directions"), "Directions")
            idle(300); snap("directions-loading")
            ui.wait(Until.findObject(By.text("Simulate")), 90_000)
            idle(1500); snap("route-options")
        }
        step("modes: two-wheeler, bike, walk, drive") {
            for (m in TravelMode.entries) {
                tap(By.desc(m.label), "mode ${m.label}"); idle(300)
                ui.wait(Until.gone(By.text("Finding routes…")), 60_000); idle(1200)
                snap("mode-${m.name.lowercase()}")
            }
        }
        step("options chips") {
            tap(By.desc("Drive"), "Drive"); idle(1500)
            val chips = nodes().filter { it.pkg == pkg && it.cls == "CheckBox" }
            say("   chips: ${chips.map { it.desc }}")
            for (c in chips.take(4)) { tap(By.desc(c.desc), "chip ${c.desc}"); idle(300); ui.wait(Until.gone(By.text("Finding routes…")), 40_000); idle(800); snap("opt-${c.desc.take(12)}") }
            for (c in chips.take(4)) { tap(By.desc(c.desc), "chip off ${c.desc}"); idle(500) }
        }
        step("select the second route card and Start") {
            val cards = nodes().filter { it.pkg == pkg && it.cls == "RadioButton" }
            say("   route cards: ${cards.size}")
        }
        step("Back during route calculation") {
            resetMap(); say(view(rijks)); idle(2000)
            tap(By.text("Directions"), "Directions", 3_000)
            back("immediately after Directions")
            snap("back-in-calc", shot = true)
            idle(6000)
            snap("back-in-calc-later", shot = true)
            say("   (route sheet must not reappear after Back; dest now=${vm?.routing?.value?.destination?.name})")
        }
        step("Close directions during calculation") {
            resetMap(); say(view(rijks)); idle(2000)
            tap(By.text("Directions"), "Directions", 3_000)
            tap(By.desc("Close directions"), "Close directions", 2_000)
            idle(5000); snap("close-in-calc")
        }
        step("Directions to a place far outside the region") {
            resetMap(); say(view("geo:48.8584,2.2945?q=48.8584,2.2945(Eiffel+Tower)")); idle(2500); snap("far-card")
            tap(By.text("Directions"), "Directions"); idle(500)
            ui.wait(Until.gone(By.text("Finding routes…")), 90_000); idle(1500); snap("far-routes")
            tap(By.text("Directions"), "Directions again (error state)", 2_000); idle(3000); snap("far-routes-retry")
            tap(By.text("Transit"), "Transit", 2_000); idle(2500); snap("transit")
            back("close transit"); snap("after-transit")
        }
        step("Directions to the position we stand on / tiny distance") {
            resetMap()
            val l = vm?.location?.value
            if (l != null) {
                say(view("geo:${l.latitude},${l.longitude}?q=${l.latitude},${l.longitude}(Here)")); idle(2500)
                tap(By.text("Directions"), "Directions"); ui.wait(Until.gone(By.text("Finding routes…")), 60_000); idle(1500); snap("here-to-here")
            } else say("   no location")
        }
        step("Directions with the map pointing at nothing (ocean)") {
            resetMap(); say(view("geo:0.5,-30.5?q=0.5,-30.5(Ocean)")); idle(2500)
            tap(By.text("Directions"), "Directions"); ui.wait(Until.gone(By.text("Finding routes…")), 60_000); idle(1500); snap("ocean-routes")
        }
    }

    // =====================================================================================
    // 6. Stops: same stop twice, destination as stop, limit, reorder, remove all
    // =====================================================================================

    private fun addStopByName(q: String) {
        if (!tap(By.textStartsWith("Add"), "Add stop button", 4_000)) return
        idle(500)
        typeSearch(q); idle(1800)
        val hit = vm?.results?.value?.firstOrNull()?.name
        say("   first result for '$q': $hit")
        if (hit != null) {
            val rows = nodes().filter { it.pkg == pkg && it.cls != "EditText" && it.text == hit }
            say("   result rows for '$hit': " + rows.joinToString(" ") { it.bounds })
            snap("pick-results-$q")
            val before = vm?.routing?.value?.stops?.size
            val row = ui.findObjects(By.text(hit)).firstOrNull { it.className != "android.widget.EditText" }
            if (row != null) { val c = row.visibleCenter; ui.click(c.x, c.y); say("   tapped result $hit at ${c.x},${c.y}") } else say("   (no visible result row for $hit)")
            idle(900)
            ui.wait(Until.gone(By.text("Finding routes…")), 40_000)
            say("   stops before=$before after=${vm?.routing?.value?.stops?.size}")
        } else {
            tap(By.text("Cancel"), "Cancel pick"); clearSearch()
        }
        idle(800)
    }

    @Test
    fun t06_stops() {
        ensureRegion(); launch()
        tap(By.text("Skip for now"), "skip welcome", 3_000)
        say(view(rijks)); idle(2500)
        tap(By.text("Directions"), "Directions"); ui.wait(Until.findObject(By.text("Simulate")), 90_000); idle(1200)
        snap("route-no-stops")
        step("add Vondelpark") { addStopByName("Vondelpark"); snap("stop-1") }
        step("add the same stop twice") { addStopByName("Vondelpark"); snap("stop-same-twice") }
        step("add the destination as a stop") { addStopByName("Rijksmuseum"); snap("stop-is-destination") }
        step("add more stops up to the limit") {
            for (q in listOf("Dam", "Leidseplein", "Waterlooplein", "Museumplein", "Westerpark", "Oosterpark", "Artis", "Rembrandtplein")) {
                addStopByName(q)
                say("   stops now: ${vm?.routing?.value?.stops?.map { it.name }}")
            }
            snap("stops-many")
        }
        step("move up / down / optimise") {
            tap(By.descStartsWith("Move "), "move first", 3_000); idle(1500); snap("moved")
            tap(By.text("Optimise order"), "Optimise order", 3_000); idle(2000); snap("optimised")
            tap(By.text("Optimise order"), "Optimise order again", 3_000); idle(2000); snap("optimised-again")
        }
        step("remove all stops one by one") {
            var guard = 0
            while (guard++ < 10 && has(By.descStartsWith("Remove stop"))) { tap(By.descStartsWith("Remove stop"), "remove stop", 2_000); idle(1200) }
            ui.wait(Until.findObject(By.text("Simulate")), 40_000)
            snap("stops-removed")
        }
        step("Add stop, then Cancel and Back while picking") {
            tap(By.textStartsWith("Add"), "Add stop", 3_000); idle(500); snap("pick-hint")
            tap(By.text("Cancel"), "Cancel", 2_000); idle(400)
            tap(By.textStartsWith("Add"), "Add stop", 3_000); idle(400)
            back("while picking a stop"); snap("back-while-picking")
            say("   destination kept: ${vm?.routing?.value?.destination?.name}")
        }
        step("Add stop and pick by long-pressing the map") {
            tap(By.textStartsWith("Add"), "Add stop", 3_000); idle(500)
            val w = ui.displayWidth; val h = ui.displayHeight
            ui.swipe(w / 3, h / 3, w / 3, h / 3, 140); idle(2500); snap("stop-from-map")
        }
        step("Add stop, then Close directions") {
            tap(By.textStartsWith("Add"), "Add stop", 3_000); idle(300)
            tap(By.desc("Close directions"), "Close directions", 2_000); idle(800); snap("closed-while-picking")
            say("   stopPick now: ${vm?.stopPick?.value}")
        }
    }

    // =====================================================================================
    // 7. Navigation: start/stop quickly, Back, rotate, dark, font, Home, arrive
    // =====================================================================================

    private fun startRoute(): Boolean {
        say(view(rijks)); idle(2500)
        tap(By.text("Directions"), "Directions")
        return ui.wait(Until.findObject(By.text("Simulate")), 90_000) != null
    }

    @Test
    fun t07_navigation() {
        ensureRegion(); launch()
        tap(By.text("Skip for now"), "skip welcome", 3_000)
        if (!startRoute()) { snap("no-route", true); return }
        snap("route")
        step("start then immediately stop") {
            tap(By.text("Simulate"), "Simulate")
            tap(By.descStartsWith("End navigation"), "End navigation at once", 1_500)
            idle(1000); snap("started-and-stopped")
            say("   nav active: ${vm?.nav?.value?.active}, destination kept: ${vm?.routing?.value?.destination?.name}")
        }
        step("start, Back, Back (keep), Back, End") {
            if (!has(By.text("Simulate"))) { tap(By.text("Directions"), "Directions again", 3_000); ui.wait(Until.findObject(By.text("Simulate")), 90_000) }
            tap(By.text("Simulate"), "Simulate"); ui.wait(Until.findObject(By.descStartsWith("In ")), 40_000); idle(1500)
            snap("navigating")
            back("first Back while navigating"); say("   'End navigation?' on screen: ${hasText("End navigation?")}, confirmEnd=${vm?.confirmEnd?.value}"); snap("end-dialog")
            back("second Back (should keep going)"); say("   'End navigation?' on screen: ${hasText("End navigation?")}"); snap("kept-going")
            back("third Back"); idle(300); say("   'End navigation?' on screen: ${hasText("End navigation?")}")
            tap(By.text("End"), "End in dialog", 3_000); idle(1500); snap("ended-by-dialog")
        }
        step("navigation with rotation, dark mode and big font") {
            if (!has(By.text("Simulate"))) { tap(By.text("Directions"), "Directions", 3_000); ui.wait(Until.findObject(By.text("Simulate")), 90_000) }
            tap(By.text("Simulate"), "Simulate"); ui.wait(Until.findObject(By.descStartsWith("In ")), 40_000); idle(2500)
            ui.setOrientationLeft(); idle(2500); snap("nav-landscape")
            ui.setOrientationNatural(); idle(2500); snap("nav-portrait")
            Device.sh("cmd uimode night yes"); idle(3000); snap("nav-dark")
            app.settings.update { it.copy(theme = ThemeMode.NIGHT) }; idle(2500); snap("nav-night-theme")
            Device.sh("settings put system font_scale 1.3"); idle(4000); attach(); snap("nav-font13")
            Device.sh("settings put system font_scale 2.0"); idle(4000); attach(); snap("nav-font20")
            Device.sh("settings put system font_scale 1.0"); Device.sh("cmd uimode night no"); idle(4000); attach()
            app.settings.update { it.copy(theme = ThemeMode.DAY) }; idle(1500)
        }
        step("simulation speed, mute, overview") {
            tap(By.descStartsWith("Simulation speed"), "speed pill"); idle(600); snap("speed-2x")
            tap(By.descStartsWith("Simulation speed"), "speed pill"); idle(600)
            snap("hud-buttons")
            val clickable = nodes().filter { it.pkg == pkg && it.clickable && (it.desc.isNotEmpty() || it.text.isNotEmpty()) }
            say("   clickable HUD nodes: " + clickable.joinToString(" | ") { "${it.desc}/${it.text}" })
        }
        step("Home during navigation then return") {
            ui.pressHome(); idle(2500); snap("home-during-nav")
            Device.sh("am start -n $pkg/org.orbitmaps.app.MainActivity"); idle(2500); attach(); snap("back-from-home")
        }
        step("wait for arrival and Done") {
            tap(By.descStartsWith("Simulation speed"), "speed pill"); tap(By.descStartsWith("Simulation speed"), "speed pill")
            val arrived = ui.wait(Until.findObject(By.text("You have arrived")), 420_000) != null
            say("   arrived: $arrived")
            snap("arrived")
            back("Back on the arrival sheet"); idle(1000); snap("after-arrival-back")
            say("   nav active after Back at arrival: ${vm?.nav?.value?.active}, dest: ${vm?.routing?.value?.destination?.name}")
        }
        step("another trip then end with the red button, restart for stale state") {
            resetMap()
            if (startRoute()) {
                tap(By.text("Simulate"), "Simulate"); ui.wait(Until.findObject(By.descStartsWith("In ")), 40_000); idle(2000)
                tap(By.descStartsWith("End navigation"), "End navigation"); idle(1500); snap("ended-red")
                tap(By.text("Directions"), "Directions again", 3_000); ui.wait(Until.findObject(By.text("Simulate")), 90_000); snap("directions-again-after-end")
            }
        }
    }

    // =====================================================================================
    // 8. Free drive, shortcuts, widget and tile intents, foreign intents
    // =====================================================================================

    @Test
    fun t08_launchActions() {
        ensureRegion(); launch()
        tap(By.text("Skip for now"), "skip welcome", 3_000)
        step("Drive button, free drive, Back, Stop") {
            tap(By.desc("Drive without a destination"), "Drive"); idle(6000); snap("free-drive")
            back("Back during free drive"); idle(1000); snap("after-free-drive-back")
            tap(By.desc("Drive without a destination"), "Drive again"); idle(3000)
            tap(By.desc("Stop free drive"), "Stop"); idle(1500); snap("after-free-drive-stop")
        }
        step("shortcut intents with no Home or Work saved") {
            resetMap()
            for (a in listOf("SEARCH", "NAVIGATE_HOME", "NAVIGATE_WORK", "DRIVE")) {
                say(Device.sh("am start -n $pkg/org.orbitmaps.app.MainActivity -a org.orbitmaps.app.action.$a").trim().lines().last())
                idle(2500); snap("action-$a")
                resetMap()
            }
        }
        step("set Home, then the Home shortcut starts guidance") {
            say(view(dam)); idle(2000)
            tap(By.desc("Save place"), "Save"); idle(500); tap(By.textStartsWith("Home"), "Home", 3_000); idle(800)
            resetMap()
            say(Device.sh("am start -n $pkg/org.orbitmaps.app.MainActivity -a org.orbitmaps.app.action.NAVIGATE_HOME").trim().lines().last())
            idle(6000); snap("home-shortcut-nav")
            say(Device.sh("am start -n $pkg/org.orbitmaps.app.MainActivity -a org.orbitmaps.app.action.NAVIGATE_WORK").trim().lines().last())
            idle(2000); snap("work-shortcut-during-nav")
            say(Device.sh("am start -n $pkg/org.orbitmaps.app.MainActivity -a org.orbitmaps.app.action.DRIVE").trim().lines().last())
            idle(2000); snap("drive-shortcut-during-nav")
        }
        step("unknown action and empty intents") {
            resetMap()
            say(Device.sh("am start -n $pkg/org.orbitmaps.app.MainActivity -a org.orbitmaps.app.action.NOPE").trim().lines().last()); idle(1500)
            say(Device.sh("am start -n $pkg/org.orbitmaps.app.MainActivity -a android.intent.action.VIEW").trim().lines().last()); idle(1500)
            say(Device.sh("am start -n $pkg/org.orbitmaps.app.MainActivity -a android.intent.action.SEND").trim().lines().last()); idle(1500)
            snap("empty-intents")
        }
        step("am start with a malformed Google Maps URL") {
            for (u in listOf("https://www.google.com/maps/place/@@@,,,/", "https://www.google.com/maps/%", "https://www.google.com/maps/place/%E0%A4%A", "https://maps.google.com/maps?q=")) {
                say(Device.sh("am start -a android.intent.action.VIEW -d $u $pkg").trim().lines().last())
                idle(1800); say("   " + state()); snap("am-malformed", shot = false)
                resetMap()
            }
        }
    }

    // =====================================================================================
    // 9. Settings, saved places, tracks, trips, vehicle
    // =====================================================================================

    @Test
    fun t09_settingsAndPages() {
        ensureRegion(); launch()
        tap(By.text("Skip for now"), "skip welcome", 3_000)
        step("settings top") {
            tap(By.desc("Settings"), "Settings"); idle(1200); snap("settings")
        }
        step("settings search with junk") {
            val f = ui.findObject(By.clazz("android.widget.EditText"))
            if (f != null) {
                runCatching { f.text = "zzzzzz" }; idle(500); snap("settings-search-none")
                runCatching { f.text = "private" }; idle(500); snap("settings-search-private")
                runCatching { f.text = "" }; idle(500)
            } else say("   (no settings search field)")
        }
        step("expand every section") {
            for (title in listOf("Map", "Navigation", "Vehicle and trips", "Voice & sound", "Privacy", "About", "Advanced")) {
                tap(By.descContains("$title, collapsed"), "section $title", 1_500); idle(400)
            }
            snap("settings-all-open")
            ui.swipe(ui.displayWidth / 2, ui.displayHeight * 3 / 4, ui.displayWidth / 2, ui.displayHeight / 4, 20); idle(500); snap("settings-scrolled-1")
            ui.swipe(ui.displayWidth / 2, ui.displayHeight * 3 / 4, ui.displayWidth / 2, ui.displayHeight / 4, 20); idle(500); snap("settings-scrolled-2")
            ui.swipe(ui.displayWidth / 2, ui.displayHeight * 3 / 4, ui.displayWidth / 2, ui.displayHeight / 4, 20); idle(500); snap("settings-scrolled-3")
        }
        step("units, theme toggles") {
            tap(By.text("miles"), "miles", 2_000); idle(500); tap(By.text("Night"), "Night", 2_000); idle(1500); snap("settings-night-miles")
            tap(By.text("km"), "km", 2_000); tap(By.text("Day"), "Day", 2_000); idle(800)
        }
        step("vehicle: junk numbers") {
            val fields = ui.findObjects(By.clazz("android.widget.EditText"))
            say("   edit fields: ${fields.size}")
            for ((i, f) in fields.withIndex()) {
                val junk = listOf("-5", "abc", "1,5", "99999999999", "0", "6.5.4")[i % 6]
                runCatching { f.text = junk }
                idle(300)
            }
            snap("vehicle-junk")
        }
        step("private mode toggle") {
            tap(By.text("Private mode"), "Private mode", 2_000); idle(1000); snap("private-toggled")
            tap(By.text("Private mode"), "Private mode back", 2_000); idle(800)
        }
        step("reset to defaults dialog") {
            tap(By.text("Reset to defaults"), "Reset", 2_000); idle(800); snap("reset-dialog")
            tap(By.text("Cancel"), "Cancel", 2_000); idle(500)
            tap(By.text("About Orbit and licences"), "About", 2_000); idle(1500); snap("about")
            back("leave about"); back("leave settings"); idle(500); snap("map-after-settings")
        }
        step("tracks page: record and stop") {
            resetMap()
            tap(By.desc("Tracks"), "Tracks"); idle(1200); snap("tracks")
            val nodes = nodes().filter { it.pkg == pkg && it.clickable }
            say("   clickable: " + nodes.joinToString(" | ") { "${it.text}/${it.desc}" })
            tap(By.textStartsWith("Start"), "Start recording", 2_000); idle(3000); snap("recording")
            tap(By.textStartsWith("Stop"), "Stop recording", 2_000); idle(1000); snap("stop-dialog")
            val f = ui.findObject(By.desc("Track name"))
            if (f != null) { runCatching { f.text = "" }; idle(300); snap("track-empty-name"); runCatching { f.text = "Walk ✓ <b>&</b> " + "x".repeat(300) }; idle(300); tap(By.text("Save"), "Save", 2_000) }
            idle(1000); snap("tracks-after")
            back("leave tracks")
        }
        step("trips page") {
            resetMap()
            tap(By.desc("Tracks"), "Tracks"); idle(800)
            tap(By.text("Trips"), "Trips", 2_000); idle(1200); snap("trips")
            back("leave trips"); back("leave tracks")
        }
        step("emergency card") {
            resetMap(); tap(By.desc("Emergency"), "Emergency"); idle(2500); snap("emergency")
            back("leave emergency"); snap("after-emergency")
        }
        step("offline regions page extras") {
            resetMap()
            tap(By.desc("Offline regions"), "Regions"); idle(1500); snap("regions")
            tap(By.text("Refresh"), "Refresh", 2_000); idle(2500); snap("regions-refreshed")
            back("leave regions")
        }
    }

    // =====================================================================================
    // 10. Display: font scale, dark mode, landscape on the main screens
    // =====================================================================================

    @Test
    fun t10_display() {
        ensureRegion(); launch()
        tap(By.text("Skip for now"), "skip welcome", 3_000)
        app.settings.update { it.copy(theme = ThemeMode.AUTO) }
        for ((label, scale) in listOf("font13" to "1.3", "font20" to "2.0")) {
            step("screens at font scale $scale") {
                Device.sh("settings put system font_scale $scale"); idle(4000); attach()
                snap("$label-map")
                say(view(rijks)); idle(2500); snap("$label-place-card")
                tap(By.text("Directions"), "Directions", 4_000); ui.wait(Until.findObject(By.text("Simulate")), 90_000); idle(1500); snap("$label-route-sheet")
                tap(By.textStartsWith("Add"), "Add stop", 2_000); idle(300); snap("$label-add-stop")
                resetMap()
                tap(By.desc("Settings"), "Settings"); idle(1200); snap("$label-settings")
                resetMap()
                tap(By.desc("Offline regions"), "Regions"); idle(1500); snap("$label-regions")
                resetMap()
                tap(By.desc("Tracks"), "Tracks"); idle(1200); snap("$label-tracks")
                resetMap()
                tap(By.desc("Emergency"), "Emergency"); idle(1500); snap("$label-emergency")
                resetMap()
            }
        }
        Device.sh("settings put system font_scale 1.0"); idle(3000); attach()
        step("dark mode on every main screen") {
            Device.sh("cmd uimode night yes"); idle(3500); attach()
            snap("dark-map")
            say(view(rijks)); idle(2500); snap("dark-place-card")
            tap(By.text("Directions"), "Directions", 4_000); ui.wait(Until.findObject(By.text("Simulate")), 90_000); idle(1500); snap("dark-route-sheet")
            resetMap(); tap(By.desc("Settings"), "Settings"); idle(1200); snap("dark-settings")
            resetMap(); tap(By.desc("Offline regions"), "Regions"); idle(1500); snap("dark-regions")
            resetMap(); tap(By.desc("Emergency"), "Emergency"); idle(1500); snap("dark-emergency")
            resetMap()
            Device.sh("cmd uimode night no"); idle(3000)
        }
        step("landscape on every main screen") {
            ui.setOrientationLeft(); idle(2500)
            snap("land-map")
            say(view(rijks)); idle(2500); snap("land-place-card")
            tap(By.text("Directions"), "Directions", 4_000); ui.wait(Until.findObject(By.text("Simulate")), 90_000); idle(1500); snap("land-route-sheet")
            resetMap(); tap(By.desc("Settings"), "Settings"); idle(1200); snap("land-settings")
            resetMap(); tap(By.desc("Offline regions"), "Regions"); idle(1500); snap("land-regions")
            resetMap(); tap(By.desc("Emergency"), "Emergency"); idle(1500); snap("land-emergency")
            resetMap()
            say(view(rijks)); idle(2000)
            tap(By.text("Directions"), "Directions", 4_000); ui.wait(Until.findObject(By.text("Simulate")), 90_000)
            tap(By.text("Simulate"), "Simulate"); ui.wait(Until.findObject(By.descStartsWith("In ")), 40_000); idle(3000); snap("land-nav")
            ui.setOrientationNatural(); idle(2500); snap("port-nav")
        }
    }

    // =====================================================================================
    // 11. Location permission denied (run-explore.sh revokes it before this test)
    // =====================================================================================

    @Test
    fun t11_denyLocation() {
        ensureRegion()
        launch()
        snap("first-launch")
        step("system permission dialog") {
            val deny = ui.wait(Until.findObject(By.textContains("t allow")), 6_000)
                ?: ui.findObject(By.res("com.android.permissioncontroller:id/permission_deny_button"))
                ?: ui.findObject(By.text("Don’t allow")) ?: ui.findObject(By.text("Don't allow"))
            if (deny != null) { deny.click(); say("   denied in the dialog"); idle(1500) } else say("   (no permission dialog found)")
            snap("after-deny")
        }
        step("map without location") {
            tap(By.text("Skip for now"), "skip welcome", 3_000); idle(800); snap("map-no-location")
            tap(By.desc("Show my position"), "Show my position"); idle(1500); snap("locate-tapped")
            tap(By.textStartsWith("Allow location"), "Allow location card", 2_000); idle(1500); snap("allow-card-tapped")
            val deny2 = ui.findObject(By.res("com.android.permissioncontroller:id/permission_deny_button")) ?: ui.findObject(By.text("Don’t allow"))
            deny2?.click(); idle(1200)
        }
        step("Drive without location") {
            tap(By.desc("Drive without a destination"), "Drive"); idle(2500); snap("drive-no-location")
            say("   free drive active: ${vm?.freeDrive?.active}")
        }
        step("directions and navigation without location") {
            resetMap(); say(view(rijks)); idle(2500)
            tap(By.text("Directions"), "Directions"); idle(500)
            val ok = ui.wait(Until.findObject(By.text("Simulate")), 60_000) != null
            snap("directions-no-location")
            if (ok) {
                tap(By.text("Start"), "Start (real GPS, none)", 3_000)
                repeat(8) { i -> idle(1000); say("   t+${i + 1}s after Start: nav=${vm?.nav?.value?.active} arrived=${vm?.nav?.value?.arrived} loc=${vm?.location?.value?.let { "%.4f,%.4f".format(java.util.Locale.ROOT, it.latitude, it.longitude) }} msg=${vm?.message?.value} screen: " + visibleSummary().take(160)) }
                snap("start-no-location")
                say("   nav active: ${vm?.nav?.value?.active}")
                tap(By.text("Simulate"), "Simulate", 2_000); idle(4000); snap("simulate-no-location")
            }
        }
        step("emergency, parked here and my location without a fix") {
            resetMap(); tap(By.desc("Emergency"), "Emergency"); idle(2500); snap("emergency-no-location")
            back("leave emergency")
            val loc = ui.findObject(By.desc("Show my position"))
            if (loc != null) { val c = loc.visibleCenter; ui.swipe(c.x, c.y, c.x, c.y, 140); idle(1500); snap("my-location-longpress-no-fix") }
        }
        step("shortcuts without location") {
            resetMap()
            say(Device.sh("am start -n $pkg/org.orbitmaps.app.MainActivity -a org.orbitmaps.app.action.DRIVE").trim().lines().last()); idle(2500); snap("drive-action-no-location")
        }
    }

    // =====================================================================================
    // 12. No network: airplane mode, short link, region list refresh, online search
    // =====================================================================================

    @Test
    fun t12_noNetwork() {
        ensureRegion()
        app.settings.update { it.copy(privateMode = false) }
        launch()
        tap(By.text("Skip for now"), "skip welcome", 3_000)
        Device.sh("cmd connectivity airplane-mode enable"); Device.sh("svc wifi disable"); Device.sh("svc data disable"); idle(4000)
        snap("airplane-map")
        step("short link with no network: Open") {
            say(view("https://maps.app.goo.gl/abc123")); idle(1500); snap("short-question-offline")
            tap(By.text("Open"), "Open"); idle(500); snap("short-asking", shot = true)
            idle(8000); snap("short-result-offline")
        }
        step("search outside the region with no network") {
            resetMap(); typeSearch("Berlin Mitte"); idle(4000); snap("search-offline-outside")
            typeSearch("Vondelpark"); idle(2500); snap("search-in-region-offline")
            if (hasText("Search online")) { tap(By.textContains("Search online"), "Search online"); idle(6000); snap("search-online-failed") }
            resetMap()
        }
        step("regions refresh with no network") {
            tap(By.desc("Offline regions"), "Regions"); idle(1500); tap(By.text("Refresh"), "Refresh", 2_000); idle(5000); snap("regions-offline")
            back("leave regions")
        }
        step("route in region and out of region with no network") {
            resetMap(); say(view(rijks)); idle(2500)
            tap(By.text("Directions"), "Directions"); ui.wait(Until.findObject(By.text("Simulate")), 90_000); idle(1500); snap("route-offline")
            resetMap(); say(view("geo:48.8584,2.2945?q=48.8584,2.2945(Eiffel)")); idle(2500)
            tap(By.text("Directions"), "Directions"); ui.wait(Until.gone(By.text("Finding routes…")), 90_000); idle(1500); snap("route-far-offline")
        }
        step("map outside the region with no network") {
            resetMap(); say(view("geo:40.7128,-74.0060")); idle(5000); snap("map-new-york-offline")
        }
        Device.sh("cmd connectivity airplane-mode disable"); Device.sh("svc wifi enable"); Device.sh("svc data enable")
    }
}
