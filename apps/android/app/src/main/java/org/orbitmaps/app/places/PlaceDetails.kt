package org.orbitmaps.app.places

/**
 * Optional contact and descriptive details a place may carry from the map's
 * OSM tags: a phone number, a website, opening hours, and short descriptive
 * tags shown as chips (a cuisine, an amenity…). Every field is optional and
 * nothing here is invented: a field is set only when the region's map data
 * has the tag, and the place card shows an action or a line only for what is
 * present.
 *
 * A region pack's search index carries these tags from index version 3 on
 * (infra/scripts/build_search_index.py, read by search/PlaceExtra), so they are
 * filled for places in packs built since; packs built before it carry none,
 * and the card then shows nothing extra.
 */
data class PlaceDetails(
    val phone: String? = null,
    val website: String? = null,
    val openingHours: String? = null,
    /** Short, already human-readable descriptive tags for chips, e.g. "Italian", "Vegetarian". */
    val tags: List<String> = emptyList(),
    /** A street address as one line ("H-34, Sector 29, Gurgaon 122001"). */
    val address: String? = null,
    /** A short offline description of the place (from the map data / a Wikipedia summary), already length-capped; never fetched. */
    val description: String? = null,
    /** The place's Wikidata id ("Q42"), for a "Wikipedia" credit line; never used to fetch anything. */
    val wikidata: String? = null,
    /** The OSM `wikipedia` tag ("en:Taj Mahal"), for the credit when there is no Wikidata id. */
    val wikipedia: String? = null,
) {
    /** Trimmed, with blank strings treated as absent and duplicate chips removed. */
    fun normalized(): PlaceDetails = PlaceDetails(
        phone = phone.cleaned(),
        website = website.cleaned(),
        openingHours = openingHours.cleaned(),
        tags = tags.mapNotNull { it.cleaned() }.distinct(),
        address = address.cleaned(),
        description = description.cleaned(),
        wikidata = wikidata.cleaned(),
        wikipedia = wikipedia.cleaned(),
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
