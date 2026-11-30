package org.orbitmaps.app.nav

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * How big the driving car sprite is drawn on the map, in dp, so it sits on the
 * road at its real-world footprint instead of a fixed screen size. The 3D
 * buildings and roads scale with the map zoom; a fixed-dp car therefore dwarfs
 * the buildings when zoomed in and looks lost when zoomed out. This sizes the
 * sprite from the car's true length (~4.5 m) and the map's ground resolution,
 * so it stays proportional at every zoom and is never bigger than the buildings.
 *
 * Pure (no Android, no map), so the sizing is unit-tested ([CarScaleTest]).
 *
 * Web-Mercator ground resolution: MapLibre draws the world in 512-dp tiles, so
 * one logical pixel is one dp and the metres covered by a dp at [lat]/[zoom] is
 * `circumference·cos(lat) / (512·2^zoom)`. (The 256-tile form
 * `156543.03·cos(lat)/2^zoom`, used by [org.orbitmaps.app.map.GestureClassifier],
 * is exactly twice this.)
 *
 * The car is drawn from a square sprite whose art is about 0.78 of the canvas
 * along the car's length ([SPRITE_SPAN_OVER_CAR] is the reciprocal), and the
 * per-pitch sprites already bake in the tilted-view foreshortening, so the on
 * road length reads true at the follow pitch without a separate tilt term.
 *
 * The size rests at [MIN_DP] when zoomed out (a clean, readable puck where
 * individual buildings are not drawn anyway) and grows with the map once a
 * true-scale car is larger than that — which is exactly where the old fixed
 * car used to dwarf the buildings. [MAX_DP] stops a stray zoom from exploding
 * it. The zoom is quantised to [ZOOM_STEP] so the size changes only a few
 * times across a zoom range, never per camera frame (docs/battery.md).
 */
object CarScale {
    /** A real car is about this long; the sprite art is sized to match it on the road. */
    const val CAR_LENGTH_M = 4.5

    /** Sprite canvas length ÷ the car art inside it (the art is ~0.78 of the square). */
    const val SPRITE_SPAN_OVER_CAR = 1.28

    /**
     * The resting puck size while driving. At the usual follow zooms (~15–18) a
     * true-scale 4.5 m car is only a few dp, so the car sits at this floor — a
     * clean, readable puck like Google/Amap keep, not a speck. (Raised from an
     * earlier 28, which read as too small on the road.)
     */
    const val MIN_DP = 52

    /**
     * Never larger than this. Once zoomed far in, the true-scale car reaches
     * this and stops here — close to a real car among the now-large buildings,
     * so it never dwarfs them (the old fixed car's bug) nor balloons.
     */
    const val MAX_DP = 64

    /** The zoom is rounded to this step before sizing, so the size changes rarely. */
    const val ZOOM_STEP = 0.5

    /** Earth's circumference in metres (WGS84 equator), for the ground resolution. */
    private const val EARTH_CIRCUMFERENCE_M = 40_075_016.686

    /** MapLibre's logical tile size in dp. */
    private const val TILE_DP = 512.0

    /** Ground metres per on-screen dp at [lat]°/[zoom] (Web-Mercator, 512-dp tiles). */
    fun metersPerDp(lat: Double, zoom: Double): Double =
        EARTH_CIRCUMFERENCE_M * cos(lat * PI / 180.0) / (TILE_DP * 2.0.pow(zoom))

    /** The sprite's side in dp at [lat]/[zoom] before quantising or clamping. */
    fun rawSpriteDp(lat: Double, zoom: Double): Double {
        val mpd = metersPerDp(lat, zoom)
        if (mpd <= 0.0) return MAX_DP.toDouble()
        return CAR_LENGTH_M * SPRITE_SPAN_OVER_CAR / mpd
    }

    /**
     * The sprite's side in dp for the car to sit at true scale on the road:
     * [zoom] rounded to [ZOOM_STEP], clamped to [[MIN_DP], [MAX_DP]].
     */
    fun spriteDp(zoom: Double, lat: Double): Int {
        val stepped = (zoom / ZOOM_STEP).roundToInt() * ZOOM_STEP
        return rawSpriteDp(lat, stepped).roundToInt().coerceIn(MIN_DP, MAX_DP)
    }
}
