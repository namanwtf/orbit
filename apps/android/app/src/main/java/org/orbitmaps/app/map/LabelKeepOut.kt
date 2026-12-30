package org.orbitmaps.app.map

import org.orbitmaps.app.geo.LngLat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin

/**
 * Screen areas the map's own names (street, place and POI labels, the style's icons) keep off while
 * the drive camera follows: the car with its compass ring, which the drive screen draws over the map
 * at the camera's focal point (ui/CompassRing), and the drive screen's floating panels and buttons.
 * MapLibre sees neither, so they are told to it as invisible boxes: symbols of the [LAYER] layer in the
 * position puck's source ([OrbitStyle.PUCK]), all at the car's point on the map, each moved by a screen
 * offset (icon-offset, viewport-aligned) onto its area.
 *
 * The layer sits above every label layer, so the label engine places these first; they always place
 * (icon-allow-overlap) and do take part in collisions (icon-ignore-placement off), so a name that
 * would touch one is put elsewhere along its road, or left out while it would be covered. The app's
 * route arrows, lanes, stops and pins ignore placement and are drawn as before.
 *
 * While following, the car stays on the focal point and the panels stay where they are on screen, so
 * the offsets hold however the camera moves, turns or tilts: the boxes are written with the puck's
 * data once per GPS fix at most (not at all while the car stands), never per frame. Between two fixes
 * the car is drawn away from the point they were written for, by up to one fix's travel and a
 * quarter (the navigation camera runs on ahead of the fix, nav/FollowGlide) or one fix's travel
 * behind (the free drive camera eases up to it): the ring's box is stretched along that travel
 * ([travel], [swept]), about 20 dp at motorway speed. MapLibre keeps a box at the size given here
 * where it is drawn at the padded viewport's centre, which is exactly the car's spot (FollowFocus).
 */
object LabelKeepOut {
    /** The puck-source feature property value ([OrbitStyle.PUCK_KIND]) of a keep-out box. */
    const val KIND = "keep-out"

    /** The layer of invisible boxes. */
    const val LAYER = "orbit-keep-out"

    /** Feature properties: the box's image, its size (icon-size) and its offset from the car (icon-offset). */
    const val IMAGE_PROP = "img"
    const val SIZE_PROP = "s"
    const val OFFSET_PROP = "o"

    /** Feature property: which of [At.boxes] the symbol covers (0, the first: the car's ring), so its placed extent can be read back. */
    const val BOX_PROP = "b"

    /** The boxes' short side in their images (dp): small, transparent images; icon-size scales them up. */
    const val UNIT_DP = 8

    /** Long side to short side of the images, each way: a box is covered by one or two of them. */
    val ASPECTS = listOf(1, 2, 4, 8)

    /** Clear space round the compass ring (dp each side): the same square the e2e labels check keeps clear when flat (DriveLabelInk.RING_HALF_DP). */
    const val MARGIN_DP = 10.0

    /** Clear space round a panel (dp each side), so a name never touches its edge. */
    const val PANEL_MARGIN_DP = 4.0

    /**
     * The ring lies on the tilted map (rotationX = pitch), seen in perspective: its near half grows
     * a little as it leans back. Share of the ring's side added per unit of sin(pitch).
     */
    const val PERSPECTIVE_GROWTH = 0.1

    /** Heights are rounded up to this many dp, so a slight tilt rewrites nothing. */
    const val STEP_DP = 10.0

    /** The ring's box is stretched by at most this much each way ([swept]): a wild speed never blanks the map. */
    const val MAX_TRAVEL_DP = 150.0

    /** MapLibre's tile side in dp, and the Earth's circumference (m): the ground scale at a zoom. */
    private const val TILE_DP = 512.0
    private const val EARTH_M = 40_075_016.686

    /** A box in dp, relative to the car's point on screen: [x], [y] its top-left corner (x right, y down). */
    data class Box(val x: Double, val y: Double, val w: Double, val h: Double) {
        val right: Double get() = x + w
        val bottom: Double get() = y + h
    }

    /** One keep-out symbol: image [image] at icon-size [size], its centre [dx], [dy] dp from the car's point. */
    data class Tile(val image: String, val size: Double, val dx: Double, val dy: Double)

    /** What to keep labels off: the car's point on the map, and the boxes round it. */
    data class At(val position: LngLat, val boxes: List<Box>)

    /** The image of a box [wide] by [tall] units ([UNIT_DP]). */
    fun imageName(wide: Int, tall: Int): String = "$LAYER-${wide}x$tall"

    /** Every image the style is given, as units wide by tall: 1:1, then the wide and the tall ones. */
    val IMAGES: List<Pair<Int, Int>> = ASPECTS.map { it to 1 } + ASPECTS.drop(1).map { 1 to it }

