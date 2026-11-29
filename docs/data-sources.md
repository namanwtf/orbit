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
  (SIL OFL 1.1, full text bundled with the font copyright), and Orbit's own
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
| Orbit place-search and road-features indexes (built from the OSM clip by `build-search-index.sh`) | Search suggestions; speed cameras, tolls, services, exits, parking | ODbL (OSM-derived) | Served next to the tiles, never committed; attribution in the files and the app. |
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
| [Overture Maps](https://overturemaps.org/) | Places (POIs), building footprints | Places: CDLA-Permissive-2.0; buildings and transportation contain OSM data → ODbL | Attribution per theme. |
| **Sentinel-2 cloudless** ([EOX, s2maps.eu](https://s2maps.eu/)) | Satellite layer | 2016 mosaic: CC-BY 4.0. **2018 and later: CC BY-NC-SA 4.0 (non-commercial)** | ⚠️ The recent mosaics can't be used in a commercial product without a license from EOX. Alternative: build our own cloudless mosaic from raw [Copernicus Sentinel-2](https://dataspace.copernicus.eu/) data (free and open, attribution "Contains modified Copernicus Sentinel data [year]"). |
| [Copernicus DEM GLO-30](https://spacedata.copernicus.eu/collections/copernicus-digital-elevation-model) | Terrain, hillshade, elevation in Valhalla | Free licence with attribution | Attribution text as required by the licence. |
| Delhi Open Transit Data (DMRC, DTC GTFS) | Transit (milestone 3) | To be confirmed (registration-based portal) | Check redistribution terms before shipping. |
| Anonymous speed reports (Orbit users) | Traffic (milestone 4) | Planned to be published as open data | See the privacy design in [roadmap.md](roadmap.md). |

## India's borders

**Requirement:** maps published in India must show India's external boundaries
as officially depicted by the Survey of India. That depiction includes all of
Jammu & Kashmir and Ladakh (including the areas under Pakistani and Chinese
control) and all of Arunachal Pradesh.

**Why this needs care:** OpenStreetMap records boundaries "as on the ground"
(de facto control lines), and Natural Earth's default layers do the same. Neither
matches the official Indian depiction out of the box.

**What milestone 1 does:**

1. **The style never draws country borders.** Only state-level
   (`admin_level=4`), non-disputed, non-maritime boundaries are drawn
   ([`style.ts`](../apps/web/src/map/style.ts)). There is no OSM- or Natural-Earth-derived
   international boundary anywhere in the rendered map.
2. **The camera can't leave Delhi NCR.** `maxBounds` keeps the view around the
   tile coverage and `minZoom` is 8, so no view reaches an international border.
   The nearest one (with Nepal) is roughly 200 km from the area.
3. **Tiles are built only for the Delhi NCR bounding box** (`--bounds` in
   Planetiler). Low-zoom tiles that overlap it do contain Natural Earth's de
   facto boundaries in the data, but the style never renders them. Country
   labels are not rendered either.

**What has to happen before Orbit shows more of India (milestone 5):**

- Remove `admin_level=2` boundaries and disputed lines from the tile data itself
  (a small custom Planetiler profile), so third-party styles can't render them either.
- Add a dedicated international-boundary layer that follows the Survey of India
  depiction. Candidates: the Survey of India's published outline, or Natural
  Earth's *point-of-view* datasets for India (`ne_10m_admin_0_countries_ind`,
  available since Natural Earth 5.1). Verify either against the official map.
- Make Valhalla's admin database consistent with the same polygons. It uses
  admins for driving side and country rules, not for display.
- Add a CI check that renders low-zoom views and compares them with a reference image.
