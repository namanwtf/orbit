package org.orbitmaps.app.e2e

import java.net.InetAddress

/** One socket from /proc/net/{tcp,tcp6,udp,udp6}. */
data class ProcSocket(val localPort: Int, val remote: InetAddress, val remotePort: Int, val state: Int, val uid: Int) {
    /** Listening or unconnected sockets have no peer. */
    val connected: Boolean get() = remotePort != 0 && !remote.isAnyLocalAddress

    val endpoint: String get() = if (remote.address.size == 16) "[${remote.hostAddress}]:$remotePort" else "${remote.hostAddress}:$remotePort"

    /** One connection: the same peer from another local port is another connection. */
    val key: String get() = "$localPort>$endpoint"
}

/** Parsing of the kernel's socket tables (plain JVM code, no Android types). */
object ProcNet {
    /** Loopback and unspecified addresses are always fine; anything else must be in [allowedIps]. */
    fun allowed(addr: InetAddress, allowedIps: Set<String>): Boolean {
        if (addr.isLoopbackAddress || addr.isAnyLocalAddress) return true
        val ip = addr.hostAddress ?: return false
        return allowedIps.any { a -> runCatching { InetAddress.getByName(a) == addr }.getOrDefault(a == ip) }
    }

    /**
     * Parses concatenated /proc/net socket tables. Returns null when the text
     * is not a socket table at all (e.g. "Permission denied").
     */
    fun parse(text: String): List<ProcSocket>? {
        var tables = 0
        val out = ArrayList<ProcSocket>()
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("sl")) {
                tables++
                continue
            }
            val f = line.split(Regex("\\s+"))
            if (f.size < 8 || !f[0].endsWith(":")) continue
            val local = f[1].split(':')
            val rem = f[2].split(':')
            if (local.size != 2 || rem.size != 2) continue
            val localPort = local[1].toIntOrNull(16) ?: continue
            val addr = decodeAddress(rem[0]) ?: continue
            val port = rem[1].toIntOrNull(16) ?: continue
            val state = f[3].toIntOrNull(16) ?: continue
            val uid = f[7].toIntOrNull() ?: continue
            out.add(ProcSocket(localPort, addr, port, state, uid))
        }
        return if (tables == 0) null else out
    }

    /**
     * /proc/net hex address: 8 digits (IPv4) or 32 (IPv6), each 32-bit word
     * in the kernel's (little-endian) byte order. IPv4-mapped IPv6 addresses
     * come back as IPv4.
     */
    fun decodeAddress(hex: String): InetAddress? {
        if (hex.length != 8 && hex.length != 32) return null
        val bytes = ByteArray(hex.length / 2)
        for (w in 0 until hex.length / 8) {
            val word = hex.substring(w * 8, w * 8 + 8).toLongOrNull(16) ?: return null
            for (b in 0 until 4) bytes[w * 4 + b] = ((word shr (8 * b)) and 0xFF).toByte()
        }
        return InetAddress.getByAddress(bytes)
    }
}
