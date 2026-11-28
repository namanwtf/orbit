package org.orbitmaps.app.guidance

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.packs.RegionPack

/**
 * Which country a point is in, offline and without polygons. Used to pick
 * per-country guidance rules (driving side, default speed limits, sign units)
 * when the route data does not say.
 *
 * In order of trust:
 *  1. the country an installed region pack declares (packs.json "country"),
 *     for points inside that region's box ([declaredAt]);
 *  2. a table of bounding boxes ([locate]): first the border corrections, an
 *     ordered list of small boxes where a neighbour's box would otherwise
 *     claim the area (the first one that contains the point wins), then the
 *     country boxes, several per country where its shape needs it, the
 *     smallest that contains the point winning.
 *
 * The table is deliberately coarse: a few kilometres off along borders (twin
 * towns such as Görlitz/Zgorzelec or Tornio/Haparanda can come out on the
 * wrong side), and countries that are not in it give null, so guidance shows
 * nothing rather than a wrong rule. Western and central Europe, the British
 * Isles, Hong Kong, Macau and Singapore are drawn more finely because their
 * borders run through dense cities; GuidanceTest checks the table against
 * more than 250 cities on both sides of those borders.
 *
 * Boxes are (west, south, east, north) in degrees, written from public
 * country extents.
 */
object CountryLocator {
    private class Box(val code: String, val w: Double, val s: Double, val e: Double, val n: Double) {
        val area = (e - w) * (n - s)
        fun contains(p: LngLat) = p.lon in w..e && p.lat in s..n
    }

    private fun MutableList<Box>.add(code: String, vararg b: Double) {
        require(b.size % 4 == 0)
        for (i in b.indices step 4) {
            require(b[i] < b[i + 2] && b[i + 1] < b[i + 3]) { "Empty box for $code at $i" }
            add(Box(code, b[i], b[i + 1], b[i + 2], b[i + 3]))
        }
    }

    /**
     * Areas that the country boxes below give to the wrong neighbour, checked
     * first and in order. Each box holds (almost) only land of its country.
     */
    private val corrections: List<Box> = buildList {
        // France inside the Belgian, Luxembourg and German boxes.
        add("FR", 2.54, 49.50, 2.70, 50.80) // Béthune, Hazebrouck
        add("FR", 2.70, 49.50, 2.86, 50.76) // Bailleul
        add("FR", 2.86, 49.50, 3.25, 50.72) // Lille, Roubaix, Douai, Lens, Arras
        add("FR", 3.10, 50.72, 3.18, 50.74) // Tourcoing
        add("FR", 3.25, 49.50, 3.60, 50.46) // Valenciennes
        add("FR", 3.60, 49.50, 4.15, 50.33) // Maubeuge
        add("FR", 4.15, 49.50, 4.80, 49.98) // Charleville-Mézières
        add("FR", 4.80, 49.50, 5.10, 49.73) // Sedan
        add("FR", 5.10, 49.50, 5.40, 49.62) // Montmédy
        add("FR", 5.40, 49.50, 5.81, 49.545) // Longwy
        add("FR", 5.81, 49.45, 6.00, 49.48) // Villerupt
        add("FR", 5.87, 49.05, 6.55, 49.45) // Metz, Thionville
        add("FR", 6.55, 49.05, 7.00, 49.20) // Forbach
        add("FR", 7.00, 49.05, 7.50, 49.13) // Sarreguemines
        add("FR", 5.87, 47.50, 7.53, 49.05) // Nancy, Colmar, Mulhouse, Belfort
        add("FR", 7.53, 48.30, 7.80, 49.00) // Strasbourg, Haguenau
        add("FR", 7.80, 48.80, 8.05, 49.05) // Wissembourg
        // France inside the Swiss box.
        add("FR", 5.96, 46.42, 6.10, 47.50) // Besançon, Les Rousses
        add("FR", 6.10, 46.70, 6.38, 47.50) // Pontarlier
        add("FR", 6.38, 46.95, 6.68, 47.50) // Morteau
        add("FR", 6.68, 47.15, 6.95, 47.50) // Maîche
        add("FR", 5.96, 46.25, 6.15, 46.42) // Pays de Gex
        add("FR", 5.96, 45.82, 6.95, 46.12) // Annecy, Chamonix
        add("FR", 6.22, 46.12, 6.80, 46.20) // Annemasse
        add("FR", 6.32, 46.20, 6.80, 46.42) // Thonon, Évian
        // France inside the Italian and British boxes.
        add("FR", 8.50, 41.33, 9.60, 43.05) // Corsica
        add("FR", 0.90, 49.86, 1.77, 50.85) // Boulogne-sur-Mer, Dieppe
        // Germany inside the Swiss box.
        add("DE", 7.60, 47.588, 8.00, 47.81) // Lörrach, Weil am Rhein
        add("DE", 8.00, 47.61, 8.40, 47.81) // Waldshut
        add("DE", 8.82, 47.73, 9.14, 47.81) // Singen
        add("DE", 9.14, 47.655, 9.75, 47.81) // Konstanz
        add("DE", 9.40, 47.58, 9.75, 47.81) // Friedrichshafen
        add("DE", 9.60, 47.535, 9.72, 47.58) // Lindau
        // Northern Ireland inside Ireland's box.
        add("GB", -7.00, 54.40, -5.40, 55.35) // Belfast, Lisburn, Ballymena, Coleraine
        add("GB", -7.42, 54.40, -7.00, 55.02) // Derry/Londonderry, Omagh
        add("GB", -7.90, 54.22, -7.00, 54.40) // Enniskillen
        add("GB", -6.70, 54.06, -5.40, 54.40) // Newry, Armagh
    }

