package org.orbitmaps.app.nav

import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.features.SpeedBreakers

/**
 * "Speed breaker ahead" on a trip: the small sign while a group of bumps is within [RANGE_M] (and
 * while driving through it), and the spoken warning at most once per group. Fed once per fix with
 * the route's groups ([org.orbitmaps.app.features.RoadFeatures.Matched.bumps], matched once per
 * route), the speed and the Settings switch.
 *
 * Said only while the car moves faster than [MIN_SPEED_KMH] (crawling in traffic, the driver sees
 * the bump and a voice is noise) and only while the first bump is still [MIN_SAY_M] or more ahead
 * (later, the words would end after the bump). Like the railway crossing's ([RailCrossingWatch]),
 * a group is known by its pack rows: after a reroute a group with a bump already announced is not
 * said again. The warning is a [SoundSource.SPEED_BREAKER] alert, so Alerts only says it and Mute
 * does not. With the setting off there is neither sign nor voice. Pure.
 */
class SpeedBreakerWatch {
    /** The sign, or null for none; [say] on the fix it should be said. */
    data class Update(val sign: Sign?, val say: Boolean) {
        companion object {
            val NONE = Update(null, false)
        }
    }

    /** What the sign shows: metres to the first bump (0 while among the bumps) and whether there are several. */
    data class Sign(val distanceM: Double, val several: Boolean)

    private val said = HashSet<RoadFeature>()

    /** A new trip: every group may be said again. A reroute of the same trip keeps what was said. */
    fun reset() = said.clear()

    /**
     * [clusters] sorted along the route, [travelled] the car's metres along it, [speedMps] its
     * speed; [enabled] is Settings' "Speed breaker warnings".
     */
    fun update(clusters: List<SpeedBreakers.Cluster>, travelled: Double, speedMps: Double, enabled: Boolean): Update {
        if (!enabled) return Update.NONE
        val next = clusters.firstOrNull { it.end > travelled } ?: return Update.NONE
        val d = (next.start - travelled).coerceAtLeast(0.0)
        if (d > RANGE_M) return Update.NONE
        val say = d >= MIN_SAY_M && speedMps * 3.6 > MIN_SPEED_KMH && next.rows.none { it.feature in said }
        if (say) next.rows.forEach { said.add(it.feature) }
        return Update(Sign(d, next.several), say)
    }

    companion object {
        /**
         * The warning is said and the sign shown from this far ahead. Slowing from city speed to
         * a bump's 10-15 km/h at a comfortable 2.5 m/s²: from 50 km/h that is about 35 m of
         * braking plus 20 m of reaction and 20 m while the words are said, so 75 m; from 80 km/h
         * on an arterial road about 95 + 35 + 35 = 165 m. 200 m covers both with a fix to spare
         * (one fix a second moves the trigger up to 22 m at 80 km/h), and at 40 km/h it is still
         * only 18 s ahead, close enough to belong to the bump. The sign counts down the rest.
         */
        const val RANGE_M = 200.0

        /** Not said closer than this: the words would end at or after the bump. */
        const val MIN_SAY_M = 30.0

        /** Said only above this speed (km/h). */
        const val MIN_SPEED_KMH = 15.0

        /** What is said for one bump, and for several close together. */
        const val SPOKEN_ONE = "Speed breaker ahead"
        const val SPOKEN_SEVERAL = "Speed breakers ahead"

        fun spoken(sign: Sign): String = if (sign.several) SPOKEN_SEVERAL else SPOKEN_ONE
    }
}
