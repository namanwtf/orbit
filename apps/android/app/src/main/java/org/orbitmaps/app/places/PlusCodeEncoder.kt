package org.orbitmaps.app.places

/**
 * Plus codes for the trip and safety texts: a full code of 10 to 15 digits
 * (about 14 m at the default 10). One encoder in the app: this calls
 * [PlusCode.encode], the counterpart of the decoder there.
 */
object PlusCodeEncoder {
    /** The full code of a point at [length] digits (clamped into 10 to 15). */
    fun encode(lat: Double, lon: Double, length: Int = 10): String {
        require(lat.isFinite() && lon.isFinite()) { "position must be finite" }
        return checkNotNull(PlusCode.encode(lat, lon, length.coerceIn(10, 15)))
    }
}
