package org.orbitmaps.app.places

import org.orbitmaps.app.geo.LngLat

/** What a map link or a shared text points to. */
sealed interface LinkTarget {
    /** A position, with the label the link gave it (if any) and the zoom it suggested. */
    data class Point(val lat: Double, val lon: Double, val label: String? = null, val zoom: Double? = null) : LinkTarget {
        val position: LngLat get() = LngLat(lon, lat)
    }

    /** Text to look up in the offline index, ranked near [near] when the link gave a position. */
    data class Search(val query: String, val near: LngLat? = null, val note: String? = null) : LinkTarget

    /** A map link whose place cannot be known without asking a server; [reason] says so in plain words. */
    data class Unresolved(val reason: String) : LinkTarget
}

/**
 * Reads map links offline: no link is ever fetched or expanded. Covers
 *
 * - `geo:` URIs (RFC 5870 and Android's extension): `geo:52.37,4.89`,
 *   `geo:52.37,4.89?z=15`, `geo:52.37,4.89;u=20`, `geo:0,0?q=52.37,4.89(Dam)`,
 *   `geo:0,0?q=Dam+Square` (offline search), `geo:52.37,4.89?q=coffee` (search near);
 * - `google.navigation:q=52.37,4.89` and `google.navigation:q=Dam+Square`;
 * - Google Maps web links with the position in them (`/@lat,lon,z`, `!3d…!4d…`,
 *   `?q=lat,lon`, `?ll=`, `?query=`, `/place/<name>`, `/dir/…/<destination>`);
 *   short links (`maps.app.goo.gl`, `goo.gl/maps`) cannot be read offline;
 * - openstreetmap.org (`#map=z/lat/lon`, `?mlat=&mlon=`, `/search?query=`,
 *   `/directions?route=`), osm.org short links (`/go/<code>`, decoded offline);
 * - OsmAnd (`osmand.net/go?lat=&lon=`, `osmand.net/map?pin=lat,lon#z/lat/lon`);
 * - Organic Maps / CoMaps `om://map?ll=lat,lon&n=name`, Apple Maps
 *   (`maps.apple.com/?ll=`, `?q=`, `?daddr=`), Waze (`waze.com/ul?ll=`,
 *   `waze.com/ul/h<geohash>`);
 * - plus codes (`9F469G96+R2`; short codes against [reference]).
 */
object MapLinks {
    const val SHORT_LINK = "This is a short link: only the service that made it knows the place, and Orbit does not ask it. Share the place's coordinates instead."
    const val OSM_OBJECT = "This OpenStreetMap link names a map object, not a position. Orbit would have to ask openstreetmap.org where it is, and it does not."
    const val NO_POSITION = "The link has no position or place name in it."
    const val ORGANIC_SHORT = "Orbit cannot read this kind of Organic Maps link yet. Share the place's coordinates instead."
    const val NEEDS_REFERENCE = "This short plus code needs a nearby position to be read. Allow location or move the map close to it, then open it again."
    const val OUT_OF_RANGE = "The coordinates in the link are out of range: latitude goes from -90 to 90 and longitude from -180 to 180."

    /**
     * Parses one link. Returns null when [raw] is not a link Orbit reads at
     * all. [reference] (the GPS fix or the map centre) is only used to read
     * short plus codes.
     */
    fun parse(raw: String, reference: LngLat? = null): LinkTarget? {
        val r = parseLink(raw, reference)
        // "No position" for a link that does carry numbers, only impossible ones (geo:95,200): say that instead.
        if (r is LinkTarget.Unresolved && r.reason == NO_POSITION && outOfRange(raw)) return LinkTarget.Unresolved(OUT_OF_RANGE)
        return r
    }

    private val NUMBER_PAIR = Regex("(?<![\\d.])([-+]?\\d{1,4}(?:\\.\\d+)?)\\s*,\\s*([-+]?\\d{1,4}(?:\\.\\d+)?)(?![\\d.])")

