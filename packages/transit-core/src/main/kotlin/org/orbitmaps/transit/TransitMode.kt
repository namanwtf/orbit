package org.orbitmaps.transit

/** Vehicle category of a line, from GTFS `route_type` (basic and extended values). */
public enum class TransitMode {
    TRAM,
    SUBWAY,
    RAIL,
    BUS,
    FERRY,
    CABLE_TRAM,
    AERIAL_LIFT,
    FUNICULAR,
    TROLLEYBUS,
    MONORAIL,
    COACH,
    AIR,
    OTHER,
    ;

    public companion object {
        /** Maps a GTFS route_type, including the extended (Google/HVT) ranges. */
        public fun fromGtfs(routeType: Int): TransitMode = when (routeType) {
            0 -> TRAM
            1 -> SUBWAY
            2 -> RAIL
            3 -> BUS
            4 -> FERRY
            5 -> CABLE_TRAM
            6 -> AERIAL_LIFT
            7 -> FUNICULAR
            11 -> TROLLEYBUS
            12 -> MONORAIL
            in 100..199 -> RAIL
            in 200..299 -> COACH
            405 -> MONORAIL
            in 400..499 -> SUBWAY
            800 -> TROLLEYBUS
            in 700..899 -> BUS
            in 900..999 -> TRAM
            in 1000..1099, in 1200..1299 -> FERRY
            in 1100..1199 -> AIR
            in 1300..1399 -> AERIAL_LIFT
            in 1400..1499 -> FUNICULAR
            else -> OTHER
        }
    }
}
