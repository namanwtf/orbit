package org.orbitmaps.app.places

/**
 * Finds a latitude/longitude pair in free text (a shared message, a note):
 *
 * - decimal degrees: `52.3731, 4.8922`, `-23.5505,-46.6333`, `52.37310 4.89220`;
 * - with hemispheres: `19.4326° N, 99.1332° W`, `52.3731N 4.8922E`, `N 52.3731 E 4.8922`, `S1.2921 E36.8219`;
 * - degrees and minutes (geocaching style): `N 52° 22.386' E 4° 53.532'`;
 * - degrees, minutes and seconds: `52°22'23.2"N 4°53'32.0"E`, `28°36′50″N 77°12′32″E`;
 * - labelled: `lat 35.6812, lon 139.7671`.
 *
 * Hemisphere letters decide which number is the latitude (so `4.89° E,
 * 52.37° N` works); without them the first number is the latitude, as in
 * every common format. Bare decimals need at least two decimal places with
 * a comma between them (three with only a space), so prices or times in a
 * message are not read as a position.
 */
object CoordinateText {
    data class LatLon(val lat: Double, val lon: Double)

    private const val NUM = "(\\d{1,3}(?:\\.\\d+)?)"
    private const val MIN = "(\\d{1,2}(?:\\.\\d+)?)"
    private const val HEMI = "([NSEWnsewO])"
    private const val NOT_WORD_AFTER = "(?![A-Za-z0-9])"

    /** Degrees with a degree sign, optional minutes and seconds (groups: sign, degrees, minutes, seconds). */
    private const val DEG = "([-+]?)$NUM\\s*[°º˚]\\s*(?:$MIN\\s*['′’]\\s*)?(?:$MIN\\s*(?:\"|″|”|''|′′)\\s*)?"

    /** Hemisphere after each component (or none): `52°22'23.2"N 4°53'32.0"E`, `19.43° N, 99.13° W`, `52.37°, 4.89°`. */
    private val DMS_SUFFIX = Regex("(?<![A-Za-z0-9.])()$DEG(?:\\s*$HEMI$NOT_WORD_AFTER)?\\s*[,;/]?\\s*()$DEG(?:\\s*$HEMI$NOT_WORD_AFTER)?")

    /** Hemisphere before each component: `N 52° 22.386' E 4° 53.532'`. */
    private val DMS_PREFIX = Regex("(?<![A-Za-z0-9.])$HEMI\\s*$DEG()\\s*[,;/]?\\s*$HEMI\\s*$DEG()")

    /** Decimal degrees with hemisphere letters and no degree sign: `52.3731N 4.8922E`, `N 52.3731 E 4.8922`. */
    private val HEMI_DECIMAL = Regex(
        "(?<![A-Za-z0-9.])" +
            "(?:([NSns])\\s*(\\d{1,2}(?:\\.\\d+)?)|(\\d{1,2}(?:\\.\\d+)?)\\s*([NSns]))$NOT_WORD_AFTER" +
            "\\s*[,;/]?\\s*" +
            "(?:([EWOew])\\s*(\\d{1,3}(?:\\.\\d+)?)|(\\d{1,3}(?:\\.\\d+)?)\\s*([EWOew]))$NOT_WORD_AFTER",
    )

    /** `lat 35.6812, lon 139.7671`, `latitude: -1.2921 longitude: 36.8219`. */
    private val LABELLED = Regex(
        "(?i)(?<![A-Za-z])lat(?:itude)?\\s*[:=]?\\s*([-+]?\\d{1,2}(?:\\.\\d+)?)\\s*[,;]?\\s*(?:lng|lon|long|longitude)\\s*[:=]?\\s*([-+]?\\d{1,3}(?:\\.\\d+)?)",
    )

    private val DECIMAL_COMMA =Regex("(?<![\\d.\\w])([-+]?\\d{1,2}\\.\\d{2,})\\s*[,;]\\s*([-+]?\\d{1,3}\\.\\d{2,})(?![\\d.])")
    private val DECIMAL_SPACE = Regex("(?<![\\d.\\w])([-+]?\\d{1,2}\\.\\d{3,})\\s+([-+]?\\d{1,3}\\.\\d{3,})(?![\\d.])")

