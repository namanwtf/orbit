package org.orbitmaps.app.widget

import org.orbitmaps.app.places.PlacesData
import org.orbitmaps.app.places.PlacesStore
import java.io.File

/**
 * What the home-screen widget writes on its three buttons. Names only: the
 * widget never routes, never works out a travel time and never asks for a
 * position (offline routing is far too heavy for a widget), so a button is
 * the place's name and a tap opens the app, which does the rest.
 */
data class WidgetLabels(val homeName: String?, val workName: String?) {
    val homeTitle: String get() = "Home"
    val workTitle: String get() = "Work"
    val homeSubtitle: String get() = subtitle(homeName)
    val workSubtitle: String get() = subtitle(workName)
    val driveTitle: String get() = "Drive"
    val driveSubtitle: String get() = "No destination"

    /** Spoken by TalkBack for a button. */
    fun homeDescription(): String = if (homeName == null) "Home, not set" else "Navigate home, $homeName"
    fun workDescription(): String = if (workName == null) "Work, not set" else "Navigate to work, $workName"

    companion object {
        val NONE = WidgetLabels(null, null)

        /** The widest a place name is written on a button. */
        const val MAX_NAME = 22

        fun of(data: PlacesData?): WidgetLabels = WidgetLabels(
            homeName = data?.home?.name?.trim()?.takeIf { it.isNotEmpty() },
            workName = data?.work?.name?.trim()?.takeIf { it.isNotEmpty() },
        )

        /**
         * The labels from the places file in [placesDir], read only ([PlacesStore.peek]): the widget may
         * run while the app is saving, and must never move or delete a file the save needs.
         */
        fun read(placesDir: File): WidgetLabels = of(runCatching { PlacesStore(placesDir).peek() }.getOrNull())

        fun subtitle(name: String?): String = when {
            name == null -> "Not set"
            name.length <= MAX_NAME -> name
            else -> name.take(MAX_NAME - 1).trimEnd() + "…"
        }
    }
}
