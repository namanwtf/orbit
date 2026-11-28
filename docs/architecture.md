# Architecture

Orbit is an offline-first app. Everything a trip needs — map, search, road
features, routing, transit timetables — comes from **region packs** built from
open data and downloaded to the phone. Servers are optional or replaceable,
and anyone can self-host each one with open-source software. This page shows the parts, how data flows between them, and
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
                                  (transit: optional entry, not published yet)
                                                                               │
                                                                               ▼ HTTPS, user-started
  ┌──────────────────────────── Android app (apps/android) ───────────────────────────────┐
  │ Compose UI · HUD · settings          ← state ←  AppViewModel                           │
  │ MapLibre Native  ← pmtiles://file:// ← PackStore (download, resume, verify SHA-256)    │
  │ Ferrostar core (route following, off-route, step advance) ← OfflineRouteProvider       │
  │   └ valhalla-mobile (Valhalla on the phone, JNI) ← valhalla.json ← <id>-valhalla.tar   │
  │ search-core ← <id>-search.json      transit-core ← <id>-transit.bin                    │
  │ guidance-core (limits, lanes, phrasing, junctions)  GPS (LocationManager) · TTS        │
  │ foreground service: screen-off guidance + one ongoing notification                     │
  └────────────────────────────────────────────────────────────────────────────────────────┘
        │ optional, opt-in, self-hostable
        ▼
  MOTIS (live transit, planned) · Valhalla (Online server setting) · pack mirror
```

## Parts

### Apps

| App | State | Stack |
| --- | --- | --- |
| [`apps/android`](../apps/android) | v0.1 in progress: builds and passes its unit tests in CI; on-device routing, offline search, guidance-core and offline transit are built and unit-tested, not yet run on a phone; on the CI emulator a region download, offline search and an on-device route work | Kotlin, Jetpack Compose, MapLibre Native 13.8, Ferrostar core 0.59, Valhalla via valhalla-mobile 0.6.6; Android 8.0+; no Google Play Services |
| iOS | Later milestone | SwiftUI, MapLibre Native, Ferrostar — sharing packs and pack contract with Android |
| [`apps/web`](../apps/web) | Prototype (milestone 1 done) | Vite, React, TypeScript, MapLibre GL JS |

The Android app is organised by concern: `packs/` (manifest contract,
download, verify, store), `routing/` (on-device Valhalla, routing mode),
`map/` (style loading, MapLibre controller), `nav/` (Ferrostar engine, HUD
model, camera, maneuvers), `service/` (foreground guidance service),
`location/` (GPS only, GNSS status), `search/` (search-core over the pack's
index), `guidance/` (guidance-core per route, offline country lookup),
`transit/` (timetable file, transit-core journeys), `theme/` (sun times, Auto
theme), `ui/` (Compose screens and HUD). See the
[Android README](../apps/android/README.md).

### Shared Kotlin packages

Logic that is not about Android UI lives in plain Kotlin/JVM libraries under
`packages/`, so it can be unit-tested and benchmarked on any JVM in CI, reused
by every Kotlin client, and kept free of Android dependencies:

| Package | Does | Input |
| --- | --- | --- |
| `packages/search-core` | Offline place search: normalisation, transliteration across scripts, typo tolerance, ranking by importance and distance; public query benchmark | `<id>-search.json` |
| `packages/transit-core` | Offline public transport: reads transit packs and plans journeys with RAPTOR, walking transfers included | `<id>-transit.bin` |
| `packages/guidance-core` | Guidance logic: default speed limits by country and road type, lane inference, junction schematics, English maneuver phrasing with metric and imperial distances | Route + pack data |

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

iOS will reach the same logic either through Kotlin Multiplatform or a port,
decided when iOS work starts.

### Pack builder

[`infra/`](../infra) turns open data into region packs. A region is one profile
(`infra/regions/<id>.env`: name, bounding box, country, driving side, OSM
extract). For each region it:

1. downloads the OSM extract and clips it to the box (osmium);
2. builds vector tiles with Planetiler (OpenMapTiles schema) into PMTiles v3;
3. builds a Valhalla routing tile extract, with country polygons so each road
   gets its country's rules (driving side, defaults);
4. builds the search index and the road-features index (speed cameras, tolls,
   services, exits, parking, fuel, charging) from the same clip;
5. writes the region's manifest entry with size and SHA-256 of each file.

The transit pack builder (`infra/packs/transit`)
turns the region's open GTFS feeds (from the Transitous feed lists) into a
compact timetable pack for `transit-core`. It runs on its own today. The app
already reads an optional `transit` file entry for a region in `packs.json`
(contract in the [Android README](../apps/android/README.md#public-transport-offline));
the Region packs workflow does not publish timetable files yet.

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
| Static file host (default: GitHub Releases, which is not open source; any nginx, CDN or object store can replace it) | Region packs | When the user downloads or updates a pack |
| Valhalla | Online routing | Only with Settings → Routing → **Online server** (opt-in, off by default); never a silent fallback |
| MOTIS | Live transit times; transit routing in the web prototype | Opt-in (planned in the app; the app plans transit journeys offline) |
| nginx + Valhalla + Vite (Docker Compose) | Local development stack | Development only |

No server holds user data. What each call sends is listed in the
[privacy charter](privacy-charter.md#network-calls).

## Data flow of a trip (Android)

1. **Get a region.** The user opens *Offline regions*; the app fetches
   `packs.json`, the user picks a region, files download with resume and are
   checked against size and SHA-256 before use.
2. **See the map.** MapLibre Native reads the PMTiles archive straight from app
   storage (`pmtiles://file://…`) with Orbit's styles (exported from the web
   theme tokens) and bundled glyphs. No tile server involved.
