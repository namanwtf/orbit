# Architecture

Orbit is an offline-first app. Everything a trip needs — map, search, road
features, routing, transit timetables — comes from **region packs** built from
open data and downloaded to the phone. Where no region is downloaded, the
app shows the world from open servers (OpenFreeMap tiles, Photon search,
Valhalla routing) unless **Private mode** is on (see
[Online world and Private mode](#online-world-and-private-mode-android)).
Servers are optional or replaceable, and anyone can self-host each one with
open-source software. This page shows the parts, how data flows between them, and
where the web prototype fits. The product reasoning is in
[strategy.md](strategy.md#5-architecture-to-get-there).

The diagram is the target shape; the tables below say what exists today.

```
  open data                    pack builder (infra/)                 distribution
 ───────────                  ──────────────────────               ───────────────
  OpenStreetMap ─┐   region    ┌─ Planetiler ────────→ <id>.pmtiles ──┐
  Overture (plan)├─ profile ──→├─ Valhalla tools ────→ <id>-valhalla.tar
  open GTFS ─────┤  (bbox,     ├─ search indexer ────→ <id>-search.json ├─→ packs.json +
  Natural Earth ─┘  country)   ├─ features indexer ──→ <id>-features.json│   files on a
                               └─ transit builder ───→ <id>-transit.bin ─┘   release / mirror
                                  (+ <file>.gz copies of search, features, routing)
                                                                               │
                                                                               ▼ HTTPS, user-started
  ┌──────────────────────────── Android app (apps/android) ───────────────────────────────┐
  │ Compose UI · HUD · settings · About    ← state ←  AppViewModel                         │
  │ MapLibre Native  ← pmtiles://file:// ← PackStore (download, gunzip, resume, SHA-256)   │
  │   └ outside downloaded regions: OpenFreeMap TileJSON (not in Private mode)             │
  │   ↑ download queue + dataSync foreground service (one region at a time)                │
  │ Ferrostar core (route following, off-route, step advance) ← OfflineRouteProvider       │
  │   ├ valhalla-mobile (Valhalla on the phone, JNI) ← valhalla.json ← <id>-valhalla.tar   │
  │   └ no region covers the route: online Valhalla (not in Private mode)                  │
  │ search-core ← <id>-search.json (+ categories), then Photon online (not Private mode)    │
  │ transit-core ← <id>-transit.bin                                                        │
  │ guidance-core (limits, lanes, phrasing, junctions)  TTS                                │
  │ GPS (LocationManager) → positioning (deadband, heading, snapping, dead reckoning)      │
  │ places (saved, recents, map links read offline) → places.json on the phone             │
  │ location foreground service: screen-off guidance + one ongoing notification            │
  └────────────────────────────────────────────────────────────────────────────────────────┘
        │ optional, self-hostable; all off in Private mode
        ▼
  OpenFreeMap tiles · Photon search · Valhalla routing · MOTIS (live transit, planned) · pack mirror
```

## Parts

### Apps

| App | State | Stack |
| --- | --- | --- |
| [`apps/android`](../apps/android) | v0.1 in progress: builds and passes its unit tests in CI; on the CI emulator a region download, offline search, an on-device route, a simulated drive and walk, a `geo:` link and an on-device reroute have passed end to end (not re-run since the tests switched to Private mode); positioning, places, travel modes, the download service, category search and the About screen are built and unit-tested; test builds are being tried on a real phone, no phone results published yet | Kotlin, Jetpack Compose, MapLibre Native 13.8, Ferrostar core 0.59, Valhalla via valhalla-mobile 0.6.6; Android 8.0+; no Google Play Services |
| iOS | Groundwork started: `guidance-core` now builds for Apple as a shared XCFramework and is checked on a macOS runner; the SwiftUI app shell comes next (see [ios.md](ios.md)) | SwiftUI, MapLibre Native, Ferrostar, and the shared Kotlin Multiplatform core — sharing packs and the pack contract with Android |
| [`apps/web`](../apps/web) | Prototype (milestone 1 done) | Vite, React, TypeScript, MapLibre GL JS |

The Android app is organised by concern: `packs/` (manifest contract,
download, verify, store; download queue, retries, Wi-Fi rule, storage check,
region suggestion), `routing/` (on-device Valhalla, the online fallback,
routing mode, costing per travel mode), `map/` (basemap choice, style
loading, MapLibre controller and its HTTP client, navigation map mode, map
puck), `nav/` (Ferrostar engine, HUD model, follow camera,
maneuvers, travel modes), `service/` (foreground services: guidance, region
downloads), `location/` (GPS only, GPS-outage bridging, rotation-vector
heading and its lifecycle, GNSS status; `fusion/`: the positioning pipeline),
`search/` (search-core over the pack's index, Photon online search;
`categories/`: category chips and search along route), `places/` (saved places, recents, map-link and
shared-text parsers), `guidance/` (guidance-core per route, offline country
lookup), `transit/` (timetable file, transit-core journeys), `settings/`
(preferences, Private mode and which online services are allowed, travel
and download choices), `theme/` (sun times, Auto
theme), `ui/` (Compose screens and HUD; `ui/about/`: credits and licences).
See the [Android README](../apps/android/README.md#layout).

### Shared Kotlin packages

Logic that is not about Android UI lives in plain Kotlin libraries under
`packages/`, so it can be unit-tested and benchmarked on any JVM in CI, reused
by every Kotlin client, and kept free of Android dependencies. `guidance-core`
is a **Kotlin Multiplatform** module — it compiles to the JVM (for Android)
*and* to the Apple targets, building a `GuidanceCore.xcframework` the iOS app
links directly, so both platforms give identical directions from one source.
search-core and transit-core are still JVM-only and convert the same way when
iOS needs them:

| Package | Does | Input | Targets |
| --- | --- | --- | --- |
| `packages/search-core` | Offline place search: normalisation, transliteration across scripts, typo tolerance, ranking by importance and distance; public query benchmark | `<id>-search.json` | JVM |
| `packages/transit-core` | Offline public transport: reads transit packs and plans journeys with RAPTOR, walking transfers included | `<id>-transit.bin` | JVM |
| `packages/guidance-core` | Guidance logic: default speed limits by country and road type, lane inference, junction schematics, English maneuver phrasing with metric and imperial distances | Route + pack data | JVM + iOS (KMP) |

Each package is its own Gradle build with its own wrapper, tests and CI
workflow, and depends on nothing beyond the Kotlin standard library. The
Android app includes all three as **Gradle composite builds**
(`apps/android/settings.gradle.kts`: `includeBuild` with dependency
substitution for `org.orbitmaps:<name>`), so the app always compiles them from
source, there is no publishing step, and the `Android` workflow rebuilds the
app when a package changes. Together they add about 0.1 MB to the release
APK. In the app:

- `search/PlaceIndex` loads `<id>-search.json` into search-core's index once
  per region and answers every keystroke from memory;
- `guidance/RouteGuidance` runs guidance-core once per route and reroute
  (never per frame): inferred speed limits where the route has no posted one,
  lane strips, English phrasing, junction schematics;
- `transit/TransitController` plans journeys with transit-core from the
  region's timetable file.

The iOS app reaches this logic through Kotlin Multiplatform: SwiftUI calls
the Kotlin code directly through the generated XCFramework, with no second
copy to keep in step. guidance-core is converted; search-core and transit-core
follow as the iOS app needs them. See [ios.md](ios.md) for the plan and how
the two apps share a core while each keeps a native UI.

### Pack builder

[`infra/`](../infra) turns open data into region packs. A region is one profile
(`infra/regions/<id>.env`: name, bounding box, country, driving side, OSM
extract). For each region it:

1. downloads the OSM extract and clips it to the box (osmium);
2. builds vector tiles with Planetiler (OpenMapTiles schema) into PMTiles v3,
   leaving out the layers no Orbit style draws (`MAP_EXCLUDE_LAYERS`: aeroways and aerodrome labels; peaks and
   house numbers are drawn, so they stay in; checked against the styles);
3. builds a Valhalla routing tile extract, with country polygons so each road
   gets its country's rules (driving side, defaults);
4. builds the search index (with a `tags` section for category search) and
   the road-features index (speed cameras, tolls, services with what they
   offer, exits, parking, fuel, charging) from the same clip;
5. builds the timetable file from the region's open GTFS feeds where they
   cover it (`infra/packs/transit`, from the feed list in its `regions.json`
   and the Transitous feed lists), for `transit-core`;
6. writes gzip copies of the files that compress well (search, features,
   routing tiles, the binary search index), xz copies of the binary search
   index, road features and routing tiles (smaller still) and the region's
   manifest entry with size and SHA-256 of each file and copy.

The gzip copies shrink the download and, on Android, what a region takes on
the phone: MapLibre reads the PMTiles in place, the search index and road
features are kept as their copy, and the routing tar is split on download
into a folder of gzip-compressed tiles that Valhalla reads through
`tile_dir` (Amsterdam: 117 MB plain, 41 MB kept compact). Sizes per file
and region: [infra/README.md](../infra/README.md#pack-size). The timetable
file is an optional `transit` entry that the app fetches only when asked
(contract in the [Android README](../apps/android/README.md#public-transport-offline)).

The **Region packs** GitHub Actions workflow runs this per region and publishes
the files plus `packs.json` as assets of the `packs-latest` release:

    https://github.com/namanwtf/orbit/releases/download/packs-latest/packs.json

The manifest contract (shared by the pack builder, the Android app and the iOS
app) is documented in [infra/README.md](../infra/README.md) (section
*Manifest contract*).
Anyone can run the same scripts and host packs on their own mirror; the app's
pack URL is a setting.

### Servers (all optional or replaceable)

| Server | Used for | When |
| --- | --- | --- |
| Static file host (default: GitHub Releases, which is not open source; any nginx, CDN or object store can replace it) | Region packs and timetable files | When the user opens Offline regions, downloads or updates a pack, or checks for and downloads timetables |
| OpenFreeMap (open source; `tiles.openfreemap.org` by default) | The online world map (vector tiles in the OpenMapTiles schema, glyphs) | While the map shows an area no downloaded region holds; never in Private mode |
| Photon (open source; `photon.komoot.io` by default) | Online place search | While typing (debounced, one request at a time), after the offline index, when the map is outside every downloaded region; inside one only when you tap **Search online**; never in Private mode |
| Valhalla (open source; FOSSGIS `valhalla1.openstreetmap.de` by default) | Online routing | Routes (and reroutes) no downloaded region covers, labelled **Online route**; every route with Routing → **Always online**; never in Private mode |
| MOTIS | Live transit times; transit routing in the web prototype | Opt-in (planned in the app; the app plans transit journeys offline) |
| nginx + Valhalla + Vite (Docker Compose) | Local development stack | Development only |

No server holds user data. What each call sends is listed in the
[privacy charter](privacy-charter.md#network-calls).

## Data flow of a trip (Android)

1. **Get a region.** The user opens *Offline regions*; the app fetches
   `packs.json` and lists the regions around the GPS position first (compared
   on the phone). The user picks a region; a foreground service downloads its
   files one region at a time (the xz or gzip copy where there is one, checked as
   it arrives and kept compact: see above), with resume and retries, and checks each against size and
   SHA-256. The region is installed only once every file is verified.
2. **See the map.** Inside a downloaded region MapLibre Native reads the
   PMTiles archive straight from app storage (`pmtiles://file://…`) with
   Orbit's styles (exported from the web theme tokens) and bundled glyphs; no
   tile server involved. Outside every region (and not in Private mode) the
   same style is pointed at OpenFreeMap's TileJSON instead.
3. **Find a place.** The search index of the active region (the downloaded
   region the position is in: a region cut to its box, such as Delhi NCR,
   before a state's extract whose box only bounds it) answers every
   keystroke on the device, the other downloaded regions' after it. Outside Private mode and outside every
   downloaded region, Photon's online results follow under them, labelled;
   inside a downloaded region the query stays on the phone unless the user
   taps **Search online**; category chips list the nearest places of a kind,
   or the places ahead along the route. A link from another app, a saved
   place or a recent destination opens the same place card.
4. **Plan a route.** On the device by default (see
   [On-device routing](#on-device-routing-android)): Ferrostar's Valhalla
   adapter builds the request, Valhalla runs on the phone over the pack's
   routing tiles, and the adapter turns the answer (with lanes, banners, voice
   instructions, speed limits) into Ferrostar's route model. When no
   downloaded region covers the route (and Private mode is off), or with
   Routing set to **Always online**, the same request goes to a Valhalla
   server instead. guidance-core then adds inferred limits, lane strips, phrasing and
   junction schematics, once per route.
5. **Navigate.** GPS fixes (1 s while navigating, 2 s on foot) drive
   Ferrostar: step advance, off-route detection, reroute (on the device too).
   The positioning pipeline (below) decides what the map shows: held at a
   standstill, snapped to the route, estimated in a tunnel. The HUD shows
   the turn card with lanes, speed and limit, trip rail, alerts from the
   road-features index and, on motorways, highway mode (service areas and
   toll gates ahead on the road, rebuilt every 50 m). The camera eases once per fix instead of every
   frame, and not at all while the car is held. Near a maneuver with lane
   data the map draws its lanes, arrows and signboard
   ([Lane view](#lane-view-android)).
6. **Screen off.** A location foreground service keeps guidance and voice
   running and updates one ongoing notification only when its text changes;
   the map is not rendered.

## Online world and Private mode (Android)

```
  settings/OrbitSettings ─▶ settings/OnlineAccess.of()   (Private mode → none; blank URL → that one off)
        ├─ tiles   ─▶ map/BasemapChoice.choose(camera centre, zoom, regions, active)
        │               inside a region (zoom ≥ 5) → Local(PMTiles)  ·  else → Online(TileJSON)
        │               no online tiles → the active region, as before  ·  nothing → background only
        │             map/OrbitStyle: "omt" source URL, glyphs, OpenFreeMap credit
        │             map/MapHttp: MapLibre's OkHttp client; bundled glyph ranges answered from the APK
        ├─ search  ─▶ search/OnlineSearchPolicy: map centre in a downloaded region → only on tap
        │             search/OnlineSearch (Photon): 0.4 s debounce, one request in flight,
        │               map centre rounded to 0.01°, merged under the offline hits (SearchMerge)
        └─ routing ─▶ routing/OnlineRouting.fallback = ValhallaHttpServer
                        read by OfflineRouteProvider on every request and reroute:
                        no region holds the points, or the closest region finds no road → online
```

- **One gate.** Every online feature asks `OnlineAccess`; Private mode makes
  all three null, so nothing else needs to know about it. Private mode also
  forces Ferrostar's on-device core whatever the Routing setting is.
- **The map follows the camera.** The basemap is re-chosen when the camera
  comes to rest; a change is one style reload (theme, basemap and glyph URL
  form the style key), never a reload for a re-read region. A region holding
  the camera is always read from its file, so browsing and navigating inside
  it makes no tile request; zoomed out below 5 the world map takes over, so
  a region is not an island in an empty sea.
- **Glyphs.** On OpenFreeMap's map the style names its glyph server (same
  font stacks as the bundled ones); an interceptor on MapLibre's HTTP client
  answers the bundled Latin, Greek and Cyrillic ranges from the APK, so only
  other scripts are fetched. MapLibre draws CJK ideographs with the phone's
  own font. Over a downloaded region the bundled glyphs are used, offline.
- **Search inside a region stays on the phone.** With the map centre (else
  the position) inside a downloaded region's box, `OnlineSearchPolicy` keeps
  the query offline; the results end with **Search online for "…"**, which
  sends that one query when tapped. Outside the regions online results come
  as you type.
- **Labelled.** `MapController` reports online tile loading (from a style
  load, and while MapLibre draws partial frames, until a full frame or its
  idle event) for **Online map / Loading online
  map…**; search hits carry `online`; routes from the server are remembered
  by identity for **Online route**.
- **Tests stay offline.** The emulator tests set Private mode before the app
  starts; the online paths are unit-tested against a loopback server.

## On-device routing (Android)

```
AppViewModel ─▶ FerrostarCore ─ CustomRouteProvider (first route and every reroute)
                   │
          OfflineRouteProvider
            1. picks the region: the smallest whose box holds start and destination,
               else one both are within 2 km of, else the destination's region
            2. Ferrostar's Valhalla adapter builds the request JSON (same body as online)
            3. OfflineRouter ─▶ ValhallaMobileEngine ─JNI─▶ Valhalla (valhalla-mobile)
                                   reads <packs>/<id>/valhalla.json → <id>-valhalla.tar
            4. Ferrostar's adapter parses the OSRM-format answer
```

- **Engine.** [`io.github.rallista:valhalla-mobile`](https://github.com/Rallista/valhalla-mobile)
  0.6.6 (MIT): Valhalla built for Android's four ABIs with a small Kotlin
  API. Orbit passes Ferrostar's own request JSON and hands the raw answer back
  to Ferrostar's parser, so online and on-device routes go through the same
  code. The stripped native library is 7.6 MB (arm64); CI installs the NDK
  and fails the build if an unstripped one would be packaged.
- **Pack.** The routing file is the region's `<id>-valhalla.tar`, a Valhalla
  tile extract built by the pack builder and listed in `packs.json` as
  `routing`. It downloads with the rest of the region and is verified like
  every pack file.
- **Config.** `routing/ValhallaConfigWriter` writes `valhalla.json` next to
  the tar when the pack is installed or the tar changes: Valhalla's defaults
  with `mjolnir.tile_extract` pointing at the tar, the tile cache capped at
  64 MB, and every remote source (`tile_url`, traffic, elevation) removed.
- **Lifecycle.** One engine at a time: it is kept for the region routed last
  (reroutes reuse it) and closed when routing moves to another region or the
  pack is updated or deleted. Requests are serialised; nothing runs in the
  background.
- **Mode.** `routing/RoutingPrefs`: **On device first** (default) or
  **Always online**. On device first, a route no downloaded region covers
  (or one the closest region finds no road for, because the trip leaves
  it) goes to the online server through `routing/OnlineRouting` with the
  same body, outside Private mode; in Private mode the app says so and
  points to Offline regions.
- **Travel mode.** The costing (`auto`, `motor_scooter`, `bicycle`,
  `pedestrian`) and the mode's costing options are set on every request body
  by the on-device provider (`routing/TravelCosting.kt`), so reroutes keep
  the mode, also when the body goes to the online fallback; with **Always
  online** (Ferrostar's own HTTP provider) the server gets the costing only
  (see [Travel modes](#travel-modes-android)).

State: JVM unit tests cover config writing, engine reuse, region choice,
errors, the request body and the costing per mode; the pack's tar was routed
on a desktop with Valhalla's own service on the config the app writes, for
every mode. On the CI emulator (API 34, x86_64) the app downloads the
Amsterdam pack with its routing tiles, computes the route **on the device**,
drives it to arrival in simulation, and in the reroute scenario leaves the
route on fed GPS fixes and gets a new route from the device within 45 s,
with 0 bytes sent and no connection to anything but the test pack server.
On-device routing **has no published phone results yet**.

## Lane view (Android)

The tilted navigation map shows the next maneuver's lanes (Amap's
lane-level view), from the route data only:

```
OfflineRouteProvider (on device, and the online fallback)
   raw OSRM answer ─▶ lanes/RouteExtras.parse: intersections' lane lists, steps' destinations / exits / ref, admins
   on device only  ─▶ OfflineRouter.traceAttributes (valhalla-mobile, same tiles, no network):
                      edge.lane_count, road_class, use, traversability per shape index
   remembered per Ferrostar Route (by identity, last 16)
Ferrostar Route (always; the only source with Routing → Always online): banner lane strip, exit numbers, banner text
        │
lanes/RouteLanes.build, once per route and reroute ─▶ ManeuverLanes per step
        │   lanes at the maneuver (LANES) or only a count (COUNT), how far back the count holds,
        │   one-way or two-way, motorway-like, signpost (and a fork's other branch)
lanes/LaneView.select(travelled)  (per GPS fix: a scan of the maneuver positions)
        │   the next maneuver, within 1.2 km (motorway-like) or 500 m
lanes/LaneGeometry ─▶ lanes/LaneGeoJson  (when the shown maneuver changes)
        │   lane polygons 3.5 m wide in metres, dashed dividers, solid edges,
        │   arrow rows, ✕ marks, signboards (guidance-core GuideSigns colours)
MapController.setLaneView ─▶ "orbit-lanes" GeoJSON source ─▶ map/LaneLayers (7 layers, zoom ≥ 16)
```

- **Data.** Valhalla's OSRM answer has, per intersection, the lanes on the
  road entering it (`indications`, `valid`, `active`, `valid_indication`,
  only where OSM has `turn:lanes`), and per step `destinations`, `exits` and
  `ref` from the sign elements. Ferrostar's parser keeps the banner's lane
  strip (the maneuver's own intersection: `active`, and `active_direction`
  for every valid lane) and exit numbers, and drops the rest, so
  `OfflineRouteProvider` parses the answer it already holds a second time.
  OSM `lanes` (a count without arrows) is not in the route answer at all; on
  the phone one `trace_attributes` call per route over the same tiles gives
  it per edge. Lane access (`access:lanes`, `bus:lanes`, `psv:lanes`) reaches
  the app nowhere (not in Valhalla's answers, not in the pack's road
  features), so the ✕ for a lane the vehicle may not use is built and tested
  but has no data to show yet; live closures would need traffic data Orbit
  does not have.
- **No data, nothing drawn.** Without a lane list or a count the plain route
  line stays; a count alone draws the carriageway under the route line, with
  no lane advice. A ribbon reaches back only as far as the lane count holds
  (the intersections and edges on the approach), never past the previous
  maneuver, at most 300 m (motorway-like) or 150 m.
- **Placement.** On a one-way carriageway (the trace's `traversability`, or
  any motorway, ramp or fork) the route line is the carriageway's middle; on
  a two-way road the lanes lie on the driving side of the line (left in
  left-hand traffic); unknown is drawn centred.
- **Signs.** Exit number, route numbers and up to three places, in the
  country's guide-sign colours (`guidance-core` `signs/GuideSigns`: green in
  CN, US, AU, IN, JP motorways; blue in NL, DE, FR, GB motorways; neutral
  where Orbit has no rule). The text is drawn only where the map has the
  glyphs: bundled Latin, Greek and Cyrillic, CJK ideographs and Hangul from
  the phone's font (MapLibre's local ideograph rasterizer), anything else
  only with the online glyph server; otherwise that line is left out and the
  turn card shows it.
- **Cost.** Two GeoJSON updates per maneuver at most (shown, then cleared),
  none per frame; layers start at zoom 16; battery saver keeps only the sign.
  The lane layers are added to every style composition by `MapController`
  (not to the exported style), so in-place source changes leave them alone.
- **Accessibility.** The map visuals repeat the turn card's lane strip and the
  spoken guidance; the turn card stays the accessible source.

### 3D flyovers (design note)

**Built first, flat:** the style lifts bridges without 3D (Android README,
"Flyovers"; `map/Flyovers`): a blurred, screen-offset ground shadow under
every road bridge (one line layer, off in battery saver), wider and lighter
bridge casings, and bridges sorted by OSM `layer`. It needs no new tile
layer and adds no extrusion. The route then got levels (`map/RouteLevels`):
from the bridges and tunnels of its own edges (the on-device lane trace,
`edge.bridge` / `edge.tunnel`), it is drawn under the decks of flyovers it
passes beneath, over every deck where it rides one (with its own shadow),
and as one continuous, dimmed line under the ground roads in tunnels (it was
dashed, which on the tilted map read as a zebra crossing); unknown, it stays
on top. A
thin, faint copy of the ground and tunnel route still ahead is drawn over
the 3D buildings and decks, so nothing in front of the road hides where to
go.

**Built next: raised decks (step 1 and 2 below).** The pack pipeline writes
the raised road bridges as polygons (`infra/scripts/flyover_decks.py`, tile
layer `flyover_deck` at z14; infra/README.md, "Flyover decks"): width from
`width`, else `lanes` × 3.5 m + 1 m, else a class default; `level` from OSM
`layer`; the deck steps down over its last 60 m where it lands; since
version 2 also pillar footprints under bridges of 100 m or more
(`flyover_pillar`). The style extrudes them (`flyover-deck`: top 9 m on a
motorway, trunk or primary road, 7 m on a smaller one, 5.5 m more per level,
a 2.5 m slab, from zoom 14 and one and a half times as tall at 15, 0.85
opaque) after the bridges' lines and before the buildings, with a ground
shadow fill and the pillars, switched with the 3D buildings. About +1 % of a
city's map (Delhi NCR +0.21 MB, Amsterdam +0.07 MB; pillars +0.1 MB and
+6 kB). The route on a deck is drawn on it as a thin extrusion
(`map/RouteRibbon`): its bridges matched once against the deck polygons in
the loaded tiles, heights from the same formula (`map/DeckHeight`, tested
against the exported style), the flat bridge route faded under it from zoom
14.5. The car rides up with the deck through the follow camera's padding
(one term in a move it already makes). No per-frame work; off in battery
saver and with the 3D buildings off. Seen on the CI emulator
(`map3dDecksAndCity`); not measured on the battery benchmark yet.

Amap raises the route onto 3D flyover decks at interchanges. What it would
take in Orbit, from open data:

1. **Geometry per pack.** A Planetiler custom layer (`bridges`) in the pack's
   tiles at z15–z16: OSM `bridge=yes` ways of the road classes the car uses,
   buffered to polygons by their width (`width`, else `lanes` × 3.5 m, else
   a per-class default), with `layer=*` and the deck's height derived from it
   (about 6 m per layer above the ground; ramps interpolated from the
   connecting ways' layers along their length, since OSM has no deck
   heights). Roughly 1–3 % more map tiles for a city; nothing for rural areas.
2. **Drawing.** A `fill-extrusion` layer with `fill-extrusion-base` /
   `fill-extrusion-height` from those properties draws the decks and their
   side faces. MapLibre lines are always flat on the ground, so the route on
   a raised deck would need its own extrusion: the route slice on bridges
   buffered to a thin polygon and extruded a few centimetres above the deck
   (one more `fill-extrusion` layer from a GeoJSON source set per route, as
   the lane view's). The car sprite would have to rise with it (the puck is
   drawn on the ground plane).
3. **Cost.** Extrusions are drawn every frame with depth testing; on the
   navigation camera (30 fps, tilted) that is the most expensive layer type
   MapLibre has. It would be off in battery saver and only near interchanges
   (zoom ≥ 16, within 500 m of a maneuver on a bridge), measured with the
   battery benchmark (docs/battery-benchmark.md) before it ships.
4. **Tests.** Planetiler layer tests (buffer widths, layer to height,
   ramps), a JVM test for the route-on-deck slice, a style test for the
   layer order, and emulator screenshots of known interchanges (Amsterdam
   Coenplein, Delhi AIIMS flyover) compared with aerial imagery by eye.

## Travel modes (Android)

`nav/TravelMode.kt` is one table of per-mode rules, picked in the route sheet
and remembered in `settings/TravelPrefs` (on the phone):

| | Drive | Two-wheeler | Bike | Walk |
| --- | --- | --- | --- | --- |
| Valhalla costing | `auto` | `motor_scooter` | `bicycle` | `pedestrian` |
| Options | avoid highways, avoid tolls | avoid highways | quiet streets | shortest or quietest |
| Route colour, puck | by speed, 3D car | by speed, arrow | plain, arrow | plain, arrow |
| Camera | heading-up, zoom by speed, tilt near turns | same | heading-up, zoom 17–17.4, 30° tilt | north-up, flat |
| Speed sign, cameras, tolls | yes | yes | no | no |
| GPS interval navigating | 1 s | 1 s | 1 s | 2 s |
| Frame cap navigating (battery saver) | 30 (20) | 30 (20) | 20 (15) | 15 (10) |

Every mode is routed by the same Valhalla over the same pack tiles; the pack
builder clips by bounding box with no tag filter, so footways, cycleways and
moped access are in every pack. Details and the checked routes per mode:
[Android README](../apps/android/README.md#travel-modes).

## Positioning (Android)

GPS only: `location/GpsLocationProvider` uses `LocationManager`'s GPS
provider (no Play Services fused location, never the network provider on its
own). The
rate follows the situation: 1 s navigating, 2 s on foot, 5 s browsing
(10 s in battery saver), nothing in the background unless navigating or
recording. Browsing keeps ONE GPS request (and one passive listener) for the
whole time it wants the position (`location/BrowseRequest`: started when
browsing starts, kept as it is when the position turns old or current or a
passive, cached or network fix is shown, its interval changed in place by
registering the same listener again, which the platform replaces in one step;
`GpsLocationProvider.browseUpdates`). The request has no distance filter: the
browse stream skips fixes within 5 m of the last itself while a current GPS
fix is shown (`location/SameSpot`), and such a fix only renews the position's
age. Only a real start of browsing resets the positioner and reads the
last-known cache. Orbit's GPS requests and the last fix are counted in memory
(`location/GpsRequests`) for the No GPS bar's status line and the emulator test. While browsing, the app also listens to the passive
provider: fixes other apps or the system obtained anyway (a maps app's fix
indoors) reach the map without Orbit starting a scan, waking a radio or
sending anything; such a fix, like the last-known cache, never replaces a
newer or current GPS fix (`location/PositionAge.prefer`). A position with no
fix for a minute is drawn as an old one, a grey dot without direction
(`location/StaleWatch`, one check scheduled when it would turn old, no
ticking timer); while it is old every GPS fix goes on to the positioning,
so the first one comes through even where the phone was, without the request
changing.
The one exception is the phone's network location while the browse map has
no GPS fix (`location/NetworkAuto`, pure; `location/NetworkAutoWatch` keeps
its state). Once the GPS has searched 20 s on the map without a current fix
(an old position or none; at once on **Show my position**), a slim bar beside
the locate button (`ui/NoGpsBar`) says **No GPS yet** and the position's age,
and offers **Once** and **Always**. Once makes one request to the platform's
network provider (`location/NetworkAsk` → `location/NetworkLocation`:
`getCurrentLocation`, or one listener removed after its first fix below
Android 11; 15 s at most); the GPS stream keeps running. Always turns on the
setting `networkWhenNoGps` (Settings › Privacy, off by default) and asks once
now; while it is on, Orbit asks by itself when the map enters that state and
then at most once every 60 s while it lasts: one delay scheduled at a time,
none while a current GPS fix is shown, and only while Orbit is on screen on
the browse map (not navigating, not in a free drive), never in Private mode;
leaving the map or turning Private mode on also cancels a request under way.
Orbit itself sends nothing, but on many phones the network location service
looks the Wi-Fi and cell towers up online, which the bar's (i) and the
setting say. The answer goes through the same rule as any fix the phone
already had (`location/NetworkFix.outcome` over `PositionAge.prefer`: never
over a GPS fix less than a minute old, always over an old one), restarts the
browse positioner there (so the deadband never holds it at the old spot), and
is drawn as the live dot with an accuracy circle (`orbit-puck-accuracy`, a
circle layer on the puck source whose radius doubles per zoom level, for any
browse position 30 m rough or rougher), while the bar becomes a quiet label
("Rough position ±150 m · network", "GPS still searching"). The bar's (i), and
a tap on that label, show what the GPS is doing (`location/GpsStatusLine`): how
long Orbit's request has searched since it started or since the last fix, when
a GPS fix last reached Orbit (or none since it opened), satellites seen and used
and the strongest signal from `GnssStatus` (`location/SatelliteFeed`, listened
to only while that line is on screen), or that the phone's location is off. A tap moves the
map there; a position asked for by itself does only for the first one of a
stretch without GPS and only when the map was not dragged since
(`NetworkAuto.focuses`). It turns grey a minute later like any fix; the first
GPS fix replaces it and hides the bar. Other offline map apps fall back to the
network location by themselves indoors; Orbit asks first.
Between the fixes and the map sits a small pipeline of
plain Kotlin classes (`location/fusion/`, one `Positioner` per stream,
browsing and navigating), unit-tested with synthetic fix sequences:

```
GPS fix ─▶ DeadReckoningProvider ─▶ Ferrostar (progress, step advance, off-route, reroute)
   │        (after 2.5 s without a fix: positions along the route,          │ snapped point
   │         ≥ 40 m accuracy, up to 45 s, marked estimated)                 ▼
   └──────────────────────────────▶ Positioner
                                      1. StationaryDeadband — standing still: the same output object
                                      2. RouteSnapper — onto the route line, near the previous pass
                                      3. HeadingArbiter — course → route bearing → compass → none
                                    ─▶ HudState (held, estimated, heading, onRouteLine, travelled)
                                    ─▶ FollowCamera + puck (CameraModel.target(route, hud, speed))
```

- A held car hands the UI the very same HUD and `Location` objects, so no
  camera move is sent and no map frame is drawn at a red light.
- Dead-reckoned positions carry an accuracy above Ferrostar's step-advance
  and deviation limits, so prompts count down but no step advances and no
  reroute starts on a guess; the next real fix takes over.
- The rotation-vector sensor (`location/RotationHeadingSensor`) is used only
  when nothing better is available (navigating, slow, off the route), at
  5 Hz with batching; `location/CompassLifecycle` unregisters it at arrival,
  at every end of a trip and in the background.
- The puck shows what positioning knows: dimmed with a "GPS lost —
  estimating" chip while estimated, a dot without direction when there is no
  heading, the arrow or car otherwise; after a pan, MapLibre's own puck layer
  (`map/MapPuck`) shows the same state.

## Places and map links (Android)

`places/` keeps Home, Work, starred places and recent destinations in one
JSON file in the app's private storage (`files/places/places.json`, atomic
writes with a backup, no cloud backup). Links and shared text from other
apps reach `MainActivity` through intent filters (`geo:`,
`google.navigation:`, `om://map`, OpenStreetMap, osm.org, OsmAnd and Google
Maps web links, `ACTION_SEND` text) and are parsed on the phone by
`places/MapLinks.kt` and `places/SharedText.kt` — never fetched or expanded.
A position opens the place card (`ui/PlaceCard.kt`); a name becomes an
offline search. Share hands a plain `geo:` URI to the app the user picks.
Formats: [Android README](../apps/android/README.md#places).

## Region downloads (Android)

```
Offline regions / first-start card
   └▶ DownloadRequests (storage + network checks on Dispatchers.IO; a question, a refusal or a job)
        └▶ PackDownloads (process-wide queue, one region at a time; Backoff, NetworkRule, StorageCheck)
             └▶ service/DownloadService (dataSync foreground service, one progress notification)
                  └▶ PackStore.install (gzip copy checked while it arrives, kept compact, Range resume, SHA-256)
```

- `packs/RegionSuggest` orders the regions by the GPS position already on the
  phone; nothing about it is sent.
- `packs/NetworkRule`: over 50 MB (download size) on a metered network the
  user is asked first; a waiting download starts on Wi-Fi. The connectivity
  callback is registered only while a download waits.
- `packs/StorageCheck`: free space must cover the files still to fetch, the
  largest gzip copy and a 100 MB margin, checked before queuing and before
  each attempt.
- `region.json` lists the files verified so far and the kinds still pending:
  a first download is not installed (not on the map, not searched, not
  routed) until it is complete. The service holds no wake lock and stops
  when the queue is empty.

## About and licences (Android)

`ui/AboutScreen.kt` shows the version, the privacy summary, data
attribution (`ui/about/DataCredits.kt`), the feeds of each installed
timetable file (`ui/about/TransitCredits.kt`, from the file's `META`
section) and every open-source component in the APK. The component list is
written at build time by
[`apps/android/tools/licenses/licenses.gradle.kts`](../apps/android/tools/licenses/licenses.gradle.kts):
it walks the variant's resolved runtime classpath (plus the desugaring
runtime), reads each module's POM licence and the copyright lines of the
licence files inside its jar or AAR, and writes `dependencies.json` into the
APK's assets; results are cached per module and per classpath hash.
`DependencyLicensesTest` fails the build for a dependency without a
recognised licence, bundled text or copyright notice. The page reads only
local files. Details: [Android README](../apps/android/README.md#about-and-licences)
and [data-sources.md](data-sources.md#android-about-orbit-and-licences).

## Continuous integration

| Workflow | Runs on | Checks |
| --- | --- | --- |
| [`android.yml`](../.github/workflows/android.yml) (`Android`) | Pushes and pull requests that change `apps/android/`, the three packages or the workflow | Unit tests (including the licence check); debug APKs and minified release APKs per ABI (NDK installed, unstripped native libraries fail the build); APK sizes in the job summary; tracker, permission and size check ([`privacy_check.py`](../apps/android/tools/privacy/privacy_check.py)) on the debug APKs, and on the release APKs in a *tracker scan* job; a *reproducible release build* job that builds the release APKs again in another directory and compares them ([`compare_apks.py`](../apps/android/tools/repro/compare_apks.py)); the F-Droid store listing check ([`check_metadata.py`](../apps/android/tools/fdroid/check_metadata.py)); artifact **orbit-debug-apk**. Another job signs the minified release APKs for testers (project key from secrets, else the public test key), publishes them to the **android-test-latest** pre-release on pushes to `main` or `milestone-1`, verifies them and uploads **orbit-release-test-apk** ([releasing.md](releasing.md)) |
| [`android-e2e.yml`](../.github/workflows/android-e2e.yml) (`Android e2e`) | Pull requests and pushes to `main` that change `apps/android/` or the workflow, and by hand | API 34 AOSP emulator without Play Services. The drive test (`OrbitE2ETest`): pack download from a test pack server, offline search, on-device route, simulated drive to arrival, screenshots in day and night, idle frame counts, wake locks and alarms after navigation, the app's sockets for the whole run and bytes sent while driving. Then each scenario in a fresh app process (`ScenarioE2ETest`): a `geo:` link from another app to the place card and route options; a simulated walk (arrow puck, no speed sign); a reroute on the device after a wrong turn on GPS fixes fed through the test location provider, with 0 bytes sent. Artifacts **orbit-e2e-screenshots** and **orbit-e2e-report**. All pass (2026-11-29) |
| [`packs.yml`](../.github/workflows/packs.yml) (`Region packs`) | By hand, weekly, and on `milestone-1` pushes that change the workflow, `infra/scripts`, a region profile or the transit builder | Builds region packs (with timetables and gzip copies), runs the manifest and transit builder tests, publishes the files and `packs.json` to the `packs-latest` release |
| [`search.yml`](../.github/workflows/search.yml), [`guidance.yml`](../.github/workflows/guidance.yml), [`transit.yml`](../.github/workflows/transit.yml) | Changes to the package (for search also the index builder in `infra/scripts`, for transit also `infra/packs/transit`) | Each package's own tests; search also the index builder's tests and a sample index |
| [`ci.yml`](../.github/workflows/ci.yml) (`CI`) | Pull requests and pushes to `main` | Lint, types, tests and build of `apps/web`; shellcheck of `infra/scripts`; Compose file check |

Details of the Android checks and their limits:
[apps/android/tools/README.md](../apps/android/tools/README.md).

## How the web prototype relates

The web prototype (`apps/web`) is where UI and guidance ideas are tried quickly
before they go into the app. It was milestone 1 and keeps its role as a
playground:

- **Same data and requests.** It reads the same PMTiles, search and features
  files (served by the local nginx) and sends the same Valhalla requests the
  app sends, so routes and guidance behave alike.
- **Single source of styles and assets.** The Android map styles are exported
  from the web theme tokens (`apps/web/src/map/style.ts` →
  `apps/web/scripts/export-style.mjs`), and the 3D car sprites are rendered
  from the web car model (`apps/web/scripts/export-car-sprites.mjs`).
- **Ported logic.** The route model, progress, camera and HUD layout were
  designed to port; the Android HUD and camera are ports of the web ones.
- **Not a product build.** It needs servers (tiles, Valhalla, MOTIS), so the
  privacy and battery commitments for the app do not apply to it as such;
  its battery work (render only on change, 0 renders when stopped) is
  documented in [battery.md](battery.md).

## Principles that shape the architecture

- **Offline first:** a feature that can work from a pack must work from a pack.
- **Small and light:** few dependencies, no Play Services, styles and sprites
  precomputed at build time instead of rendered at run time.
- **Battery budgets:** render only when the picture changes; GPS rate follows
  the situation; nothing runs in the background except active guidance.
- **Global defaults:** driving side, units, sign styles and formats come from
  the region's country and the device locale; no country is a special case in
  code.
- **Open and self-hostable:** every format is documented in the repository and
  every server can be run by anyone.
