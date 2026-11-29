package org.orbitmaps.app.routing

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** A routing server that is slow or unreachable from where the phone is (blocked, overloaded). */
class OnlineRoutingTimeoutTest {
    /** Accepts connections and never answers. */
    private class SilentServer : AutoCloseable {
        private val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        private val held = CopyOnWriteArrayList<Socket>()
        val baseUrl = "http://127.0.0.1:${server.localPort}"

        init {
            thread(isDaemon = true) {
                while (!server.isClosed) {
                    held += runCatching { server.accept() }.getOrNull() ?: break
                }
            }
        }

        val connections: Int get() = held.size

        override fun close() {
            held.forEach { runCatching { it.close() } }
            server.close()
        }
    }

    // The app's client: per-connect and per-read limits only (OrbitApp).
    private val app = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()

    @Test
    fun aServerThatNeverAnswersEndsInAnErrorTheSheetShows() = runBlocking {
        SilentServer().use { s ->
            val server = ValhallaHttpServer(s.baseUrl, app, "Orbit/test", callTimeoutMs = 300)
            val t0 = System.nanoTime()
            try {
                server.route("{}")
                fail("expected an error")
            } catch (e: OnlineRoutingException) {
                assertEquals(ValhallaHttpServer.timeoutMessage("127.0.0.1"), e.message)
            }
            val ms = (System.nanoTime() - t0) / 1_000_000
            assertTrue("took $ms ms", ms < 5_000)
        }
    }

    @Test
    fun cancellingTheRequestReturnsAtOnce() = runBlocking {
        SilentServer().use { s ->
            val server = ValhallaHttpServer(s.baseUrl, app, "Orbit/test")
            val call = async(Dispatchers.IO) { server.route("{}") }
            withTimeout(5_000) { while (s.connections == 0) delay(10) }
            val t0 = System.nanoTime()
            call.cancel()
            try {
                call.await()
                fail("expected cancellation")
            } catch (_: CancellationException) {
            }
            assertTrue((System.nanoTime() - t0) / 1_000_000 < 1_000)
        }
    }

    @Test
    fun theLimitCoversTheWholeCallAndKeepsTheAppClientsSettings() {
        val c = OnlineRouting.client(app)
        assertEquals(OnlineRouting.CALL_TIMEOUT_MS, c.callTimeoutMillis.toLong())
        assertEquals(30_000, c.readTimeoutMillis)
        assertEquals(15_000, c.connectTimeoutMillis)
        // The same connections and threads as the rest of the app.
        assertTrue(c.connectionPool === app.connectionPool && c.dispatcher === app.dispatcher)
        assertEquals(0, app.callTimeoutMillis)
        assertTrue(ValhallaHttpServer.timeoutMessage("valhalla1.openstreetmap.de").contains("did not answer in time"))
    }
}