    fun find(text: String): LatLon? = findWithRange(text)?.first

    /** The first position in [text] and where it was found. */
    fun findWithRange(text: String): Pair<LatLon, IntRange>? {
        val candidates = ArrayList<Pair<LatLon, IntRange>>()
        DMS_PREFIX.findAll(text).forEach { m -> dms(m)?.let { candidates += it to m.range } }
        DMS_SUFFIX.findAll(text).forEach { m -> dms(m)?.let { candidates += it to m.range } }
        HEMI_DECIMAL.findAll(text).forEach { m -> hemiDecimal(m)?.let { candidates += it to m.range } }
        LABELLED.findAll(text).forEach { m -> plain(m)?.let { candidates += it to m.range } }
        DECIMAL_COMMA.findAll(text).forEach { m -> plain(m)?.let { candidates += it to m.range } }
        DECIMAL_SPACE.findAll(text).forEach { m -> plain(m)?.let { candidates += it to m.range } }
        return candidates.minByOrNull { it.second.first }
    }

    /** Parses text that is only a position (a geo: or query parameter), with the same rules but no minimum precision. */
    fun parseExact(text: String): LatLon? {
        val s = text.trim()
        Regex("^([-+]?\\d{1,3}(?:\\.\\d+)?)\\s*[, ;]\\s*([-+]?\\d{1,3}(?:\\.\\d+)?)$").find(s)?.let { m ->
            return latLon(m.groupValues[1].toDouble(), m.groupValues[2].toDouble())
        }
        return findWithRange(s)?.takeIf { it.second.first == 0 && it.second.last == s.length - 1 }?.first
    }

    private fun latLon(lat: Double, lon: Double): LatLon? =
        if (lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0) LatLon(lat, lon) else null

    private fun plain(m: MatchResult): LatLon? = latLon(m.groupValues[1].toDouble(), m.groupValues[2].toDouble())

    private fun hemiDecimal(m: MatchResult): LatLon? {
        val g = m.groupValues
        val latH = (g[1].ifEmpty { g[4] }).uppercase()
        val lat = (g[2].ifEmpty { g[3] }).toDoubleOrNull() ?: return null
        val lonH = (g[5].ifEmpty { g[8] }).uppercase()
        val lon = (g[6].ifEmpty { g[7] }).toDoubleOrNull() ?: return null
        return latLon(if (latH == "S") -lat else lat, if (lonH == "W") -lon else lon)
    }

    private class Part(val value: Double, val hemi: Char?)

    private fun part(g: List<String>, o: Int): Part? {
        // Groups per component: hemisphere before, sign, degrees, minutes, seconds, hemisphere after.
        val before = g[o].uppercase().firstOrNull()
        val after = g[o + 5].uppercase().firstOrNull()
        if (before != null && after != null) return null
        val deg = g[o + 2].toDoubleOrNull() ?: return null
        val min = g[o + 3].toDoubleOrNull() ?: 0.0
        val sec = g[o + 4].toDoubleOrNull() ?: 0.0
        if (min >= 60 || sec >= 60) return null
        // Minutes or seconds only make sense after whole degrees.
        if ((g[o + 3].isNotEmpty() || g[o + 4].isNotEmpty()) && deg % 1.0 != 0.0) return null
        var v = deg + min / 60 + sec / 3600
        if (g[o + 1] == "-") v = -v
        val h = (before ?: after)?.let { if (it == 'O') 'E' else it }
        return Part(v, h)
    }

    private fun dms(m: MatchResult): LatLon? {
        val g = m.groupValues
        val a = part(g, 1) ?: return null
        val b = part(g, 7) ?: return null
        val aLat = a.hemi == 'N' || a.hemi == 'S'
        val bLat = b.hemi == 'N' || b.hemi == 'S'
        val aLon = a.hemi == 'E' || a.hemi == 'W'
        val bLon = b.hemi == 'E' || b.hemi == 'W'
        if ((aLat && bLat) || (aLon && bLon)) return null
        val (latP, lonP) = if (aLon || bLat) b to a else a to b
        fun signed(p: Part) = if (p.hemi == 'S' || p.hemi == 'W') -kotlin.math.abs(p.value) else p.value
        return latLon(signed(latP), signed(lonP))
    }
}
