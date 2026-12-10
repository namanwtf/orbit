package org.orbitmaps.search

/** Identifies a place of a pack's search file without keeping its name twice. */
object PlaceKey {
    /** A 64-bit mix of a place's main name, kind and position (to ~1 m). */
    fun of(name: String, kind: String, lon: Double, lat: Double): Long {
        var h = name.hashCode().toLong()
        h = h * 1_000_003L + kind.hashCode()
        h = h * 1_000_003L + Math.round(lon * 1e5)
        h = h * 1_000_003L + Math.round(lat * 1e5)
        h = h xor (h ushr 33)
        h *= -49064778989728563L
        h = h xor (h ushr 29)
        return h
    }
}
