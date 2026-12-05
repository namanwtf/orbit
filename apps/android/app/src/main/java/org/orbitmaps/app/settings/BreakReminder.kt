package org.orbitmaps.app.settings

/** How long into one drive the gentle "take a break" prompt comes (Settings, Navigation). */
enum class BreakReminder(val label: String, val afterMs: Long) {
    OFF("Off", 0L),
    TWO_HOURS("2 h", 2 * 3_600_000L),
    THREE_HOURS("3 h", 3 * 3_600_000L),
    ;

    val hours: Int get() = (afterMs / 3_600_000L).toInt()

    companion object {
        val DEFAULT = TWO_HOURS

        /** Stored name to choice; anything unknown is the default. */
        fun parse(stored: String?): BreakReminder = entries.firstOrNull { it.name == stored } ?: DEFAULT
    }
}
