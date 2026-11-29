package org.orbitmaps.app.e2e

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * A stand-in for the Valhalla server, on 127.0.0.1 inside the app process:
 * answers `POST …/route` with a recorded Valhalla response (androidTest
 * assets), so the app's whole routing path runs — Ferrostar's request, its
 * OSRM parser, the route options, guidance and simulation — without a routing
 * server on the CI runner. It keeps every request body, so the test can check
 * what the app sends.
 */
class FixtureRouteServer(private val response: ByteArray) : Closeable {
    private val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    val url: String = "http://127.0.0.1:${socket.localPort}"
    val requests: MutableList<String> = CopyOnWriteArrayList()
    val paths: MutableList<String> = CopyOnWriteArrayList()
    @Volatile private var open = true

    init {
        thread(name = "fixture-route-server", isDaemon = true) {
            while (open) {
                val client = try {
                    socket.accept()
                } catch (e: Exception) {
                    break
                }
                runCatching { client.use(::handle) }
            }
        }
    }

    private fun handle(client: Socket) {
        client.soTimeout = 10_000
        val input = BufferedInputStream(client.getInputStream())
        val head = readHead(input) ?: return
        val lines = head.split("\r\n")
        val parts = lines.first().split(" ")
        val method = parts.getOrNull(0) ?: ""
        val path = parts.getOrNull(1) ?: ""
        val length = lines.drop(1).firstNotNullOfOrNull { l ->
            val i = l.indexOf(':')
            if (i > 0 && l.substring(0, i).trim().equals("content-length", true)) l.substring(i + 1).trim().toIntOrNull() else null
        } ?: 0
        val body = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = input.read(body, read, length - read)
            if (n < 0) break
            read += n
        }
        paths.add("$method $path")
        val ok = method == "POST" && path.substringBefore('?').endsWith("/route")
        if (ok) requests.add(String(body, 0, read))
        val payload = if (ok) response else "{\"error\":\"not found\"}".toByteArray()
        val status = if (ok) "200 OK" else "404 Not Found"
        val out = client.getOutputStream()
        out.write(
            ("HTTP/1.1 $status\r\nContent-Type: application/json\r\nContent-Length: ${payload.size}\r\n" +
                "Connection: close\r\n\r\n").toByteArray(),
        )
        out.write(payload)
        out.flush()
    }

    private fun readHead(input: InputStream): String? {
        val buf = ByteArrayOutputStream()
        var matched = 0
        val end = byteArrayOf('\r'.code.toByte(), '\n'.code.toByte(), '\r'.code.toByte(), '\n'.code.toByte())
        while (matched < 4) {
            val b = input.read()
            if (b < 0) return null
            buf.write(b)
            matched = if (b.toByte() == end[matched]) matched + 1 else if (b.toByte() == end[0]) 1 else 0
            if (buf.size() > 64 * 1024) return null
        }
        return buf.toString(Charsets.ISO_8859_1.name()).trimEnd()
    }

    override fun close() {
        open = false
        runCatching { socket.close() }
    }
}
