package org.orbitmaps.app.trip

import org.orbitmaps.app.places.PlaceShare
import org.orbitmaps.app.places.PlusCodeEncoder
import java.util.Locale

/**
 * The plain texts that leave the phone only when the user picks an app in the
 * share sheet or the SMS app. No live tracking, no server: one message.
 */
object ShareTexts {
    /** An OpenStreetMap link to the point: opens in any browser, and only when the reader taps it. */
    fun osmLink(lat: Double, lon: Double): String =
        String.format(Locale.ROOT, "https://www.openstreetmap.org/?mlat=%.5f&mlon=%.5f#map=17/%.5f/%.5f", lat, lon, lat, lon)

    /**
     * "On my way to Dam Square, reaching around 6:40 pm (32 min). I'm near Damrak." and, under it, where the
     * destination is (a plus code and a map link).
     */
    fun eta(destination: String?, arriveClock: String, duration: String, near: String?, lat: Double, lon: Double): String {
        val name = destination?.trim()?.takeIf { it.isNotEmpty() }
        val where = near?.trim()?.takeIf { it.isNotEmpty() }
        val first = buildString {
            append(if (name != null) "On my way to $name" else "On my way")
            append(", reaching around $arriveClock ($duration).")
            if (where != null) append(" I'm near $where.")
        }
        return listOf(first, "Destination: ${PlusCodeEncoder.encode(lat, lon)}", osmLink(lat, lon)).joinToString("\n")
    }

    /**
     * The prefilled text of "Send my location by SMS". [asOf] (the clock time it was measured) is
     * given when the position is not a fresh one: the text then says it is the last known location,
     * as of then, and how exact it is ([accuracyM], in the user's [units]).
     */
    fun sos(lat: Double, lon: Double, near: String?, asOf: String? = null, accuracyM: Double? = null, units: org.orbitmaps.app.format.Units? = null): String {
        val where = near?.trim()?.takeIf { it.isNotEmpty() }
        return buildString {
            if (asOf != null) {
                append("I need help. My last known location, as of ").append(asOf)
                EmergencyFix.accuracy(accuracyM ?: Double.NaN, units)?.let { append(" (").append(it).append(')') }
                append(": ")
            } else {
                append("I need help. My location: ")
            }
            append(PlaceShare.coordinates(lat, lon))
            append(" (plus code ").append(PlusCodeEncoder.encode(lat, lon, 11)).append(')')
            if (where != null) append(", near $where")
            append(".\n").append(osmLink(lat, lon))
        }
    }
}

/**
 * The number "Call" dials for an emergency, from the country the app already
 * knows (ISO 3166-1 alpha-2): 112 by default, 911 in the US and Canada, 999 in
 * the UK, 000 in Australia. It is dialled through the phone app (ACTION_DIAL),
 * so the user presses call.
 */
object EmergencyNumbers {
    const val DEFAULT = "112"

    fun forCountry(iso: String?): String = when (iso?.trim()?.uppercase(Locale.ROOT)) {
        "US", "CA" -> "911"
        "GB", "UK" -> "999"
        "AU" -> "000"
        else -> DEFAULT
    }
}