3. **Find a place.** The search index of the active region answers every
   keystroke on the device.
4. **Plan a route.** On the device by default (see
   [On-device routing](#on-device-routing-android)): Ferrostar's Valhalla
   adapter builds the request, Valhalla runs on the phone over the pack's
   routing tiles, and the adapter turns the answer (with lanes, banners, voice
   instructions, speed limits) into Ferrostar's route model. With the
   **Online server** setting the same request goes to a Valhalla server
   instead. guidance-core then adds inferred limits, lane strips, phrasing and
   junction schematics, once per route.
5. **Navigate.** GPS fixes (1 s while navigating) drive Ferrostar: step advance,
   off-route detection, reroute (on the device too). The HUD shows the turn
   card with lanes, speed and limit, trip rail, alerts from the road-features
   index. The camera eases once per fix instead of every frame.
6. **Screen off.** A location foreground service keeps guidance and voice
   running and updates one ongoing notification only when its text changes;
   the map is not rendered.

## On-device routing (Android)

```
AppViewModel ─▶ FerrostarCore ─ CustomRouteProvider (first route and every reroute)
                   │
          OfflineRouteProvider
            1. picks the smallest installed region whose box holds start and destination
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
- **Mode.** `routing/RoutingPrefs`: **On device** (default) or **Online
  server** (opt-in). With On device and no covering region the app says so
  and points to Offline regions; it does not fall back to a server.

State: JVM unit tests cover config writing, engine reuse, region choice,
errors and the request body; the pack's tar was routed on a desktop with
Valhalla's own service on the config the app writes. An instrumented test
(`OfflineRoutingDeviceTest`, with a reroute and a 0-bytes check) exists.
The emulator workflow's first runs (API 34, x86_64) downloaded the Amsterdam
pack with its routing tiles and computed the route **on the device**, with no
connection to anything but the test pack server; they stopped at the start of
the simulated drive, so reroutes have not run yet. On-device routing **has
not run on a phone yet**.

## Continuous integration

| Workflow | Runs on | Checks |
| --- | --- | --- |
| [`android.yml`](../.github/workflows/android.yml) (`Android`) | Changes to `apps/android/`, the three packages or the workflow | Unit tests; debug APKs and minified release APKs per ABI (NDK installed, unstripped native libraries fail the build); APK sizes in the job summary; tracker, permission and size check ([`privacy_check.py`](../apps/android/tools/privacy/privacy_check.py)); artifact **orbit-debug-apk** |
| [`android-e2e.yml`](../.github/workflows/android-e2e.yml) (`Android e2e`) | Pull requests and pushes to `main` that change `apps/android/` or the workflow, and by hand | API 34 AOSP emulator without Play Services: pack download from a test pack server, offline search, on-device route, simulated drive, screenshots in day and night (artifact **orbit-e2e-screenshots**), idle frame counts, wake locks and alarms after navigation, the app's sockets for the whole run (report in **orbit-e2e-report**). New: its first runs pass up to the route options and stop at the start of the simulated drive |
| [`packs.yml`](../.github/workflows/packs.yml) (`Region packs`) | By hand, weekly, and when the workflow file changes on `milestone-1` | Builds region packs, runs the manifest tests, publishes the files and `packs.json` to the `packs-latest` release |
| [`search.yml`](../.github/workflows/search.yml), [`guidance.yml`](../.github/workflows/guidance.yml), [`transit.yml`](../.github/workflows/transit.yml) | Changes to the package (for transit also `infra/packs/transit`) | Each package's own tests |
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
