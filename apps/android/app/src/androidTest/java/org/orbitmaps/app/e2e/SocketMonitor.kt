package org.orbitmaps.app.e2e

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Samples the kernel's socket tables (read through the shell user) every
 * [intervalMs] and records the peers of every socket owned by [uid] — the app,
 * which is also the process this test runs in.
 *
 * What it covers: TCP and UDP sockets, IPv4 and IPv6, that exist at a sample.
 * A connection that opens and closes between two samples is missed (closed
 * sockets lose their uid in TIME_WAIT), and DNS lookups are made by the
 * system resolver, not under the app's uid. A pack download or route request
 * lasts longer than one interval, and OkHttp keeps idle connections open for
 * minutes, so real requests are seen; [selfTest] checks that the expected
 * pack-server connection was.
 */
class SocketMonitor(
    private val uid: Int,
    private val allowedIps: Set<String>,
    private val intervalMs: Long = 500,
) {
    @Volatile var phase: String = "start"

    /** phase → peers seen in that phase. */
    val peers = ConcurrentHashMap<String, MutableSet<String>>()

    /** connection (local port + peer) → phase in which it was first seen. */
    val firstSeen = ConcurrentHashMap<String, String>()
    val violations: MutableSet<String> = ConcurrentHashMap.newKeySet()
    val samples = AtomicInteger()
    val failedSamples = AtomicInteger()
    @Volatile var lastError: String? = null
    @Volatile private var running = false
    private var worker: Thread? = null

    fun start() {
        running = true
        worker = thread(name = "socket-monitor", isDaemon = true) {
            while (running) {
                sampleOnce()
                Thread.sleep(intervalMs)
            }
        }
    }

    fun stop() {
        if (!running) return
        running = false
        worker?.join(5_000)
        sampleOnce()
    }

    private fun sampleOnce() {
        val text = try {
            Device.sh("cat /proc/net/tcp /proc/net/tcp6 /proc/net/udp /proc/net/udp6")
        } catch (e: Exception) {
            lastError = e.toString()
            failedSamples.incrementAndGet()
            return
        }
        val sockets = ProcNet.parse(text)
        if (sockets == null) {
            lastError = text.lineSequence().firstOrNull()?.take(200)
            failedSamples.incrementAndGet()
            return
        }
        samples.incrementAndGet()
        for (s in sockets) {
            if (s.uid != uid || !s.connected) continue
            peers.getOrPut(phase) { ConcurrentHashMap.newKeySet() }.add(s.endpoint)
            firstSeen.putIfAbsent(s.key, phase)
            if (!ProcNet.allowed(s.remote, allowedIps)) violations.add("${s.endpoint} (during $phase)")
        }
    }

    /**
     * Non-loopback connections that first appeared during [phase]. An idle
     * keep-alive connection opened earlier (e.g. for the pack download) is
     * still listed in later phases but is not new.
     */
    fun opened(phase: String): List<String> = firstSeen.filter { (k, p) ->
        p == phase && !k.substringAfter('>').let { it.startsWith("127.") || it.startsWith("[0:0:0:0:0:0:0:1]") }
    }.keys.sorted()

    /** True when a connection to [ip] (the pack server) was seen: the monitor does see the app's sockets. */
    fun selfTest(ip: String): Boolean = ip.isNotEmpty() &&
        peers.values.flatten().any { p -> p.startsWith("$ip:") || p.startsWith("[$ip]:") }
}
