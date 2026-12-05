package org.orbitmaps.app.car

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.places.PlaceRole
import org.orbitmaps.app.places.PlacesData

/** One line of the car's places list: where it goes and how it reads. */
data class CarPlaceRow(
    val title: String,
    /** The second line: "Home", "Work", the kind of place, or "Recent". */
    val subtitle: String,
    /** What the route preview calls the destination. */
    val name: String,
    val position: LngLat,
)

/**
 * The places the car's home screen offers, from the phone's saved places: Home and Work first, then
 * starred places, then recent destinations, never the same spot twice, at most [LIMIT] (the template's
 * content limit for a list is 6 on most hosts). Pure, so it is unit-tested.
 */
object CarPlaceRows {
    const val LIMIT = 6

    fun of(data: PlacesData, limit: Int = LIMIT): List<CarPlaceRow> {
        val rows = ArrayList<CarPlaceRow>()
        fun add(row: CarPlaceRow) {
            if (rows.size >= limit) return
            if (rows.any { haversine(it.position, row.position) <= PlacesData.SAME_SPOT_M }) return
            rows += row
        }
        data.home?.let { add(CarPlaceRow("Home", it.name.takeIf { n -> n != "Home" }.orEmpty().ifBlank { "Navigate home" }, it.name, it.position)) }
        data.work?.let { add(CarPlaceRow("Work", it.name.takeIf { n -> n != "Work" }.orEmpty().ifBlank { "Navigate to work" }, it.name, it.position)) }
        for (p in data.saved.filter { it.role == PlaceRole.STARRED }.sortedByDescending { it.savedAt }) {
            add(CarPlaceRow(p.name, p.kind?.let(::kindText) ?: "Saved place", p.name, p.position))
        }
        if (data.keepRecents) {
            for (r in data.recents) add(CarPlaceRow(r.name, r.kind?.let(::kindText) ?: "Recent", r.name, r.position))
        }
        return rows
    }

    /** "fuel" / "coffee_shop" as a line of text. */
    fun kindText(kind: String): String =
        kind.replace('_', ' ').trim().replaceFirstChar { it.uppercase() }.ifBlank { "Place" }
}