    /**
     * The compass ring round the car ([ringDp] across, flat) as drawn on a map tilted [pitchDeg]:
     * as wide as the ring, as tall as its foreshortened, slightly perspective-grown footprint, with
     * [MARGIN_DP] round it. Flat it is the ring's square; at the drive's 45° it is as wide but shorter.
     */
    fun ring(pitchDeg: Double, ringDp: Double): Box {
        val p = Math.toRadians(pitchDeg.coerceIn(0.0, 85.0))
        val w = ringDp + 2 * MARGIN_DP
        val h = ceil((ringDp * min(1.0, cos(p) + PERSPECTIVE_GROWTH * sin(p)) + 2 * MARGIN_DP) / STEP_DP - 1e-9) * STEP_DP
        return Box(-w / 2, -h / 2, w, h)
    }

    /**
     * How far the car is drawn from the point the boxes were written for, [aheadS] seconds of travel
     * later (negative: still on its way to it) at [speedMps] along [courseDeg], on a map turned to
     * [cameraBearingDeg], tilted [pitchDeg], at [zoom] and latitude [latDeg]: dp on screen, x right
     * and y down. Near the focal point a ground length along the view looks cos(pitch) as long.
     */
    fun travel(
        speedMps: Double,
        aheadS: Double,
        courseDeg: Double,
        cameraBearingDeg: Double,
        pitchDeg: Double,
        zoom: Double,
        latDeg: Double,
    ): DoubleArray {
        val m = speedMps.coerceAtLeast(0.0) * aheadS
        if (m == 0.0 || !m.isFinite() || !zoom.isFinite()) return doubleArrayOf(0.0, 0.0)
        val dpPerM = TILE_DP * 2.0.pow(zoom) / (EARTH_M * max(0.01, cos(Math.toRadians(latDeg))))
        val turn = Math.toRadians(courseDeg - cameraBearingDeg)
        val tilt = cos(Math.toRadians(pitchDeg.coerceIn(0.0, 85.0)))
        return doubleArrayOf(m * dpPerM * sin(turn), -m * dpPerM * cos(turn) * tilt)
    }

    /**
     * [b] stretched to cover itself moved by [dx], [dy] dp too (the car's travel between two fixes),
     * each rounded out to [STEP_DP] and at most [MAX_TRAVEL_DP]: heading-up, the travel is straight
     * up the screen and the box grows by just that.
     */
    fun swept(b: Box, dx: Double, dy: Double): Box {
        fun out(v: Double): Double =
            if (!v.isFinite()) 0.0 else sign(v) * min(MAX_TRAVEL_DP, ceil(abs(v) / STEP_DP - 1e-9) * STEP_DP)
        val sx = out(dx)
        val sy = out(dy)
        return Box(b.x + min(0.0, sx), b.y + min(0.0, sy), b.w + abs(sx), b.h + abs(sy))
    }

    /** A panel at [x], [y] (top-left), [w] × [h] dp relative to the car's point, with [PANEL_MARGIN_DP] round it. */
    fun panel(x: Double, y: Double, w: Double, h: Double): Box =
        Box(x - PANEL_MARGIN_DP, y - PANEL_MARGIN_DP, w + 2 * PANEL_MARGIN_DP, h + 2 * PANEL_MARGIN_DP)

    /**
     * The symbols covering [b]: of the longest image ([ASPECTS]) that fits its shape, scaled to its
     * short side, as many as its length needs, spread evenly from end to end (two overlap where the
     * length is no multiple). A box under 1 dp either way needs none.
     */
    fun tiles(b: Box): List<Tile> {
        if (b.w < 1.0 || b.h < 1.0) return emptyList()
        val wide = b.w >= b.h
        val short = min(b.w, b.h)
        val long = max(b.w, b.h)
        val aspect = ASPECTS.last { it <= long / short + 1e-9 }
        val tileLong = short * aspect
        val n = maxOf(1, ceil(long / tileLong - 1e-9).toInt())
        val step = if (n == 1) 0.0 else (long - tileLong) / (n - 1)
        val image = if (wide) imageName(aspect, 1) else imageName(1, aspect)
        val size = short / UNIT_DP
        val cx = b.x + b.w / 2
        val cy = b.y + b.h / 2
        return (0 until n).map { i ->
            val along = (if (wide) b.x else b.y) + tileLong / 2 + i * step
            if (wide) Tile(image, size, along, cy) else Tile(image, size, cx, along)
        }
    }

    /** The GeoJSON features of [at]'s boxes; none without boxes. */
    fun features(at: At?): List<String> {
        if (at == null) return emptyList()
        val coord = String.format(Locale.ROOT, "[%.6f,%.6f]", at.position.lon, at.position.lat)
        return at.boxes.flatMapIndexed { box, b -> tiles(b).map { box to it } }.map { (box, t) ->
            // icon-offset is in the image's units, times icon-size.
            String.format(
                Locale.ROOT,
                """{"type":"Feature","properties":{"${OrbitStyle.PUCK_KIND}":"$KIND","$BOX_PROP":%d,"$IMAGE_PROP":"%s","$SIZE_PROP":%.3f,"$OFFSET_PROP":[%.3f,%.3f]},"geometry":{"type":"Point","coordinates":%s}}""",
                box, t.image, t.size, t.dx / t.size, t.dy / t.size, coord,
            )
        }
    }
}
