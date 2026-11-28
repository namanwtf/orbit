# Data sources, licenses and attribution

Orbit uses only open data and open-source software. This page lists what each
part uses, its license, and what we must show or do in return.

## Shown in the app

The map shows **"© OpenStreetMap · OpenMapTiles"** (bottom right, linking to
<https://www.openstreetmap.org/copyright> and <https://openmaptiles.org/>) at all
times. It moves out of the way of the UI but is never hidden behind a tap. An
"About / licenses" screen listing everything below comes with the mobile app.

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
