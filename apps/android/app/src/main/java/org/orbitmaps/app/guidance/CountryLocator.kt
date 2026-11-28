package org.orbitmaps.app.guidance

import org.orbitmaps.app.geo.LngLat

/**
 * Which country a point is in, offline and without polygons: a table of
 * bounding boxes (several per country where its shape needs it), the smallest
 * box that contains the point wins. Used to pick per-country guidance rules
 * (default speed limits, sign units) when the route data does not say.
 *
 * This is deliberately coarse — a few kilometres off near borders, and
 * countries not in the table give null, so guidance shows nothing rather than
 * a wrong rule. The region pack's own country (the profile's `COUNTRY`, see
 * apps/android/README.md "Guidance") always wins over this lookup.
 *
 * Boxes are (west, south, east, north) in degrees, written from public
 * country extents and trimmed where a neighbour's main cities would otherwise
 * fall inside a larger box (Pakistan vs Delhi, the US vs Toronto and
 * Vancouver, Mexico vs Texas, Chile vs Mendoza).
 */
object CountryLocator {
    private class Box(val code: String, val w: Double, val s: Double, val e: Double, val n: Double) {
        val area = (e - w) * (n - s)
        fun contains(p: LngLat) = p.lon in w..e && p.lat in s..n
    }

    private fun MutableList<Box>.add(code: String, vararg b: Double) {
        require(b.size % 4 == 0)
        for (i in b.indices step 4) add(Box(code, b[i], b[i + 1], b[i + 2], b[i + 3]))
    }

    private val boxes: List<Box> = buildList {
        // Europe
        add("NL", 3.36, 50.75, 7.23, 53.56)
        add("BE", 2.54, 49.50, 6.41, 51.51)
        add("LU", 5.73, 49.45, 6.53, 50.18)
        add("DE", 5.87, 47.27, 15.04, 55.06)
        add("FR", -5.14, 41.33, 9.56, 51.09)
        add("GB", -8.65, 49.86, 1.77, 60.86)
        add("IE", -10.48, 51.42, -5.99, 55.39)
        add("IT", 6.63, 36.65, 18.52, 47.09)
        add("CH", 5.96, 45.82, 10.49, 47.81)
        add("AT", 9.53, 46.37, 17.16, 49.02)
        add("ES", -9.30, 35.95, 3.32, 43.79, -18.17, 27.64, -13.42, 29.42)
        add("PT", -9.53, 36.96, -6.19, 42.15)
        add("PL", 14.12, 49.00, 24.15, 54.84)
        add("CZ", 12.09, 48.55, 18.86, 51.06)
        add("DK", 8.07, 54.56, 15.20, 57.75)
        add("SE", 11.03, 55.34, 24.17, 69.06)
        add("NO", 4.65, 57.96, 31.08, 71.19)
        add("FI", 20.55, 59.81, 31.59, 70.09)
        add("GR", 19.37, 36.30, 26.60, 41.75, 23.00, 34.80, 29.65, 36.30)
        add("HU", 16.11, 45.74, 22.90, 48.59)
        add("RO", 20.26, 43.62, 29.70, 48.27)
        add("UA", 22.14, 44.39, 40.23, 52.38)
        add("BY", 23.18, 51.26, 32.78, 56.17)
        add("RU", 27.30, 41.20, 180.0, 81.90)
        add("TR", 25.66, 35.82, 44.83, 42.11)
        // Africa
        add("ZA", 16.45, -34.84, 32.89, -22.13)
        add("NG", 2.69, 4.27, 14.68, 13.89)
        add("KE", 33.91, -4.68, 41.91, 5.03)
        add("TZ", 29.33, -11.75, 40.45, -0.99)
        add("UG", 29.57, -1.48, 35.00, 4.23)
        add("ET", 33.00, 3.40, 48.00, 14.90)
        add("EG", 24.70, 22.00, 36.90, 31.67)
        // Asia
        add("IN", 68.11, 6.75, 97.40, 35.67)
        add("PK", 60.87, 23.69, 71.20, 37.10, 71.20, 27.70, 74.70, 34.10, 72.50, 34.10, 77.80, 37.10)
        add("NP", 80.06, 26.35, 88.20, 30.45)
        add("BD", 88.60, 21.00, 92.70, 26.60)
        add("LK", 79.60, 5.90, 81.90, 9.90)
        add("CN", 73.50, 18.15, 134.77, 53.56)
        add("TW", 119.90, 21.80, 122.10, 25.40)
        add("KR", 124.60, 33.10, 131.90, 38.62)
        add("KP", 124.20, 37.70, 130.70, 43.00)
        add("JP", 129.40, 30.90, 146.00, 45.60, 122.90, 24.00, 131.40, 28.60)
        add("TH", 97.34, 5.61, 105.64, 20.46)
        add("MY", 99.60, 0.85, 119.30, 7.40)
        add("SG", 103.60, 1.15, 104.10, 1.48)
        add("ID", 95.00, -11.00, 141.00, 6.10)
        add("PH", 116.90, 4.60, 126.60, 21.10)
        // Oceania
        add("AU", 112.90, -43.70, 153.70, -10.00)
        add("NZ", 166.40, -47.30, 178.60, -34.40)
        // North America
        add("US", -124.80, 24.40, -66.90, 49.00, -170.00, 51.20, -129.90, 71.50, -160.30, 18.90, -154.80, 22.30)
        add(
            "CA",
            -141.00, 41.70, -52.60, 83.10,
            -80.50, 42.80, -78.90, 44.50, // Toronto, Niagara
            -82.60, 42.20, -80.50, 43.50, // south-western Ontario
            -76.50, 44.90, -74.50, 45.60, // Ottawa
            -74.50, 45.00, -71.00, 46.50, // Montreal
            -124.00, 48.30, -123.20, 48.80, // Victoria
        )
        add(
            "MX",
            -118.40, 14.50, -86.70, 25.80,
            -117.20, 25.80, -111.10, 32.50,
            -111.10, 25.80, -106.50, 31.30,
            -106.50, 25.80, -101.50, 29.40,
            -101.50, 25.80, -97.10, 27.50,
        )
        // South America
        add("BR", -74.00, -33.75, -34.79, 5.27)
        add("AR", -73.60, -55.10, -53.60, -21.80)
        add("CL", -71.80, -36.00, -69.80, -27.00, -70.60, -27.00, -67.00, -17.50, -75.70, -56.00, -71.00, -36.00)
        add("UY", -58.50, -35.00, -53.10, -30.10)
        add("PY", -62.60, -27.60, -54.30, -19.30)
        add("BO", -69.60, -22.90, -57.50, -9.70)
        add("PE", -81.40, -18.40, -68.70, -0.03)
        add("EC", -81.10, -5.00, -75.20, 1.50)
        add("CO", -79.00, -4.20, -66.90, 12.50)
        add("VE", -73.40, 0.60, -59.80, 12.20)
    }

    /** ISO 3166-1 alpha-2 code of the country around [p], or null when it is not in the table. */
    fun locate(p: LngLat): String? {
        var best: Box? = null
        for (b in boxes) if (b.contains(p) && (best == null || b.area < best.area)) best = b
        return best?.code
    }

    /** The declared country (pack metadata) when there is one, else the lookup at [p]. */
    fun resolve(declared: String?, p: LngLat?): String? =
        declared?.trim()?.uppercase()?.takeIf { it.matches(Regex("[A-Z]{2}(-[A-Z0-9]{1,3})?")) }
            ?: p?.let(::locate)
}
