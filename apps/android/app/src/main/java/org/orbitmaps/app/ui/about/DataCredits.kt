package org.orbitmaps.app.ui.about

/**
 * A data source or rule set the app uses, with its licence and what it is used for.
 *
 * [licenseId] names a bundled text (LicenseTexts) when the app ships one;
 * otherwise [licenseUrl] is where the licence is published.
 */
data class Credit(
    val title: String,
    /** The attribution line exactly as it must be shown. */
    val notice: String,
    val license: String,
    val licenseId: String? = null,
    val licenseUrl: String? = null,
    val url: String,
    val usedFor: String,
)

/**
 * Everything the map, search, routing and guidance are built from, as listed in
 * docs/data-sources.md. Keep the two in step: a new data source in the pack
 * builder (infra/scripts) needs a row here and there.
 */
object DataCredits {
    /** The one-line note shown on the map and at the top of the data section. */
    const val MAP_NOTE = "Map data © OpenStreetMap contributors, available under the Open Database License (ODbL 1.0)."

    /** What ODbL means for the region packs, in plain words. */
    const val ODBL_PACKS =
        "The map, search, road-alert and routing files of every region pack are built from OpenStreetMap " +
            "and are themselves databases under the ODbL. You may use, share and adapt them. If you share " +
            "them, or a database made from them, keep the attribution and offer it under the ODbL too " +
            "(share-alike); maps drawn from them only need the attribution. The map of some packs also " +
            "holds building footprints from Overture Maps, under the ODbL as well; the place search can " +
            "also hold places from Overture Maps, which keep their own permissive licences (listed below). " +
            "The scripts that build the packs are in Orbit's source repository (infra/), so anyone can " +
            "rebuild them."

    val map: List<Credit> = listOf(
        Credit(
            title = "OpenStreetMap",
            notice = "© OpenStreetMap contributors",
            license = "Open Database License 1.0 (ODbL)",
            licenseId = "ODbL-1.0",
            licenseUrl = "https://opendatacommons.org/licenses/odbl/1-0/",
            url = "https://www.openstreetmap.org/copyright",
            usedFor = "Streets, places, addresses, lanes, speed limits and every other map feature; the " +
                "place search, road alerts and routing graph in each region pack.",
        ),
        Credit(
            title = "Overture Maps places",
            notice = "Overture Maps Foundation, overturemaps.org",
            license = "CDLA Permissive 2.0; some sources Apache 2.0 (Foursquare) or CC0 1.0 (AllThePlaces)",
            licenseUrl = "https://cdla.dev/permissive-2-0/",
            url = "https://docs.overturemaps.org/attribution/",
            usedFor = "Businesses and other places OpenStreetMap does not have yet (offices, bank branches, " +
                "clinics) in the place search of region packs, with their phone, website and address. " +
                "Data from Meta, Microsoft, PinMeTo, DAC, Uberall, BrightQuery, Birdeye, Krick, RenderSEO " +
                "and OpenTravel Alliance (CDLA Permissive 2.0), Foursquare (Apache 2.0) and AllThePlaces " +
                "(CC0 1.0). Each pack's search file names the Overture release and the sources it uses. " +
                "Where OpenStreetMap has the place, its entry is kept.",
        ),
        Credit(
            title = "Overture Maps buildings",
            notice = "Overture Maps Foundation, overturemaps.org; building footprints from Microsoft ML Buildings " +
                "and Google Open Buildings",
            license = "Open Database License 1.0 (ODbL), as is each source the packs use: Microsoft ML Buildings " +
                "(ODbL 1.0) and Google Open Buildings (published by Google under CC BY 4.0 and ODbL 1.0; " +
                "listed under the ODbL by Overture)",
            licenseId = "ODbL-1.0",
            licenseUrl = "https://opendatacommons.org/licenses/odbl/1-0/",
            url = "https://docs.overturemaps.org/attribution/",
            usedFor = "Building footprints OpenStreetMap does not have yet, in the 3D map of some region packs " +
                "(Delhi NCR): outlines Microsoft and Google detected in aerial and satellite imagery, merged by " +
                "the Overture Maps Foundation's buildings theme. Footprints under 50 m² are left out, and where " +
                "OpenStreetMap has a building, its own is kept. Each such pack's map file names the Overture " +
                "release and every source with its licence.",
        ),
        Credit(
            title = "Foursquare OS Places",
            notice = "© 2025 Foursquare Labs, Inc. All rights reserved.",
            license = "Apache License 2.0",
            licenseId = "Apache-2.0",
            url = "https://opensource.foursquare.com/os-places/",
            usedFor = "Some of the Overture Maps places in the place search. Transformed to the Overture " +
                "schema by the Overture Maps Foundation; Orbit keeps a subset of the places and their " +
                "fields. Foursquare's full NOTICE is in the NOTICE file of Orbit's source repository.",
        ),
        Credit(
            title = "OpenMapTiles schema",
            notice = "© OpenMapTiles",
            license = "CC BY 4.0",
            licenseUrl = "https://creativecommons.org/licenses/by/4.0/",
            url = "https://openmaptiles.org/",
            usedFor = "The layer layout of the vector map tiles (built with Planetiler's OpenMapTiles profile).",
        ),
        Credit(
            title = "Water polygons",
            notice = "OpenStreetMap contributors, processed by osmdata.openstreetmap.de",
            license = "ODbL 1.0 (derived from OpenStreetMap)",
            licenseId = "ODbL-1.0",
            url = "https://osmdata.openstreetmap.de/",
            usedFor = "Oceans, coastlines and lake label lines in the map tiles. Covered by the OpenStreetMap attribution.",
        ),
        Credit(
            title = "Natural Earth",
            notice = "Made with Natural Earth",
            license = "Public domain",
            url = "https://www.naturalearthdata.com/",
            usedFor = "Low-zoom features in the map tiles and the bundled world map, and the country borders of " +
                "the Neutral and India views (Settings, Map, Borders): its 1:10m boundary lines, and for the India " +
                "view the lines it records India's official maps as drawing. No attribution is required; credited " +
                "with thanks.",
        ),
        Credit(
            title = "timezone-boundary-builder",
            notice = "Time zone boundaries by Evan Siroky, from OpenStreetMap",
            license = "ODbL 1.0 (derived from OpenStreetMap)",
            licenseId = "ODbL-1.0",
            url = "https://github.com/evansiroky/timezone-boundary-builder",
            usedFor = "Time zones in the routing data, for arrival times.",
        ),
        Credit(
            title = "Noto Sans",
            notice = "Copyright The Noto Project Authors",
            license = "SIL Open Font License 1.1",
            licenseId = "OFL-1.1",
            url = "https://github.com/openmaptiles/fonts",
            usedFor = "Map label glyphs bundled in the app (Noto Sans Regular and Bold; Latin, Greek and Cyrillic), " +
                "converted to map glyph ranges by openmaptiles/fonts. The fonts stay under the OFL.",
        ),
        Credit(
            title = "Bundled region index",
            notice = "© OpenStreetMap contributors, via Geofabrik region extents",
            license = "ODbL 1.0 (derived from OpenStreetMap)",
            licenseId = "ODbL-1.0",
            url = "https://www.openstreetmap.org/copyright",
            usedFor = "A tiny built-in list of every downloadable region's name, area and download size, " +
                "so the offline-regions catalogue, \"Near you\" and the \"Download this region?\" prompt work " +
                "with no network. Covered by the OpenStreetMap attribution.",
        ),
        Credit(
            title = "Orbit map style, icons and car",
            notice = "© Orbit contributors",
            license = "Apache License 2.0",
            licenseId = "Apache-2.0",
            url = "https://github.com/namanwtf/orbit",
            usedFor = "The map style, point-of-interest icons and navigation car, drawn for Orbit (apps/web).",
        ),
    )

