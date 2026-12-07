package org.orbitmaps.app

import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.settings.OnlineAccess
import java.io.File
import java.util.concurrent.TimeUnit

class AppHttpUserAgentTest {
    @Test
    fun theAppClientAndItsCopiesSendOnlyTheNeutralUserAgent() {
        OnlineTestServer(body = "{}").use { server ->
            val app = AppHttp.client()
            // A copy as search, routing and the map reports make one, and a request that sets its own agent.
            val copy = app.newBuilder().callTimeout(5, TimeUnit.SECONDS).build()
            app.newCall(Request.Builder().url("${server.baseUrl}/packs.json").build()).execute().close()
            copy.newCall(
                Request.Builder().url("${server.baseUrl}/api?q=x")
                    .header("User-Agent", "Orbit/1.1.13 (Linux; Android 14; Pixel 8) arm64-v8a").build(),
            ).execute().close()
            assertEquals(2, server.requests.size)
            for (r in server.requests) {
                assertEquals(OnlineAccess.NEUTRAL_USER_AGENT, r.headers["user-agent"])
                for (leak in listOf("okhttp", "Android", "Pixel", "arm64", "1.1.13")) assertFalse(leak, leak in r.headers.values.joinToString())
            }
        }
    }

    /**
     * Every HTTP client in the app's code goes through the neutral User-Agent: an
     * `OkHttpClient.Builder()` only where [org.orbitmaps.app.map.NeutralUserAgentInterceptor]
     * is added in the same file (AppHttp, map/MapHttp), never a bare `OkHttpClient()`, and
     * `HttpURLConnection` only in places/HttpUrlTransport (short links: a fixed generic browser
     * agent, the same on every phone, documented in docs/privacy-charter.md).
     */
    @Test
    fun everyClientInTheAppUsesTheNeutralUserAgent() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val sources = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue(sources.size > 100)
        val builders = mutableListOf<String>()
        for (f in sources) {
            val text = f.readText()
            val code = text.lines().filterNot { it.trimStart().startsWith("*") || it.trimStart().startsWith("//") }.joinToString("\n")
            if ("OkHttpClient.Builder()" in code) {
                builders += f.name
                assertTrue("${f.name} builds a client without NeutralUserAgentInterceptor", "addInterceptor(NeutralUserAgentInterceptor())" in code)
                // Settings › Privacy › Went online lists every request of every client.
                assertTrue("${f.name} builds a client without the Went online recorder", "eventListenerFactory(WentOnlineRecorder.factory(" in code)
            }
            assertFalse("${f.name} makes a bare OkHttpClient()", Regex("""OkHttpClient\(\)""").containsMatchIn(code))
            if ("HttpURLConnection" in code || "openConnection(" in code) {
                assertEquals("HttpUrlTransport.kt", f.name)
                assertTrue("${f.name} does not record its requests", "OnlinePurpose.SHORT_LINK" in code)
            }
        }
        assertEquals(setOf("AppHttp.kt", "MapHttp.kt"), builders.toSet())
    }
}
