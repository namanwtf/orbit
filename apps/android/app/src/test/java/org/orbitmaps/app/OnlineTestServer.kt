package org.orbitmaps.app

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * A loopback HTTP/1.1 server for the online-service tests (search, routing):
 * records every request (method, path with query, headers, body) and answers
 * each with [status] and [body]. java.net only, no test dependency.
 */
class OnlineTestServer(@Volatile var status: Int = 200, @Volatile var body: String = "{}") : AutoCloseable {
    class Recorded(val method: String, val target: String, val headers: Map<String, String>, val body: String)

    private val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    val requests = CopyOnWriteArrayList<Recorded>()

    val baseUrl: String get() = "http://127.0.0.1:${server.localPort}"

    private val acceptor = thread(isDaemon = true, name = "online-test-http") {
        while (!server.isClosed) {
            val socket = try {
                server.accept()
            } catch (_: Exception) {
                break
            }
            thread(isDaemon = true) { handle(socket) }
        }
    }

    private fun readLine(input: BufferedInputStream): String? {
        val out = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) return if (out.size() == 0) null else out.toString(Charsets.ISO_8859_1.name())
            if (b == '\n'.code) return out.toString(Charsets.ISO_8859_1.name()).trimEnd('\r')
            out.write(b)
        }
    }

    private fun handle(socket: Socket) = socket.use { s ->
        val input = BufferedInputStream(s.getInputStream())
        val requestLine = readLine(input) ?: return
        val headers = LinkedHashMap<String, String>()
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            headers[line.substringBefore(':').trim().lowercase()] = line.substringAfter(':').trim()
        }
        val length = headers["content-length"]?.toIntOrNull() ?: 0
        val content = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = input.read(content, read, length - read)
            if (n < 0) break
            read += n
        }
        val parts = requestLine.split(' ')
        requests.add(Recorded(parts[0], parts.getOrElse(1) { "/" }, headers, String(content, 0, read, Charsets.UTF_8)))
        val bytes = body.toByteArray(Charsets.UTF_8)
        val out = s.getOutputStream()
        out.write("HTTP/1.1 $status X\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
        out.write(bytes)
        out.flush()
    }

    override fun close() {
        server.close()
        acceptor.join(1_000)
    }
}