    private val boxes: List<Box> = buildList {
        // Europe
        add(
            "NL",
            3.36, 51.26, 4.25, 51.75, // Zeeland
            4.25, 51.37, 4.43, 51.75, // Bergen op Zoom
            4.43, 51.50, 4.60, 51.75, // Roosendaal
            4.60, 51.46, 4.85, 51.75, // Breda, Zundert
            4.85, 51.44, 5.10, 51.75, // Tilburg, Baarle
            5.10, 51.29, 5.60, 51.75, // Eindhoven
            5.60, 51.24, 6.22, 51.55, // Weert, Venlo
            5.84, 51.10, 6.08, 51.24, // Roermond
            5.81, 50.95, 5.92, 51.10, // Sittard
            5.72, 50.87, 6.07, 50.95, // Geleen, Heerlen
            5.66, 50.77, 6.07, 50.87, // Maastricht, Kerkrade
            5.60, 51.55, 6.10, 51.80, // Venray, Gennep
            3.36, 51.75, 6.05, 51.86, // Nijmegen
            3.36, 51.86, 6.75, 52.12, // Arnhem, Winterswijk
            3.36, 52.12, 6.98, 52.25, // Enschede
            3.36, 52.25, 7.02, 52.45, // Oldenzaal
            3.36, 52.45, 6.72, 52.65, // Hardenberg
            3.36, 52.65, 7.08, 52.90, // Emmen, Ter Apel
            3.36, 52.90, 7.23, 53.25, // Groningen
            3.36, 53.25, 7.05, 53.56, // Delfzijl, the islands
        )
        add(
            "BE",
            2.54, 49.50, 6.10, 50.76, // Wallonia
            2.54, 50.76, 5.90, 51.51, // Flanders, Brussels
            6.10, 50.12, 6.41, 50.55, // St. Vith
        )
        add("LU", 5.86, 49.45, 6.53, 49.95, 5.76, 49.80, 6.15, 50.18)
        add("DE", 5.87, 47.27, 15.04, 55.06)
        add("FR", -5.14, 41.33, 9.56, 51.09)
        add("GB", -8.65, 49.86, 1.77, 60.86)
        add("IE", -10.48, 51.42, -5.99, 55.39)
        add(
            "IT",
            8.10, 38.80, 18.52, 41.95, // the south, Sardinia
            12.30, 36.64, 15.70, 38.32, // Sicily
            15.70, 37.90, 17.20, 38.80, // Calabria
            6.63, 41.95, 15.60, 43.30, // the centre
            7.53, 43.30, 13.70, 44.60, // Liguria, Emilia-Romagna, Marche
            6.75, 44.60, 13.40, 45.30, // Piedmont, the Po valley
            7.15, 45.30, 13.40, 45.80, // Aosta, Milan, Venice
            13.40, 45.58, 13.92, 45.80, // Trieste
            8.40, 45.80, 9.20, 45.825, // Varese, Como
            7.90, 45.80, 8.75, 46.06, // Lake Maggiore's west shore
            8.15, 46.06, 8.45, 46.18, // Domodossola
            9.20, 45.80, 10.45, 46.22, // Lecco, Sondrio
            10.45, 45.80, 12.20, 46.85, // Trento, Bolzano
            12.20, 45.80, 12.70, 46.68, // Belluno
            12.70, 45.80, 13.45, 46.62, // Udine
            13.45, 45.80, 13.63, 46.00, // Gorizia
            13.45, 46.40, 13.70, 46.53, // Tarvisio
        )
        add("CH", 5.96, 45.82, 10.49, 47.81)
        add(
            "AT",
            9.56, 47.05, 10.10, 47.30, // Feldkirch, Montafon
            9.655, 47.30, 10.10, 47.45, // Dornbirn, Lustenau
            9.70, 47.25, 10.00, 47.53, // Bregenz
            10.10, 46.95, 12.20, 47.45, // Tyrol
            11.62, 47.45, 12.20, 47.60, // Kufstein
            12.20, 46.70, 12.70, 47.60, // Kitzbühel
            12.70, 46.62, 13.10, 47.60, // Zell am See, Lienz
            13.10, 46.62, 13.70, 47.70, // Hallein, Hermagor
            13.70, 46.50, 14.60, 47.70, // Villach, Klagenfurt
            14.60, 46.66, 16.10, 47.70, // Graz
            16.10, 47.00, 16.45, 47.70, // southern Burgenland
            13.00, 47.70, 17.00, 48.30, // Salzburg, Linz, Vienna
            13.55, 48.30, 13.85, 48.55,
            13.85, 48.30, 14.90, 48.60, // Mühlviertel
            14.90, 48.30, 17.00, 48.75, // Weinviertel
            14.95, 48.75, 15.60, 49.02, // Waldviertel
            15.60, 48.75, 16.00, 48.88,
        )
        add(
            "ES",
            -9.30, 35.95, 3.32, 42.40,
            -9.30, 42.40, -1.80, 43.79, // Galicia to the Basque coast
            -1.80, 42.40, -1.40, 43.20, // Pamplona
            -1.40, 42.40, 0.00, 42.80, // Jaca
            0.00, 42.40, 0.68, 42.68,
            0.68, 42.40, 1.40, 42.86, // Val d'Aran
            1.40, 42.40, 3.32, 42.43,
            3.32, 39.75, 4.40, 40.10, // Menorca
            -18.17, 27.64, -13.42, 29.42, // Canary Islands
        )
        add(
            "PT",
            -9.53, 36.96, -7.41, 42.00,
            -7.41, 37.50, -7.05, 41.60, // Elvas
            -7.05, 40.30, -6.80, 41.60, // Almeida
            -7.41, 41.60, -6.50, 41.99, // Bragança
        )
        add(
            "PL",
            15.00, 49.00, 22.90, 54.84,
            22.90, 50.25, 24.15, 54.84, // Zamość, the east of Lublin province
            14.80, 51.40, 15.00, 52.20,
            14.62, 52.20, 15.00, 52.90, // Kostrzyn
            14.40, 52.90, 15.00, 54.00, // Szczecin
            14.23, 53.80, 14.40, 54.00, // Świnoujście
        )
        add(
            "CZ",
            12.90, 49.15, 15.60, 50.45, // Bohemia: Prague, Plzeň
            12.40, 49.70, 12.90, 50.00, // Mariánské Lázně
            12.25, 50.00, 12.90, 50.30, // Cheb, Karlovy Vary
            12.65, 49.42, 12.90, 49.70,
            13.80, 48.60, 15.00, 49.15, // České Budějovice
            13.20, 50.45, 13.80, 50.60, // Most, Chomutov
            13.80, 50.45, 15.40, 50.88, // Ústí nad Labem, Liberec
            15.40, 50.45, 15.60, 50.80,
            15.60, 49.50, 16.20, 50.65, // Hradec Králové, Pardubice
            16.20, 49.50, 17.80, 50.10, // Olomouc
            17.80, 49.50, 18.10, 49.98, // Opava
            18.10, 49.40, 18.50, 49.92, // Ostrava
            18.50, 49.48, 18.86, 49.74, // Třinec
            18.50, 49.74, 18.62, 49.90, // Karviná
            15.00, 49.02, 15.60, 49.50, // Jihlava
            15.60, 48.88, 17.20, 49.50, // Brno
            16.00, 48.75, 17.15, 48.88, // Znojmo, Břeclav
            17.20, 48.95, 18.10, 49.50, // Zlín
        )
        add(
            "DK",
            8.07, 55.06, 11.00, 57.75, // Jutland, Funen
            8.60, 54.80, 10.00, 55.06, // Sønderborg, Tønder
            10.00, 54.56, 12.66, 56.15, // Zealand, Copenhagen, Lolland, Falster
            11.00, 56.15, 11.70, 57.40, // Anholt
            14.68, 54.98, 15.20, 55.32, // Bornholm
        )
        add(
            "SE",
            11.03, 55.34, 19.40, 59.10,
            12.40, 59.10, 19.30, 63.00,
            13.00, 63.00, 20.95, 64.50,
            14.50, 64.50, 24.17, 66.00,
            16.00, 66.00, 24.17, 67.50,
            18.10, 67.50, 24.17, 68.50,
            19.50, 68.50, 24.17, 69.06,
        )
        add("NO", 4.65, 57.96, 20.60, 71.19, 20.60, 69.00, 31.08, 71.19)
        add(
            "FI",
            20.55, 59.81, 27.90, 64.30,
            23.70, 64.30, 27.90, 69.00,
            26.50, 69.00, 28.40, 70.09,
            27.90, 60.75, 31.59, 69.10,
            19.30, 59.70, 21.10, 60.60, // Åland
        )
        add("GR", 19.37, 36.30, 26.60, 41.75, 23.00, 34.80, 29.65, 36.30)
        add("HU", 16.11, 45.74, 22.90, 48.59)
        add("RO", 20.26, 43.62, 29.70, 48.27)
        add("UA", 22.14, 44.39, 40.23, 52.38)
        add("BY", 23.18, 51.26, 32.78, 56.17)
        add("RU", 27.30, 41.20, 180.0, 81.90, 19.60, 54.42, 22.75, 55.30) // and Kaliningrad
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
        add("HK", 113.83, 22.15, 114.44, 22.42, 113.96, 22.42, 114.44, 22.505) // north edge south of Shenzhen
        add("MO", 113.53, 22.11, 113.60, 22.217)
        add("TW", 119.90, 21.80, 122.10, 25.40)
        add("KR", 124.60, 33.10, 131.90, 38.62)
        add("KP", 124.20, 37.70, 130.70, 43.00)
        add("JP", 129.40, 30.90, 146.00, 45.60, 122.90, 24.00, 131.40, 28.60)
        add("TH", 97.34, 5.61, 105.64, 20.46)
        add("MY", 99.60, 0.85, 119.30, 7.40)
        add("SG", 103.60, 1.15, 104.10, 1.455) // north edge south of Johor Bahru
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

    private val CODE = Regex("[A-Z]{2}(-[A-Z0-9]{1,3})?")

    /** ISO 3166-1 alpha-2 code of the country around [p] from the box table, or null when it is not in the table. */
    fun locate(p: LngLat): String? {
        for (b in corrections) if (b.contains(p)) return b.code
        var best: Box? = null
        for (b in boxes) if (b.contains(p) && (best == null || b.area < best.area)) best = b
        return best?.code
    }

    /**
     * The country declared by the installed region whose box holds [p] (the
     * smallest such region when boxes overlap), or null when no region with a
     * declared country covers it.
     */
    fun declaredAt(regions: List<RegionPack>, p: LngLat): String? =
        regions.asSequence()
            .filter { it.country != null && it.contains(p.lon, p.lat) }
            .minByOrNull { (it.bbox[2] - it.bbox[0]) * (it.bbox[3] - it.bbox[1]) }
            ?.country

    /**
     * The country for guidance at [p]: [declared] when it is a valid code
     * (a caller that knows better, e.g. "GB-WLS"), else the installed region
     * that covers [p] ([declaredAt]), else the box table ([locate]).
     */
    fun resolve(declared: String?, p: LngLat?, regions: List<RegionPack> = emptyList()): String? =
        declared?.trim()?.uppercase()?.takeIf { it.matches(CODE) }
            ?: p?.let { declaredAt(regions, it) ?: locate(it) }
}
