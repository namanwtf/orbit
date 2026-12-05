package org.orbitmaps.app.places

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * The one request behind "open a short link" ([ShortLinks.resolve]): an HTTPS
 * GET that does not follow redirects, sends no cookies and no referrer, and
 * a plain generic User-Agent (nothing that names Orbit, its version or the
 * phone), with short timeouts. Only the status and the `Location` header are
 * read; the body is never read and the connection is closed.
 */
class HttpUrlTransport(
    private val userAgent: String = USER_AGENT,
    private val timeoutMs: Int = TIMEOUT_MS,
) : ShortLinks.Transport {
    @Throws(IOException::class)
    override fun get(url: String): ShortLinks.Reply {
        if (!url.startsWith("https://", ignoreCase = true)) throw IOException("Only https links are requested")
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.useCaches = false
            c.requestMethod = "GET"
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs
            c.setRequestProperty("User-Agent", userAgent)
            c.setRequestProperty("Accept", "text/html")
            c.setRequestProperty("Accept-Encoding", "identity")
            val status = c.responseCode
            return ShortLinks.Reply(status, c.getHeaderField("Location"))
        } finally {
            c.disconnect()
        }
    }

    companion object {
        const val TIMEOUT_MS = 8_000
        const val USER_AGENT = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Mobile Safari/537.36"
    }
}
