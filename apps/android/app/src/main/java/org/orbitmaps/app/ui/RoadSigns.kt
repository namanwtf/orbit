package org.orbitmaps.app.ui

import java.util.Locale

/** How the posted speed limit is drawn. */
enum class SpeedSignStyle {
    /** White disc with a red ring (Vienna Convention): most of the world, mph or km/h. */
    ROUND,
    /** White rectangle "SPEED LIMIT" (US MUTCD R2-1), US and its territories. */
    US,
    /** White rectangle "MAXIMUM" (Canada). */
    CANADA,
}

/**
 * Country-dependent road-sign conventions, keyed by ISO 3166-1 alpha-2 code,
 * never by a latitude/longitude box.
 */
object RoadSigns {
    private val US_STYLE = setOf("US", "PR", "GU", "VI", "AS", "MP", "UM")

    fun speedSign(country: String?): SpeedSignStyle = when (country?.uppercase(Locale.ROOT)) {
        in US_STYLE -> SpeedSignStyle.US
        "CA" -> SpeedSignStyle.CANADA
        else -> SpeedSignStyle.ROUND
    }

    /**
     * The country whose signs to draw, most specific first: [packCountry], the
     * country at the user's position (the installed region pack's declared
     * country, else the built-in country table); then the mobile network the phone is registered on (where it
     * physically is, also when roaming); the SIM; the device locale. All read
     * on the phone, nothing is sent anywhere. Null when none is a valid code.
     */
    fun signCountry(packCountry: String?, networkCountry: String?, simCountry: String?, localeCountry: String?): String? =
        pickCountry(packCountry, networkCountry, simCountry, localeCountry)

    /** The first usable ISO 3166-1 alpha-2 code among [candidates]. Null when none is a two-letter code. */
    fun pickCountry(vararg candidates: String?): String? = candidates
        .asSequence()
        .mapNotNull { it?.trim()?.uppercase(Locale.ROOT) }
        .firstOrNull { it.length == 2 && it.all { ch -> ch in 'A'..'Z' } }
}
