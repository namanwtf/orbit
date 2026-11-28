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
The three shared libraries (search, guidance, transit) add about 0.1 MB to the
release APK.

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
  stack and palette as the web app). Theme **Auto** by default: dark when it is
  night where you are (sunset to sunrise) or when the phone is in dark mode, light
  otherwise; **Day** or **Night** only when you pick them.
- **Look and feel**: frosted panels with one set of glass tokens for night and day
  (the web app's `--glass*` styles). Browse panels (search, results, route sheet,
  map buttons) blur the map behind them on Android 12+: a 1/8-size copy of the map
  is taken when it comes to rest and blurred with RenderEffect, never while it moves
  or while navigating. Below Android 12 and in battery saver they use a more opaque
  fill without blur; the in-drive HUD always uses the translucent fill. Landscape
  keeps cards in a left column; nothing overlaps from 320x544 dp up (the HUD layout
  rules are unit-tested for portrait and landscape screen sizes).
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
  A region may declare its country (`"country": "NL"`, ISO 3166-1 alpha-2;
  optional, older manifests parse without it, a malformed value is ignored);
  it is kept in `region.json` and wins over the offline bounding-box lookup
  for points inside the region's box: driving side and inferred speed limits
  per route step, and the speed-sign style (before the mobile network, SIM and
  device locale).
- **Location without Play Services**: `LocationManager` GPS provider only (never the
  network provider). 1 s fixes while navigating, 5 s while browsing (10 s in
  battery saver), nothing while the app is in the background and not navigating.
