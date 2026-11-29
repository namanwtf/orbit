package org.orbitmaps.app.search.categories

/** Eight compass points for "350 m NE" next to a nearby place. */
object Compass {
    private val SHORT = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
    private val SPOKEN = arrayOf("north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west")

    private fun sector(deg: Double): Int {
        if (!deg.isFinite()) return 0
        val d = ((deg % 360) + 360) % 360
        return ((d + 22.5) / 45).toInt() % 8
    }

    /** "NE" for 40°. */
    fun point(deg: Double): String = SHORT[sector(deg)]

    /** "north-east" for 40° (screen readers). */
    fun spoken(deg: Double): String = SPOKEN[sector(deg)]
}
