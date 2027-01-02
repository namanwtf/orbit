package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The structure that keeps "Directions" from freezing the app, read from the
 * sources: the long-route work runs in pure functions called off the main
 * thread, and composition and the map only read their results from state.
 */
class RoutesOffMainThreadTest {
    private val root: File = listOf(File("src/main/java/org/orbitmaps/app"), File("app/src/main/java/org/orbitmaps/app")).first { it.isDirectory }

    private fun source(path: String) = File(root, path).readText()

    private fun kotlinFiles(dir: String) = File(root, dir).walkTopDown().filter { it.extension == "kt" }.toList()

    /** The body of the function starting at [signature] (to its closing brace at the same indent). */
    private fun body(text: String, signature: String): String {
        val start = text.indexOf(signature)
        assertTrue("$signature not found", start >= 0)
        val indent = text.lastIndexOf('\n', start).let { start - it - 1 }
        val end = text.indexOf("\n" + " ".repeat(indent) + "}", start)
        return text.substring(start, end)
    }

    @Test
    fun composablesAndTheMapNeverBuildRouteModels() {
        // The route models (thousands of points and annotated segments for a long route) and their
        // GeoJSON are built by RoutePrep in the view model; the UI and the map only read them.
        for (f in kotlinFiles("ui") + kotlinFiles("map")) {
            val text = f.readText()
            assertFalse("${f.name} builds a RouteInfo", Regex("""\bRouteInfo\(""").containsMatchIn(text))
        }
        val setRoutes = body(source("map/MapController.kt"), "fun setRoutes(")
        assertFalse(setRoutes.contains("lineFeature("))
        assertTrue(setRoutes.contains("levelsGeoJson"))
        assertTrue(setRoutes.contains("alternateFeatures"))
        assertFalse(setRoutes.contains("RouteLevels."))
    }

    @Test
    fun theRouteRequestBuildsTheRoutesOffTheMainThread() {
        val request = body(source("AppViewModel.kt"), "fun requestRoutes(")
        assertTrue(request.contains("withContext(Dispatchers.Default) { RoutePrep.prepare("))
        assertFalse(Regex("""\bRouteInfo\(""").containsMatchIn(request))
        val detour = body(source("AppViewModel.kt"), "fun goThereInstead(")
        assertTrue(detour.contains("withContext(Dispatchers.Default) { RoutePrep.single("))
        // Ferrostar's getRoutes works on the caller's thread (online: reads and parses the answer).
        val routes = body(source("nav/NavigationEngine.kt"), "suspend fun routes(")
        assertTrue(routes.contains("= withContext(Dispatchers.IO) {"))
    }

    @Test
    fun theSpeechEngineIsNeverCalledFromItsMainThreadCallback() {
        val engine = source("nav/NavigationEngine.kt")
        val init = body(engine, "override fun onTtsInitialized(")
        // setLanguage appears only once, inside the lambda handed to the voice thread.
        assertTrue(init.contains("VoiceLanguage.choose(Locale.getDefault().language, Locale.getDefault().country, voiceSetup) { tts.setLanguage(it) }"))
        assertEquals(1, Regex("""setLanguage\(""").findAll(init).count())
        val say = body(engine, "fun say(")
        assertTrue(say.contains("voiceSetup.execute"))
    }

    @Test
    fun nothingBlocksOnACoroutineFromAppCode() {
        for (f in File(root.path).walkTopDown().filter { it.extension == "kt" }) {
            assertFalse("${f.name} uses runBlocking", f.readText().contains("runBlocking"))
        }
    }

    @Test
    fun onlineRoutingCallsHaveATimeLimit() {
        val online = source("routing/OnlineRouting.kt")
        assertTrue(online.contains("callTimeout("))
        // "Always online" routes and reroutes go through the server client, which has the limit.
        assertTrue(online.contains("OnlineRouting.client(http, callTimeoutMs)"))
        assertTrue(source("nav/NavigationEngine.kt").contains("OnlineRouteProvider(adapter, ValhallaHttpServer("))
    }
}
