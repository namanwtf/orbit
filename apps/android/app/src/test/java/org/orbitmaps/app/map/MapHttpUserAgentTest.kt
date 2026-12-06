package org.orbitmaps.app.map

import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.orbitmaps.app.OnlineTestServer
import org.orbitmaps.app.settings.OnlineAccess

class MapHttpUserAgentTest {
    /** What MapLibre Native 13.8 puts on every tile, TileJSON and glyph request (HttpRequestImpl). */
    private val mapLibreAgent = "org.orbitmaps.app/1.1.13 (24) MapLibre Android/13.8.0 (d2a1ce9) Android/34 (arm64-v8a)"

    @Test
    fun mapRequestsCarryTheNeutralUserAgentOnly() {
        OnlineTestServer(body = "tile").use { server ->
            val client = OkHttpClient.Builder().addInterceptor(NeutralUserAgentInterceptor()).build()
            val request = Request.Builder().url("${server.baseUrl}/planet/14/8418/5385.pbf").addHeader("User-Agent", mapLibreAgent).build()
            client.newCall(request).execute().use { assertEquals(200, it.code) }
            val r = server.requests.single()
            assertEquals(OnlineAccess.NEUTRAL_USER_AGENT, r.headers["user-agent"])
            val sent = r.headers.entries.joinToString("\n") { "${it.key}: ${it.value}" }
            // Not the Android version, the processor, the app's version or build number.
            for (leak in listOf("Android/", "arm64", "1.1.13", "(24)", "MapLibre")) assertFalse("$leak in $sent", leak in sent)
            assertEquals(setOf("host", "connection", "accept-encoding", "user-agent"), r.headers.keys)
        }
    }
}
