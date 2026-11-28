# apps/android — Orbit for Android (v0.1)

Kotlin + Jetpack Compose + [MapLibre Native](https://github.com/maplibre/maplibre-native)
+ [Ferrostar](https://github.com/stadiamaps/ferrostar) core. Offline-first: once a
region pack is downloaded, the map, place search and road alerts work with no
network. Android 8.0+ (API 26), target API 36. No Google Play Services.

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

JDK 21 and an Android SDK with `platforms;android-37.2` and `build-tools;36.0.0`:

```bash
cd apps/android
export ANDROID_HOME=/path/to/android-sdk
./gradlew assembleDebug          # app/build/outputs/apk/debug/app-<abi>-debug.apk
./gradlew testDebugUnitTest      # JVM unit tests
```

The shared libraries in `packages/` (`search-core`, `guidance-core`,
`transit-core`) are part of the build: `settings.gradle.kts` includes them as
Gradle composite builds with dependency substitution, so the app always
compiles them from source (no publishing step) and CI rebuilds the app when
they change. Their own tests run in their own builds
(`cd packages/<name> && ./gradlew test`).

With the local data stack running (`infra/docker-compose.yml`), the same tests
also check the parsers against real indexes and install a real pack from a local
pack server (both skipped when the variables are unset):

```bash
ORBIT_DATA_URL=http://localhost:8080 ORBIT_PACKS_URL=http://localhost:8080/packs/ ./gradlew testDebugUnitTest
```

APK sizes (debug, unminified, one APK per ABI): arm64-v8a 33.5 MB, armeabi-v7a
29.2 MB, x86_64 33.9 MB. Most of it is the MapLibre renderer (13 MB, stored
uncompressed so it is not extracted on install) and unminified debug code; a
minified release build (`./gradlew assembleRelease`, unsigned) is 18.6 MB for
arm64-v8a. The three shared libraries add about 0.1 MB to the release APK
(+99.9 KB for arm64-v8a) and about 0.4 MB to the debug APK.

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
  delete are in the Offline regions screen. The map reads the PMTiles archive
  straight from app storage (`pmtiles://file://…`). Labels use bundled Noto Sans
  glyphs (Latin, Greek, Cyrillic); a glyph URL can be set for other scripts.
- **Location without Play Services**: `LocationManager` GPS provider only (never the
  network provider). 1 s fixes while navigating, 5 s while browsing (10 s in
  battery saver), nothing while the app is in the background and not navigating.
- **Search**: instant offline suggestions from the pack's search index with
  `packages/search-core` (see [Search](#search)). Long-press the map to drop a
  destination pin.
- **Public transport**: offline journeys from the region's timetable pack with
  `packages/transit-core` (see [Public transport](#public-transport-offline)).
- **Routing**: Ferrostar's Valhalla adapter, 1–3 route options (Recommended,
  Fastest, Shortest) with duration, distance and main roads. The server is set in
  Settings; the default is the FOSSGIS public server
  (`https://valhalla1.openstreetmap.de`, light use only), clearly labelled as an
  **online, temporary option until on-device routing**. A local stack is
  `http://10.0.2.2:8002` from the emulator.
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

## Search

`search/PlaceIndex` streams the region's `<id>-search.json` into search-core's
index once per region (off the main thread) and answers every keystroke from
memory, offline:

- typos (`vondelprk`), abbreviations (`dam sq`, `sec 18 noida`, `saint pancras
  intl`), compound words, name variants (`gurgaon` finds *Gurugram*; the
  result shows the variant that matched), Devanagari, Cyrillic, Greek and CJK
  input and transliterated Latin (`nai dilli`);
- ranking by match quality, then importance, then distance from the GPS fix or
  the map centre.

Keystrokes run on one background worker; each keystroke cancels the previous
query, so there is no debounce delay and only the latest results are shown.
On a desktop JVM a single query took 12 ms on the full Amsterdam index (30k
places, first query, cold) and 2 ms on Delhi NCR (37k places), measured by
`LocalDataTest` against the local data stack; phones are a few times slower. The same pass over the file builds a coarse grid of named
places (`PlaceDensity`) that guidance uses as its urban/rural signal.

## Guidance

`guidance/RouteGuidance` runs `packages/guidance-core` once per route (and
after each reroute), never per frame, and feeds the HUD model (`nav/HudState`):

- **Inferred speed limits.** Where Valhalla's annotation has no `maxspeed`
  (and the road is not `maxspeed=none`), a limit from guidance-core's
  per-country defaults. The road class is guessed from Valhalla's expected
  speed on the segment (the route model has no OSM highway class), urban or
  rural from the pack's place density (without a search index: slow road =
  urban). The country comes from the region pack when it declares one, else
  from an offline bounding-box lookup (`CountryLocator`; coarse near borders,
  unknown countries give nothing). The result is `HudState.inferredSpeedLimit`,
  flagged `inferred = true` with a confidence; values below 0.15 are not
  shown. Posted limits stay in `HudState.speedLimit`, so no screen can show a
  guess as a posted sign. *UI hand-off:* the speed sign (`ui/NavHud.kt`, owned
  by the UX work) should draw `HudState.shownSpeedLimit` in a lighter style
  when `inferred` is true; until then only posted limits are drawn.
- **Lanes.** The banner's lanes become guidance-core's `LaneStrip`
  (`HudState.laneStrip`: recommended / valid / not valid, highlighted arrow).
  Inference from the OSM lane count is wired (`ApproachTags` hook, tested) but
  has no data source yet: Ferrostar's route model carries no OSM tags or lane
  counts. On-device Valhalla can provide them (trace attributes over the
  pack's tiles).
- **Phrasing.** English turn card and voice text (`HudState.instruction`:
  banner, detail, spoken) in metric, US (feet, miles) or UK (yards, miles)
  units following the units setting, with lane advice, "Then …" for close
  maneuvers, signposted destinations, exit numbers, arrival side and landmarks
  from the pack's road features ("after the fuel station"). *Voice hand-off:*
  spoken prompts are still Valhalla's text through Ferrostar's
  `spokenInstructionObserver` in `nav/NavigationEngine.kt`; switching the voice
  to `instruction.spoken` belongs to that file's owner.
- **Junction views.** For forks and motorway exits, guidance-core's junction
  schematic (heading-up vector paths in a unit box) is in `HudState.junction`
  within 800 m of the junction, ready for the UI to draw. The route data only
  has the route's own geometry, so the branch not taken is placed where such
  junctions usually have it (`branchesInferred = true`: draw it muted).

**Pack contract (proposed, for infra):** a region entry in `packs.json` may
carry `"country": "NL"` (the profile's `COUNTRY`, ISO 3166-1 or 3166-2).
Guidance already prefers a declared country over the bounding-box lookup
(`CountryLocator.resolve`); the packs parser and `region.json` need to keep
the field once the builder writes it.

## Public transport (offline)

The **Public transport** map button (and **Transit** next to Directions)
opens a sheet over the map. Journeys are planned on the phone with
`packages/transit-core` (RAPTOR, with walking access, egress and transfers)
from the GPS fix, or the map centre without one, to the chosen destination:
departure and arrival times in the timetable's time zone, duration, changes,
walking distance, line badges in the feed's colours (a colour per mode
otherwise), and per leg the line, direction, boarding stop and platform,
alighting stop and number of stops. The selected journey is drawn on the map
(rides in their line colour stop to stop, walking dotted). −15/+15 min shift
the departure. Times are scheduled times; there is no live data.

**Pack contract.** A region's timetables are an optional file in `packs.json`:

```json
"files": { "map": {…}, "search": {…}, "features": {…}, "routing": {…},
           "transit": {"name": "amsterdam-transit.bin", "bytes": 1234567, "sha256": "…"} }
```

built by `infra/packs/transit` (`python -m orbit_transit region <id>`, format
"ORTP" v1). Regions without timetables have no `transit` entry. The app reads
the entry itself (`transit/TransitPacks`), so the packs workflow can start
publishing it without an app change. The file is fetched only when the user
taps **Check for timetables** (one request for `packs.json` on the pack server
in Settings) and then **Download timetables**; it is verified against size and
SHA-256 and stored in `files/transit/<region>/`, apart from the region folder,
so a map update keeps it; deleting the region deletes it. A file named
`<id>-transit.bin` inside the region folder is used too, should the pack
installer store it there later. Without timetables the sheet says
**No offline timetables for this region yet**.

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
- The `INTERNET` permission is used for exactly three things, all started by you:
  1. downloading region packs (from the pack server in Settings),
  2. route requests to the Valhalla server in Settings — these send the start and
     destination of the route you asked for, nothing else. Rerouting after a wrong
     turn sends your current position and the destination, and
  3. on the transit sheet, **Check for timetables** (fetches `packs.json`) and
     **Download timetables** (the region's timetable file), from the same pack
     server; nothing else is sent.
- The map, search, road alerts, spoken guidance, speed-limit inference and
  transit journey planning never use the network.
- Location comes from GPS only and is never stored or sent anywhere except as the
  start of a route request.
- No cloud backup or device transfer of app data (`allowBackup=false`, data
  extraction rules exclude everything). HTTPS only, except the local dev hosts
  `10.0.2.2` / `localhost` (and any host in debug builds, for a LAN dev server).

## Not done yet

- On-device routing (the packs already carry a Valhalla tile tar; Valhalla mobile
  integration is next), so routing needs the network today.
- Drawing the junction view and the inferred speed-limit style (the models are in
  `HudState`, see [Guidance](#guidance)); voice prompts from guidance-core's
  phrasing; lane inference needs OSM lane counts from the router. Lane-level
  route ribbon, heading arbiter / stationary deadband, flyover vs road-below
  switching.
- Transit: live times, arrive-by queries, walking legs along streets (straight
  lines today), trip shapes (rides are drawn stop to stop).
- Multi-stop routes, saved places, CarPlay /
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
  map/        style loading (assets/styles), MapLibre controller
  nav/        Ferrostar engine, HUD model, camera, maneuvers, notification bridge
  service/    foreground navigation service
  location/   GPS-only location provider
  search/     offline place search (search-core), place density grid
  guidance/   guidance-core per route: inferred limits, lanes, phrasing, junctions; country lookup
  transit/    timetable file download + verify, journey planning (transit-core), sheet state
  features/   road features along a route
  ui/         Compose screens and HUD (ui/transit: public transport sheet and map layer)
app/src/main/assets/
  styles/     exported from apps/web (do not edit by hand)
  car/        3D car sprites exported from apps/web
  glyphs/     Noto Sans PBF glyph ranges (SIL OFL)
```
