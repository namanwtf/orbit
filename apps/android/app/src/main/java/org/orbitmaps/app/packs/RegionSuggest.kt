package org.orbitmaps.app.packs

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.guidance.CountryLocator
import java.text.Collator
import java.util.Locale
import kotlin.math.cos

/** A region in the Offline regions list, with its country for display. */
data class RegionEntry(
    val region: RegionPack,
    /** ISO 3166-1 alpha-2, from the manifest or else the offline country table; null when unknown. */
    val country: String?,
    /** "Netherlands"; null when the country is unknown. */
    val countryName: String?,
    /** Metres from the position to the region's box (0 inside it); null without a position. */
    val distanceM: Double?,
)

/** The region list split for display: [suggested] first (where you are), then [others] by name. */
data class RegionChoices(val suggested: List<RegionEntry>, val others: List<RegionEntry>) {
    val all: List<RegionEntry> get() = suggested + others
}

/**
 * Which regions to offer first. Runs on the phone with the manifest already
 * downloaded and the position the phone already has: nothing is sent anywhere
 * (the pack server only ever sees the request for packs.json, which is the
 * same for everyone).
 *
 * With a position, the regions whose box contains it come first, the smallest
 * box first (the city before the country around it), then by distance to the
 * region's centre; regions within [NEARBY_M] of the position follow, closest
 * first. Without a position, or for the rest, regions are sorted by name, each
 * with its country.
 */
object RegionSuggest {
    /** A region this close to the position (but not around it) is still suggested. */
    const val NEARBY_M = 50_000.0

    fun choices(regions: List<RegionPack>, position: LngLat?, locale: Locale = Locale.ENGLISH): RegionChoices {
        // Superseded regions (split into smaller ones) are never offered.
        val entries = Supersession.offered(regions).map { entry(it, position, locale) }
        if (position == null) return RegionChoices(emptyList(), byName(entries, locale))
        val inside = entries.filter { it.region.contains(position.lon, position.lat) }
            .sortedWith(compareBy<RegionEntry> { areaKm2(it.region) }.thenBy { centreDistance(it.region, position) })
        val near = entries.filter { it !in inside && (it.distanceM ?: Double.MAX_VALUE) <= NEARBY_M }
            .sortedBy { it.distanceM }
        val suggested = inside + near
        return RegionChoices(suggested, byName(entries - suggested.toSet(), locale))
    }

    /** All regions by name (then country), for the list without a position. */
    fun byName(entries: List<RegionEntry>, locale: Locale = Locale.ENGLISH): List<RegionEntry> {
        val collator = Collator.getInstance(locale).apply { strength = Collator.PRIMARY }
        return entries.sortedWith { a, b ->
            val c = collator.compare(a.region.name, b.region.name)
            if (c != 0) c else collator.compare(a.countryName.orEmpty(), b.countryName.orEmpty())
        }
    }

    fun entry(region: RegionPack, position: LngLat?, locale: Locale = Locale.ENGLISH): RegionEntry {
        val code = countryOf(region)
        return RegionEntry(region, code, code?.let { countryName(it, locale) }, position?.let { distanceToBox(region, it) })
    }

    /** The manifest's country, else the offline box table at the region's centre. */
    fun countryOf(region: RegionPack): String? =
        region.country ?: CountryLocator.locate(LngLat(region.center[0], region.center[1]))?.take(2)

    /** "NL" → "Netherlands" (in [locale]); the code itself when the platform has no name for it. */
    fun countryName(code: String, locale: Locale = Locale.ENGLISH): String {
        val name = Locale("", code).getDisplayCountry(locale)
        return name.ifBlank { code }
    }

    /** Metres from [p] to the nearest point of [region]'s box; 0 inside it. */
    fun distanceToBox(region: RegionPack, p: LngLat): Double {
        if (region.contains(p.lon, p.lat)) return 0.0
        val b = region.bbox
        val nearest = LngLat(p.lon.coerceIn(b[0], b[2]), p.lat.coerceIn(b[1], b[3]))
        return haversine(p, nearest)
    }

    private fun centreDistance(region: RegionPack, p: LngLat): Double = haversine(p, LngLat(region.center[0], region.center[1]))

    /**
     * Approximate area of the region's box (km²), enough to put a city before
     * its country. A box across the antimeridian (west > east, as Chukotka's
     * or Fiji's) spans from its west edge eastwards over 180°.
     */
    fun areaKm2(region: RegionPack): Double {
        val b = region.bbox
        val midLat = Math.toRadians((b[1] + b[3]) / 2)
        var dLon = b[2] - b[0]
        if (dLon < 0) dLon += 360.0
        val w = dLon * 111.32 * cos(midLat)
        val h = (b[3] - b[1]) * 110.57
        return kotlin.math.abs(w * h)
    }
}