- **Search**: instant offline suggestions from the pack's search index with
  `packages/search-core` (see [Search](#search)).
- **Places** (see [Places](#places)): a place card for a search result or a
  long-press on the map (Directions, Save, Share); Home, Work, starred places and
  recent destinations in the search panel; map links and shared text from other
  apps (`geo:`, `google.navigation:`, OpenStreetMap, OsmAnd, Google Maps links,
  coordinates, plus codes) read offline. All stored on the phone only.
- **Public transport**: offline journeys from the region's timetable pack with
  `packages/transit-core` (see [Public transport](#public-transport-offline)).
- **Route preview**: 1–3 options as cards tagged Recommended, Fastest, Shortest,
  No tolls (and Fewest lights once the route data carries traffic signals), with
  time, distance, tolls and speed cameras counted from the pack's road features;
  tap a card to highlight it on the map; Start or Simulate.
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
    speeding; the sign style follows the country's ISO code (the mobile network the
    phone is on, else the SIM, else the device region; read locally, never sent):
    Vienna-style round sign, "SPEED LIMIT" rectangle in the US, "MAXIMUM" in Canada.
    Where nothing is posted, guidance-core's inferred limit in a lighter style (thin
    dashed ring or border, grey number with a small "~", read out as "Estimated
    speed limit …"); speeding past an estimate never turns the speed red;
  - vertical trip rail on the right (route colored by expected speed, driven part
    grey, car moving up to the flag) that never overlaps the top card or the
    bottom pill;
  - bottom trip pill: distance and time left, arrival time, end, mute;
  - GPS chip with the fix accuracy; tap it, or start a real ride, for the satellite
    panel (Android `GnssStatus`: GPS, Galileo, GLONASS, BeiDou, QZSS, NavIC, SBAS,
    ordered by satellites in view, with a sky plot). It closes itself after 10 s
    when it opened alone, and its status callback is registered only while it is
    on screen;
  - highway panel on fast roads (next exits, services and tolls with distances),
    parking near the destination on the final approach;
  - junction view near complex junctions (forks, ramps, roundabouts, sharp turns,
    turns in quick succession), heading-up, within 400 m: for forks and exits
    guidance-core's schematic (the route through the junction highlighted, the
    other roads muted, fainter still where they are placed by rule rather than
    mapped), else the route's own path through the junction from the route geometry;
  - Overview button (rest of the route, north-up, in the part of the map no panel
    covers; back to following after 10 s) and Re-center after you pan;
  - Back, in this order (`ui/BackPolicy`, unit-tested): a page (Settings, Offline
    regions) closes; on the arrival screen Back is Done; while "End navigation?"
    shows, Back keeps going; a panel you opened closes (the satellite panel, then
    the overview), but a panel that opened by itself or is not on screen never takes
    the Back; otherwise Back asks "End navigation?". Ending keeps the destination so
    Directions can be asked again from where you are;
  - arrival screen with distance driven, trip time and average speed, and parking
    nearby;
  - compass ring with N/E/S/W around the car, north-locked while the map turns
    heading-up and lying flat on the tilted map;
  - heading-up camera with zoom by speed and extra tilt and zoom near maneuvers
    (port of the web camera);
  - speed-camera alerts from the pack's road features (spoken and shown), with a red
    screen-edge pulse close to the camera or when speeding toward it: a stepped fade
    at 10 frames a second at most (only the layer's alpha changes), a steady tint in
    battery saver;
  - the web app's 3D car as pre-rendered sprites, one per 5° of map pitch
    (`apps/web/scripts/export-car-sprites.mjs`, under 7 KB each), so the car
    costs no 3D work on the phone; a 2D arrow when switched off.
- **Simulation**: "Simulate" on the route sheet (or the Settings switch) drives the
  route with Ferrostar's `SimulatedLocationProvider`, at 1×/2×/4×, no GPS needed.
- **Voice**: Android TextToSpeech (English instructions, regional English voice when
  installed), with audio ducking. Ferrostar picks when to speak (Valhalla's
  announcement points); the words are guidance-core's phrasing for that maneuver
  (units from the settings, lane advice, "Then …", landmarks from the road features
  along the route), Valhalla's text where guidance-core has none, and the same
  words for the same maneuver are not spoken twice (`VoiceText` in
  `nav/NavigationEngine.kt`).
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
                      1. picks the region (RoutingRegions.choose, see "Region choice" below)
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
  Closing the router (when the app's view model goes away) never blocks the
  caller: the engine is closed on a short-lived background thread once the
  request in flight has finished.
- **Region choice** (first request and every reroute): the smallest region
  whose box holds start and destination; else a region both are within 2 km
  of (a reroute that starts just outside the box, GPS drift on a ring road);
  else, when start and destination are in or near different installed regions,
  the destination's region (or the one nearest to it). Valhalla then routes
  over that region's tiles, which reach a little past the box. Only when some
  point is more than 2 km from every installed region is the route reported
  as not covered.
- **Errors** are shown as plain words: no covering region (download it or switch
  to Online server), a region without routing data (update it), no road near a
  point, no route found, a trip that leaves the chosen region (a cross-region
  pick that found no road at one end), or the native library failing to load.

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
The index file is parsed by one load per region (`search/PlaceSearch`, on the
IO dispatcher in the view model's scope), not by the keystroke that asked
first: typing fast while it loads cancels only the waiting, every keystroke
awaits the same load, and the file is parsed once. A failed load is retried
on the next keystroke; an updated search file (new size or time) is read again.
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
  guess as a posted sign. The speed sign (`ui/NavHud.kt`) draws
  `HudState.shownSpeedLimit`, an inferred one in its lighter "estimated" style.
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
  from the pack's road features ("after the fuel station"). The voice speaks
  the same phrasing: `VoiceText` (`nav/NavigationEngine.kt`) wraps Ferrostar's
  `spokenInstructionObserver`, finds the step a prompt belongs to by its
  utterance id and phrases that maneuver at the prompt's trigger distance with
  its own copy of the route guidance (built once per route, units setting and
  feature list). The road features for landmarks come from the view model's
  `routeFeatures` through `NavigationEngine.voiceFeatures`, which the
  navigation screen sets (moving that line into the view model would be
  cleaner; the view model is outside this work's files).
- **Junction views.** For forks and motorway exits, guidance-core's junction
  schematic (heading-up vector paths in a unit box) is in `HudState.junction`
  within 800 m of the junction; the junction card draws it from 400 m. The
  route data only has the route's own geometry, so the branch not taken is
  placed where such junctions usually have it (`branchesInferred = true`,
  drawn fainter than mapped roads).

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
SHA-256 (the download stops as soon as the server sends more bytes than the
manifest lists) and stored in `files/transit/<region>/`. An update replaces the
installed timetable only once the new file is verified: it is renamed into
place, the reference in `transit.json` is switched the same way, then older
files are removed, so a failed or cancelled download leaves the old timetable
working. Looking up and opening the file happen on the IO dispatcher, never on
the main thread. Timetables are kept apart from the region folder,
so a map update keeps them; deleting the region deletes them. A file named
`<id>-transit.bin` inside the region folder is used too, should the pack
installer store it there later. Without timetables the sheet says
**No offline timetables for this region yet**.

## Places

Everyday places, kept on the phone (`places/`, `ui/PlaceCard.kt`,
`ui/SavedPlacesScreen.kt`):

- **Place card.** Tapping a search result or long-pressing the map opens a
  frosted card: name, kind, distance from the GPS fix (or the map centre),
  coordinates (five decimals, dot as decimal separator in every locale), and
  - **Directions**: straight to the route options (the destination is added to
    the recents);
  - **Save**: star it, or make it Home or Work (one each; the previous one is
    replaced), or remove it;
  - **Share**: the Android share sheet with the name, the coordinates and a
    plain `geo:52.37310,4.89220?q=52.37310,4.89220(Dam%20Square)` URI. No web
    link, no server: any map app opens it, and nothing is uploaded to make it.
  Back closes the card (after Settings or Offline regions if one is open).
- **Saved places and recents.** With the search box focused and empty, the
  panel lists Home, Work, starred places and the most recent destinations;
  one tap asks for the route. **Clear** empties the recents. Home and Work
  chips sit under the search bar once set. **All saved places and recents**
  opens a page to route to, show, rename, re-role or remove a place, remove a
  single recent or clear all, and to switch off **Remember recent
  destinations** (off forgets the list and stores nothing more).
  Recents keep the last 20 destinations, newest first; a place picked again
  moves to the top instead of repeating (the same spot within 15 m, or the
  same name within 150 m, is one place; it takes the newer name).
- **Storage.** One JSON file, `files/places/places.json` in the app's private
  storage (format in `places/PlacesData.kt`). Writes are atomic: the new
  content goes to a temporary file, is synced to disk, the current file
  becomes `places.json.bak`, and the temporary file is renamed into place; a
  crash between the two renames is finished on the next start. A damaged
  file is set aside as `places.json.damaged` and the backup is used (the app
  says so once); with both damaged the app starts empty instead of failing.
  The file is read once off the main thread, and edits made before it is read
  wait for it. No cloud backup or device transfer (`allowBackup=false`), no
  sync, no account.
- **Links from other apps** (`places/MapLinks.kt`, `places/SharedText.kt`).
  Orbit registers for `geo:` URIs, `google.navigation:`, `om://map` (Organic
  Maps / CoMaps), web links on openstreetmap.org, osm.org, osmand.net and
  Google Maps (not verified app links: Android offers Orbit only if the user
  chooses it for them), and text shared with `ACTION_SEND`. Links are read on
  the phone and **never fetched or expanded**:

  | Link | Read as |
  | --- | --- |
  | `geo:52.37,4.89`, `geo:52.37,4.89?z=15`, `geo:52.37,4.89;u=20` | the position |
  | `geo:0,0?q=52.37,4.89(Dam Square)`, `geo:0,0?q=loc:52.37,4.89` | the position, with its label |
  | `geo:0,0?q=Dam+Square`, `geo:52.37,4.89?q=coffee` | offline search (ranked near the position, if any) |
  | `google.navigation:q=52.37,4.89`, `google.navigation:q=India+Gate` | the position, or offline search |
  | `google.com/maps/@lat,lon,15z`, `…/place/Name/…!3dlat!4dlon`, `maps.google.com/?q=lat,lon`, `?query=`, `?destination=`, `/dir/…/<last stop>` | the position (the place pin before the view), or offline search for a name |
  | `openstreetmap.org/#map=z/lat/lon`, `?mlat=&mlon=`, `/search?query=`, `/directions?route=` | the position (the marker first), or offline search |
  | `osm.org/go/<code>` | decoded offline (OSM short-link algorithm) |
  | `osmand.net/go?lat=&lon=`, `osmand.net/map?pin=lat,lon#z/lat/lon` | the position |
  | `om://map?ll=lat,lon&n=Name`, `maps.apple.com/?ll=…&q=…`, `waze.com/ul?ll=…`, `waze.com/ul/h<geohash>` | the position (in shared text) |
  | plus codes: `9F469VFR+6V`; short `9VFR+6V Amsterdam` | decoded offline; a short code uses the GPS fix or map centre, never the town name |
  | shared text: `52.3731, 4.8922`, `19.4326° N, 99.1332° W`, `52°22'23.2"N 4°53'32.0"E`, `N 52° 22.386' E 4° 53.532'`, `lat 35.68 lon 139.77` | the position (hemisphere letters decide the order) |
  | `maps.app.goo.gl/…`, `goo.gl/maps/…`, `openstreetmap.org/node/…`, `omaps.app/…` | not readable offline: Orbit says so; with a place name next to the link (Google Maps shares "Name, address, link"), the name is searched offline instead |

  A position outside the downloaded regions still opens its card, with a note
  to download the region; a search needs a downloaded region. During
  navigation, a link is not opened (the app asks to end the trip first).
  The parsers are unit-tested with real-world variants (`app/src/test/.../places/`).

## Battery

- MapLibre renders only when something changes; while navigating the camera eases
  once per GPS fix instead of being driven every frame. Frame cap: 30 fps
  navigating (20 in battery saver), 60 browsing (30 in battery saver). Battery
  saver follows the system power-save mode too.
- The car, compass ring and HUD are Compose overlays: camera motion only redraws
  their layers, it does not recompose the screen. The HUD recomposes at most once
  per GPS fix; the camera-edge pulse animates a layer's alpha only while a camera is
  close (a steady tint in battery saver); the satellite panel adds no GNSS work.
- Keep-screen-on only while navigating. GPS stops when the app is not visible
  unless you are navigating; browsing uses a 5 m distance filter.
- No background work, no polling, no wake locks besides the navigation service.

## Privacy

- **No analytics, no crash reporting, no ads, no account, no Google Play Services.**
  MapLibre Native has no telemetry; there is nothing to opt out of.
- The `INTERNET` permission is used for exactly three things, all started by you:
  1. downloading region packs (from the pack server in Settings);
  2. only with Routing set to **Online server**: route requests to the Valhalla
     server in Settings — these send the start and destination of the route you
     asked for, nothing else. Rerouting after a wrong turn sends your current
     position and the destination;
  3. on the transit sheet, **Check for timetables** (fetches `packs.json`) and
     **Download timetables** (the region's timetable file), from the same pack
     server; nothing else is sent.
- With the default **On device** routing, the map, search, routing, rerouting,
  road alerts, spoken guidance, speed-limit inference and transit journey
  planning do not use the network. The on-device core is given an HTTP client
  that refuses every request, and the Valhalla config written for the pack has
  no tile URL. An instrumented test that asserts 0 bytes sent while navigating
  is written; it runs in the emulator workflow.
- Location comes from GPS only and is never stored or sent anywhere, except as the
  start of a route request in Online server mode.
- Saved places and recent destinations stay in one file in the app's private
  storage (see [Places](#places)); recents can be cleared or switched off. Map
  links from other apps are read on the phone, never fetched, and Share hands a
  plain `geo:` URI to the app the user picks.
- No cloud backup or device transfer of app data (`allowBackup=false`, data
  extraction rules exclude everything). HTTPS only, except the local dev hosts
  `10.0.2.2` / `localhost` (and any host in debug builds, for a LAN dev server).

## Not done yet

- On-device routing has not run on a phone or emulator yet: its JVM tests, the
  host check below and the APK build pass, the instrumented test is written but
  not run. Routes across two regions, and regions whose packs do not include
  routing tiles, need the Online server mode.
- Lane inference needs OSM lane counts from the router. Junction views from
  full junction geometry (the other roads at forks and exits are placed by rule
  today, and other junctions show only the route's own path), lane-level route
  ribbon, heading arbiter / stationary deadband, flyover vs road-below
  switching. The guidance-core voice prompts and the estimated speed-limit sign
  have not been heard or seen on a phone yet (unit-tested only).
- Transit: live times, arrive-by queries, walking legs along streets (straight
  lines today), trip shapes (rides are drawn stop to stop).
- Multi-stop routes, CarPlay / Android Auto, other UI languages, offline
  neural voices.
- Places: the place card, saved places, recents and opening links are built and
  unit-tested (storage, recents, parsers), not yet used on a phone or emulator.
  A clear-recents switch in Settings (the Saved places page has it), names for
  dropped pins from the offline index, Organic Maps `ge0` short links and
  editing a saved place's position are not done.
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
  search/     offline place search (search-core), place density grid
  places/     saved places and recents (atomic JSON file), map-link, shared-text, plus-code parsers
  guidance/   guidance-core per route: inferred limits, lanes, phrasing, junctions; country lookup
  transit/    timetable file download + verify, journey planning (transit-core), sheet state
  features/   road features along a route
  ui/         Compose screens and HUD (ui/transit: public transport sheet and map layer)
app/src/main/assets/
  styles/     exported from apps/web (do not edit by hand)
  car/        3D car sprites exported from apps/web
  glyphs/     Noto Sans PBF glyph ranges (SIL OFL)
```