    /** Rules guidance-core applies (packages/guidance-core/README.md, "Sources"). */
    val rules: List<Credit> = listOf(
        Credit(
            title = "Default speed limits",
            notice = "OpenStreetMap wiki, \"Default speed limits\", cross-checked against each country's traffic law",
            license = "Wiki text CC BY-SA 2.0; Orbit's table of values is part of guidance-core (Apache-2.0)",
            licenseUrl = "https://wiki.openstreetmap.org/wiki/Wiki_content_license",
            url = "https://wiki.openstreetmap.org/wiki/Default_speed_limits",
            usedFor = "The speed limit shown where a road has no maxspeed tag (marked as estimated), per country " +
                "and road type. The legal reference of each country is listed in guidance-core.",
        ),
        Credit(
            title = "Driving side",
            notice = "OpenStreetMap wiki, \"Key:driving_side\"",
            license = "Wiki text CC BY-SA 2.0; the country list is part of guidance-core (Apache-2.0)",
            licenseUrl = "https://wiki.openstreetmap.org/wiki/Wiki_content_license",
            url = "https://wiki.openstreetmap.org/wiki/Key:driving_side",
            usedFor = "Left- or right-hand traffic per country: lane arrows, roundabout direction and junction views.",
        ),
        Credit(
            title = "Speed-limit sign shapes",
            notice = "Vienna Convention on Road Signs and Signals; US MUTCD (sign R2-1)",
            license = "Public standards; the signs are drawn by Orbit",
            url = "https://unece.org/transport/road-traffic-and-road-signs-and-signals-agreements-and-conventions",
            usedFor = "The red-ring disc used in most of the world and the rectangular US sign.",
        ),
    )

    /** Ids of bundled texts the credits point to. */
    val licenseIds: Set<String> get() = (map + rules).mapNotNull { it.licenseId }.toSet()
}