    /** [raw] holds a latitude, longitude pair beyond -90..90, -180..180. */
    private fun outOfRange(raw: String): Boolean =
        NUMBER_PAIR.findAll(UrlText.decode(raw, plusIsSpace = true)).any { m ->
            val lat = m.groupValues[1].toDoubleOrNull()
            val lon = m.groupValues[2].toDoubleOrNull()
            lat != null && lon != null && valid(lat, lon) == null
        }

    /**
     * A position value that is no position: 0,0 (Android's placeholder, as in `geo:0,0?q=…`) or two
     * numbers out of range (`?q=95,200`). Neither is a place nor a name to search for; the link then
     * says it has no position, or that its coordinates are out of range ([parse]).
     */
    private fun isZero(v: String): Boolean {
        val body = v.substringBefore('(').trim().removePrefix("loc:").trim()
        if (NUMBER_PAIR.matchEntire(body)?.let { m -> valid(m.groupValues[1].toDouble(), m.groupValues[2].toDouble()) == null } == true) return true
        return CoordinateText.parseExact(body)?.let { it.lat == 0.0 && it.lon == 0.0 } == true
    }

    private fun parseLink(raw: String, reference: LngLat?): LinkTarget? {
        val s = raw.trim().trim('<', '>', '"', '\'').trim()
        val colon = s.indexOf(':')
        if (colon <= 0) return null
        val scheme = s.substring(0, colon).lowercase()
        val rest = s.substring(colon + 1)
        return when (scheme) {
            "geo" -> geo(rest, reference)
            "google.navigation" -> googleNavigation(rest)
            "om", "mapsme", "mapswithme", "comaps" -> organicMaps(rest)
            "http", "https" -> web(s, reference)
            else -> null
        }
    }

    // ---- geo: -------------------------------------------------------------------

    private fun geo(rest0: String, reference: LngLat?): LinkTarget {
        val rest = rest0.removePrefix("//")
        val q = rest.indexOf('?')
        val pathPart = if (q >= 0) rest.substring(0, q) else rest
        val params = if (q >= 0) query(rest.substring(q + 1)) else emptyMap()
        // Coordinates before parameters (";u=", ";crs="); some apps add a label in parentheses.
        val path = UrlText.decode(pathPart, plusIsSpace = false)
        val pathLabel = labelIn(path)
        val body = path.substringBefore('(').substringBefore(';')
        val coords = body.split(',').map { it.trim() }
        val lat = coords.getOrNull(0)?.toDoubleOrNull()
        val lon = coords.getOrNull(1)?.toDoubleOrNull()
        // Four parts can only be decimal commas (geo:52,3731,4,8922); a geo: URI has at most three.
        val pathPoint = (if (lat != null && lon != null) valid(lat, lon) else null)
            ?: if (coords.size == 4) CoordinateText.parseExact(body) else null
        val near = pathPoint?.takeIf { !(it.lat == 0.0 && it.lon == 0.0) }?.let { LngLat(it.lon, it.lat) }
        val zoom = params["z"]?.toDoubleOrNull()?.takeIf { it in 0.0..23.0 }
        val rawQ = if (q >= 0) rawQuery(rest.substring(q + 1), "q") else null
        val qv = params["q"]?.trim().orEmpty()
        if (qv.isNotEmpty() && !isZero(qv)) {
            pointText(qv)?.let { (p, label) -> return LinkTarget.Point(p.lat, p.lon, label ?: pathLabel, zoom) }
            plusCode(rawQ ?: qv, near ?: reference)?.let { return it }
            return LinkTarget.Search(qv, near)
        }
        // A q left out for a stray '%' ("52.37,4.89(100% Pure)"): its coordinates still count, read
        // leniently; the text is not shown or searched, as with any badly escaped name.
        if (qv.isEmpty() && rawQ != null && "q" !in params) {
            pointText(rawQ)?.first?.takeIf { !(it.lat == 0.0 && it.lon == 0.0) }?.let { return LinkTarget.Point(it.lat, it.lon, pathLabel, zoom) }
        }
        if (near != null) return LinkTarget.Point(near.lat, near.lon, pathLabel, zoom)
        return LinkTarget.Unresolved(NO_POSITION)
    }

