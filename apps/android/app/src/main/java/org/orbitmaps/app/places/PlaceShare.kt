package org.orbitmaps.app.places

import java.util.Locale

/**
 * What Orbit puts in the share sheet for a place: its name, the coordinates
 * and a plain `geo:` URI that any map app opens. No web link and no server:
 * nothing about the place leaves the phone except through the app the user
 * picks to share with.
 */
object PlaceShare {
    /** "52.37310, 4.89220": five decimals (about 1 m), a dot as decimal separator in every locale. */
    fun coordinates(lat: Double, lon: Double): String =
        String.format(Locale.ROOT, "%.5f, %.5f", lat, lon)

    /** `geo:52.37310,4.89220?q=52.37310,4.89220(Dam%20Square)`, the form Android map apps read with a label. */
    fun geoUri(lat: Double, lon: Double, label: String?): String {
        val c = String.format(Locale.ROOT, "%.5f,%.5f", lat, lon)
        val l = label?.trim()?.takeIf { it.isNotEmpty() } ?: return "geo:$c"
        return "geo:$c?q=$c(${encode(l)})"
    }

    fun text(name: String?, lat: Double, lon: Double): String {
        val label = name?.trim()?.takeIf { it.isNotEmpty() }
        return listOfNotNull(label, coordinates(lat, lon), geoUri(lat, lon, label)).joinToString("\n")
    }

    /** Percent-encodes everything but unreserved characters (RFC 3986), so the label cannot break the URI. */
    internal fun encode(s: String): String {
        val sb = StringBuilder()
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xff
            val ch = c.toChar()
            if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '-' || ch == '.' || ch == '_' || ch == '~') sb.append(ch)
            else sb.append('%').append("0123456789ABCDEF"[c shr 4]).append("0123456789ABCDEF"[c and 15])
        }
        return sb.toString()
    }
}
