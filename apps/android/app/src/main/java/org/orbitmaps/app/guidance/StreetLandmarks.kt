package org.orbitmaps.app.guidance

import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.guidance.LngLat
import org.orbitmaps.guidance.phrasing.EverydayLandmarks
import org.orbitmaps.guidance.phrasing.LandmarkCandidate
import org.orbitmaps.guidance.phrasing.LandmarkKind

/**
 * Pack rows as landmark candidates for "turn left after the HDFC Bank": the
 * `landmark` rows (label = name, extra = category and `;b` for a brand) and petrol
 * pumps that have a name or a brand. Rows of other kinds, nameless rows and
 * categories this build does not know are left out, so a newer pack never breaks an older app.
 */
object StreetLandmarks {
    fun candidates(rows: List<RoadFeature>): List<LandmarkCandidate> = rows.mapNotNull { f ->
        val at = LngLat(f.position.lon, f.position.lat)
        when (f.kind) {
            "landmark" -> EverydayLandmarks.candidateOf(f.label, f.extra, at)
            "fuel" -> {
                val brand = f.extra.trim()
                val name = brand.ifEmpty { f.label.trim() }
                if (name.isEmpty()) null else LandmarkCandidate(LandmarkKind.FUEL, at, name, prominent = brand.isNotEmpty())
            }
            else -> null
        }
    }
}