    /** "52.37,4.89", "52.37, 4.89 (Dam Square)", "loc:52.37,4.89", "52°22'N 4°53'E" → position and label. */
    private fun pointText(v: String): Pair<CoordinateText.LatLon, String?>? {
        val label = labelIn(v)
        val body = v.substringBefore('(').trim().removePrefix("loc:").trim()
        val p = CoordinateText.parseExact(body) ?: return null
        return p to label
    }

    private fun labelIn(v: String): String? {
        val open = v.indexOf('(')
        if (open < 0) return null
        val close = v.lastIndexOf(')')
        val text = if (close > open) v.substring(open + 1, close) else v.substring(open + 1)
        return text.trim().takeIf { it.isNotEmpty() }
    }

    private fun plusCode(v: String, reference: LngLat?): LinkTarget? {
        val m = PlusCode.TOKEN.find(v) ?: return null
        val code = m.groupValues[1]
        val label = (v.substring(0, m.range.first) + v.substring(m.range.last + 1)).trim().trim(',').trim().takeIf { it.isNotEmpty() }
        if (PlusCode.isFull(code)) {
            val a = PlusCode.decode(code) ?: return null
            return LinkTarget.Point(a.lat, a.lon, label ?: code.uppercase())
        }
        if (PlusCode.isShort(code)) {
            val ref = reference ?: return LinkTarget.Unresolved(NEEDS_REFERENCE)
            val a = PlusCode.recover(code, ref.lat, ref.lon) ?: return null
            return LinkTarget.Point(a.lat, a.lon, label ?: code.uppercase())
        }
        return null
    }

    // ---- google.navigation: -------------------------------------------------------

    private fun googleNavigation(rest0: String): LinkTarget {
        val rest = rest0.removePrefix("//").removePrefix("/").removePrefix("?")
        val params = query(rest)
        val title = params["title"]?.trim()?.takeIf { it.isNotEmpty() }
        params["ll"]?.let { v -> CoordinateText.parseExact(v)?.let { return LinkTarget.Point(it.lat, it.lon, title) } }
        val qv = params["q"]?.trim().orEmpty()
        if (qv.isNotEmpty() && !isZero(qv)) {
            pointText(qv)?.let { (p, label) -> return LinkTarget.Point(p.lat, p.lon, label ?: title) }
            return LinkTarget.Search(qv)
        }
        return LinkTarget.Unresolved(NO_POSITION)
    }

    // ---- Organic Maps / CoMaps ------------------------------------------------------

    private fun organicMaps(rest0: String): LinkTarget? {
        val rest = rest0.removePrefix("//")
        val q = rest.indexOf('?')
        if (q < 0) return null
        val params = query(rest.substring(q + 1))
        val name = params["n"]?.trim()?.takeIf { it.isNotEmpty() }
        params["ll"]?.let { v -> CoordinateText.parseExact(v)?.let { return LinkTarget.Point(it.lat, it.lon, name) } }
        params["query"]?.trim()?.takeIf { it.isNotEmpty() }?.let { return LinkTarget.Search(it) }
        return LinkTarget.Unresolved(NO_POSITION)
    }

    // ---- Web links ------------------------------------------------------------------

    private class WebUrl(val host: String, val path: String, val params: Map<String, String>, val fragment: String, val full: String)

    private fun splitUrl(s: String): WebUrl? {
        val afterScheme = s.substringAfter("://", "")
        if (afterScheme.isEmpty()) return null
        val hashAt = afterScheme.indexOf('#')
        val beforeHash = if (hashAt >= 0) afterScheme.substring(0, hashAt) else afterScheme
        val fragment = if (hashAt >= 0) afterScheme.substring(hashAt + 1) else ""
        val qAt = beforeHash.indexOf('?')
        val hostPath = if (qAt >= 0) beforeHash.substring(0, qAt) else beforeHash
        val queryText = if (qAt >= 0) beforeHash.substring(qAt + 1) else ""
        val slash = hostPath.indexOf('/')
        val hostPort = (if (slash >= 0) hostPath.substring(0, slash) else hostPath).substringAfter('@')
        val host = hostPort.substringBefore(':').lowercase().trimEnd('.')
        val path = if (slash >= 0) hostPath.substring(slash) else "/"
        return WebUrl(host, path, query(queryText), fragment, s)
    }

