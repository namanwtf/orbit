package org.orbitmaps.app.packs

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * A minimal HTTP/1.1 file server for tests (GET + single byte-range requests),
 * using only java.net so it needs no extra test dependency.
 */
class TinyHttpServer(private val files: MutableMap<String, ByteArray>) : AutoCloseable {
    private val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    val requests = CopyOnWriteArrayList<String>()
    /** When set, responses for this path are cut after this many body bytes. */
    @Volatile var truncate: Pair<String, Int>? = null
    @Volatile var ignoreRange = false
    /** When true, responses carry no Content-Length: the body runs until the connection closes. */
    @Volatile var omitLength = false
    /** The next [failures] responses (any path) are HTTP [failStatus] with no body. */
    val failures = java.util.concurrent.atomic.AtomicInteger(0)
    @Volatile var failStatus = 503
    /** Paths answered with this HTTP status (and no body) whatever is published, e.g. 410 for a file gone for good. */
    val statusFor = java.util.concurrent.ConcurrentHashMap<String, Int>()
    /** When set, responses for this path are cut after this many body bytes this many times, then served whole. */
    val truncateTimes = java.util.concurrent.atomic.AtomicInteger(Int.MAX_VALUE)

    val baseUrl: String get() = "http://127.0.0.1:${server.localPort}/packs/"

    private val acceptor = thread(isDaemon = true, name = "tiny-http") {
        while (!server.isClosed) {
            val socket = try {
                server.accept()
            } catch (_: Exception) {
                break
            }
            thread(isDaemon = true) { handle(socket) }
        }
    }

    private fun handle(socket: Socket) = socket.use { s ->
        val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.ISO_8859_1))
        val requestLine = reader.readLine() ?: return
        var range: String? = null
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
            if (line.startsWith("Range:", ignoreCase = true)) range = line.substringAfter(':').trim()
        }
        val path = requestLine.split(' ')[1].removePrefix("/packs/")
        requests.add(if (range != null) "$path $range" else path)
        val out = s.getOutputStream()
        if (failures.getAndUpdate { if (it > 0) it - 1 else 0 } > 0) {
            out.write("HTTP/1.1 $failStatus Failure\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            return
        }
        statusFor[path]?.let { code ->
            out.write("HTTP/1.1 $code Status\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            return
        }
        val body = files[path]
        if (body == null) {
            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            return
        }
        var start = 0
        var status = "200 OK"
        var extra = ""
        if (range != null && !ignoreRange) {
            start = range.removePrefix("bytes=").substringBefore('-').toInt()
            status = "206 Partial Content"
            extra = "Content-Range: bytes $start-${body.size - 1}/${body.size}\r\n"
        }
        val slice = body.copyOfRange(start, body.size)
        val cut = truncate?.takeIf { it.first == path && truncateTimes.getAndDecrement() > 0 }?.second
        val sent = if (cut != null) slice.copyOfRange(0, minOf(cut, slice.size)) else slice
        // A truncated response still announces the full length: the connection
        // just drops mid-body, like a flaky mobile network.
        val length = if (omitLength) "" else "Content-Length: ${slice.size}\r\n"
        out.write("HTTP/1.1 $status\r\n$length${extra}Connection: close\r\n\r\n".toByteArray())
        out.write(sent)
        out.flush()
    }

    override fun close() {
        server.close()
        acceptor.join(1000)
    }
}
