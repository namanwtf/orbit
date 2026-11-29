package org.orbitmaps.app.lanes

import org.json.JSONObject
import org.orbitmaps.app.geo.LngLat
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos

/**
 * [LaneShapes] as one GeoJSON FeatureCollection for the lane source
 * (map/LaneLayers). Every feature has a kind `k`:
 *
 *  - `lane` (polygon; `fill`: rec / valid / other / closed / plain),
 *  - `line` (line; `edge` true for the solid carriageway edges),
 *  - `arrow` (point; `icon` sprite, `rot` bearing, `hl` 1 when highlighted,
 *    `s16` icon size at zoom 16),
 *  - `cross` (point; the red ✕, `rot`, `s16`),
 *  - `sign` (point; `text`, `bg` sprite, `fg` text colour, `em` 1 for the
 *    route's sign, `side` -1/0/1).
 *
 * Lanes and lines carry `u` true when they are drawn under the route line
 * (lane count only). Sizes on the road are metres: `s16` is the icon size at
 * zoom 16 at the maneuver's latitude, and the layers scale it by 2 per zoom
 * level (exponential base 2), so the arrows keep their size on the road at
 * every zoom.
 */
object LaneGeoJson {
    const val EMPTY = """{"type":"FeatureCollection","features":[]}"""

    /** Sprite height of an arrow in dp (the bitmap is this many dp tall at icon-size 1). */
    const val ARROW_SPRITE_DP = 96.0
    const val CROSS_SPRITE_DP = 32.0

    /** Metres per logical pixel at zoom [z] and latitude [lat] (MapLibre's 512-px world at zoom 0). */
    fun metresPerPixel(z: Double, lat: Double): Double = 40_075_016.686 * cos(lat * PI / 180) / (512.0 * Math.pow(2.0, z))

    /** icon-size at zoom 16 that makes a [spriteDp]-tall sprite [metres] long on the road. */
    fun iconSize16(metres: Double, lat: Double, spriteDp: Double): Double = metres / metresPerPixel(16.0, lat) / spriteDp

    fun of(shapes: LaneShapes?): String {
        if (shapes == null || shapes.isEmpty) return EMPTY
        val f = ArrayList<String>()
        val u = shapes.under
        for (p in shapes.lanes) {
            f.add(feature("""{"k":"lane","fill":"${p.fill.id}","lane":${p.lane},"u":$u}""", polygon(p.ring)))
        }
        for (l in shapes.lines) {
            f.add(feature("""{"k":"line","edge":${l.edge},"u":$u}""", line(l.points)))
        }
        for (a in shapes.arrows) {
            val s = iconSize16(a.length, a.position.lat, ARROW_SPRITE_DP)
            f.add(feature("""{"k":"arrow","icon":"${a.arrow.sprite}","rot":${num(a.bearing)},"hl":${if (a.highlighted) 1 else 0},"s16":${num(s, 5)},"lane":${a.lane}}""", point(a.position)))
        }
        for (c in shapes.crosses) {
            val s = iconSize16(c.size, c.position.lat, CROSS_SPRITE_DP)
            f.add(feature("""{"k":"cross","rot":${num(c.bearing)},"s16":${num(s, 5)},"lane":${c.lane}}""", point(c.position)))
        }
        for (s in shapes.signs) {
            val props = JSONObject()
                .put("k", "sign")
                .put("text", s.text.text)
                .put("bg", LaneGeometry.signSprite(s.text.style))
                .put("fg", LaneGeometry.css(s.text.style.text))
                .put("em", if (s.emphasised) 1 else 0)
                .put("side", s.side)
            f.add(feature(props.toString(), point(s.position)))
        }
        return """{"type":"FeatureCollection","features":[${f.joinToString(",")}]}"""
    }

    private fun num(v: Double, decimals: Int = 1) = String.format(Locale.ROOT, "%.${decimals}f", v)

    private fun coord(p: LngLat) = String.format(Locale.ROOT, "[%.7f,%.7f]", p.lon, p.lat)

    private fun feature(props: String, geometry: String) = """{"type":"Feature","properties":$props,"geometry":$geometry}"""

    private fun point(p: LngLat) = """{"type":"Point","coordinates":${coord(p)}}"""

    private fun line(pts: List<LngLat>) = """{"type":"LineString","coordinates":[${pts.joinToString(",") { coord(it) }}]}"""

    private fun polygon(ring: List<LngLat>) = """{"type":"Polygon","coordinates":[[${ring.joinToString(",") { coord(it) }}]]}"""
}
