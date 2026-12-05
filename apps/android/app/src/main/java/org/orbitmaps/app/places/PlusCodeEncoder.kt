package org.orbitmaps.app.places

/**
 * Open Location Code ("plus code") encoding, from the public specification
 * (github.com/google/open-location-code): the counterpart of the decoder in
 * [PlusCode]. Pure arithmetic, nothing looked up, works offline.
 *
 * Codes are 10 digits (about 14 m) by default, up to 15; the `+` sits after
 * the eighth digit.
 */
object PlusCodeEncoder {
    private const val ALPHABET = "23456789CFGHJMPQRVWX"
    private const val PAIRS = 5
    private const val GRID_ROWS = 5L
    private const val GRID_COLS = 4L

    /** Finest steps per degree (the 15-digit grid): 8000 pair steps times 5^5 rows / 4^5 columns. */
    private const val LAT_UNITS_PER_DEG = 25_000_000L
    private const val LON_UNITS_PER_DEG = 8_192_000L

    /** The full code of a point at [length] digits (clamped into 10 to 15). */
    fun encode(lat: Double, lon: Double, length: Int = 10): String {
        require(lat.isFinite() && lon.isFinite()) { "position must be finite" }
        val digits = length.coerceIn(10, 15)
        val maxLat = 180L * LAT_UNITS_PER_DEG
        var latVal = Math.floor((lat.coerceIn(-90.0, 90.0) + 90.0) * LAT_UNITS_PER_DEG + 1e-6).toLong()
        // 90 degrees north belongs to the last row, not past it.
        if (latVal >= maxLat) latVal = maxLat - 1
        var lonD = (lon + 180.0) % 360.0
        if (lonD < 0) lonD += 360.0
        var lonVal = Math.floor(lonD * LON_UNITS_PER_DEG + 1e-6).toLong()
        if (lonVal >= 360L * LON_UNITS_PER_DEG) lonVal = 0

        // Grid refinement digits (11 to 15), finest first.
        val grid = StringBuilder()
        repeat(5) {
            val latDigit = (latVal % GRID_ROWS).toInt()
            val lonDigit = (lonVal % GRID_COLS).toInt()
            grid.append(ALPHABET[latDigit * GRID_COLS.toInt() + lonDigit])
            latVal /= GRID_ROWS
            lonVal /= GRID_COLS
        }
        // Pair digits, finest first (longitude then latitude, reversed below).
        val pairs = StringBuilder()
        repeat(PAIRS) {
            pairs.append(ALPHABET[(lonVal % 20).toInt()])
            pairs.append(ALPHABET[(latVal % 20).toInt()])
            latVal /= 20
            lonVal /= 20
        }
        val all = pairs.reverse().append(grid.reverse()).substring(0, digits)
        return all.substring(0, 8) + "+" + all.substring(8)
    }
}
