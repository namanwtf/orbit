package org.orbitmaps.app.routing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.IOException
import java.io.InterruptedIOException
import java.net.UnknownHostException

/** The route sheet's error line is plain words: no host names, no exception text (report F10). */
class RouteErrorTextTest {
    private val host = "valhalla1.openstreetmap.de"

    private fun assertPlain(s: String) {
        assertFalse(s, s.contains(host))
        assertFalse(s, s.contains("Unable to resolve"))
        assertFalse(s, s.contains("Exception"))
        assertFalse(s, s.contains("HTTP"))
    }

    @Test
    fun alwaysOnlineWithNoServerSaysToSetOne() {
        for (blank in listOf("", "   ", "not a url")) {
            val e = try {
                kotlinx.coroutines.runBlocking { ValhallaHttpServer(blank, okhttp3.OkHttpClient(), "Orbit/test").route("{}") }
                null
            } catch (e: OnlineRoutingException) {
                e
            }
            assertEquals(blank, ValhallaHttpServer.NO_SERVER, e?.message)
            assertEquals(ValhallaHttpServer.NO_SERVER, RouteErrorText.of(e!!))
            assertPlain(RouteErrorText.of(e))
        }
    }

    @Test
    fun noInternetIsSaidPlainly() {
        val unreachable = OnlineRoutingException(
            "Online routing could not reach $host (Unable to resolve host \"$host\": No address associated with hostname).",
            UnknownHostException("Unable to resolve host \"$host\": No address associated with hostname"),
        )
        assertEquals(RouteErrorText.OFFLINE, RouteErrorText.of(unreachable))
        assertPlain(RouteErrorText.of(unreachable))
        assertEquals(RouteErrorText.OFFLINE, RouteErrorText.of(IOException("socket closed")))
    }

    @Test
    fun timeoutsBusyAndNoRoute() {
        assertEquals(RouteErrorText.TIMEOUT, RouteErrorText.of(OnlineRoutingException(ValhallaHttpServer.timeoutMessage(host), InterruptedIOException("timeout"))))
        assertEquals(RouteErrorText.TIMEOUT, RouteErrorText.of(InterruptedIOException("timeout")))
        assertEquals(RouteErrorText.BUSY, RouteErrorText.of(OnlineRoutingException(ValhallaHttpServer.errorMessage(429, "", host))))
        assertEquals(RouteErrorText.NO_ROUTE, RouteErrorText.of(OnlineRoutingException(ValhallaHttpServer.errorMessage(400, """{"error_code":442,"error":"No path"}""", host))))
        val other = RouteErrorText.of(OnlineRoutingException(ValhallaHttpServer.errorMessage(502, "<html>", host)))
        assertEquals(RouteErrorText.ONLINE_FAILED, other)
        for (s in listOf(RouteErrorText.TIMEOUT, RouteErrorText.BUSY, RouteErrorText.NO_ROUTE, other)) assertPlain(s)
    }

    @Test
    fun offlineMessagesStayExceptTheEngineText() {
        val written = "No route found between these points in the offline routing data."
        assertEquals(written, RouteErrorText.of(OfflineRoutingException(written)))
        val withParens = "No offline route across regions yet: update Amsterdam in Offline regions (the new data lists where roads cross between regions), or turn off Private mode in Settings to route online."
        assertEquals(withParens, RouteErrorText.of(OfflineRoutingException(withParens)))
        assertEquals(RouteErrorText.ON_DEVICE_FAILED, RouteErrorText.of(OfflineRoutingException.fromEngine("ValhallaError(code=999, std::bad_alloc)")))
        assertEquals(RouteErrorText.ON_DEVICE_FAILED, RouteErrorText.of(OfflineRoutingException("On-device routing could not start (java.lang.UnsatisfiedLinkError).")))
    }

    @Test
    fun anythingElseIsGeneric() {
        assertEquals(RouteErrorText.FAILED, RouteErrorText.of(IllegalStateException("No route found")))
        assertEquals(RouteErrorText.FAILED, RouteErrorText.of(RuntimeException()))
    }
}
