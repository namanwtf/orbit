package org.orbitmaps.app.places

import okhttp3.HttpUrl
import org.orbitmaps.app.privacy.OnlinePurpose
import org.orbitmaps.app.privacy.OnlineSink
import org.orbitmaps.app.privacy.WentOnline
import org.orbitmaps.app.privacy.WentOnlineLog
import java.io.IOException
import java.net.HttpURLConnection

/**
 * The one request behind "open a short link" ([ShortLinks.resolve]): an HTTPS
 * GET that does not follow redirects, sends no cookies and no referrer, and
 * a plain generic User-Agent (nothing that names Orbit, its version or the
 * phone), with short timeouts. Only the status and the `Location` header are
 * read; the body is never read and the connection is closed. Each request is
 * listed in Settings › Privacy › Went online (the link service's host only).
 */
class HttpUrlTransport(
    private val userAgent: String = USER_AGENT,
    private val timeoutMs: Int = TIMEOUT_MS,
    private val log: OnlineSink = OnlineSink(WentOnlineLog::record),
) : ShortLinks.Transport {
    @Throws(IOException::class)
    override fun get(url: HttpUrl): ShortLinks.Reply {
        if (!url.isHttps) throw IOException("Only https links are requested")
        if (!ShortLinks.isShort(url)) throw IOException("Only short map links are requested")
        // The canonical form of the checked URL: no text left for the connection to read differently.
        val host = url.host
        val c = url.toUrl().openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.useCaches = false
            c.requestMethod = "GET"
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs
            c.setRequestProperty("User-Agent", userAgent)
            c.setRequestProperty("Accept", "text/html")
            c.setRequestProperty("Accept-Encoding", "identity")
            val status = try {
                c.responseCode
            } catch (e: IOException) {
                log.record(host, OnlinePurpose.SHORT_LINK, 0L, ok = false)
                throw e
            }
            log.record(host, OnlinePurpose.SHORT_LINK, 0L, WentOnline.okStatus(status))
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
