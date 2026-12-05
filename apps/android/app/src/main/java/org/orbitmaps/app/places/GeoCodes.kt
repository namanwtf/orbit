package org.orbitmaps.app.places

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.pow

/**
 * openstreetmap.org short links (`https://osm.org/go/0EEQjE--`): the
 * position is in the link itself (interleaved longitude/latitude bits in a
 * base-64 alphabet, a trailing `-` per partial zoom step), so it decodes
 * offline. Same algorithm as openstreetmap-website's ShortLink.
 */
object OsmShortLink {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_~"

    data class View(val lat: Double, val lon: Double, val zoom: Int)

    fun decode(code: String): View? {
        // Old links used '@' where '~' is used now.
        val s = code.replace('@', '~')
        var x = 0L
        var y = 0L
        var z = 0
        var zOffset = 0
        var digits = 0
        for (c in s) {
            val t0 = ALPHABET.indexOf(c)
            if (t0 < 0) {
                if (c != '-') return null
                zOffset -= 1
                continue
            }
            if (zOffset != 0) return null // characters after the zoom dashes
            var t = t0
            repeat(3) {
                x = (x shl 1) or (if (t and 32 != 0) 1L else 0L)
                t = t shl 1
                y = (y shl 1) or (if (t and 32 != 0) 1L else 0L)
                t = t shl 1
            }
            z += 3
            digits++
        }
        if (digits == 0 || z > 32) return null
        x = x shl (32 - z)
        y = y shl (32 - z)
        val lon = x * 360.0 / 2.0.pow(32) - 180.0
        val lat = y * 180.0 / 2.0.pow(32) - 90.0
        val zoom = z - 8 - Math.floorMod(zOffset, 3)
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return View(lat, lon, zoom.coerceIn(0, 22))
    }

    /** For tests and sharing: the short code of a view. */
    fun encode(lat: Double, lon: Double, zoom: Int): String {
        val xi = ((lon + 180.0) * 2.0.pow(32) / 360.0).toLong()
        val yi = ((lat + 90.0) * 2.0.pow(32) / 180.0).toLong()
        var code = 0L
        for (i in 31 downTo 0) {
            code = (code shl 1) or ((xi shr i) and 1L)
            code = (code shl 1) or ((yi shr i) and 1L)
        }
        val sb = StringBuilder()
        val n = ceil((zoom + 8) / 3.0).toInt()
        for (i in 0 until n) {
            val digit = ((code ushr (58 - 6 * i)) and 0x3f).toInt()
            sb.append(ALPHABET[digit])
        }
        repeat((zoom + 8) % 3) { sb.append('-') }
        return sb.toString()
    }
}

/**
 * Open Location Code ("plus codes", e.g. `9F469G96+R2`), decoded offline.
 * Full codes carry the whole position. Short codes (`G96R+2M Amsterdam`)
 * drop the leading digits and need a reference point within about 50 km;
 * Orbit uses the GPS fix or the map centre and never looks the town name up.
 */
object PlusCode {
    private const val ALPHABET = "23456789CFGHJMPQRVWX"
    private const val SEPARATOR_POS = 8
    private val PAIR_RES = doubleArrayOf(20.0, 1.0, 0.05, 0.0025, 0.000125)

    data class Area(val lat: Double, val lon: Double)

    /** Is [code] a well-formed full code (`8FVC9G8F+6X`, `8FVC0000+`)? */
    fun isFull(code: String): Boolean = parse(code)?.let { it.sep == SEPARATOR_POS } == true

    fun isShort(code: String): Boolean = parse(code)?.let { it.sep < SEPARATOR_POS } == true

    private class Parsed(val digits: String, val sep: Int)