    private fun web(s: String, reference: LngLat?): LinkTarget? {
        val u = splitUrl(s) ?: return null
        val h = u.host
        return when {
            h == "maps.app.goo.gl" || h == "goo.gl" && u.path.startsWith("/maps") || h == "g.co" || h == "maps.google.com" && u.path.startsWith("/s/") ->
                LinkTarget.Unresolved(SHORT_LINK)
            isGoogleHost(h) && (h.startsWith("maps.") || u.path.startsWith("/maps")) -> google(u, reference)
            h == "osm.org" || h == "openstreetmap.org" || h.endsWith(".openstreetmap.org") || h == "www.osm.org" -> osm(u)
            h == "osmand.net" || h.endsWith(".osmand.net") -> osmand(u)
            h == "maps.apple.com" || h == "maps.apple" -> apple(u, reference)
            h == "waze.com" || h.endsWith(".waze.com") -> waze(u)
            h == "omaps.app" || h == "comaps.at" || h == "ge0.me" ->
                u.params["ll"]?.let { v -> CoordinateText.parseExact(v)?.let { LinkTarget.Point(it.lat, it.lon, u.params["n"]) } }
                    ?: LinkTarget.Unresolved(ORGANIC_SHORT)
            else -> null
        }
    }

    internal fun isGoogleHost(h: String): Boolean {
        val parts = h.split('.')
        val i = parts.indexOf("google")
        if (i < 0) return false
        // google.com, www.google.co.in, maps.google.nl, google.com.br: only a country suffix after "google".
        val suffix = parts.drop(i + 1)
        return suffix.size in 1..2 && suffix.all { it.length in 2..3 }
    }

    private val GOOGLE_PIN = Regex("!3d(-?\\d{1,3}(?:\\.\\d+)?)!4d(-?\\d{1,3}(?:\\.\\d+)?)")
    private val AT_VIEW = Regex("@(-?\\d{1,3}(?:\\.\\d+)?),(-?\\d{1,3}(?:\\.\\d+)?)(?:,(\\d+(?:\\.\\d+)?)z)?")

