# apps/android — Orbit for Android (v0.1)

Kotlin + Jetpack Compose + [MapLibre Native](https://github.com/maplibre/maplibre-native)
+ [Ferrostar](https://github.com/stadiamaps/ferrostar) core + on-device
[Valhalla](https://github.com/valhalla/valhalla) ([valhalla-mobile](https://github.com/Rallista/valhalla-mobile)).
Offline-first: once a region pack is downloaded, the map, place search, road
alerts and routing (including reroutes) work with no network. Android 8.0+
(API 26), target API 36. No Google Play Services.

## Install a test build

Every push that touches `apps/android/` builds debug APKs in GitHub Actions
(`.github/workflows/android.yml`).

1. Open the repository's **Actions** tab → **Android** → the latest run.
2. Download the artifact **orbit-debug-apk** and unzip it.
3. Install the APK for your phone's CPU — almost every phone is **arm64-v8a**:
   `adb install -r app-arm64-v8a-debug.apk` (or open the file on the phone and
   allow installs from that source). `x86_64` is for the emulator.

The debug build installs next to a future release build (`org.orbitmaps.app.debug`).

## Build locally

JDK 21 and an Android SDK with `platforms;android-37.2`, `build-tools;36.0.0` and
`ndk;28.2.13676358`. The NDK is only used to strip debug symbols from the
prebuilt native libraries; without it the routing library goes into the APK
unstripped (133 MB instead of 7.6 MB for arm64) and the build prints a warning
(`-Porbit.requireStrippedNativeLibs=true` turns it into an error, for CI):

```bash
cd apps/android
export ANDROID_HOME=/path/to/android-sdk
./gradlew assembleDebug          # app/build/outputs/apk/debug/app-<abi>-debug.apk
./gradlew testDebugUnitTest      # JVM unit tests
```

With the local data stack running (`infra/docker-compose.yml`), the same tests
also check the parsers against real indexes and install a real pack from a local
pack server (both skipped when the variables are unset):

```bash
ORBIT_DATA_URL=http://localhost:8080 ORBIT_PACKS_URL=http://localhost:8080/packs/ ./gradlew testDebugUnitTest
```

APK sizes (one APK per ABI, native libraries stripped with the NDK above):

| | arm64-v8a | armeabi-v7a | x86_64 |
| --- | --- | --- | --- |
| debug, unminified | 40.8 MB | 35.3 MB | 41.8 MB |
| release, minified (`./gradlew assembleRelease`, unsigned) | 25.4 MB | 19.9 MB | 26.5 MB |

Native libraries are stored uncompressed (page-aligned, not extracted on
install), so they count at full size: MapLibre 13.1 MB, Valhalla 7.6 MB,
Ferrostar 1.5 MB (arm64). On-device routing added 9.0 MB (31.8 → 40.8 MB) to the arm64 debug
APK and 8.2 MB (17.2 → 25.4 MB) to the release APK (the native library plus valhalla-mobile's
Kotlin side: Moshi with kotlin-reflect and the Valhalla/OSRM models). The
release APK is within the 40 MB arm64 budget; the unminified debug APK is just
over it.

Map styles come from the web app's theme tokens; after changing
`apps/web/src/map/style.ts`, re-export them:

```bash
node apps/web/scripts/export-style.mjs      # writes app/src/main/assets/styles/*.json
```

The car sprites are rendered from `apps/web/src/map/car3d.ts` with Playwright's
Chromium (software WebGL, no GPU needed):

```bash
cd apps/web && npm ci && node scripts/export-car-sprites.mjs   # writes app/src/main/assets/car/*.png
```

## What v0.1 does

- **Map**: MapLibre Native in Compose with Orbit's night and day styles (same layer
  stack and palette as the web app). Theme **Sunset** (default: night colors from
  sunset to sunrise where you are), **System** (device dark mode), Night or Day.
- **Region packs (offline)**: the region list (`packs.json`) and files come from the
  `packs-latest` GitHub release by default; the base URL is configurable (e.g.
  `http://10.0.2.2:8080/packs/` for a local pack server reached from the emulator).
  Each file is checked against the manifest's size and SHA-256 before use;
  interrupted downloads resume; updates download only changed files; sizes and
  delete are in the Offline regions screen. A region download includes its
  routing tiles (`<id>-valhalla.tar`); regions installed before that show an
  update until the routing file is fetched. The map reads the PMTiles archive
  straight from app storage (`pmtiles://file://…`). Labels use bundled Noto Sans
  glyphs (Latin, Greek, Cyrillic); a glyph URL can be set for other scripts.
- **Location without Play Services**: `LocationManager` GPS provider only (never the
  network provider). 1 s fixes while navigating, 5 s while browsing (10 s in
  battery saver), nothing while the app is in the background and not navigating.
- **Search**: instant offline suggestions from the pack's search index, ranked like
  the web app (whole-name prefix, word prefix, substring; then importance and
  distance). Long-press the map to drop a destination pin.
- **Routing**: 1–3 route options (Recommended, Fastest, Shortest) with duration,
  distance and main roads, costing `auto`. Settings → Routing:
  - **On device (offline)**, the default: Valhalla runs on the phone over the
    downloaded region's routing tiles, for the first request and every reroute.
    No network call is made (see [On-device routing](#on-device-routing)).
  - **Online server**, opt-in and labelled as such: the same request goes to the
    Valhalla server set there (default the FOSSGIS public server
    `https://valhalla1.openstreetmap.de`, light use only; a local stack is
    `http://10.0.2.2:8002` from the emulator). It is never used as a silent
    fallback: when no downloaded region covers a route in on-device mode, the app
    says so and points to Offline regions or this setting.
- **Navigation** (Ferrostar `FerrostarCore` drives the state: step advance,
  off-route detection, automatic reroute):
  - turn card with distance, maneuver icon (driving-side aware roundabouts and
    U-turns), road, lane strip from the banner lane data and a "Then" hint;
  - current speed with the posted limit (Valhalla `maxspeed` annotations), red when
    speeding; Vienna-style round sign, rectangular sign in the US and Canada;
  - vertical trip rail on the right (route colored by expected speed, driven part
    grey, car moving up to the flag) that never overlaps the top card or the
    bottom pill;
  - bottom trip pill: distance and time left, arrival time, end, mute;
  - compass ring with N/E/S/W around the car, north-locked while the map turns
    heading-up and lying flat on the tilted map;
  - heading-up camera with zoom by speed and extra tilt and zoom near maneuvers
    (port of the web camera), re-center after you pan;
  - speed-camera alerts from the pack's road features (spoken and shown);
  - the web app's 3D car as pre-rendered sprites, one per 5° of map pitch
    (`apps/web/scripts/export-car-sprites.mjs`, under 7 KB each), so the car
    costs no 3D work on the phone; a 2D arrow when switched off.
- **Simulation**: "Simulate" on the route sheet (or the Settings switch) drives the
  route with Ferrostar's `SimulatedLocationProvider`, at 1×/2×/4×, no GPS needed.
- **Voice**: Android TextToSpeech (English instructions, regional English voice when
  installed), with audio ducking.
- **Screen off**: a location foreground service with one silent ongoing
  notification (next maneuver, distance, ETA, End button); it is re-posted only
  when its text changes, at most every 4 s for the countdown.
- **Units**: metric or imperial (Auto: miles in the US, UK, Liberia and Myanmar;
  feet in the US, yards in the UK), 12/24 h clock from the device.

## On-device routing

```
AppViewModel ─ requestRoutes ─▶ FerrostarCore (CustomRouteProvider; reroutes too)
                                   │
                    OfflineRouteProvider
                      1. picks the smallest installed region whose bbox holds start and destination
                      2. Ferrostar's Valhalla adapter builds the request JSON (same body as online)
                      3. OfflineRouter ─▶ ValhallaMobileEngine ─JNI─▶ libvalhalla-wrapper.so
                                              reads <packs>/<id>/valhalla.json → <id>-valhalla.tar
                      4. Ferrostar's adapter parses the OSRM answer (steps, lanes, banners, voice, limits)
```

- **Engine**: [`io.github.rallista:valhalla-mobile`](https://central.sonatype.com/artifact/io.github.rallista/valhalla-mobile)
  0.6.6 (MIT), Valhalla built for Android (arm64-v8a, armeabi-v7a, x86, x86_64)
  with a small Kotlin API. Orbit uses `Valhalla(configPath)` and `routeRaw(json)`,
  so it sends Ferrostar's own request JSON and hands the raw OSRM answer back to
  Ferrostar's parser; nothing is re-mapped by hand.
- **Config**: `routing/ValhallaConfigWriter` writes `valhalla.json` next to the
  pack's tar when the pack is installed (and again if the tar changed): the
  library's bundled defaults (written by Valhalla's `valhalla_build_config`)
  with `mjolnir.tile_extract` set to the tar, the tile cache capped at 64 MB, and
  `tile_url`, `traffic_extract` and elevation removed, so it cannot fetch
  anything.
- **One engine at a time**: building one opens and indexes the tar, so the engine
  of the region routed last is kept for later requests and reroutes and closed
  when routing moves to another region, the pack is updated (tar size or time
  changed) or deleted. Requests are serialised; nothing runs in the background.
- **Errors** are shown as plain words: no covering region (download it or switch
  to Online server), a region without routing data (update it), no road near a
  point, no route found, or the native library failing to load.

Tests:

- JVM unit tests (`app/src/test/.../routing/`): config writing (paths, no network
  keys, idempotent rewrite), engine reuse and replacement, region choice, error
  wording, the provider's flow with a stand-in adapter, and the request body
  against one captured from Ferrostar 0.59.0's Rust adapter.
- `PackRoutingTest` routes Amsterdam Centraal → Schiphol over the **pack's tar**
  with the app's request, through Valhalla's own `valhalla_service` started on the
  config the app writes (skipped unless `ORBIT_PACK_VALHALLA_URL` is set):

  ```bash
  mkdir -p /tmp/orbit-pack/amsterdam && cp infra/data/packs/amsterdam-valhalla.tar /tmp/orbit-pack/amsterdam/
  ORBIT_ROUTING_TAR=/tmp/orbit-pack/amsterdam/amsterdam-valhalla.tar \
    ./gradlew testDebugUnitTest --rerun --tests '*ValhallaConfigWriterTest'     # writes /tmp/orbit-pack/amsterdam/valhalla.json
  docker run -d --rm -p 8012:8002 -v /tmp/orbit-pack:/tmp/orbit-pack:ro --entrypoint valhalla_service \
    ghcr.io/valhalla/valhalla-scripted:latest /tmp/orbit-pack/amsterdam/valhalla.json 1
  ORBIT_PACK_VALHALLA_URL=http://localhost:8012 ./gradlew testDebugUnitTest --rerun --tests '*PackRoutingTest'
  ```

  (`--rerun`: the variables are not task inputs, so a cached, skipped result
  would be reused.) Result here (Valhalla 3.9.3, pack built 2026-11-28): 3 routes in about 150 ms, first
  26.8 km / 20.5 min, lanes on 266 intersections, speed limits on 1881 segments.
  Ferrostar 0.59.0's parser (its Rust crate, run on the host) reads that answer as
  3 routes with 12/14/16 steps, banners and spoken instructions on every
  maneuver and lane data on 8–10 steps per route.
- `app/src/androidTest/.../OfflineRoutingDeviceTest` runs the real path on an
  emulator or phone (native library, Ferrostar adapter), including a reroute,
  and asserts that the app's UID sent and received 0 bytes meanwhile:

  ```bash
  adb push infra/data/packs/amsterdam-valhalla.tar /data/local/tmp/
  ./gradlew connectedDebugAndroidTest \
    -Pandroid.testInstrumentationRunnerArguments.orbitRoutingTar=/data/local/tmp/amsterdam-valhalla.tar
  ```

## Battery

- MapLibre renders only when something changes; while navigating the camera eases
  once per GPS fix instead of being driven every frame. Frame cap: 30 fps
  navigating (20 in battery saver), 60 browsing (30 in battery saver). Battery
  saver follows the system power-save mode too.
- The car, compass ring and HUD are Compose overlays: camera motion only redraws
  their layers, it does not recompose the screen.
- Keep-screen-on only while navigating. GPS stops when the app is not visible
  unless you are navigating; browsing uses a 5 m distance filter.
- No background work, no polling, no wake locks besides the navigation service.

## Privacy

- **No analytics, no crash reporting, no ads, no account, no Google Play Services.**
  MapLibre Native has no telemetry; there is nothing to opt out of.
- The `INTERNET` permission is used for exactly two things, both started by you:
  1. downloading region packs (from the pack server in Settings), and
  2. only with Routing set to **Online server**: route requests to the Valhalla
     server in Settings — these send the start and destination of the route you
     asked for, nothing else. Rerouting after a wrong turn sends your current
     position and the destination.
- With the default **On device** routing, the map, search, routing, rerouting,
  road alerts and spoken guidance never use the network: navigating makes 0
  network calls. The on-device core is even given an HTTP client that refuses
  every request, and the Valhalla config written for the pack has no tile URL.
- Location comes from GPS only and is never stored or sent anywhere, except as the
  start of a route request in Online server mode.
- No cloud backup or device transfer of app data (`allowBackup=false`, data
  extraction rules exclude everything). HTTPS only, except the local dev hosts
  `10.0.2.2` / `localhost` (and any host in debug builds, for a LAN dev server).

## Not done yet

- On-device routing has not run on a phone or emulator yet: its JVM tests, the
  host check below and the APK build pass, the instrumented test is written but
  not run. Routes across two regions, and regions whose packs do not include
  routing tiles, need the Online server mode.
- Junction views, lane-level route ribbon, speed-limit inference where OSM has no
  `maxspeed`, heading arbiter / stationary deadband, flyover vs road-below
  switching.
- Public transport, multi-stop routes, saved places, CarPlay /
  Android Auto, other UI languages, offline neural voices.
- Downloads run while the app process lives (no WorkManager yet); one region is
  shown on the map at a time (the app switches when you drive into another
  installed region).
- Release signing and a minified release build in CI; battery benchmark against
  Organic Maps (docs/battery.md).
- iOS is a later milestone.

## Layout

```
app/src/main/java/org/orbitmaps/app/
  OrbitApp.kt, MainActivity.kt, AppViewModel.kt   app wiring and UI state
  packs/      packs.json contract, download + verify + store
  routing/    on-device Valhalla: config writer, engine, Ferrostar route provider, mode setting
  map/        style loading (assets/styles), MapLibre controller
  nav/        Ferrostar engine, HUD model, camera, maneuvers, notification bridge
  service/    foreground navigation service
  location/   GPS-only location provider
  search/     offline place index
  features/   road features along a route
  ui/         Compose screens and HUD
app/src/main/assets/
  styles/     exported from apps/web (do not edit by hand)
  car/        3D car sprites exported from apps/web
  glyphs/     Noto Sans PBF glyph ranges (SIL OFL)
```
