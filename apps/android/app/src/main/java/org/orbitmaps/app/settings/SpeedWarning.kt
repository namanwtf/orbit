package org.orbitmaps.app.settings

/**
 * When the speed warning comes on (Settings › Navigation › Speed warning):
 * at the limit itself, or 5 % or 10 % above it. +5 % by default: speedometers
 * read a little high and GPS speed jitters by a km/h or two, so a warning at
 * the limit itself would come on at an honest limit speed.
 */
enum class SpeedWarning(val label: String, val fraction: Double) {
    AT_LIMIT("At the limit", 0.0),
    PLUS_5("+5%", 0.05),
    PLUS_10("+10%", 0.10),
    ;

    /** The speed (same unit as [limit]) above which the warning comes on. */
    fun threshold(limit: Int): Double = limit * (1 + fraction)

    companion object {
        val DEFAULT = PLUS_5

        /** Stored name to choice; anything unknown is the default. */
        fun parse(stored: String?): SpeedWarning = entries.firstOrNull { it.name == stored } ?: DEFAULT
    }
}