    private fun google(u: WebUrl, reference: LngLat?): LinkTarget {
        // A segment with a broken escape ("%ZZ") is not a name: it stays empty instead of becoming the place's title.
        val segments = u.path.split('/').filter { it.isNotEmpty() }.map { UrlText.decodeOrNull(it, plusIsSpace = true) ?: "" }
        val pin = GOOGLE_PIN.findAll(UrlText.decode(u.full, plusIsSpace = false)).lastOrNull()?.let { valid(it.groupValues[1].toDouble(), it.groupValues[2].toDouble()) }
        val view = AT_VIEW.find(UrlText.decode(u.path, plusIsSpace = false))
        val viewPoint = view?.let { valid(it.groupValues[1].toDouble(), it.groupValues[2].toDouble()) }
        val zoom = view?.groupValues?.getOrNull(3)?.toDoubleOrNull() ?: (u.params["zoom"] ?: u.params["z"])?.toDoubleOrNull()?.takeIf { it in 0.0..23.0 }
        // -1 on maps.google.com without a /maps prefix: the kind is then the first segment.
        val mapsAt = segments.indexOf("maps")
        val kind = segments.getOrNull(mapsAt + 1)
        val named = segments.getOrNull(mapsAt + 2)?.takeIf { !it.startsWith("@") && !it.startsWith("data=") }

        val rawQueryText = u.full.substringBefore('#').substringAfter('?', "")
        // A parameter with the place itself.
        for (key in listOf("q", "query", "destination", "daddr")) {
            val v = u.params[key]?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith("place_id:", ignoreCase = true) && !isZero(it) } ?: continue
            pointText(v)?.let { (p, label) -> return LinkTarget.Point(p.lat, p.lon, label, zoom) }
            // The undecoded value too: a raw '+' in "9F469G96+R2" is the code's, not a space.
            val near = viewPoint?.let { LngLat(it.lon, it.lat) } ?: reference
            (plusCode(v, near) ?: rawQuery(rawQueryText, key)?.let { plusCode(it, near) })?.let { return it }
            if (pin != null) return LinkTarget.Point(pin.lat, pin.lon, v, zoom)
            return LinkTarget.Search(v, viewPoint?.let { LngLat(it.lon, it.lat) })
        }
        when (kind) {
            "place" -> {
                val label = named?.let(::placeName)
                (pin ?: viewPoint)?.let { return LinkTarget.Point(it.lat, it.lon, label, zoom) }
                if (label != null) {
                    CoordinateText.parseExact(label)?.let { return LinkTarget.Point(it.lat, it.lon, null, zoom) }
                    namedPlusCode(u, mapsAt, reference)?.let { return it }
                    return LinkTarget.Search(label)
                }
            }
            "search" -> {
                val text = named?.let(::placeName)
                if (text != null) {
                    CoordinateText.parseExact(text)?.let { return LinkTarget.Point(it.lat, it.lon, null, zoom) }
                    if (pin == null) namedPlusCode(u, mapsAt, reference)?.let { return it }
                    pin?.let { return LinkTarget.Point(it.lat, it.lon, text, zoom) }
                    return LinkTarget.Search(text, viewPoint?.let { LngLat(it.lon, it.lat) })
                }
            }
            "dir" -> {
                // /maps/dir/<origin>/<destination>/@view: the last waypoint is where to go.
                val stops = segments.drop(mapsAt + 2).filter { !it.startsWith("@") && !it.startsWith("data=") && !it.startsWith("am=") }
                val last = stops.lastOrNull()?.let(::placeName)
                if (last != null) {
                    CoordinateText.parseExact(last)?.let { return LinkTarget.Point(it.lat, it.lon) }
                    return LinkTarget.Search(last)
                }
            }
        }
        pin?.let { return LinkTarget.Point(it.lat, it.lon, null, zoom) }
        for (key in listOf("ll", "center", "sll", "viewpoint")) {
            u.params[key]?.let { v -> CoordinateText.parseExact(v)?.let { return LinkTarget.Point(it.lat, it.lon, null, zoom) } }
        }
        viewPoint?.let { return LinkTarget.Point(it.lat, it.lon, null, zoom) }
        return LinkTarget.Unresolved(NO_POSITION)
    }

    private fun placeName(segment: String): String? = segment.trim().takeIf { it.isNotEmpty() }

    /**
     * A plus code as the place's name segment (`/maps/place/9F469G96%2BR2`, or with a raw '+'):
     * its position, read from the segment undecoded so the '+' is kept. Only a position counts
     * here; anything else stays a name search.
     */
    private fun namedPlusCode(u: WebUrl, mapsAt: Int, reference: LngLat?): LinkTarget.Point? {
        val raw = u.path.split('/').filter { it.isNotEmpty() }.getOrNull(mapsAt + 2) ?: return null
        val text = UrlText.decodeOrNull(raw, plusIsSpace = false) ?: return null
        return plusCode(text, reference) as? LinkTarget.Point
    }

    private val OSM_MAP = Regex("(?:^|&)map=(\\d+(?:\\.\\d+)?)/(-?\\d{1,3}(?:\\.\\d+)?)/(-?\\d{1,3}(?:\\.\\d+)?)")

    private fun osm(u: WebUrl): LinkTarget {
        val segments = u.path.split('/').filter { it.isNotEmpty() }
        if (segments.firstOrNull() == "go" && segments.size >= 2) {
            val v = OsmShortLink.decode(segments[1]) ?: return LinkTarget.Unresolved(NO_POSITION)
            return LinkTarget.Point(v.lat, v.lon, null, v.zoom.toDouble())
        }
        val zoomFromHash = OSM_MAP.find(u.fragment)
        val mlat = u.params["mlat"]?.toDoubleOrNull()
        val mlon = u.params["mlon"]?.toDoubleOrNull()
        if (mlat != null && mlon != null) {
            valid(mlat, mlon)?.let { return LinkTarget.Point(it.lat, it.lon, null, zoomFromHash?.groupValues?.get(1)?.toDoubleOrNull()) }
        }
        when (segments.firstOrNull()) {
            "node", "way", "relation", "changeset", "note" -> return LinkTarget.Unresolved(OSM_OBJECT)
            "search" -> u.params["query"]?.trim()?.takeIf { it.isNotEmpty() }?.let { q ->
                CoordinateText.parseExact(q)?.let { return LinkTarget.Point(it.lat, it.lon) }
                return LinkTarget.Search(q)
            }
            "directions" -> u.params["route"]?.let { r ->
                // route=lat,lon;lat,lon: the last point is the destination.
                r.split(';').lastOrNull { it.isNotBlank() }?.let { last ->
                    CoordinateText.parseExact(last)?.let { return LinkTarget.Point(it.lat, it.lon) }
                }
            }
        }
        val lat = u.params["lat"]?.toDoubleOrNull()
        val lon = u.params["lon"]?.toDoubleOrNull()
        if (lat != null && lon != null) valid(lat, lon)?.let { return LinkTarget.Point(it.lat, it.lon) }
        zoomFromHash?.let { m ->
            valid(m.groupValues[2].toDouble(), m.groupValues[3].toDouble())?.let { return LinkTarget.Point(it.lat, it.lon, null, m.groupValues[1].toDoubleOrNull()) }
        }
        return LinkTarget.Unresolved(NO_POSITION)
    }

    private val SLASH_VIEW = Regex("^(\\d+(?:\\.\\d+)?)/(-?\\d{1,3}(?:\\.\\d+)?)/(-?\\d{1,3}(?:\\.\\d+)?)")

    private fun osmand(u: WebUrl): LinkTarget {
        val name = u.params["name"]?.trim()?.takeIf { it.isNotEmpty() }
        val hash = SLASH_VIEW.find(u.fragment)
        val zoom = u.params["z"]?.toDoubleOrNull() ?: hash?.groupValues?.get(1)?.toDoubleOrNull()
        u.params["pin"]?.let { v -> CoordinateText.parseExact(v)?.let { return LinkTarget.Point(it.lat, it.lon, name, zoom) } }
        val lat = u.params["lat"]?.toDoubleOrNull()
        val lon = u.params["lon"]?.toDoubleOrNull()
        if (lat != null && lon != null) valid(lat, lon)?.let { return LinkTarget.Point(it.lat, it.lon, name, zoom) }
        hash?.let { m -> valid(m.groupValues[2].toDouble(), m.groupValues[3].toDouble())?.let { return LinkTarget.Point(it.lat, it.lon, name, zoom) } }
        return LinkTarget.Unresolved(NO_POSITION)
    }

    private fun apple(u: WebUrl, reference: LngLat?): LinkTarget {
        val label = u.params["q"]?.trim()?.takeIf { it.isNotEmpty() }
        for (key in listOf("daddr", "ll", "sll", "coordinate", "center")) {
            u.params[key]?.let { v -> CoordinateText.parseExact(v)?.let { return LinkTarget.Point(it.lat, it.lon, label?.takeIf { l -> CoordinateText.parseExact(l) == null }) } }
        }
        u.params["daddr"]?.trim()?.takeIf { it.isNotEmpty() }?.let { return LinkTarget.Search(it) }
        val address = u.params["address"]?.trim()?.takeIf { it.isNotEmpty() }
        if (label != null) {
            CoordinateText.parseExact(label)?.let { return LinkTarget.Point(it.lat, it.lon) }
            plusCode(label, reference)?.let { return it }
            return LinkTarget.Search(label)
        }
        if (address != null) return LinkTarget.Search(address)
        return LinkTarget.Unresolved(NO_POSITION)
    }

    private fun waze(u: WebUrl): LinkTarget {
        // waze.com/ul/h<geohash>: the position is in the link.
        val segments = u.path.split('/').filter { it.isNotEmpty() }
        if (segments.size >= 2 && segments[0] == "ul" && segments[1].length > 1 && segments[1][0] == 'h') {
            Geohash.decode(segments[1].substring(1))?.let { return LinkTarget.Point(it.lat, it.lon) }
        }
        u.params["ll"]?.let { v -> CoordinateText.parseExact(v)?.let { return LinkTarget.Point(it.lat, it.lon) } }
        u.params["q"]?.trim()?.takeIf { it.isNotEmpty() }?.let { return LinkTarget.Search(it) }
        return LinkTarget.Unresolved(NO_POSITION)
    }

    // ---- Helpers ---------------------------------------------------------------------

    private fun valid(lat: Double, lon: Double): CoordinateText.LatLon? =
        if (lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0) CoordinateText.LatLon(lat, lon) else null

    /** Query parameters, decoded (`+` is a space); the first value of a key wins; keys are lower-cased. */
    internal fun query(q: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (pair in q.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            val k = UrlText.decode(if (eq >= 0) pair.substring(0, eq) else pair, plusIsSpace = true).trim().lowercase()
            // A value with a broken escape or broken UTF-8 ("%E0%A5") is left out, so it is never searched for or shown as a name.
            val v = if (eq >= 0) UrlText.decodeOrNull(pair.substring(eq + 1), plusIsSpace = true) ?: continue else ""
            if (k.isNotEmpty() && k !in out) out[k] = v
        }
        return out
    }

    /** The undecoded value of [key] (a '+' in a plus code survives). */
    private fun rawQuery(q: String, key: String): String? {
        for (pair in q.split('&')) {
            val eq = pair.indexOf('=')
            if (eq > 0 && pair.substring(0, eq).equals(key, ignoreCase = true)) {
                return UrlText.decode(pair.substring(eq + 1).replace("+", "%2B"), plusIsSpace = false)
            }
        }
        return null
    }
}

