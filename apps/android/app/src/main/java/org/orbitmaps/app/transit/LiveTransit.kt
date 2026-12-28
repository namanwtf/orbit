package org.orbitmaps.app.transit

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.privacy.OnlinePurpose
import java.io.IOException
import java.io.InterruptedIOException
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Fetches live transit times for a journey. One request per call; the caller decides when. */
fun interface LiveTransitSource {
    /**
     * The real-time rides for a trip from [from] to [to] leaving at
     * [departEpochSec]. Throws [LiveTransitException] (plain message) on any
     * failure; cancelling the caller cancels the request.
     */
    suspend fun fetch(baseUrl: String, from: LngLat, to: LngLat, departEpochSec: Long): List<LiveRide>
}

/** The live-times server could not be reached or gave nothing usable; [message] is shown as is. */
class LiveTransitException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Live transit times from a MOTIS/Transitous server over HTTP: one `GET
 * <server>/v5/plan` per explicit user tap (never on open, never on a timer),
 * through the app's shared client ([org.orbitmaps.app.AppHttp], so the neutral
 * User-Agent and the "Went online" log apply) tagged
 * [OnlinePurpose.TIMETABLES]. The request carries only the trip's coordinates
 * and departure time — no identity, device id or anything personal. The reply
 * is parsed by [LiveTimes] and merged onto the offline schedule; the offline
 * timetables keep working whatever happens here.
 */
class MotisLiveTransit(
    http: OkHttpClient,
    callTimeoutMs: Long = CALL_TIMEOUT_MS,
) : LiveTransitSource {
    /** The shared client with a limit on the whole call, so a slow server ends in a message, not a spinner. */
    private val http: OkHttpClient = http.newBuilder().callTimeout(callTimeoutMs, TimeUnit.MILLISECONDS).build()

    override suspend fun fetch(baseUrl: String, from: LngLat, to: LngLat, departEpochSec: Long): List<LiveRide> {
        val url = planUrl(baseUrl, from, to, departEpochSec)
            ?: throw LiveTransitException(NO_SERVER)
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .tag(OnlinePurpose::class.java, OnlinePurpose.TIMETABLES)
            .get()
            .build()
        val (code, body) = try {
            http.newCall(request).await()
        } catch (e: InterruptedIOException) {
            throw LiveTransitException(UNREACHABLE, e)
        } catch (e: IOException) {
            throw LiveTransitException(UNREACHABLE, e)
        }
        if (code !in 200..299) throw LiveTransitException(UNREACHABLE)
        return LiveTimes.parsePlanLegs(body)
    }

    companion object {
        /** The longest a live-times request may take, connect to last byte; then it is a quiet message. */
        const val CALL_TIMEOUT_MS = 20_000L

        /** No live-times server set (field cleared, or Private mode). */
        const val NO_SERVER = "Live times are off. Turn off Private mode, or set a transit server in Settings."

        /** The server was unreachable, timed out or answered with an error. */
        const val UNREACHABLE = "Live times unavailable right now — showing the offline schedule."

        /**
         * `<base>/v5/plan?fromPlace=lat,lon&toPlace=lat,lon&time=…&arriveBy=false`
         * (the MOTIS v5 query apps/web/src/transit/motis.ts builds), or null when
         * [baseUrl] is blank or not a web address.
         */
        fun planUrl(baseUrl: String, from: LngLat, to: LngLat, departEpochSec: Long): okhttp3.HttpUrl? {
            val base = baseUrl.trim().trimEnd('/')
            if (base.isEmpty()) return null
            val root = base.toHttpUrlOrNull() ?: return null
            return root.newBuilder()
                .addPathSegments("v5/plan")
                .addQueryParameter("fromPlace", "${from.lat},${from.lon}")
                .addQueryParameter("toPlace", "${to.lat},${to.lon}")
                .addQueryParameter("time", Instant.ofEpochSecond(departEpochSec).toString())
                .addQueryParameter("arriveBy", "false")
                .build()
        }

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
