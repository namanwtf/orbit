package org.orbitmaps.app.routing

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import org.orbitmaps.app.privacy.OnlinePurpose
import uniffi.ferrostar.Route
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import java.util.IdentityHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** A Valhalla server that takes the route request JSON the on-device engine takes. */
fun interface RouteServer {
    /** The OSRM-format response for [requestJson]; throws [OnlineRoutingException] when it has no route. */
    suspend fun route(requestJson: String): String
}

/** The online server could not be reached or found no route; the message is shown as is. */
class OnlineRoutingException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Valhalla over HTTP: POST of the same body the phone's engine gets (the
 * OSRM-format request Ferrostar's Valhalla adapter builds, with the travel
 * mode's costing) to `<server>/route`. The request carries the start, the
 * destination and the costing, nothing else; the User-Agent names the app
 * and its source, nothing personal. Cancelling the caller cancels the call.
 */
class ValhallaHttpServer(
    baseUrl: String,
    http: OkHttpClient,
    private val userAgent: String,
    callTimeoutMs: Long = OnlineRouting.CALL_TIMEOUT_MS,
) : RouteServer {
    val endpoint: String = routeEndpoint(baseUrl)

    /** The app's client with a limit on the whole call (connect, send, wait, read). */
    private val http: OkHttpClient = OnlineRouting.client(http, callTimeoutMs)

    override suspend fun route(requestJson: String): String {
        // No server set (Routing → Always online with the field cleared), or not a web address.
        val url = endpoint.toHttpUrlOrNull() ?: throw OnlineRoutingException(NO_SERVER)
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .tag(OnlinePurpose::class.java, OnlinePurpose.ROUTE)
            .post(requestJson.toRequestBody(JSON))
            .build()
        val (code, body) = try {
            http.newCall(request).await()
        } catch (e: InterruptedIOException) {
            // The call limit (or a socket timeout): the server is unreachable from here or overloaded.
            throw OnlineRoutingException(timeoutMessage(host(endpoint)), e)
        } catch (e: IOException) {
            throw OnlineRoutingException("Online routing could not reach ${host(endpoint)} (${e.message ?: e.javaClass.simpleName}).", e)
        }
        if (code in 200..299) return body
        throw OnlineRoutingException(errorMessage(code, body, host(endpoint)))
    }

    companion object {
        private val JSON = "application/json".toMediaType()

        /** Always online with no usable server address. */
        const val NO_SERVER = "Routing is set to Always online, but no online routing server is set. Enter one in Settings, or set Routing to On device first."

        /** "https://host" → "https://host/route"; a URL already ending in /route is kept. */
        fun routeEndpoint(base: String): String {
            val b = base.trim().trimEnd('/')
            return if (b.endsWith("/route")) b else "$b/route"
        }

        /** Valhalla's error JSON ({"error_code":442,"error":"No path could be found…"}) in words. */
        fun errorMessage(code: Int, body: String, host: String): String {
            val json = runCatching { JSONObject(body) }.getOrNull()
            val valhalla = json?.optInt("error_code", 0) ?: 0
            val text = json?.optString("error")?.takeIf { it.isNotBlank() }
            return when {
                valhalla in setOf(170, 171, 442, 443) -> "No route found between these points (online, $host)."
                code == 429 -> "The online routing server ($host) is busy. Try again in a moment, or set your own server in Settings."
                text != null -> "Online routing failed ($host: $text)."
                else -> "Online routing failed ($host answered HTTP $code)."
            }
        }

        /** A request that took longer than the call limit, in words. */
        fun timeoutMessage(host: String): String =
            "The online routing server ($host) did not answer in time. Try again, or set another server in Settings."

        private fun host(url: String): String = runCatching { java.net.URI(url).host }.getOrNull() ?: url

        private suspend fun Call.await(): Pair<Int, String> = suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { cancel() }
            enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching { response.use { it.code to it.body.string() } }
                    result.onSuccess { if (cont.isActive) cont.resume(it) }
                        .onFailure { e -> if (cont.isActive) cont.resumeWithException(e as? IOException ?: IOException(e)) }
                }
            })
        }
    }
}

/**
 * Online routing where no downloaded region covers a route: only after the
 * user tapped "Get this route online", or with "Use online routing
 * automatically" on ([serverFor]). [fallback] is null otherwise, in Private
 * mode and with no server set: then routes outside the downloaded regions
 * fail with a message saying what to download, and the route sheet offers
 * the download and the online route. The view model keeps it in step with the settings;
 * the route provider reads it on every request, so a reroute follows the
 * same rule as the first route.
 *
 * Routes that came from the server are remembered (by identity, the last
 * few) so the route sheet can say "Online route".
 */
object OnlineRouting {
    @Volatile
    var fallback: RouteServer? = null

    /**
     * The server [fallback] may use (pure, unit-tested): [access]'s routing server, by itself only
     * with "Use online routing automatically" on ([OnlineAccess.autoRouting]), else once the user
     * tapped "Get this route online" ([asked]) for the destination on screen and its trip. None in
     * Private mode ([OnlineAccess.routing] is null then).
     */
    fun serverFor(access: org.orbitmaps.app.settings.OnlineAccess, asked: Boolean): String? =
        access.routing?.takeIf { access.autoRouting || asked }

    /**
     * The longest a route request to the online server may take, from connecting to
     * the last byte: a server that is slow or unreachable from where the phone is
     * (blocked, overloaded) ends in an error in the route sheet instead of
     * "Finding routes…" for ever. The app's client only limits each connect and read.
     */
    const val CALL_TIMEOUT_MS = 45_000L

    /** [http] (sharing its connections and threads) with the [CALL_TIMEOUT_MS] limit on each call. */
    fun client(http: OkHttpClient, callTimeoutMs: Long = CALL_TIMEOUT_MS): OkHttpClient =
        http.newBuilder().callTimeout(callTimeoutMs, TimeUnit.MILLISECONDS).build()

    private const val REMEMBERED = 16
    private val online = IdentityHashMap<Route, Unit>()
    private val order = ArrayDeque<Route>()

    fun markOnline(routes: List<Route>) = synchronized(online) {
        for (r in routes) {
            if (online.put(r, Unit) == null) order.addLast(r)
        }
        while (order.size > REMEMBERED) online.remove(order.removeFirst())
    }

    fun isOnline(route: Route): Boolean = synchronized(online) { online.containsKey(route) }
}