/** Lenient percent-decoding: a malformed escape is kept as typed instead of failing. */
object UrlText {
    fun decode(s: String, plusIsSpace: Boolean): String {
        if (s.indexOf('%') < 0 && (!plusIsSpace || s.indexOf('+') < 0)) return s
        val bytes = java.io.ByteArrayOutputStream(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '%' && i + 2 < s.length && hex(s[i + 1]) >= 0 && hex(s[i + 2]) >= 0 -> {
                    bytes.write(hex(s[i + 1]) * 16 + hex(s[i + 2]))
                    i += 3
                    continue
                }
                c == '+' && plusIsSpace -> bytes.write(' '.code)
                // An emoji or other character outside the BMP is two chars: encode them together,
                // as one code point (each half alone is an unpaired surrogate and becomes "?").
                Character.isHighSurrogate(c) && i + 1 < s.length && Character.isLowSurrogate(s[i + 1]) -> {
                    bytes.write(s.substring(i, i + 2).toByteArray(Charsets.UTF_8))
                    i += 2
                    continue
                }
                else -> bytes.write(c.toString().toByteArray(Charsets.UTF_8))
            }
            i++
        }
        return bytes.toString("UTF-8")
    }

    /**
     * [decode], or null when [s] is not cleanly encoded: a `%` not followed by two hex digits, or
     * escapes that are not valid UTF-8 (they would decode to the replacement character). For names.
     */
    fun decodeOrNull(s: String, plusIsSpace: Boolean): String? {
        var i = s.indexOf('%')
        while (i >= 0) {
            if (i + 2 >= s.length || hex(s[i + 1]) < 0 || hex(s[i + 2]) < 0) return null
            i = s.indexOf('%', i + 3)
        }
        val out = decode(s, plusIsSpace)
        return if (out.count { it == '\uFFFD' } > s.count { it == '\uFFFD' }) null else out
    }

    private fun hex(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }
}
