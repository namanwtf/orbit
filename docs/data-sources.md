# Data sources, licenses and attribution

Orbit uses only open data and open-source software. This page lists what each
part uses, its license, and what we must show or do in return.

## Shown in the app

The map shows **"© OpenStreetMap · OpenMapTiles"** (bottom right, linking to
<https://www.openstreetmap.org/copyright> and <https://openmaptiles.org/>) at all
times. It moves out of the way of the UI but is never hidden behind a tap.

### Android: About Orbit and licences

Settings → **About Orbit and licences** (`ui/AboutScreen.kt`, models in
`ui/about/`) shows, without any network request:

- the version (`versionName` and the short git commit of the build), the
  mission, "No account, no ads, no trackers", links to the source repository,
  the privacy charter and the issue tracker (shown as text; a tap opens the
  browser the user picks);
- the **map data note** — "Map data © OpenStreetMap contributors, available
  under the Open Database License (ODbL 1.0)" — and what the ODbL means for the
  packs (they are derivative databases: share-alike when shared, attribution
  for maps drawn from them, builder scripts public);
- every row of the [map data table](#map-data-milestone-1): OpenStreetMap
  (ODbL), OpenMapTiles schema (CC BY 4.0), water polygons (ODbL),
  Natural Earth (public domain), timezone-boundary-builder (ODbL), Noto Sans
  (SIL OFL 1.1, full text bundled with the font copyright), Overture Maps
  places (CDLA Permissive 2.0, with the sources it names) and Foursquare's
  places in it (Apache-2.0, with its notice), Overture Maps buildings (ODbL
  1.0: Microsoft ML Buildings and Google Open Buildings), and Orbit's own
  style, icons and car (Apache-2.0);
- **public transport**: for each installed region with a timetable file, the
  feeds recorded in the file's `META` section by `infra/packs/transit`
  (`feed.<i>.attribution`, `publisher`, `license`, `url`) and the service days.
  The app reads only that section of the file. With no timetables installed it
  shows a generic line;
- **guidance rules** from `packages/guidance-core`: default speed limits (OSM
  wiki "Default speed limits", cross-checked against national law; wiki text
  CC BY-SA 2.0, Orbit's table Apache-2.0), driving side (OSM wiki
  "Key:driving_side"), sign shapes (Vienna Convention, US MUTCD R2-1);
- Orbit's licence (Apache-2.0, full text);
- the **open-source components of the APK**, grouped by licence, each with its
  full licence text. The list is generated at build time from the variant's
  resolved runtime classpath plus the core-library desugaring runtime
  (`apps/android/tools/licenses/`); a unit test fails the build when a
  component has no recognised licence. Full texts bundled once each in
  `assets/licenses/`: Apache-2.0, MIT, BSD-2-Clause, BSD-3-Clause, ISC,
  OFL-1.1, GPL-2.0 with the Classpath Exception (desugar_jdk_libs, source at
  github.com/google/desugar_jdk_libs) and ODbL-1.0.

Known gaps:

- `packs.json` carries no per-feed transit attribution, so a region's feeds can
  be credited only once its timetable file is installed (both published
  regions have one; it is downloaded only when asked for on the transit
  sheet). Feeds from a Transitous feed list without a licence field show
  "Licence: not stated in the feed list".
- Copyright notices: the list carries one per component, taken from the
  "Copyright …" lines of the licence and notice files inside the resolved
  jar or AAR, else from the POM's organisation or developers, else "Copyright
  (c) <project> contributors"; `extraNotices` in the script adds holders the
  metadata misses. Most artifacts ship no licence file, so most notices come
  from POM metadata (holder names, no years) rather than the upstream LICENSE
  file.
- Third-party code compiled into the native libraries (MapLibre Native,
  Ferrostar's Rust core, Valhalla in valhalla-mobile) is not itemised; the
  screen points to each project's repository, which lists it.

## Map data (milestone 1)

| Data | Used for | License | Obligations |
| --- | --- | --- | --- |
| [OpenStreetMap](https://www.openstreetmap.org/) via [Geofabrik](https://download.geofabrik.de/asia/india.html) (India northern zone) or [openstreetmap.fr extracts](https://download.openstreetmap.fr/extracts/asia/india/) (Delhi, Haryana, Uttar Pradesh, all India for admin boundaries) | Basemap, routing graph, lanes, speed limits | [ODbL 1.0](https://opendatacommons.org/licenses/odbl/) | Attribution "© OpenStreetMap contributors". The vector tiles and Valhalla tiles are **derivative databases**: anyone we distribute them to may get them under ODbL. The scripts that build them are in this repo. |
| [OpenMapTiles schema](https://openmaptiles.org/schema/) (via Planetiler's OpenMapTiles profile) | Vector tile layout | Schema: CC-BY 4.0 | Attribution "© OpenMapTiles". |
| Water polygons and lake centerlines ([Planetiler-hosted parquet](https://planetiler.onthegomap.com/), derived from [osmdata.openstreetmap.de](https://osmdata.openstreetmap.de/) and OSM) | Oceans and lakes in tiles | ODbL (OSM-derived) | Covered by the OSM attribution. |
| [Natural Earth](https://www.naturalearthdata.com/) | Low-zoom features in tiles | Public domain | None (credit appreciated). |
| [timezone-boundary-builder](https://github.com/evansiroky/timezone-boundary-builder) | Valhalla time zones | ODbL (OSM-derived) | Covered by the OSM attribution. |
| Prefecture borders in [`infra/regions/borders/`](../infra/regions/borders/) (OSM `admin_level=4` boundary relations of Japan's Kanto and Chubu prefectures, from the [openstreetmap.fr Japan extract](https://download.openstreetmap.fr/extracts/asia/), snapped to a 0.001° grid by `world_catalog.py borders`) | Where the world catalogue cuts Kanto and Chubu into prefecture packs | ODbL 1.0 (OSM-derived) | "© OpenStreetMap contributors", in the first line of every file. Committed to this repo (small text files); the relation id of each is in that line and in `BORDER_SPLITS`. |
| Orbit place-search and road-features indexes (built from the OSM clip by `build-search-index.sh`) | Search suggestions; speed cameras, tolls, services, exits, parking | ODbL (OSM-derived) | Served next to the tiles, never committed; attribution in the files and the app. |
| [Overture Maps](https://overturemaps.org/) places theme (`overture_places.py`, read from Overture's public release; [infra/README.md](../infra/README.md#overture-places)) | Businesses and other places OSM lacks (offices, bank branches, clinics) in the place search, with phone, website and address; missing details of OSM places | CDLA Permissive 2.0 (Meta, Microsoft, PinMeTo, DAC, Uberall, BrightQuery, Birdeye, Krick, RenderSEO, OpenTravel Alliance); Apache-2.0 (Foursquare); CC0 1.0 (AllThePlaces) | Citation "Overture Maps Foundation, overturemaps.org" with the release and the sources used, in the search file's `attribution` ([Overture's attribution page](https://docs.overturemaps.org/attribution/)). CDLA: the licence text goes with the data (named and linked in the file, the app and the release notes). Apache-2.0: Foursquare's NOTICE is kept in [NOTICE](../NOTICE) and the app's credits. CC0: nothing required, credited. The search file as a whole stays ODbL (it holds OSM data); the Overture rows keep their own permissive terms. |
| [Overture Maps](https://overturemaps.org/) buildings theme (`open_buildings.py`, read from Overture's public release; [infra/README.md](../infra/README.md#open-buildings)) | Building footprints OSM lacks in the 3D map: outlines Microsoft and Google detected in imagery. Only in the map of regions whose profile sets `MAP_OPEN_BUILDINGS=1`: **Delhi NCR** (from its next map build). Footprints with an OSM source, underground or under 50 m² are left out | ODbL 1.0 (the theme). Sources in Delhi NCR's footprints: Microsoft ML Buildings (ODbL 1.0) and Google Open Buildings (Google publishes them under CC BY 4.0 and ODbL 1.0; Overture's sources list them under the ODbL). Other open sources the fetch accepts (CC BY 4.0, CDLA Permissive 2.0, CC0, PDDL) would be named the same way in the file | Citation "Overture Maps Foundation, overturemaps.org" and each source: "© Overture Maps Foundation" in the tiles' `attribution`, the release and every source with its licence in their `orbit_open_buildings` metadata, the app's About screen (`DataCredits.kt`: "Overture Maps buildings", naming Microsoft ML Buildings and Google Open Buildings with their licences) and [NOTICE](../NOTICE). The map file stays one ODbL database (share-alike, builder scripts public, as for OSM). The on-map credit line names OSM and OpenMapTiles only. |
| World base ([below](#world-base)): [Natural Earth](https://www.naturalearthdata.com/) vectors, OSM [simplified water polygons](https://osmdata.openstreetmap.de/data/water-polygons.html), Geofabrik's extract boundaries | The world map bundled in the app (z0–7), the world place index, the region border file | Natural Earth: public domain. Water polygons and Geofabrik boundaries: ODbL (OSM-derived) | "© OpenStreetMap contributors" (already shown); Natural Earth credit appreciated (in the tile metadata and the index file). Published as GitHub release assets, never committed. |
| [Noto Sans](https://fonts.google.com/noto) glyphs from [openmaptiles/fonts](https://github.com/openmaptiles/fonts) | Map labels | SIL OFL 1.1 | Keep the license with redistributed fonts. |

## Public transport

| Source | Use | Licence | Notes |
| --- | --- | --- | --- |
| [MOTIS](https://github.com/motis-project/motis) | Transit routing engine (GTFS + GTFS-RT + OSM walking) | MIT | Self-hostable; Orbit's production path. |
| [Transitous](https://transitous.org/) | Community MOTIS instance used in development | Service for open-source, non-commercial use, light on resources ([policy](https://transitous.org/api/)) | Feeds come from many publishers; attribution shown in the app. Heavy use must be arranged with them first. |
| GTFS feeds (via Transitous's feed list / [Mobility Database](https://mobilitydatabase.org/)) | Timetables, stops, line colours | Per publisher (many CC-BY / open licences) | Gaps exist: e.g. Delhi Metro / DTC are not in Transitous today — contributing their open feeds is on the roadmap. |

## Software

| Component | License |
| --- | --- |
| [Planetiler](https://github.com/onthegomap/planetiler) | Apache-2.0 |
| [Valhalla](https://github.com/valhalla/valhalla) | MIT |
| [osmium-tool](https://osmcode.org/osmium-tool/) | GPL-3.0 (used as a separate build tool, not linked) |
| [MapLibre GL JS](https://github.com/maplibre/maplibre-gl-js) | BSD-3-Clause |
| [PMTiles](https://github.com/protomaps/PMTiles) | BSD-3-Clause |
| React | MIT |
| nginx | BSD-2-Clause |
| [Ferrostar](https://github.com/stadiamaps/ferrostar) (Android app) | BSD-3-Clause |
| [MapLibre Native](https://github.com/maplibre/maplibre-native) (Android app) | BSD-2-Clause |
| [valhalla-mobile](https://github.com/Rallista/valhalla-mobile) (Android app: Valhalla on the phone; brings Moshi, Apache-2.0) | MIT |
| [OkHttp](https://square.github.io/okhttp/) (Android app: pack and timetable downloads, online routing) | Apache-2.0 |
| [Kotlin](https://kotlinlang.org/) and [Jetpack Compose](https://developer.android.com/compose) (Android app, shared packages) | Apache-2.0 |
| Planned: [Photon](https://github.com/komoot/photon) / [Pelias](https://github.com/pelias/pelias) | Apache-2.0 / MIT |

## Planned data

| Data | Use | License | Notes |
| --- | --- | --- | --- |
| **Sentinel-2 cloudless** ([EOX, s2maps.eu](https://s2maps.eu/)) | Satellite layer | 2016 mosaic: CC-BY 4.0. **2018 and later: CC BY-NC-SA 4.0 (non-commercial)** | ⚠️ The recent mosaics can't be used in a commercial product without a license from EOX. Alternative, now built: our own per-region offline layer from raw [Copernicus Sentinel-2](https://dataspace.copernicus.eu/) L2A data (free and open, attribution "Contains modified Copernicus Sentinel data [year]"), by `infra/scripts/satellite.py` / `build-satellite.sh` into `<id>-satellite.pmtiles` ([infra/README.md](../infra/README.md#satellite-data-storage-and-licensing)). The pipeline, pack contract and tests exist; which regions ship it, at what zoom, and the hosting/size decision are still open. |
| [Copernicus DEM GLO-30](https://spacedata.copernicus.eu/collections/copernicus-digital-elevation-model) | Terrain, hillshade, elevation in Valhalla **and the route elevation profile** | Free licence with attribution | Attribution text as required by the licence. The route preview can draw an elevation-vs-distance chart with ascent/descent (`nav/ElevationProfile`, `ui/ElevationChart`); it reads the `elevation` array Valhalla's on-device `trace_attributes` returns. **Still to do:** build the region routing tiles with this DEM and re-enable the `elevation` key in `routing/ValhallaConfigWriter` (stripped today because packs carry no elevation), so the chart appears. For bike/foot profiles the on-device trace must also run for those modes (motorised only today). |
| Delhi Open Transit Data (DMRC, DTC GTFS) | Transit (milestone 3) | To be confirmed (registration-based portal) | Check redistribution terms before shipping. |
| Anonymous speed reports (Orbit users) | Traffic (milestone 4) | Planned to be published as open data | See the privacy design in [roadmap.md](roadmap.md). |
| Hiking grade (`sac_scale`) in the vector tiles | Trail difficulty colours in the map style | OSM (ODbL) | `mtb_scale`, `subclass` and `bicycle` are in the OpenMapTiles/Planetiler `transportation` layer, so cycleway and MTB-grade colouring work today. `sac_scale` is **not** in the stock schema, so hiking-grade colouring (`apps/web/src/map/style.ts`, `sacColor`) stays dormant — paths keep the plain colour — until the tile build adds it to the transportation layer. |
| [Wikidata](https://www.wikidata.org/) / Wikimedia short descriptions | Offline place descriptions on the place card | CC0 (Wikidata) / CC BY-SA (Wikipedia summaries) | The search-index builder carries OSM's `description` tag and the `wikidata`/`wikipedia` tags straight through (`infra/scripts/build_search_index.py`, keys `d`/`wd`/`wk`, length-capped). For a richer summary, pass `--descriptions FILE` — a `{"Q42": "text"}` object or JSONL of `{"wikidata": "Q42", "text": "..."}` extracted offline from a Wikidata/Wikimedia dump. **Still to do:** produce that extract and wire it into the region packs workflow; credit Wikipedia/Wikidata where summaries are shipped. |

## World base

The app bundles a small world ([infra/README.md](../infra/README.md#world-base)):
`world.pmtiles` (z0–7, OpenMapTiles layers), `world-search.json` and
`world-borders.json`, built by `.github/workflows/world-base.yml` with
`infra/scripts/world_base.py` and the Planetiler schema
`infra/world-base/world-base.yml`.

| Part | Source | Licence |
| --- | --- | --- |
| Oceans z0–5, lakes, rivers, glaciers, built-up areas, major roads, sea names, borders, places | Natural Earth 1:10m / 1:50m / 1:110m | Public domain |
| Oceans z6–7 | OSM simplified water polygons (osmdata.openstreetmap.de) | ODbL |
| Search index (countries, states and provinces, cities and towns) | Natural Earth admin-0, admin-1, populated places | Public domain |
| Region borders | Geofabrik's extract boundaries (the world catalogue), or Natural Earth admin-0/admin-1 when the catalogue is unavailable | ODbL / public domain |

**Border rules in the tile data** (`world_base.py prepare`, tested in
`infra/scripts/test_world_base.py`):

1. Only lines **nobody disputes** are in the tiles. Natural Earth records, for
   each border line, how about 30 countries' official maps show it
   (`FCLASS_IN` India, `FCLASS_CN` China, `FCLASS_PK` Pakistan, … empty =
   the default class). A country line (`admin_level=2`) is written only when
   its class is "International boundary" and every country's map agrees;
   a state line (`admin_level=4`) only when it is a plain "Admin-1 boundary"
   on every map. Disputed lines, lines of control, indefinite and claim
   lines are **not in the data at all** (84 of Natural Earth's 515 country
   lines), so no style, ours or a third party's, can draw them differently
   from the rules above. Every line written has `disputed=0` and
   `maritime=0`; there are no maritime lines.
2. The result is a gap, not a line, where a border is disputed (Kashmir,
   Aksai Chin, Arunachal Pradesh, Western Sahara, …): the app's **Neutral**
   view. The lines India's official maps add (its claim lines) are in a
   separate layer, `boundary_view` (`view=IN`), drawn only in the **India
   view** ([below](#indias-borders)).
3. Country labels: none for units Natural Earth classes as disputed or
   indeterminate (e.g. Siachen Glacier, Somaliland); the search index still
   finds them, as regions.

## India's borders

**Requirement:** maps published in India must show India's external boundaries
as officially depicted by the Survey of India. That depiction includes all of
Jammu & Kashmir and Ladakh (including the areas under Pakistani and Chinese
control) and all of Arunachal Pradesh.

**Why this needs care:** OpenStreetMap records boundaries "as on the ground"
(de facto control lines), and Natural Earth's default layers do the same. Neither
matches the official Indian depiction out of the box.

### What the tiles contain

Checked in December 2026 on real data:

- **Region packs** (Planetiler's OpenMapTiles profile, `build-pmtiles.sh`).
  The `boundary` layer has `admin_level`, `disputed` (0/1), `maritime` (0/1)
  and, on a line that is part of an OSM `boundary=disputed` relation,
  `disputed_name` (the way's name with spaces removed) and `claimed_by` (the
  relation's tag). `adm0_l`/`adm0_r` are not written
  (`--boundary-country-names=false`). An unslimmed build of a Jammu & Kashmir
  and Ladakh extract (cut from the India extract the packs use) has as
  `admin_level=2` lines the Line of Control and the Line of Actual Control,
  `disputed=1` with names such as `LineofControl(LOC)` and
  `LineofActualControlbetweenChinaandIndia`; `claimed_by=IN` is on a few LAC
  segments only. OSM's "Extent of Indian Claim" relation
  (`boundary=disputed`, `claimed_by=IN`, `type=linestring`) is not written by
  the profile (only 41 of its 147 ways are in the India extract, and they carry
  no tags of their own), so **the OSM tiles have no line along India's claim**.
- At **z0–4** the same layer comes from Natural Earth, where the profile sets
  `disputed=1` only for lines classed "Disputed": a line of control and the
  China–Pakistan line are `disputed=0` there.
- The **published packs are slimmed** to what the app styles draw
  (`slim_tiles.py`). Until this view existed the styles drew only
  `admin_level=4`, so `india-northern-zone-ladakh` and
  `india-northern-zone-jammu-and-kashmir` on the `packs-latest` release hold
  only `admin_level=4` lines with `admin_level`, `disputed` and `maritime`: no
  country line at all.
- The **world base** (`world_base.py prepare`) writes only the country lines
  every point of view in Natural Earth agrees on (see "World base" above).
  Natural Earth 5.1 records, for each of its 515 land lines and 75
  disputed-area lines, how India's official maps show it (`FCLASS_IN`; empty
  means the default class). With that field India's map draws 26 lines the
  undisputed set leaves out: its claim lines round Gilgit-Baltistan and
  Pakistan-administered Kashmir, the Shaksgam valley and Aksai Chin, the
  boundary along Arunachal Pradesh, short stretches in Himachal Pradesh,
  Uttarakhand and Sikkim, the Jammu working boundary, and lines elsewhere in
  the world drawn by India's map. It does not draw the Line of Control, the
  Line of Actual Control in Ladakh, nor the China–Pakistan line.

### What the app draws (Settings › Map › Borders)

| View | Country lines | Source |
| --- | --- | --- |
| **India view** (default when the phone's network, SIM or region setting is India) | The undisputed lines plus the lines India's map adds (`boundary_view`, `view=IN`). No de facto line India's map does not show. | World base only (Natural Earth 1:10m) |
| **Local view** (default elsewhere) | OpenStreetMap's lines on the ground: undisputed solid, `disputed=1` dashed; no maritime lines | Region packs and the online map; the world base when it is the only map |
| **Neutral** | Undisputed lines only; a disputed stretch is left open | World base only |

- The India and Neutral lines come only from the bundled world base, at every
  zoom, never from OpenStreetMap: OSM's de facto lines are marked disputed
  only where mappers tagged them, and the low-zoom Natural Earth lines in the
  packs mark only "Disputed" ones. One source keeps the online map, every
  region and offline use the same.
- **Accuracy:** Natural Earth 1:10m lines are about a kilometre off at street
  zoom, so in these two views a border can sit next to, not on, the road
  crossing. The Local view uses OSM's lines, precise at every zoom.
- The claim lines are drawn like any other country line, as India's official
  maps draw them. State lines (`admin_level=4`, non-disputed) are drawn from
  OpenStreetMap in every view, as before.
- Without a bundled world base (a build with `-Porbit.worldBase=skip`) the
  India and Neutral views draw no country line.
- Data: `infra/scripts/world_base.py` (`VIEWS`, `view_features`), layer
  `boundary_view` in `infra/world-base/world-base.yml`. Style:
  `apps/web/src/map/style.ts` (`borderLayers`), Android `map/Borders.kt`.
  Natural Earth is public domain, so the lines can be redistributed with the
  ODbL tiles without conditions.

### Still to do

- Make Valhalla's admin database consistent with the same depiction. It uses
  admins for driving side and country rules, not for display.
- Region packs built before this change hold no country lines, so the Local
  view shows them only from the online map until the packs are rebuilt.
- A CI check that renders low-zoom views and compares them with a reference image.
