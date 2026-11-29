# How Organic Maps, OsmAnd and Waypoint work, and what Orbit takes from them

A study of the three apps read from their source code (Organic Maps and CoMaps,
OsmAnd with its resources, tools and F-Droid build recipe, and Waypoint 2.8.0),
November 2026. Orbit takes **ideas only**:

- **OsmAnd and Waypoint** are GPL-3.0. Their code, styles, region files and
  other assets are not reused.
- **Organic Maps and CoMaps** code is Apache-2.0, and their border polygons
  (`data/borders/*.poly`) are ODbL. Both may be reused with credit. Their
  binary map data (`.mwm`) is under a separate data licence and is not
  redistributed.

## At a glance

| | Organic Maps / CoMaps | OsmAnd | Waypoint |
| --- | --- | --- | --- |
| First launch | World map (73 MB, zoom 0–9, with a world search index) inside the APK; F-Droid build downloads it | Mini world map inside the APK; standard world map is a download | Online map, nothing offline |
| Map data | Own `.mwm` format per region, ~1,160 regions, median 58 MB | Own `.obf` format, ~1,100 map regions in a 1,735-node tree | OpenFreeMap vector tiles (OpenMapTiles) |
| Region borders | 1,159 fixed polygons, offline point-in-region lookup (5.6 MB) | Compiled boundary file (~7 MB) | Viewport rectangle |
| Big countries | Split by size: USA 154 files, France 94, Germany 48 | No single US or Germany file, only states and areas | — |
| Updates | Whole files, every 1–2 months; CoMaps: signed catalogue, no app release needed | Whole files monthly, plus paid live diffs | — |
| Search | Fully offline, layered (place → street → city → country) | Fully offline | Online (Photon) |
| Routing | Offline across any set of downloaded maps; lists the missing regions on a route | Offline, A* plus highway hierarchies | Public OSRM / Valhalla demo servers |
| Privacy | CoMaps: no trackers. Organic Maps: Crashlytics in Google beta builds | Install ID sent with downloads by default; download report after each file | About ten services see the location; Google features opt-in |
| Battery | Renderer stops after 2 idle frames; 30 fps navigating; GPS every 3 s when not following; power-saving mode below 30 % | 20 fps in battery mode; GPS at maximum rate even when browsing | Rendering stops when the map is hidden; idle GPS at 1 s, high accuracy |

## What Orbit does with this

### 1. The map is never blank: a world map inside the app

All three apps that work offline ship a world layer in the APK. Orbit will too:

- `world.pmtiles` in the APK, stored uncompressed and read in place: countries,
  borders, water, land cover, major roads and place labels at low zoom, plus
  land and sea up to about zoom 12 so coastlines stay sharp when zoomed in.
  The size is measured before deciding the zoom range; a full Organic-style
  world (73 MB) would triple the APK, so the bundled file is kept small and a
  more detailed world layer can be an optional download.
- A small world search index (countries, regions, cities and towns, airports)
  so a city can be found with nothing downloaded.
- The region border file, for "which region am I in" and "Near you" without
  the network.

**Private mode** then always has something to show: the bundled world plus
downloaded regions, with zero requests.

### 2. One map style, three sources

The same OpenMapTiles style draws every source, so nothing changes visually at
a region's edge:

1. a downloaded region pack, where one covers the view;
2. the online world map (OpenFreeMap), unless Private mode is on;
3. the bundled world map.

A region pack is chosen by whether it has data at that spot, not by its
bounding box. Waypoint's upstream recorded a bug where overlapping boxes drew
empty land.

### 3. Regions for the whole world, cut by fixed borders

- The catalogue is a tree (continent → country → state or province → smaller
  areas where needed), built from fixed border polygons, not rectangles.
- Big countries are split by size, not by politics, as both Organic Maps and
  OsmAnd do. Target: about 100–150 MB per pack, since Orbit's packs also carry
  routing tiles and timetables.
- Every node records its parent, size (compressed and installed), SHA-256,
  a minimum app version, and `superseded_by` for regions that are later
  re-split, so old downloads can be flagged and replaced.
- Routing tiles can cover a larger area than the map pack (OsmAnd keeps one
  road file for all of Texas), so long trips work across state lines.

### 4. The downloader

- "Near you" first, then "Downloaded", then all regions by continent and
  country.
- Search finds the region of any town you type, not only region names.
- A "Download this region?" banner when you look at a region you don't have.
- "Update all", with the total size and a count of outdated regions.
- A free-space check (size plus a margin), a one-time question about mobile
  data remembered per network type, and the existing background download with
  Cancel.
- Before a long trip, "These regions are on your route" with their total size
  and one Download button, worked out on the phone from a small bundled
  cross-border road graph.
- Auto-download of your region is **off** by default (Organic Maps turns it
  on).

### 5. Hosting and updates without telemetry

- A static, signed catalogue (Ed25519, public key in the app), as CoMaps does,
  so new maps reach users without an app release. The catalogue names a
  *series*: map schema, routing tile version and search index format, so an
  old app never gets data it cannot read.
- Several mirrors, the fastest picked by a quick check; resumable ranged
  downloads with a hash check before install.
- Versioned install folders: old packs keep working until the new set is
  complete and verified.
- A setting for a custom pack server.
- **Never**: an install ID in requests, a report after each download, IP
  geolocation for the first suggestion, or promotional content in the
  catalogue (all seen in at least one of the three apps).
- Whole-file updates, monthly. Diffs wait: neither Organic Maps nor CoMaps has
  them switched on.

### 6. Routing across regions

Organic Maps routes across any set of downloaded maps. Orbit will load the
routing tiles of every downloaded region into one engine. Valhalla's tiles are
keyed by global ids, so this works when every pack in a series comes from the
same planet build. Each pack records its build id, and the app warns when
neighbouring packs differ.

### 7. Battery

Orbit already renders only on change (0 idle frames). From the three apps it
adds:

- a slower, lower-power GPS interval while browsing and not following the
  position;
- an automatic power-saving step at low battery;
- the existing 30 fps cap during guidance.

### 8. Guidance ideas for later

From Waypoint (ideas only): a camera that zooms with speed and frames the next
turn through the tilted view, and visible captions on every map control.
Orbit's heading handling and road snapping already follow the same rules
(show no arrow rather than a wrong one).

## Order of work

1. Online world map with Private mode (in progress).
2. Worldwide region catalogue from fixed borders, and the region browser
   (in progress).
3. Bundled world map, world search index and border file.
4. Downloader banner, "regions on your route", "Update all".
5. Signed catalogue, mirrors and versioned install folders.
6. Routing across downloaded regions.
