package org.orbitmaps.app.features

/** Something a service area offers, with its letter in the features index ("a=pfctrsh"). */
enum class Amenity(val code: Char, val spoken: String) {
    PARKING('p', "parking"),
    FUEL('f', "fuel"),
    CHARGING('c', "charging"),
    TOILETS('t', "toilets"),
    FOOD('r', "food"),
    SHOP('s', "shop"),
    HOTEL('h', "hotel"),
    ;

    companion object {
        private val BY_CODE = entries.associateBy { it.code }

        fun of(code: Char): Amenity? = BY_CODE[code]
    }
}

/**
 * What a service area or rest area offers, from the features index's extra
 * field (infra/scripts/build_features_index.py):
 * `a=pfctrs;fuel=Sinopec;ev=State Grid`. Packs built before that format
 * have "" there: [UNKNOWN], shown without amenity icons.
 */
data class ServiceInfo(
    /** In the index's fixed order (parking, fuel, charging, toilets, food, shop, hotel). */
    val amenities: List<Amenity>,
    /** Fuel brand (else operator), as mapped; two are joined by " / ". */
    val fuelBrand: String?,
    /** EV charging operator (else brand). */
    val chargingOperator: String?,
) {
    val known: Boolean get() = amenities.isNotEmpty() || fuelBrand != null || chargingOperator != null

    companion object {
        val UNKNOWN = ServiceInfo(emptyList(), null, null)

        /**
         * Reads [extra]. Anything that is not the `key=value;…` format (an old
         * pack's "", a stray tag string) is [UNKNOWN]; unknown keys and letters
         * are skipped, so newer packs can add fields.
         */
        fun parse(extra: String): ServiceInfo {
            if ('=' !in extra) return UNKNOWN
            var letters: Set<Amenity> = emptySet()
            var fuel: String? = null
            var ev: String? = null
            for (field in extra.split(';')) {
                val eq = field.indexOf('=')
                if (eq <= 0) continue
                val key = field.substring(0, eq).trim()
                val value = field.substring(eq + 1).trim()
                when (key) {
                    "a" -> letters = value.mapNotNull(Amenity::of).toSet()
                    "fuel" -> fuel = value.takeIf { it.isNotEmpty() }
                    "ev" -> ev = value.takeIf { it.isNotEmpty() }
                }
            }
            // A brand without its letter still means the thing is there.
            if (fuel != null) letters = letters + Amenity.FUEL
            if (ev != null) letters = letters + Amenity.CHARGING
            return ServiceInfo(Amenity.entries.filter { it in letters }, fuel, ev)
        }
    }
}
