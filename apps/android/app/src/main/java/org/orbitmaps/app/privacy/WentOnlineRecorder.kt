package org.orbitmaps.app.privacy

import okhttp3.Call
import okhttp3.EventListener
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy

/** Where a recorder reports a request: host, purpose, bytes received, worked. */
fun interface OnlineSink {
    fun record(host: String?, purpose: OnlinePurpose, bytes: Long, ok: Boolean)
}

/**
 * Feeds the "Went online" log from an OkHttp client, one listener per call.
 * It reports only what really reached the network: a request whose headers
 * were sent (each hop of a redirect, with its own host), or a connection
 * that was tried and failed before anything was sent. A call answered on the
 * phone (a bundled glyph range, a request refused by an interceptor) opens no
 * connection and is not reported. Only the host is passed on, never the path
 * or the query; the purpose comes from the request's [OnlinePurpose] tag, or
 * from [WentOnline.purposeOf].
 */
class WentOnlineRecorder(
    private val source: OnlineSource,
    private val sink: OnlineSink,
) : EventListener() {
    private var purpose: OnlinePurpose? = null

    /** The hop whose request was sent, while it is under way. */
    private var host: String? = null
    private var status = 0
    private var bytes = 0L

    /** A host being looked up or connected to, before any request is sent on that connection. */
    private var attempt: String? = null

    @Synchronized
    override fun dnsStart(call: Call, domainName: String) {
        // A new connection (a redirect to another host): the hop before it is over.
        endHop(call, okStatus = true)
        attempt = domainName
    }

    @Synchronized
    override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
        endHop(call, okStatus = true)
        if (attempt == null) attempt = inetSocketAddress.hostString
    }

    @Synchronized
    override fun requestHeadersEnd(call: Call, request: Request) {
        // A redirect or retry: the hop before it is over.
        endHop(call, okStatus = true)
        host = request.url.host
        attempt = null
        status = 0
        bytes = 0L
    }

    @Synchronized
    override fun responseHeadersEnd(call: Call, response: Response) {
        status = response.code
    }

    @Synchronized
    override fun responseBodyEnd(call: Call, byteCount: Long) {
        // The whole answer has arrived: this hop is done.
        bytes += byteCount
        endHop(call, okStatus = true)
    }

    @Synchronized
    override fun callEnd(call: Call) {
        endHop(call, okStatus = true)
        attempt = null
    }

    @Synchronized
    override fun callFailed(call: Call, ioe: IOException) {
        when {
            host != null -> endHop(call, okStatus = false)
            attempt != null -> sink.record(attempt, purposeOf(call), 0L, false)
        }
        attempt = null
    }

    /** Reports the hop under way, if any; [okStatus] false marks it failed whatever its status. */
    private fun endHop(call: Call, okStatus: Boolean) {
        val h = host ?: return
        sink.record(h, purposeOf(call), bytes, okStatus && WentOnline.okStatus(status))
        host = null
        status = 0
        bytes = 0L
    }

    private fun purposeOf(call: Call): OnlinePurpose = purpose ?: run {
        val request = call.request()
        (request.tag(OnlinePurpose::class.java) ?: WentOnline.purposeOf(source, request.url.toString())).also { purpose = it }
    }

    companion object {
        /** A listener factory for a client of [source] that reports to [sink] (the app's log by default). */
        fun factory(source: OnlineSource, sink: OnlineSink = OnlineSink(WentOnlineLog::record)): Factory =
            Factory { WentOnlineRecorder(source, sink) }
    }
}
