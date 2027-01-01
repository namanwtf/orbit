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
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.nav.NavigationEngine
import org.orbitmaps.app.nav.TravelMode
import org.orbitmaps.app.routing.RoutingFixtures.CENTRAAL
import java.util.concurrent.TimeUnit

/**
 * Amsterdam Centraal → Vondelpark in every travel mode, with and without its
 * route options, over the region pack's tile tar (Valhalla's valhalla_service
 * on the pack's config, as for [PackRoutingTest]; ORBIT_PACK_VALHALLA_URL).
 * Shows that the pack's tiles keep pedestrian, bicycle and moped access and
 * that each body the app sends is accepted. Skipped when the variable is unset.
 */
class PackTravelModesTest {
    private val http = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
    private val vondelpark = LngLat(4.8686, 52.3579)

    @Test
    fun centraalToVondelparkInEveryMode() {
        val base = System.getenv("ORBIT_PACK_VALHALLA_URL")
        assumeTrue("ORBIT_PACK_VALHALLA_URL not set", base != null)
        val ferrostar = RoutingFixtures.ferrostarValhallaBody(CENTRAAL, vondelpark, JSONObject(NavigationEngine.routeOptions(UnitSystem.METRIC)))
        val firstWord = mapOf(TravelMode.DRIVE to "Drive", TravelMode.EV to "Drive", TravelMode.TWO_WHEELER to "Drive", TravelMode.BIKE to "Bike", TravelMode.WALK to "Walk")
        for (mode in TravelMode.entries) {
            for (options in listOf(emptySet(), RouteOption.forMode(mode).toSet())) {
                val choice = TravelChoice(mode, options)
                val res = http.newCall(
                    Request.Builder().url(NavigationEngine.routeEndpoint(base!!))
                        .post(TravelCosting.applyTo(ferrostar, choice).toRequestBody("application/json".toMediaType())).build(),
                ).execute()
                val text = res.body.string()
                assertTrue("$choice: HTTP ${res.code}: $text", res.isSuccessful)
                val osrm = JSONObject(text)
                assertEquals("Ok", osrm.getString("code"))
                val routes = osrm.getJSONArray("routes")
                val first = routes.getJSONObject(0)
                val steps = first.getJSONArray("legs").getJSONObject(0).getJSONArray("steps")
                val depart = steps.getJSONObject(0)
                val spoken = depart.getJSONArray("voiceInstructions").getJSONObject(0).getString("announcement")
                println(
                    "$mode ${options.joinToString { it.label }.ifEmpty { "(defaults)" }}: ${routes.length()} routes, first " +
                        "${"%.1f".format(first.getDouble("distance") / 1000)} km / ${"%.1f".format(first.getDouble("duration") / 60)} min; \"$spoken\"",
                )
                assertTrue("$mode: a city trip of 2–12 km", first.getDouble("distance") in 2_000.0..12_000.0)
                assertTrue("$mode speaks \"${firstWord[mode]}\": $spoken", spoken.startsWith(firstWord.getValue(mode)))
                for (i in 0 until steps.length() - 1) {
                    assertTrue("$mode banner on step $i", steps.getJSONObject(i).getJSONArray("bannerInstructions").length() > 0)
                }
            }
        }
    }
}
