package org.orbitmaps.guidance.speed

/**
 * Road classes that default speed limits are defined for, following OSM's
 * `highway=*` values. Link roads (`motorway_link`, …) map to their parent class
 * with [isLink] set by [RoadClass.parse].
 */
public enum class RoadClass {
    MOTORWAY,
    TRUNK,
    PRIMARY,
    SECONDARY,
    TERTIARY,
    UNCLASSIFIED,
    RESIDENTIAL,
    LIVING_STREET,
    SERVICE,
    ;

    public companion object {
        /** Parses an OSM `highway=*` value. Returns null for non-road values (footway, track, …). */
        public fun fromHighway(value: String): RoadClass? = parse(value)?.roadClass

        /** Parses an OSM `highway=*` value, keeping whether it is a link road. */
        public fun parse(value: String): ParsedHighway? {
            val v = value.trim().lowercase()
            val link = v.endsWith("_link")
            val base = v.removeSuffix("_link")
            val rc = when (base) {
                "motorway" -> MOTORWAY
                "trunk" -> TRUNK
                "primary" -> PRIMARY
                "secondary" -> SECONDARY
                "tertiary" -> TERTIARY
                "unclassified", "road" -> UNCLASSIFIED
                "residential" -> RESIDENTIAL
                "living_street" -> LIVING_STREET
                "service" -> SERVICE
                else -> null
            } ?: return null
            if (link && rc > TERTIARY) return null
            return ParsedHighway(rc, link)
        }
    }
}

/** A parsed `highway=*` value. */
public data class ParsedHighway(val roadClass: RoadClass, val isLink: Boolean)