    private fun parse(raw: String): Parsed? {
        val code = raw.trim().uppercase()
        val sep = code.indexOf('+')
        if (sep < 2 || sep > SEPARATOR_POS || sep % 2 != 0 || code.indexOf('+', sep + 1) >= 0) return null
        val after = code.substring(sep + 1)
        val before = code.substring(0, sep)
        if (after.length == 1) return null
        if (after.any { it !in ALPHABET }) return null
        val pad = before.indexOf('0')
        if (pad >= 0) {
            // Padded codes: only full codes, padding to the separator, nothing after it.
            if (sep != SEPARATOR_POS || pad == 0 || pad % 2 != 0 || before.substring(pad).any { it != '0' } || after.isNotEmpty()) return null
        }
        val digits = before.substring(0, if (pad >= 0) pad else before.length)
        if (digits.any { it !in ALPHABET }) return null
        if (sep < SEPARATOR_POS && after.length < 2) return null
        if (sep == SEPARATOR_POS) {
            // First latitude digit covers 20° steps from -90 (at most 9 steps), longitude from -180 (18).
            if (ALPHABET.indexOf(digits[0]) > 8 || ALPHABET.indexOf(digits[1]) > 17) return null
        }
        return Parsed(digits + after, sep)
    }

    /** Centre of a full code's area. */
    fun decode(code: String): Area? {
        val p = parse(code) ?: return null
        if (p.sep != SEPARATOR_POS) return null
        return decodeDigits(p.digits)
    }

    private fun decodeDigits(d: String): Area {
        var lat = -90.0
        var lon = -180.0
        var latRes = 0.0
        var lonRes = 0.0
        val pairs = minOf(d.length, 10)
        var i = 0
        while (i < pairs) {
            val r = PAIR_RES[i / 2]
            lat += ALPHABET.indexOf(d[i]) * r
            latRes = r
            if (i + 1 < pairs) {
                lon += ALPHABET.indexOf(d[i + 1]) * r
                lonRes = r
            }
            i += 2
        }
        // Grid refinement after ten digits: 5 rows x 4 columns per step.
        for (j in 10 until minOf(d.length, 15)) {
            latRes /= 5
            lonRes /= 4
            val v = ALPHABET.indexOf(d[j])
            lat += (v / 4) * latRes
            lon += (v % 4) * lonRes
        }
        return Area((lat + latRes / 2).coerceIn(-90.0, 90.0), lon + lonRes / 2)
    }

    /** Recovers a short code against [refLat]/[refLon] (the nearest matching area). */
    fun recover(code: String, refLat: Double, refLon: Double): Area? {
        val p = parse(code) ?: return null
        if (p.sep == SEPARATOR_POS) return decodeDigits(p.digits)
        val padding = SEPARATOR_POS - p.sep
        val resolution = 20.0.pow(2 - padding / 2)
        val half = resolution / 2
        val prefix = encodePrefix(refLat, refLon, padding)
        val area = decodeDigits(prefix + p.digits)
        var lat = area.lat
        var lon = area.lon
        if (refLat + half < lat && lat - resolution >= -90) lat -= resolution
        else if (refLat - half > lat && lat + resolution <= 90) lat += resolution
        if (refLon + half < lon) lon -= resolution
        else if (refLon - half > lon) lon += resolution
        if (lon > 180) lon -= 360 else if (lon < -180) lon += 360
        return Area(lat, lon)
    }

    /** The default length of a code: ten digits, an area about 14 m × 14 m. */
    const val DEFAULT_LENGTH = 10
    private const val MAX_LENGTH = 15
    private const val GRID_STEPS = 5
    private const val LAT_PRECISION = 25_000_000L // 8000 × 5^5 steps per degree of latitude at 15 digits
    private const val LON_PRECISION = 8_192_000L // 8000 × 4^5 steps per degree of longitude at 15 digits

