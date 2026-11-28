package org.orbitmaps.app.routing

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.nav.NavigationEngine
import org.orbitmaps.app.routing.RoutingFixtures.CENTRAAL
import org.orbitmaps.app.routing.RoutingFixtures.SCHIPHOL
import java.util.concurrent.TimeUnit

/**
 * Amsterdam Centraal → Schiphol over a region pack's tile tar, with the request the app
 * sends. The engine here is Valhalla's own valhalla_service started on the config that
 * [ValhallaConfigWriter] writes for the pack (ORBIT_PACK_VALHALLA_URL, e.g.
 * http://localhost:8012; see apps/android/README.md). It checks what Ferrostar's parser
 * needs from the answer: OSRM format, alternates, banners with lanes, voice instructions
 * and speed-limit annotations. Skipped when the variable is unset.
 */
class PackRoutingTest {
    private val http = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()

    @Test
    fun centraalToSchiphol() {
        val base = System.getenv("ORBIT_PACK_VALHALLA_URL")
        assumeTrue("ORBIT_PACK_VALHALLA_URL not set", base != null)
        val body = RoutingFixtures.ferrostarValhallaBody(CENTRAAL, SCHIPHOL, JSONObject(NavigationEngine.routeOptions(UnitSystem.METRIC)))
        val t0 = System.nanoTime()
        val res = http.newCall(
            Request.Builder().url(NavigationEngine.routeEndpoint(base!!)).post(body.toRequestBody("application/json".toMediaType())).build(),
        ).execute()
        val ms = (System.nanoTime() - t0) / 1_000_000
        val text = res.body.string()
        assertTrue("HTTP ${res.code}: $text", res.isSuccessful)
        val osrm = JSONObject(text)
        assertEquals("Ok", osrm.getString("code"))
        val routes = osrm.getJSONArray("routes")
        assertTrue(routes.length() in 1..3)
        var lanes = 0
        var limits = 0
        for (r in 0 until routes.length()) {
            val leg = routes.getJSONObject(r).getJSONArray("legs").getJSONObject(0)
            val steps = leg.getJSONArray("steps")
            for (i in 0 until steps.length()) {
                val s = steps.getJSONObject(i)
                // Every maneuver but the final "arrive" carries a banner and a spoken instruction.
                if (i < steps.length() - 1) {
                    assertTrue("banner on step $i", s.getJSONArray("bannerInstructions").length() > 0)
                    assertTrue("voice on step $i", s.getJSONArray("voiceInstructions").length() > 0)
                }
                val xs = s.getJSONArray("intersections")
                for (j in 0 until xs.length()) if (xs.getJSONObject(j).has("lanes")) lanes++
            }
            val maxspeed = leg.optJSONObject("annotation")?.optJSONArray("maxspeed")
            if (maxspeed != null) for (i in 0 until maxspeed.length()) if (maxspeed.getJSONObject(i).has("speed")) limits++
        }
        val first = routes.getJSONObject(0)
        println(
            "Centraal → Schiphol: ${routes.length()} routes in $ms ms; first ${"%.1f".format(first.getDouble("distance") / 1000)} km, " +
                "${"%.1f".format(first.getDouble("duration") / 60)} min; $lanes intersections with lanes, $limits posted-limit segments",
        )
        assertTrue("lane data reaches the turn card", lanes > 0)
        assertTrue("speed limits reach the HUD", limits > 0)
        assertTrue("a route from Centraal to Schiphol is 15–30 km", first.getDouble("distance") in 15_000.0..30_000.0)
    }
}
