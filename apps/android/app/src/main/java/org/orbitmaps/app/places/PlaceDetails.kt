package org.orbitmaps.app.places

/**
 * Optional contact and descriptive details a place may carry from the map's
 * OSM tags: a phone number, a website, opening hours, and short descriptive
 * tags shown as chips (a cuisine, an amenity…). Every field is optional and
 * nothing here is invented: a field is set only when the region's map data
 * has the tag, and the place card shows an action or a line only for what is
 * present.
 *
 * Orbit's offline search index today carries a place's name, kind and position
 * only (search/PlaceIndex), so this is usually absent. It is the honest home
 * for these tags once a region pack's index carries them
 * (infra/scripts/build_search_index.py): the place card already renders them
 * when they are there, and shows nothing extra when they are not.
 */
data class PlaceDetails(
    val phone: String? = null,
    val website: String? = null,
    val openingHours: String? = null,
    /** Short, already human-readable descriptive tags for chips, e.g. "Italian", "Vegetarian". */
    val tags: List<String> = emptyList(),
) {
    /** Trimmed, with blank strings treated as absent and duplicate chips removed. */
    fun normalized(): PlaceDetails = PlaceDetails(
        phone = phone.cleaned(),
        website = website.cleaned(),
        openingHours = openingHours.cleaned(),
        tags = tags.mapNotNull { it.cleaned() }.distinct(),
    )

    private fun String?.cleaned(): String? = this?.trim()?.ifBlank { null }
}

/**
 * Which actions a place card can offer for a set of [PlaceDetails], a pure
 * resolver so the "what is available" rule is unit-tested without Compose or
 * Android. The primary actions (Directions, Save, Share) are always available
 * for any place with coordinates; the contact actions appear only when the
 * matching OSM tag is present.
 */
object PlaceActions {
    enum class Contact { CALL, WEBSITE, HOURS }

    data class Set(
        val directions: Boolean,
        val save: Boolean,
        val share: Boolean,
        val call: Boolean,
        val website: Boolean,
        val hours: Boolean,
    ) {
        /** The available contact actions, in display order; empty when the place has no contact tags. */
        val contacts: List<Contact>
            get() = buildList {
                if (call) add(Contact.CALL)
                if (website) add(Contact.WEBSITE)
                if (hours) add(Contact.HOURS)
            }

        val hasContacts: Boolean get() = call || website || hours
    }

    fun of(details: PlaceDetails?): Set {
        val d = details?.normalized()
        return Set(
            directions = true,
            save = true,
            share = true,
            call = d?.phone != null,
            website = d?.website != null,
            hours = d?.openingHours != null,
        )
    }
}