    /**
     * The full code of a point (`7JWVJ752+9Q`), from the public Open Location
     * Code specification: the position becomes whole steps of the finest grid
     * (15 digits), written as five pairs of base-20 digits (latitude first) and
     * up to five grid digits (a 4 × 5 grid per step), cut to [length] digits.
     * [length] is 2, 4, 6, 8 (padded with zeros up to the `+`) or 10 to 15.
     * Latitude is clipped to ±90 and longitude wrapped into [-180, 180); a point
     * on the north pole gets the cell just below it. Null for an unusable length
     * or a point that is not a number.
     */
    fun encode(lat: Double, lon: Double, length: Int = DEFAULT_LENGTH): String? {
        if (!lat.isFinite() || !lon.isFinite()) return null
        if (length < 2 || length > MAX_LENGTH || (length < SEPARATOR_POS && length % 2 == 1)) return null
        val clippedLat = lat.coerceIn(-90.0, 90.0)
        // Whole steps of the finest grid; rounded at the 6th decimal first so float noise (28.6 + 90) cannot drop a step.
        var latVal = Math.floor(Math.round((clippedLat + 90.0) * LAT_PRECISION * 1e6) / 1e6).toLong()
        var lonVal = Math.floor(Math.round((((lon + 180.0) % 360.0 + 360.0) % 360.0) * LON_PRECISION * 1e6) / 1e6).toLong()
        // 90° N has no cell of its own: it belongs to the topmost one.
        if (latVal >= 180L * LAT_PRECISION) latVal = 180L * LAT_PRECISION - 1
        if (lonVal >= 360L * LON_PRECISION) lonVal = 0
        val digits = CharArray(MAX_LENGTH)
        // grid digits (positions 10..14): least significant first
        for (i in MAX_LENGTH - 1 downTo MAX_LENGTH - GRID_STEPS) {
            val latDigit = (latVal % 5).toInt()
            val lonDigit = (lonVal % 4).toInt()
            digits[i] = ALPHABET[latDigit * 4 + lonDigit]
            latVal /= 5
            lonVal /= 4
        }
        // pairs (positions 0..9): longitude digit last in each pair
        for (i in SEPARATOR_POS downTo 0 step 2) {
            digits[i + 1] = ALPHABET[(lonVal % 20).toInt()]
            digits[i] = ALPHABET[(latVal % 20).toInt()]
            latVal /= 20
            lonVal /= 20
        }
        val sb = StringBuilder()
        if (length >= SEPARATOR_POS) {
            sb.append(digits, 0, SEPARATOR_POS).append('+').append(digits, SEPARATOR_POS, length - SEPARATOR_POS)
        } else {
            sb.append(digits, 0, length)
            repeat(SEPARATOR_POS - length) { sb.append('0') }
            sb.append('+')
        }
        return sb.toString()
    }

    /** The first [n] (even, ≤ 8) digits of the code of a point. */
    private fun encodePrefix(lat0: Double, lon0: Double, n: Int): String {
        var lat = (lat0.coerceIn(-90.0, 90.0) + 90.0).coerceAtMost(179.9999999)
        var lon = ((lon0 + 180.0) % 360.0 + 360.0) % 360.0
        val sb = StringBuilder()
        for (i in 0 until n / 2) {
            val r = PAIR_RES[i]
            val dl = floor(lat / r).toInt().coerceIn(0, 19)
            val dn = floor(lon / r).toInt().coerceIn(0, 19)
            sb.append(ALPHABET[dl]).append(ALPHABET[dn])
            lat -= dl * r
            lon -= dn * r
        }
        return sb.toString()
    }

    /** A code-shaped token in free text (full or short). */
    val TOKEN = Regex("(?<![0-9A-Za-z+])([23456789CFGHJMPQRVWXcfghjmpqrvwx0]{2,8}\\+[23456789CFGHJMPQRVWXcfghjmpqrvwx]{0,7})(?![0-9A-Za-z+])")
}

/** Geohash (`u173zq`), as in Waze's `waze.com/ul/h<geohash>` links: the centre of the cell. */
object Geohash {
    private const val ALPHABET = "0123456789bcdefghjkmnpqrstuvwxyz"

    data class Point(val lat: Double, val lon: Double)

    fun decode(hash: String): Point? {
        if (hash.isEmpty() || hash.length > 22) return null
        var latLo = -90.0
        var latHi = 90.0
        var lonLo = -180.0
        var lonHi = 180.0
        var even = true
        for (c in hash.lowercase()) {
            val v = ALPHABET.indexOf(c)
            if (v < 0) return null
            for (bit in 4 downTo 0) {
                val on = (v shr bit) and 1 == 1
                if (even) {
                    val mid = (lonLo + lonHi) / 2
                    if (on) lonLo = mid else lonHi = mid
                } else {
                    val mid = (latLo + latHi) / 2
                    if (on) latLo = mid else latHi = mid
                }
                even = !even
            }
        }
        return Point((latLo + latHi) / 2, (lonLo + lonHi) / 2)
    }
}
