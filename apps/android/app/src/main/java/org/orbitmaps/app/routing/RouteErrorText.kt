package org.orbitmaps.app.routing

import java.io.IOException
import java.io.InterruptedIOException

/**
 * What the route sheet says when no route came back: plain words, never a
 * server's host name or an exception's text (those stay on the exception).
 * Pure.
 */
object RouteErrorText {
    const val OFFLINE = "No internet connection, so the online route could not be found. Connect and try again, or download this region for directions offline."
    const val TIMEOUT = "The online routing server did not answer in time. Try again, or set another server in Settings."
    const val BUSY = "The online routing server is busy. Try again in a moment."
    const val NO_ROUTE = "No route found between these points."
    const val ONLINE_FAILED = "Online routing did not work this time. Try again, or set another server in Settings."
    const val ON_DEVICE_FAILED = "On-device routing could not find this route. Try again, or update the region in Offline regions."
    const val FAILED = "No route could be found. Try again."

    fun of(e: Throwable): String = when (e) {
        is OfflineRoutingException -> offline(e)
        is OnlineRoutingException -> online(e)
        is InterruptedIOException -> TIMEOUT
        is IOException -> OFFLINE
        else -> FAILED
    }

    /** Offline messages are written for the user already, except the two that carry the engine's own error text. */
    private fun offline(e: OfflineRoutingException): String {
        val m = e.message?.takeIf { it.isNotBlank() } ?: return ON_DEVICE_FAILED
        return if (m.startsWith("On-device routing failed (") || m.startsWith("On-device routing could not start (")) ON_DEVICE_FAILED else m
    }

    private fun online(e: OnlineRoutingException): String {
        val cause = e.cause
        val m = e.message.orEmpty()
        return when {
            m == ValhallaHttpServer.NO_SERVER -> m
            cause is InterruptedIOException || m.contains("did not answer in time") -> TIMEOUT
            cause is IOException -> OFFLINE
            m.startsWith("No route found") -> NO_ROUTE
            m.contains(" is busy") -> BUSY
            else -> ONLINE_FAILED
        }
    }
}
