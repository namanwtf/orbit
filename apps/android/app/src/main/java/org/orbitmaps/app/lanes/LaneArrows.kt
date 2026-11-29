package org.orbitmaps.app.lanes

/**
 * The road-surface arrows Orbit paints on lanes, as plain geometry in a box
 * [W] wide and [H] long (y grows towards the driver, the tip at the top):
 * a stroked centre line and a filled head per arrow. MapLibre gets them as
 * bitmaps drawn from this geometry (map/LaneLayers), the JVM preview draws
 * the same paths. Every arrow starts at the same base point, so the arrows of
 * a lane marked "left;through" overlap into one combined marking.
 */
enum class LaneArrow(val id: String) {
    THROUGH("through"),
    LEFT("left"),
    RIGHT("right"),
    SLIGHT_LEFT("slight-left"),
    SLIGHT_RIGHT("slight-right"),
    SHARP_LEFT("sharp-left"),
    SHARP_RIGHT("sharp-right"),

    /** A U-turn that curls to the left (right-hand traffic). */
    UTURN_LEFT("uturn-left"),

    /** A U-turn that curls to the right (left-hand traffic). */
    UTURN_RIGHT("uturn-right"),
    MERGE_LEFT("merge-left"),
    MERGE_RIGHT("merge-right"),
    ;

    val sprite: String get() = "orbit-lane-$id"

    /** The stroked centre line, then the head as a filled triangle (tip first). */
    class Shape(val stroke: List<Pair<Double, Double>>, val head: List<Pair<Double, Double>>)

    val shape: Shape get() = shapes.getValue(this)

    companion object {
        const val W = 1.0
        const val H = 3.0

        /** Centre-line width, in box units. */
        const val STROKE = 0.2

        /**
         * The arrow for one OSRM/OSM lane indication ("slight left", "through",
         * "uturn", "merge_to_left"…), or null for an unmarked lane. U-turns curl
         * towards the middle of the road: left in right-hand traffic.
         */
        fun of(indication: String, leftHandTraffic: Boolean): LaneArrow? = when (indication.trim().lowercase().replace('_', ' ')) {
            "straight", "through" -> THROUGH
            "left" -> LEFT
            "right" -> RIGHT
            "slight left" -> SLIGHT_LEFT
            "slight right" -> SLIGHT_RIGHT
            "sharp left" -> SHARP_LEFT
            "sharp right" -> SHARP_RIGHT
            "uturn", "reverse" -> if (leftHandTraffic) UTURN_RIGHT else UTURN_LEFT
            "merge to left" -> MERGE_LEFT
            "merge to right" -> MERGE_RIGHT
            else -> null
        }

        private const val BASE_X = 0.5
        private const val BASE_Y = 2.95

        private fun head(tipX: Double, tipY: Double, dirX: Double, dirY: Double, len: Double = 0.55, half: Double = 0.3): List<Pair<Double, Double>> {
            val n = kotlin.math.hypot(dirX, dirY)
            val ux = dirX / n
            val uy = dirY / n
            val bx = tipX - ux * len
            val by = tipY - uy * len
            // Perpendicular to the direction.
            return listOf(tipX to tipY, (bx - uy * half) to (by + ux * half), (bx + uy * half) to (by - ux * half))
        }

        /** The stroke ends where the head's base starts, so the tip stays sharp. */
        private fun arrow(points: List<Pair<Double, Double>>, tip: Pair<Double, Double>, len: Double = 0.55, half: Double = 0.3): Shape {
            val (lx, ly) = points.last()
            val h = head(tip.first, tip.second, tip.first - lx, tip.second - ly, len, half)
            return Shape(points, h)
        }

        private fun mirror(s: Shape): Shape = Shape(s.stroke.map { (x, y) -> (W - x) to y }, s.head.map { (x, y) -> (W - x) to y })

        private val left = arrow(listOf(BASE_X to BASE_Y, BASE_X to 1.45, 0.46 to 1.22, 0.36 to 1.12, 0.3 to 1.1), 0.02 to 1.1, len = 0.32, half = 0.26)
        private val slightLeft = arrow(listOf(BASE_X to BASE_Y, BASE_X to 1.75, 0.3 to 1.05), 0.14 to 0.58, len = 0.5, half = 0.26)
        private val sharpLeft = arrow(listOf(BASE_X to BASE_Y, BASE_X to 1.2, 0.36 to 1.36), 0.12 to 1.62, len = 0.36, half = 0.24)
        private val uturnLeft = arrow(
            listOf(0.62 to BASE_Y, 0.62 to 0.95, 0.6 to 0.72, 0.52 to 0.6, 0.4 to 0.56, 0.3 to 0.6, 0.24 to 0.72, 0.22 to 0.95, 0.22 to 1.35),
            0.22 to 1.85,
            len = 0.5,
            half = 0.2,
        )
        private val mergeLeft = arrow(listOf(0.78 to BASE_Y, 0.78 to 2.3, 0.32 to 1.0), 0.18 to 0.6, len = 0.48, half = 0.26)

        private val shapes: Map<LaneArrow, Shape> = mapOf(
            THROUGH to arrow(listOf(BASE_X to BASE_Y, BASE_X to 0.62), BASE_X to 0.05),
            LEFT to left,
            RIGHT to mirror(left),
            SLIGHT_LEFT to slightLeft,
            SLIGHT_RIGHT to mirror(slightLeft),
            SHARP_LEFT to sharpLeft,
            SHARP_RIGHT to mirror(sharpLeft),
            UTURN_LEFT to uturnLeft,
            UTURN_RIGHT to mirror(uturnLeft),
            MERGE_LEFT to mergeLeft,
            MERGE_RIGHT to mirror(mergeLeft),
        )
    }
}
