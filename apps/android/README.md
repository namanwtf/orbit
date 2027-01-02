# apps/android — Orbit for Android (v0.1)

Kotlin + Jetpack Compose + [MapLibre Native](https://github.com/maplibre/maplibre-native)
+ [Ferrostar](https://github.com/stadiamaps/ferrostar) core + on-device
[Valhalla](https://github.com/valhalla/valhalla) ([valhalla-mobile](https://github.com/Rallista/valhalla-mobile)).
Offline-first: once a region pack is downloaded, the map, place search, road
alerts and routing (including reroutes) work with no network. Android 8.0+
(API 26), target API 36. No Google Play Services.

## Install a test build

Every push that touches `apps/android/` builds two sets of APKs in GitHub
Actions (`.github/workflows/android.yml`), one per ABI:

| Artifact | Build | Application id | versionName |
| --- | --- | --- | --- |
| **orbit-release-test-apk** | minified release, signed for testing | `org.orbitmaps.app.beta` | `0.1.0-<commit>-test-signed` (or `-beta`) |
| **orbit-debug-apk** | debug, unminified | `org.orbitmaps.app.debug` | `0.1.0-<commit>-debug` |

1. Open the repository's **Actions** tab → **Android** → the latest run.
2. Download an artifact and unzip it.
3. Install the APK for your phone's CPU — almost every phone is **arm64-v8a**:
   `adb install orbit-<version>-arm64-v8a.apk` or
   `adb install -r app-arm64-v8a-debug.apk` (or open the file on the phone and
   allow installs from that source). `x86_64` is for the emulator.

The two builds and a future real release (`org.orbitmaps.app`) install side by
side. The release test build is signed with the project key on a push to
`main` when the repository has it (`-beta`), otherwise (other branches, pull
requests) with the public test key committed in `app/orbit-test.keystore`
(`-test-signed`, without the in-app updater); either way newer builds install over
older ones. Pushes to `main` also publish it to the
**android-test-latest** pre-release (`orbit-arm64-v8a.apk`). Its `README.txt` and `SHA256SUMS.txt` give the
commit, the signing certificate and the checksums. CI sets versionCode to the
run number; local builds keep versionCode 1 and versionName `0.1.0`.

### Updates from inside the app

Once a release build is on the phone, newer ones come to it: no need to open
GitHub again. The official build updates to the next official release; a test
build from **android-test-latest** to the next test build. Code in `update/`
(`Updates`, `UpdatePolicy`, `UpdateManifest`, `UpdateClient`, `ApkInstaller`)
and `ui/update/UpdateUi.kt`.

- **The check.** At most once a day, when Orbit starts or comes back to the
  foreground (not while navigating), the app GETs its channel's `update.json`
  (the official build the latest release's feed, a test build the pre-release;
  `settings/Settings.kt` picks the default from `BuildConfig.ORBIT_CHANNEL`): a
  plain request, no query parameters, User-Agent
  `Orbit (+https://github.com/namanwtf/orbit)` without the version. The
  installed versionCode is compared with the file's on the phone; nothing
  about the phone or the build is sent. Never in Private mode (through
  `settings/OnlineAccess`, like every online feature). Settings › **Updates**
  has **Check for updates** (on by default), **Check now**
  (works with the daily check off; in Private mode it says so instead), and
  the **Update server** address (empty: no checks).
- **The offer.** A higher versionCode shows "Orbit update available · 39 MB
  [Update] [Later]" at the bottom of the browse map (never during
  navigation, and not while search, a place card, the route sheet or the
  first-start card hold the bottom) and an **Update available** row in
  Settings › Updates. **Later** hides the banner for that version; the next
  newer one shows it again.
- **The update.** Update opens a dialog with *What's new* (the `notes` of
  `update.json`, from CHANGELOG.md) and the size. **Download and install**
  fetches the APK for the phone's processor (the first of
  `Build.SUPPORTED_ABIS` that the file lists) into the app's cache, with
  progress, resuming an interrupted download; checks its size and SHA-256
  against `update.json` (a wrong file is deleted); and hands it to Android's
  installer through a `PackageInstaller` session (fallback: `ACTION_VIEW` on
  a content URI of a FileProvider that is not exported). Android asks before
  it installs. The first time, Android also asks to allow Orbit to install
  apps: the dialog says so in one sentence and opens that settings page. An
  update installs over the old build only when the key and application id
  match — the next official release is signed with the same key as the one
  installed, and the test builds all share the public test key, so each
  installs over the last and keeps regions and settings; if the keys or the
  application ids differ (an official build versus a `-beta` build, or a debug
  build) the dialog says so instead of trying. The APK is deleted after the
  install and at the next start.
- **Which builds.** Every release build (`BuildConfig.UPDATER`) has the updater
  and the `REQUEST_INSTALL_PACKAGES` permission
  (`app/src/updater/AndroidManifest.xml`, merged into every release build by
  `app/build.gradle.kts`): the official build (`org.orbitmaps.app`) checks the
  official releases feed, a channel build (`org.orbitmaps.app.beta`) the
  pre-release. Only debug builds have neither: no setting, no check, no
  permission; `tools/privacy/privacy_check.py` allows the permission in every
  release build. A store build that gets its updates from the store (F-Droid)
  leaves the updater out with `-Porbit.updater=false`
  ([docs/fdroid/README.md](../../docs/fdroid/README.md)).
- Tests: `UpdateManifestTest` (parsing, unknown fields, missing ABI, bad
  checksums, ABI choice), `UpdatePolicyTest` (versions, 24 h throttle,
  Private mode and empty address through `OnlineAccess`, Later per version,
  old downloads), `UpdateClientTest` (the plain GET and its headers, the
  download with resume and checks, against loopback servers),
  `InstallRulesTest`, and `infra/scripts/test_android_workflow.py` (the
  workflow writes a valid `update.json` and uploads it after the APKs). The
  installer flow itself has not been run on a phone yet.

Signing, versioning, reproducible builds, F-Droid and the release checklist:
[docs/releasing.md](../../docs/releasing.md).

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
The bundled world base (world map, world search index and region borders,
about 14 MB) brings the release APK to about 40 MB, within the 45 MB arm64
budget; the unminified debug APK is allowed 60 MB.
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

- **The world from the first start, privacy as one switch** (see
  [Online world and Private mode](#online-world-and-private-mode)): where no
  region is downloaded, the map (OpenFreeMap), search (Photon) and directions
  (Valhalla) come from open, self-hostable servers, each labelled online;
  inside a downloaded region the map (at zoom 5 or closer), search and
  routing run on the phone, and a search there goes online only when you
  tap **Search online** (a route only with Routing → **Always online**). **Private mode**
  (Settings → Privacy, and the first-start card) turns all online features
  off.
- **Map**: MapLibre Native in Compose with Orbit's night and day styles (same layer
  stack and palette as the web app). Theme **Auto** by default: dark when it is
  night where you are (sunset to sunrise) or when the phone is in dark mode, light
  otherwise; **Day** or **Night** only when you pick them.
- **3D buildings** (`map/Buildings`, `MapController.setBuildings3d`): clean,
  pale blocks in the style of Amap rather than flat footprints. The exported
  style's `building-3d` layer extrudes OpenMapTiles' `render_height` and
  `render_min_height` (8 m where a source has none; outlines of buildings
  drawn by their parts, `hide_3d`, are left out), rising from flat at zoom 15
  to full height at zoom 16 instead of popping up. Day: very light cool grey
  (`#eceff4`) on the warm land; night: muted slate (`#1b2333`), a little
  lighter than the land and darker than the roads. No outlines: a soft
  viewport-anchored `light` (intensity 0.15 by day, 0.3 at night) keeps the
  roofs near their colour and the walls a few percent darker, with
  `fill-extrusion-vertical-gradient` on and opacity 0.9. The layer sits above
  every road, so streets hide behind the blocks in the tilted navigation view,
  and below the route and every label: MapLibre does not depth-test a line
  drawn after the extrusions, so the route and the names are always drawn over
  the buildings (checked in MapLibre GL JS renders of the exported styles;
  not yet on a phone). Settings → Map → **3D buildings** (on by default); off,
  and always in battery saver (Orbit's switch or the phone's power-save mode),
  the flat footprints (`building`) are drawn instead. Either way it is a
  visibility flip on those two layers, never a style reload, and a style
  loaded or re-stacked meanwhile comes up the same way. Only the primary
  source's full layer set draws buildings: not the edge sets, not the world
  base. The web prototype keeps flat footprints (`navStyle`'s default; the
  export uses `NATIVE_STYLE_OPTIONS`, `{ buildings3d: true }`).
- **Flyovers** (`map/Flyovers`, `MapController.setFlyoverShadows`): bridges
  (OpenMapTiles `brunnel=bridge`: overpasses, viaducts, elevated roads) read
  as lifted above the road they cross, without 3D models. Between the ground
  roads and the bridges the style has one more line layer, `bridge-shadow`:
  a soft shadow under every road bridge from zoom 13 (blurred, 30 % of a
  dark slate by day, 55 % black at night), as wide as the bridge's casing
  and shifted a few pixels down and right on the screen (viewport-anchored,
  like the buildings' light), so it falls on the road beneath. The bridges'
  casings are wider than a ground road's (about twice the rim from zoom 15)
  and a step lighter (night: slate-blue rims; day: paler versions of the
  road's casing), and the bridge layers sort by the OSM `layer`
  (`line-sort-key`, 1 where a bridge has none), so the higher of two stacked
  bridges is drawn last. The shadow is off in battery saver (Orbit's switch
  or the phone's power-save mode), whatever Private mode is: a visibility
  flip on that one layer, never a style reload; the casings always draw
  (they cost nothing extra). Like the buildings, only the primary source's
  full layer set has the shadow, from a region pack or the online map (same
  schema). Pack tiles keep `layer` on roads since this change (the slimming
  keeps every attribute the styles read: +0.08 % on Amsterdam's map, 12 KB;
  packs built before it sort every bridge alike). Unit-tested on the JVM and
  checked with the MapLibre style validator; not yet seen rendered (CI
  emulator screenshot and a phone still to check).
- **Raised flyover decks** (`map/Buildings.DECK`, style layer
  `flyover-deck`): where the region pack has them (the `flyover_deck` tile
  layer, packs built since `infra/scripts/flyover_decks.py`; infra/README.md,
  "Flyover decks"), each raised road bridge stands up as a slab at a
  believable height: its top 9 m up on a motorway, trunk or primary road and
  7 m on a smaller one, 5.5 m more per OSM `layer` above 1 (Delhi's
  Barapullah, level 2, at 14.5 m), 2.5 m thick, stepping down over its last
  60 m where it lands on the road. From zoom 14 (one and a half times as
  tall at 15, true height from 17, so it reads as raised even zoomed out),
  a step lighter than the road by night and darker by day so its sides
  catch the light, and 0.85 opaque so the route passing under it shows
  through. Under it a soft shadow on the ground (`flyover-deck-shadow`, a
  fill offset a little down and right on the screen like the buildings'
  light) and, in packs built with pillars (`flyover_pillar`, version 2 of
  the deck layer), posts every 60 m under bridges of 100 m or more
  (`flyover-pillar`, from zoom 15). The heights come from one formula
  (`style.ts`), mirrored for the app in `map/DeckHeight` and tested
  against the exported styles. MapLibre draws lines on the ground plane
  only, so the road's own lines cannot be lifted: the slab is drawn after
  the bridges' ground lines and covers them. A route riding the flyover is
  drawn on the deck as a ribbon of its own (`map/RouteRibbon`, below) and
  the car rides up with it. The decks, their shadow and pillars are
  extrusions or go with them, so they follow the 3D buildings: the "3D
  map" switch while browsing, the "3D buildings" setting while navigating,
  never in battery saver (a visibility flip, no reload); only the primary
  source's full layer set draws them. Static layers: nothing changes once
  the camera is still, so an idle map draws no extra frame. Packs without
  the layer draw as before; packs without pillars draw the decks and
  shadow. Unit-tested on the JVM and in the web style tests; seen on the CI
  emulator (`map3dDecksAndCity`).
- **The route on the deck** (`map/RouteRibbon`, layer `orbit-route-ribbon`):
  while navigating with the 3D buildings, each bridge of the route that is
  30 m or longer is matched, once, against the deck polygons in the tiles
  loaded then (`querySourceFeatures` on the deck layer's source, when the
  car is within 1.2 km, retried every 150 m up to 6 times), and where the
  route runs on a deck it is drawn there as a thin extrusion in the
  route's colour, its top 0.6 m above the deck's, the deck's height taken
  from the same formula. The flat raised route under it fades from zoom
  14.5 to 15.5 to a third, so the two never read as a double line; it is
  still drawn, and at full strength where no deck was found. The follow
  camera's focus moves up by the deck's height on the screen while the car
  is on a deck (one more term in the padding the follow move already sets,
  eased across the ramps, capped at 15 % of the view), so the car sits on
  the deck top. No per-frame work: the lookup runs at most once per fix
  while a bridge is due, the ribbon's source is set once per bridge found.
  Off with the 3D buildings and in battery saver, like the decks.
- **Route over and under flyovers** (`map/RouteLevels`, `OrbitStyle`
  runtime layers): the route is drawn on three levels, so the tilted drive
  map shows what passes over what. Where the route passes under a flyover it
  does not take, the bridge's deck and shadow are drawn over it; where it
  rides a flyover it is drawn over every deck, with a soft blurred shadow of
  its own (switched with the bridge shadow, off in battery saver); in a
  tunnel (an underpass tagged as one) it is one continuous line, dimmed to
  0.55, under the roads that cross over it (it was dashed, which on the tilted
  map read as a zebra crossing). The split comes from the same on-device
  `trace_attributes` call that already reads the lane counts (two more edge
  attributes, `edge.bridge` and `edge.tunnel`: no extra request, no pack
  rebuild), once per route and reroute; it is used only when the trace's
  edges cover the route line point for point. Without it (online routes,
  walking and cycling, past Valhalla's trace limits) the whole route is
  drawn where it always was, over every road and bridge. Without a tunnel
  the route is one whole line on the ground with the speed gradient
  (`line-gradient`, one casing, no joins), and each bridge it rides is drawn
  again over the decks: its own casing and gloss with flat ends, and its
  colour as short pieces of one colour each, sampled from the same gradient
  on a 256-part grid. With a tunnel each stretch is drawn on its own level,
  with one casing per stretch (never per piece). Unknown levels draw the
  whole line raised, exactly as before. Chevrons and the grey driven part
  follow the levels too. The ground level
  sits under the 3D buildings (a block in front of the road hides it, as it
  hides the road); the raised level, the lane view, the destination and the
  puck stay over them. So that a block or a flyover's deck never hides where
  to go, a see-through copy of the ground and tunnel route
  (`OrbitStyle.ROUTE_XRAY`: about 40 % of the route's width, its colour at
  0.4 opacity, no casing, gloss or chevrons) is drawn over the buildings and
  decks, just under the raised level: where something covers the route it
  shows faintly through, while the solid route under a deck still reads as
  passing under it; where nothing covers it, it lies on its own colour. It
  has a source of its own (short stretches of at least 20 m with flat ends,
  at most 1,500 per route, built once with the rest off the main thread) and
  shows only what is still ahead: one filter change per 25 m of driving
  (`MapController.setRouteAhead`, with the driven part), which re-lays out
  only that source, never the route itself; it can trail the car by up to
  about 45 m in a city. Without the levels there is none
  (the whole route is on top). Unit-tested on the JVM; not yet seen on a
  phone.
- **Navigation map mode** (`map/NavigationPois`, `MapController.setNavigationPois`):
  while navigating, the minor point-of-interest layers are hidden and a
  curated, zoom-tiered set of landmarks a driver steers by stays — transit
  hubs, hospitals, places of worship, schools and colleges, malls and
  supermarkets, parks, and the driver's own stops (fuel, charging, parking);
  the style's `poi-drive-*` layers. They come back when the trip ends. The set
  thins out with distance, since each landmark keeps its own zoom tier. It is
  read from the style the web app
  exports (`metadata["orbit:navigation-hidden-layers"]`, the web style's
  `NAV_HIDDEN_LAYERS`; every `poi-z<tier>` layer for an older export). It is a
  layout change on those few layers, never a style reload, and a style loaded
  during the trip (Auto switching to night at sunset) is built with them
  already hidden. The web prototype's `NavController` does the same with
  `setNavigationPois`.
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
  delete are in the Offline regions screen. Where `packs.json` lists a gzip
  copy of a file (`"gzip"`: routing tiles, search and road-feature indexes),
  the app downloads the copy and decompresses it with `java.util.zip` while it
  arrives (Amsterdam: 34 MB downloaded for 66 MB installed); the stored file
  is the plain one, checked as above, and only the compressed bytes are kept
  in between, so an interrupted download still resumes with a Range request.
  Manifests without copies, or a copy missing on the server, use the plain
  file. `RegionPack.bytesFor` is the installed size (shown on the Offline regions
  screen next to it), `downloadBytesFor` the download size (see [First start and downloads](#first-start-and-downloads)). Pack map tiles
  only carry the layers the app styles draw (no airports, see
  `MAP_EXCLUDE_LAYERS` in [infra](../../infra/README.md#pack-size)); a style
  that starts drawing one needs it back in the tiles first. A region download includes its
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
- **Location without Play Services**: `LocationManager` GPS provider only (the
  network provider only on the user's tap, below). 1 s fixes while navigating (2 s on foot), 5 s while browsing (10 s in
  battery saver), nothing while the app is in the background and not navigating.
  Between the fixes and the map: stationary deadband, heading arbiter, route
  snapping and tunnel dead reckoning (see [Positioning](#positioning)).
- **Search**: instant offline suggestions from the pack's search index with
  `packages/search-core`, then (not in Private mode) online results from
  Photon under them, labelled **Online** (see [Search](#search)).
- **Places** (see [Places](#places)): a place card for a search result or a
  long-press on the map (Directions, Save, Share); Home, Work, starred places and
  recent destinations in the search panel; map links and shared text from other
  apps (`geo:`, `google.navigation:`, OpenStreetMap, OsmAnd, Google Maps links,
  coordinates, plus codes) read offline. All stored on the phone only.
- **Public transport**: offline journeys from the region's timetable pack with
  `packages/transit-core` (see [Public transport](#public-transport-offline)).
- **Route preview**: how to travel (Drive, Two-wheeler, Bike, Walk; see
  [Travel modes](#travel-modes)) with that mode's route options, then 1–3 options
  as cards tagged Recommended, Fastest, Shortest, No tolls and Fewest lights, with
  time, distance, tolls, speed cameras and traffic lights counted from the pack's
  road features (lights only from packs whose features index lists `signals`, so
  older packs show no light count and no Fewest lights tag); tap a card to highlight it on
  the map; Start or Simulate.
- **Routing**: 1–3 route options (Recommended, Fastest, Shortest) with duration,
  distance and main roads, Valhalla costing per travel mode (`auto`,
  `motor_scooter`, `bicycle`, `pedestrian`). Settings → Routing:
  - **On device first**, the default: Valhalla runs on the phone over the
    downloaded region's routing tiles, for the first request and every reroute,
    with no network call (see [On-device routing](#on-device-routing)). A route
    no downloaded region covers goes to the online Valhalla server instead
    (default the FOSSGIS public server `https://valhalla1.openstreetmap.de`,
    light use only; a local stack is `http://10.0.2.2:8002` from the emulator),
    and the route sheet says **Online route**; reroutes follow the same rule. In
    Private mode there is no online route: the app says which region to download.
  - **Always online**: every route and reroute goes to that server (not offered in
    Private mode, which keeps routing on the phone).
- **Navigation** (Ferrostar `FerrostarCore` drives the state: step advance,
  off-route detection, automatic reroute):
  - turn card with distance, maneuver icon (driving-side aware roundabouts and
    U-turns), road, lane strip from the banner lane data and a "Then" hint;
  - current speed with the posted limit (Valhalla `maxspeed` annotations); the sign
    style follows the country's ISO code (the mobile network the
    phone is on, else the SIM, else the device region; read locally, never sent):
    Vienna-style round sign, "SPEED LIMIT" rectangle in the US, "MAXIMUM" in Canada.
    Where nothing is posted, guidance-core's inferred limit in a lighter style (thin
    dashed ring or border, grey number with a small "~", read out as "Estimated
    speed limit …");
  - **over-speed warning** (`nav/OverSpeedMonitor`, unit-tested): above the shown
    limit (posted, else estimated: in China most limits are estimates) by more than
    Settings › Navigation › **Speed warning** (*At the limit*, *+5%* by default,
    *+10%*), the speed turns red; against a **posted** limit a red glow also runs
    down the screen edges from a top flare to the bottom, about once every 1.2 s (`ui/SpeedAlerts.kt`,
    `OverSpeedGlow`), and one short tone (Android `ToneGenerator` on the media stream,
    not when the voice is muted) as it comes on, at most once per 20 s. Over an
    estimated limit only the speed turns red, without glow or tone, because the
    estimate itself may be wrong (`SpeedAlerts.overPosted`). It comes on
    after two fixes above the line (at once 5 km/h over it) and goes off as soon as
    the speed is 2 km/h (2 % on fast roads) below the line, so it never flickers at
    the threshold. With "Remove animations" or in battery saver: a steady red edge.
    Not in a sped-up simulation (2×, 4×), whose speeds are not driven ones;
  - **new limit cue**: when the shown limit changes (seen on two fixes in a row, the
    first limit of a trip and gaps without one do not count) the sign shows it 1.3
    times larger for 4 s (with reduced motion: a ring around it, no scaling);
  - **"80 | 885 m" callout** above the speed bubble: the next speed camera from
    1.5 km until the camera chip takes it over at 800 m (so the two never show the
    same camera), or the next posted limit that differs from the shown one within
    1.5 km (`nav/AheadCallout`, `LimitProfile` built once per route from the route's
    `maxspeed` annotations; stretches with nothing posted are no change);
  - **average-speed check zones** (`features/SpeedZones`): where the route passes a
    zone's start before its end (OSM `type=enforcement` + `enforcement=average_speed`
    relations, from the region pack's road features), the speed bubble grows into a
    panel with the current speed, **Average** (distance driven in the zone over the
    time in it, measured on the phone; red when over the zone's limit by more than
    the speed-warning tolerance) and **Left** (distance to the zone's end). Leaving
    the zone folds it back; the voice says "Average speed check for 5 kilometres" on
    entry and the average on the way out. A reroute inside a zone keeps the average.
    Packs built before zones were indexed, and zones nobody mapped, change nothing;
  - vertical trip rail on the right (route colored by expected speed, driven part
    grey, car moving up to the flag) that never overlaps the top card or the
    bottom pill;
  - bottom trip pill: distance and time left, arrival time, end, mute;
  - GPS chip with the fix accuracy; tap it, or start a real ride, for the satellite
    panel (Android `GnssStatus`: GPS, Galileo, GLONASS, BeiDou, QZSS, NavIC, SBAS,
    ordered by satellites in view, with a sky plot). It closes itself after 10 s
    when it opened alone, and its status callback is registered only while it is
    on screen;
  - highway mode on motorways and expressways: a card at the bottom of the
    alert column (bottom-left, above the speed bubble; above the pill in
    landscape) with the next service area in green (what it offers as small
    icons, its name, the distance) over the next toll gate in blue. Only the
    parts that exist show; with neither, no card. Tap it for **Highway
    ahead**, a full-height sheet over the HUD (guidance and voice carry on):
    km left on this road, how many service areas and toll gates are ahead,
    then each in route order (amenities, fuel brand and charging operator
    when OSM names them, distance) with **Remind me** on service areas, and
    Continue. A reminder is kept in memory for the trip only (never stored
    or sent): the voice says "Service area Helong in 2 kilometres" and,
    about 500 m before its exit, once more, and the turn card shows it for
    8 s; muted, only the turn card. "This road" (`features/HighwayAhead`,
    unit-tested): the route model has no OSM road class, so it is where
    Valhalla's expected speed stays at 70 km/h or more, short slow bits up
    to 1.5 km bridged (toll plazas, tunnels), cut at the first exit or turn
    off it (the route's maneuvers); a motorway-to-motorway ramp starts a new
    road, a fork that stays on the motorway does not. Exit tolls up to 3 km
    past the exit count. A service area mapped twice (one per carriageway,
    same name) counts once, the one nearer the route. The list is rebuilt
    every 50 m of driving or on a new route, not per fix. The service exit
    itself is not in the data: the exit reminder takes it to be 300 m before
    the area. Amenities come from the region pack's road features
    (`a=pfctrsh;fuel=…;ev=…`, see `infra/README.md`); packs built before
    that show the card and sheet without amenity icons until they are
    rebuilt. No crowding level: there is no open data for it;
  - parking near the destination on the final approach, as one more suggestion
    on the way (`ui/OnTheWay`, unit-tested): within 1 km of the destination the
    nearest car park takes the highway card's place bottom-left (the "P" sign,
    its name, its distance to the destination), and "+N" opens every
    suggestion, the other car parks (with their tags) and the highway's places,
    in a panel of its own over the map like the highway ahead's sheet (its
    sign and heading with Close, the charger note and the highway ahead as
    rows; Close, Continue, a tap beside it or Back folds it). The callout
    itself stays the small card. Every suggestion, a car park too, taps into
    the same add-as-stop choice. Squeezed beside the car's ring, every kind keeps
    its name on its own line (two at most) and its distance on one line with
    its unit, drawn smaller rather than broken (`CalloutFit`);
  - junction view near complex junctions (forks, ramps, roundabouts, sharp turns,
    turns in quick succession), heading-up, within 400 m: for forks and exits
    guidance-core's schematic (the route through the junction highlighted, the
    other roads muted, fainter still where they are placed by rule rather than
    mapped), else the route's own path through the junction from the route geometry;
  - lane view on the tilted map near a maneuver with lane data (zoom 16 and closer): the
    route's carriageway drawn lane by lane, 3.5 m per lane, the lanes for the maneuver in
    the route colour, dashed dividers, arrows painted on the lanes before the junction and
    a signboard at the gore (exit number, route numbers, places) in the country's colours;
    only the sign in battery saver (see [Lane view](#lane-view));
  - **route overview** (the overview button): the rest of the route and the car,
    north-up, fitted into the part of the map the turn card, the sheet and the rail
    leave free (`nav/Overview`, unit-tested). The driven part of the route is grey,
    the rest keeps its colours with small white direction chevrons along it (a
    symbol layer with line placement on the route's own source, Orbit's chevron drawn
    in code), and a destination pin marks the end (`map/RouteExtras`: runtime layers
    next to the route, re-added after a style reload). The trip pill makes way for
    the **overview sheet**: time and distance left, arrival time, **traffic lights**
    and **toll gates** still ahead (from the region pack's road features; packs built
    before traffic signals were indexed show no light count rather than a wrong 0; no
    toll prices, as there is no open data for them), **Stay in overview** (pins it;
    while pinned the camera fits the shrinking rest again every 500 m) and **Back to
    driving (15)**, which counts down and returns to the follow camera by itself
    unless pinned (with reduced motion the number only, no shrinking bar). Back, a
    pan or Back to driving leave it. Re-center after you pan;
  - **line to the destination**: a thin (1.5 dp), semi-transparent straight line
    from the car to the destination in the theme's destination colour (not the
    route's), under the route, updated once per fix (a two-point GeoJSON source, no
    per-frame work); Settings › Navigation › **Line to destination**, on by default;
  - Back, in this order (`ui/BackPolicy`, unit-tested): a page (Settings, Offline
    regions) closes; on the arrival screen Back is Done; while "End navigation?"
    shows, Back keeps going; a panel you opened closes (the open suggestion list
    bottom-left, the satellite panel, then the overview), but a panel that opened by itself or is not on screen never takes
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
    (`apps/web/scripts/export-car-sprites.mjs`, about 13 KB each), so the car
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

## First start and downloads

- **Welcome**: on the very first start the online world map is on screen
  (outside Private mode) with a short card over it (the whole world: map,
  search and directions everywhere from open servers; works offline once a
  region is downloaded; Private mode: nothing online, only downloaded
  regions) with the **Private mode** switch, **Choose a region** and **Not
  now**. Not now closes it: the world map needs no region. In Private mode
  (nothing to show without a region) it leaves the compact "Download a region
  to start" card, which keeps the same Choose a region button. While the first region downloads, the card shows its
  progress; if it fails, the card says the region is not ready, with **Retry**.
  Retry runs the storage and Wi-Fi checks again; their question ("Download on
  mobile data?") or refusal ("Not enough storage") is shown over the map by
  `DownloadPromptHost` (`ui/FirstRun.kt`, hosted by the main screen), and by
  Offline regions itself while that screen is open, so one dialog shows at a
  time. The welcome is remembered in `settings/DownloadPrefs` (on the phone
  only).
- **Checks off the main thread** (`packs/DownloadRequests`): a tap on
  Download, Update, Retry or "Use mobile data" returns at once; the storage
  and network checks (region.json, partial files, StatFs) run on
  `Dispatchers.IO` and their outcome arrives as state (a question, a refusal,
  or the queued job; "Checking storage…" in between). The sizes on Offline
  regions (free storage, download sizes, size of each region) are read the
  same way.
- **Offline regions, a world downloader** (`ui/PacksScreen.kt`,
  `ui/regions/`, `packs/RegionCatalog`), in this order:
  - **Search countries and regions**: a field above the list. Matching is
    accent- and case-insensitive ("sao" finds São Paulo, "munchen" München)
    and every typed word must start a word of the region's name, its group
    path ("Germany › Bayern"), its country (name or ISO code) or its
    continent, so "germany" lists Germany's states. Names come first, then
    matches through the country. It runs on the phone against the downloaded
    `packs.json`; nothing typed is sent.
  - **Near you**: the regions whose box contains your position, the smallest
    box first (a city before its province before its country), then regions
    within 50 km, at most six. The position is the one the app already has
    from GPS; it is compared with `packs.json` on the phone and never sent
    anywhere (the pack server only sees the request for `packs.json`, the same
    for everyone). Without location permission an **Allow** hint explains this.
  - **On this phone**: the installed regions with their total size and, when
    the manifest has newer versions, **Update all** with the size of only the
    changed files. Update all queues every update without a question per
    region: large ones on mobile data with "Wi-Fi only" on wait for Wi-Fi and
    can still be switched to mobile data from their rows
    (`DownloadRequests.requestAll`). Then **Not finished** (below).
  - **All regions**: continent → country → region. A country with several
    regions (states, provinces, or a city next to its country) is a
    collapsible group with its count; a country with one region shows the
    region right under its continent. Up to 30 downloadable regions every
    group is open (today's city list looks as before); a world list starts
    with the continents closed. Opened groups survive rotation.
  - Fast with thousands of regions: the catalog (countries, continents,
    folded search words) is built once per manifest and the list (search,
    Near you, open groups) is rebuilt on `Dispatchers.Default`; the
    `LazyColumn` holds only the rows of open groups, keyed by region id. The
    sizes pass reads the packs folder once and looks only at regions that have
    a folder there. Tested with 1 200 regions (`RegionCatalogTest`).
- **Manifest fields for the world catalog** (`packs/PackManifest`): a region
  may carry `continent` (a slug such as `europe`; when missing, it comes from
  the region's country through a small built-in table, `packs/Continents`),
  `parent` (its group id), `path` (its group's display names, country first)
  and `countries` (for an extract spanning several countries, listed under the
  first). A file and its gzip and xz copies may carry `url`, an absolute http(s)
  download URL (world-catalog files live in per-continent releases); without
  it the file comes from the manifest's base URL + `/` + `name`, as before.
  Malformed values are ignored (another scheme falls back to the base URL), so
  old manifests and old apps keep working. The stored file name is always
  `name`, and `region.json` keeps the URLs for updates.
- **xz copies** (`packs/PackStore`): a file may also list an `xz` copy,
  smaller than its gzip copy (Amsterdam: the binary search index 18 %, road
  features 24 %, routing tiles 32 %). The store downloads it first and
  decompresses it with XZ for Java (0BSD, pure Java, about 9 MiB of memory; a
  copy asking for more than 16 MiB is refused) as it streams in, checked
  against the file's size and SHA-256, into the same stored form as from the
  gzip copy (`CompactStorage.choose`): the plain search index, the folder of
  gzip routing tiles, road features gzip-compressed on the phone
  (`CompactStorage.GZIP_LEVEL`, about the copy's size). Routing and features
  read the same files as before, so nothing costs more after the download.
  It resumes like a gzip copy. When the server has no xz copy, or it does not
  check out, the gzip copy and then the plain file are fetched.
- **Sizes before downloading**: each row shows the download size and the size
  on the phone ("34.1 MB download · 66.0 MB on your phone" when `packs.json`
  lists gzip copies; one number when it does not), and the screen shows the
  free storage and what the installed regions use.
- **Storage check** (`packs/StorageCheck`): before queuing, and again before
  each attempt, the app compares StatFs's free bytes with the files still to
  fetch plus the largest gzip or xz copy (kept until its file is verified) plus a
  100 MB margin, and refuses with a message that says how much to free.
- **Wi-Fi only** (`packs/NetworkRule`, switch on Offline regions, on by
  default): a download over 50 MB (compressed size) on mobile data or a
  metered hotspot asks once — **Use mobile data** or **Wait for Wi-Fi**. A
  waiting download starts when an unmetered network appears, and can still be
  switched to mobile data from its row. Smaller downloads use any network.
  The network comes from `ConnectivityManager` (`ACCESS_NETWORK_STATE`, already
  merged from MapLibre); its callback is registered only while a download
  waits.
- **Downloads that survive leaving the app** (`packs/PackDownloads`,
  `service/DownloadService`): one region at a time, in the order requested, in
  a process-wide queue. A `dataSync` foreground service
  (`FOREGROUND_SERVICE_DATA_SYNC` on Android 14+) keeps the process alive and
  shows one silent progress notification (region, bytes, queue, **Cancel**);
  it stops itself when the queue is empty and, when the app is in the
  background, posts one notification that the region is ready (or failed).
  It holds no wake lock: with the screen off a download may slow down while
  the phone sleeps. On Android 13+ the notification permission is asked once,
  before the first download; downloads run without it too.
- **Resume and retries** (`packs/Backoff`): network errors, timeouts and HTTP
  5xx/408/429 are retried with exponential backoff (2 s doubling to 5 min,
  ±20 % jitter, 8 attempts), each attempt resuming with a Range request where
  the last one stopped. While the phone is offline the download waits for a
  network without using attempts. A 404 or a full disk stops at once; a file
  that fails its SHA-256 is fetched once more, then the download stops with
  **Retry** / **Cancel**. Verification is unchanged (size and SHA-256 per file).
- **A first download is installed only when complete** (`PackStore`):
  `region.json` lists the files verified so far and, under `"pending"`, the
  kinds still to come, from before the first byte until the last file (and
  the router config) is in. Until then the region is not installed: not on the
  map, not searched, not routed; Offline regions lists it under **Not
  finished** ("Not installed"). **Retry** / **Continue** fetches only what is
  missing; **Cancel** / **Remove** deletes every byte of it. An interrupted
  update keeps the installed version usable and listed at its old version
  (so the update is still offered), with each new file used once verified.
- **Updates**: an installed region whose manifest entry has other files shows
  **Update available** with the size of only the changed files; **Update**
  downloads just those (progress counts only them). The old files are removed
  once the new ones are verified.
- **Cancel and delete**: Cancel deletes what a new region had downloaded (an
  update keeps the installed version and drops only its partial files). Delete
  asks first, closes the region's router, search index and road features, then
  removes its folder and says how much space it freed.

### Split regions

The region pipeline splits regions that are too big for one pack (the
Netherlands into its 12 provinces, Mexico into its states, Brazil's Sudeste,
Nordeste and Sul and five of India's six zones into states; see
`infra/README.md`, *World catalog*). Once every part is published, the
manifest marks the old region `"superseded_by": ["netherlands-drenthe", …]`
(the ids of its parts, all in the same `packs.json`), and each part carries
the old id as its `parent`. The old region's files stay published. Code in
`packs/Supersession` (rules, `SwitchPlan`) and `ui/regions/RegionSwitch.kt`
(the dialogs); unit-tested in `SupersessionTest`, `PackManifestTest` and
`DownloadRequestsTest`.

- **Reading the mark** (`RegionPack.supersededBy`): optional; absent, empty,
  not a list or naming no valid id is a normal region, so older manifests
  and malformed marks change nothing. It is kept in `region.json`.
- **Never offered again**: a superseded region is left out of the catalogue
  (All regions, search, Near you, the towns search, the "N regions
  available" count), the map banner and the route sheet (both offer the part
  holding the point instead) and the first-start suggestions.
  `DownloadRequests` refuses to download one that is not installed, and
  **Update all** never re-downloads one (`requestAll` skips it).
- **An installed copy keeps working** and is never deleted by the app. Under
  **On this phone** it shows **Replaced by smaller regions** and **Switch**
  instead of Update; the header lists it as replaced ("Netherlands: replaced
  by smaller regions, not updated") rather than counting it as an update. A
  first download of it that stopped is not continued (Remove only).
- **Switch** lists every part with its download size. Ticked when the list
  opens: the parts holding the GPS position ("You are here") or a saved or
  recent place ("Your places"), by border when the bundled borders know the
  part, else by box; with none of them inside a part nothing is ticked and
  you pick. Parts on the phone or already downloading are shown but not
  offered again. **Download** shows the total and the storage check, then
  goes through the usual path (`DownloadRequests`): one part with the full
  checks and the mobile-data question, several one after the other with
  large ones waiting for Wi-Fi when "Wi-Fi only" is on.
- **Removing the old region** is offered (**Remove Netherlands**, then a
  confirmation) only once at least one part is installed and verified and no
  part is still downloading or half-done. The confirmation says what is freed
  and, unless every part is on the phone, that the map, search and
  directions stop working offline in the rest of the old region.
- **While both are on the phone** the old region stays active where no part
  covers, and the parts win where they do (`Supersession.prefer`; a part
  *replaces* a region when the manifest lists it in `superseded_by` or its
  `parent` is that region or inside it, which also works for copies installed
  before the mark and in Private mode without a region list):
  - the active region (search, road features, guidance) moves to the part
    the GPS position is in (`Supersession.switchActive`, also right after a
    part is installed), and back to the old region where no part holds the
    position; deleting the old region makes one of its parts active;
  - the map (`MapInputs.of`): an active old region gives way to its part, so
    where a part holds the map centre the part is drawn, elsewhere the old
    region;
  - routing (`RoutingRegions.covering`): a part that covers the whole trip is
    used even if its box were larger; the old region routes trips no single
    part covers (one across two provinces).

**A region cut to its box inside an extract's box.** A state's or country's
extract is cut to its border, but its box (all the app tests, per position
fix) also covers its neighbours: Haryana's box holds Noida and East Delhi,
where its map, places, road features and timetables have nothing. Where a
region cut to its box (`RegionPack.fillsBox`: Delhi NCR, Amsterdam) holds the
position, or the place opened from a link, and the active region is such an
extract, the region cut to its box becomes active
(`Supersession.switchActive`), as the map already draws it in full there
(`MapStacking.atCentre`). So in Noida the category chips, the car screen's
search, the towns in the downloader search, the first place in offline search
(every region's index is asked, the active one first), speed limits, cameras
and the other road features (also along a route), free drive and transit use
Delhi NCR. Outside its box (Panipat)
the state becomes active again. Box tests only, nothing read per fix: a
region cut to its box takes over only once the position is 300 m inside its
box (`ENTER_BOX_CUT_M`), so a position wandering along the edge does not
switch to and fro and reload the road features each time. A region the user
made active with **Show on map** in Offline regions stays while its box holds
the position, as before (in memory only: after a restart the rule applies).
Routing does not use the active region: it picks the regions by the trip's
points (`RoutingRegions.candidates`, then `CrossRegionRouter` across regions).
On a cold start a link's place, or the first fix, can arrive before the
regions on disk are first read: the newest such position is kept and its
region becomes active as soon as they are read (`packs/FirstRead`), not at
the next fix.

### Download helpers

Three Organic Maps / OsmAnd-style shortcuts to the right region, all worked
out on the phone from `packs.json` and what the phone already knows (nothing
about the position, the route or what is typed is sent). Code in
`ui/regions/` (`RegionBanner*`, `RouteRegions*`, `RegionTowns`,
`RegionDownloadStarter`) and `packs/RegionCatalog` (`RegionLocator`,
`RegionBorders`, `TownRegions`); the rules are unit-tested
(`RegionBannerTest`, `RouteRegionsTest`, `RegionLocatorTest`).

- **Region at a point** (`RegionLocator`): every region of the list whose
  border holds the point, the smallest first (a city pack before its province
  before its country). Borders come from an optional `RegionBorders`: the
  bundled `world-borders.json` when the build has one (`WorldRegionBorders`
  over `packs/WorldBaseBorders`, read once on first use, off the main
  thread; even-odd rings, as `RingBorders`); without it, or for a region it
  does not know (or knows only by its box), the box in `packs.json`
  decides. Boxes across the antimeridian (west > east, or an east
  edge beyond 180°) work. A point is *covered* when a region on the phone
  holds it (also one the list no longer has).
- **"Download this region?"**: when the browse map comes to rest at zoom 8 or
  closer over a region that is not on the phone, a compact banner at the
  bottom says "Overijssel · 123 MB" with **Download** and a close button.
  Hidden, first match wins: while navigating; while a search, list, place
  card, route sheet or first-start card holds the bottom of the screen; below
  zoom 8; over the sea or with no region list; where a region on the phone
  covers the map centre; while that region's download is queued or running,
  is being checked or is half-downloaded (a download that failed is offered
  again: Download retries it); and once closed for that region (remembered
  on the phone in its own preferences file, the 200 most recent, read off
  the main thread; the banner waits for that read). Download runs the same
  storage and Wi-Fi checks as Offline regions (`DownloadRequests`), with the
  mobile-data question or the storage refusal over the map
  (`DownloadPromptHost`), and the one-time notification question first on
  Android 13+.
- **Regions on your route**: in the route sheet, one row "Download 3 regions
  on this route · 412 MB" when the selected route (on-device or online) passes
  through regions that are not on the phone. The route's geometry is sampled
  about every 10 km and at both ends; each sample goes to the smallest region
  holding it; samples no region holds (the sea between two coasts) and samples
  a region on the phone covers are skipped. Regions already downloading
  (queued or running; not a failed download) are not offered again ("2 regions on this route are downloading"). When no
  route was found (for example in Private mode with nothing downloaded), the
  straight line to a destination up to 150 km away stands in ("for this
  trip"). A tap asks first, with the names, the download and installed sizes
  and one storage check for all of them (installed sizes, the largest gzip
  copy, the 100 MB margin); **Download** then queues them one after the other
  (`DownloadRequests.requestAll`: with "Wi-Fi only" on, large ones on mobile
  data wait for Wi-Fi). One region goes through the usual single-download
  checks.
- **Towns in the downloader search**: typing in Offline regions also asks the
  offline place search (the active region's index, and the bundled world
  place index when the build has one: `AppViewModel.worldTowns`, a
  `TownLookup` over `WorldSearch`, read on the first query, off the main
  thread) and lists up to five "Zwolle is in Overijssel" hits under the region
  matches, each with its region's Download row ("· on this phone" when it is
  installed). Only places of town-like kinds (city, town, village, area,
  region) are listed, and not a place that only repeats its region's name.
- **The region list for the helpers**: the banner and the route row need
  `packs.json`. It is loaded when Offline regions opens, as before; outside
  Private mode the helpers also load it once per app start when they first
  need it (the map rests at zoom 8 or closer outside every region on the
  phone, or a route is shown). That is the same request for everyone; neither
  the position nor the route is part of it. In Private mode the helpers work
  only once Offline regions has loaded the list.

## Online world and Private mode

Orbit shows the world map from the first launch, like other OpenStreetMap
apps, and keeps privacy one switch away (`settings/OnlineAccess`: Private
mode makes every online service null; an empty server address turns off
just that one):

| | Private mode off (default) | Private mode on |
| --- | --- | --- |
| Map | Downloaded regions in view from their files; the OpenFreeMap world map where they do not cover the view (past a region's edge, outside every region, zoomed out below 5), marked **Online map** / **Loading online map…** under the panels, with OpenFreeMap's credit; the bundled world base underneath when the app has one | Downloaded regions in view only, over the world base when the app has one (else a plain background outside them) |
| Search | Offline index first; with the map outside every downloaded region, then Photon as you type, labelled **Online**; inside a region, Photon only for a tap on **Search online for "…"** under the results | Offline index only |
| Routing | On the phone inside downloaded regions; elsewhere the online Valhalla server, **Online route** | On the phone only; outside the regions the app says what to download |
| Tests | — | The emulator tests set it before the app starts |

- **Map sources** (`map/MapStack.kt`, `MapStacking.decide`): one style,
  several vector sources stacked by where data exists, not one source
  picked by the camera centre. For the map's real visible bounds (tilt
  included), bottom to top:
  1. the bundled **world base** (maxzoom 7, overzoomed), when the app has
     one (`MapInputs.worldBaseUrl`: the view model reads `WorldBase` once,
     off the main thread, and passes `pmtiles://asset://world/world.pmtiles`
     into `BasemapChoice.choose`; null while the build bundles none, see
     [Bundled world base](#bundled-world-base));
  2. the **online map** (OpenFreeMap's TileJSON,
     `https://tiles.openfreemap.org/planet`; the URL is a setting, empty for
     none), only when Private mode is off **and** the view is not fully
     inside downloaded regions at zoom >= 5 (a view on the border of two
     downloaded neighbours counts as inside: `Box.covers` checks the union);
  3. every **downloaded region** whose box intersects the view, each its own
     source (`omt-region-<id>-<file hash>`, so an updated file is a new
     source), the region holding the centre on top (a region cut to its box
     first, since its map has data everywhere in it; then the active region,
     else the smallest: a state's extract is not cut to its box, and Haryana's
     box holds Noida, where its map has nothing to draw). Where the online map is the primary source (centre
     outside every region, or zoomed out) regions are left out: it draws the
     same data.

  Privacy is exact: in Private mode the online source is never in the
  stack; inside downloaded regions at zoom >= 5 it is not either, so
  MapLibre has nothing online to ask for. While no online source is in the
  stack, `map/MapHttp` also answers OpenFreeMap glyph ranges itself
  ("not found", no network), so a Devanagari or Thai label inside a
  downloaded region sends nothing (it draws as with the bundled glyphs).
  `MapStackingTest` covers the centre inside a region, a view straddling a
  region's edge (region + online, or region + world base in Private mode),
  adjacent regions covering the view, zoomed out, no regions, Private mode
  (500 random views per input set) and the world base absent; 1000 random
  views inside Amsterdam at zoom 5-22 never get an online source.
- **Layers per source** (`OrbitStyle.compose`): the exported style is the
  template for every source (all are OpenMapTiles schema), but a full layer
  set per source would double the layers, and the per-tile layout work, at
  every region edge. Instead the best source of the view gets the full set
  under the style's own ids (so the navigation POI set and the e2e
  selectors are unchanged), the other sources at the edges get a light set
  (fills, water, roads with their bridges, place names: 20 layers; no
  buildings, 3D or flat, paths, tunnels, POIs, road labels or shields), at most two of
  them, and the world base gets land cover and water only (4 layers, up to
  zoom 11: its z7 coastlines, overzoomed further, would show through the
  detailed data above). The strip past a region's edge thus shows land,
  water, roads and places instead of nothing, with less detail until the
  centre crosses over and that source becomes the full one. Order: every
  source's fills and tunnels (world base, online, regions), the route's
  tunnel level, every source's ground roads, the route's ground level, every
  source's bridges, the raised flyover decks and the 3D buildings, the
  route's raised level, every source's labels in the same order (the top
  source's are placed first, so a
  name both have is drawn once), the destination and puck. Layer counts
  (`MapStyleLayerCountTest`, written to `build/test-styles/layer-counts.txt`):

  | View | Layers |
  | --- | --- |
  | Before (one source) | 82 |
  | Inside a region | 80 (86 with the world base) |
  | Online map, outside regions, with the world base | 88 |
  | Region edge + online map + world base | 108 |
  | Border of two downloaded regions + world base | 108 |
  | Busiest possible view (full + two light sets + world base) | 130 |
  | A full set per source, for comparison | 140 for two sources |

  (The full set has both building layers, one of them hidden, the flyover
  decks with their shadow and pillars and the bridge shadow, and the four country-border layers, of which
  one view shows one or two; a hidden layer is not laid out or drawn. Inside
  a region its own set leaves out the two border layers only the world base
  draws. Of the 82, 24 are the
  runtime layers: the route on its three levels and its see-through copy,
  the alternatives, the destination, the boxes the map's names keep off
  while driving (`map/LabelKeepOut.kt`) and the puck; a level with no part of
  the route on it draws nothing.)

- **No reload on a source change** (`MapController`, `map/StylePlan.kt`):
  only a theme or glyph URL change (Private mode on or off, with
  OpenFreeMap's glyphs) reloads the style. A new stack is applied in place:
  `StylePlan` diffs the live composition against the new one (layers by id
  and content, visibility aside; the kept layers are a longest common
  subsequence of the two orders), removes the layers and sources no longer
  drawn, adds the new sources, and adds the new layers top-down, each below
  the next one in the new order (MapLibre has no setter for a layer's
  source, so a re-pointed layer is rebuilt from its JSON, `StyleLayers`).
  The camera, route, puck, their GeoJSON data and the transit journey layer
  are not touched, so nothing flashes; a source that stays keeps its tiles.
  The stack is re-decided when the camera comes to rest, and at most every
  1.5 s while it moves (the navigation camera eases from fix to fix and may
  not rest for a whole trip); it is applied only when the decision changed,
  never per frame. Anything unexpected (a value `StyleLayers` cannot build)
  falls back to a reload. `StylePlanTest` applies each plan to a model of
  the layer list and checks the result is the new order.
- **Credit line**: **Online map** and OpenFreeMap's credit follow the
  sources the map really draws (`MapController.onStackChanged`, decided on
  the map's real bounds, tilt included; `MapCredit` in `ui/MainScreen.kt`):
  shown exactly while an online source is in the stack, the strip past a
  region's edge included. Only before the map's first style is the view
  model's estimate used (`BasemapChoice.choose` runs the same rule on a
  generous 640 x 1280 dp view around the camera centre).
- **Glyphs**: with the online map allowed (Private mode off) the style names
  `https://tiles.openfreemap.org/fonts/{fontstack}/{range}.pbf` (it serves
  the same "Noto Sans Regular" / "Noto Sans Bold" stacks as the bundled
  set), and `map/MapHttp` gives MapLibre an OkHttp client whose interceptor
  answers the bundled ranges from the APK, so only scripts the app does not
  carry are fetched, and only while an online source is in the stack (else
  "not found" on the phone, see above); CJK ideographs are drawn with the
  phone's font by MapLibre. In Private mode the bundled glyphs are used (a
  glyph URL in Settings wins everywhere). A style's glyph URL is fixed, so
  turning Private mode on or off is the one source change that reloads the
  style.
- **Routing fallback** (`routing/OnlineRouting`, `ValhallaHttpServer`): the
  on-device route provider builds the same request body as always and, when
  no installed region holds the points (or the closest region finds no road
  at one end), POSTs it to `<server>/route` instead of the phone's engine;
  Ferrostar's reroutes call the same provider, so they follow the same rule.
  The view model keeps the server in step with the settings (none in Private
  mode); Private mode also forces Ferrostar's on-device core whatever the
  Routing setting says.
- Tests: `MapStackingTest` (the stack per view), `MapStyleLayerCountTest`
  (sources, layer sets, order, counts), `StylePlanTest` (in-place changes),
  `StyleLayersTest` (every style value can be rebuilt), `BasemapChoiceTest`
  (the credit summary, inputs, glyphs, bundled and withheld glyph ranges), `OnlineAccessTest` (gating),
  `OfflineRouteProviderTest` (fallback only outside the regions, none in
  Private mode, the POST and its errors against a loopback server),
  `OnlineSearchTest` (Photon request, a response fixture, merge, User-Agent,
  errors), `OnlineSearchPolicyTest` (inside a region only on tap), `FirstRunTest` (the start card steps aside over the world map).

### Bundled world base

A small world inside the APK (infra/README.md, "World base"): a world map
(`world.pmtiles`, z0-7), a world place index (`world-search.json`) and
region borders (`world-borders.json`), in `assets/world/` with a
`world-base.json` naming them. The Gradle task `fetchWorldBase<Variant>`
downloads the files that `infra/world-base/world-base.lock` lists (pinned by
SHA-256, from a versioned `world-base-<YYYYMMDD>` release); the app detects
them at run time (`packs/WorldBase.detect`, once, off the main thread).

**Wired in the app** (unit-tested on the JVM; not run on a phone or emulator
with a bundled world base yet):

- **Map**: the view model passes the world map's URL into
  `BasemapChoice.choose` / `MapInputs`, so `MapStacking` puts it under every
  other source (land cover and water), or draws it as the whole map in
  Private mode outside the downloaded regions. It is read in place from the
  APK (`pmtiles://asset://`, stored uncompressed); `WorldBase.copyMapTo` is
  the fallback should MapLibre not read byte ranges from assets (a copy in
  the app's files, checked by size and against the version and SHA-256 that
  world-base.json records).
- **Search**: after the active region's offline hits, the world index's
  countries, states, cities and towns (`WorldSearch.merge`), labelled
  **Country**, **Region** or **City** with where they are ("City ·
  Haryana, India"). A city or town inside the active region's box is left
  to the region's own index; a country or state is listed even when its
  centre point lies in that box. On the phone only, so also in Private mode
  and with nothing downloaded; the index is read on the first search (or
  when the search box gets focus).
- **Download helpers**: the region borders for "Download this region?" and
  "Regions on your route" (`AppViewModel.regionBorders()`), and the world
  index's towns for the town search in Offline regions
  (`AppViewModel.worldTowns`); see [Download helpers](#download-helpers).

**Needs the first World base workflow run**: `world-base.lock` lists no
files yet, so no build bundles a world base today and all of the above
answers nothing: the map, search and helpers behave exactly as without it
(online world map, or in Private mode only downloaded regions over a plain
background; boxes from `packs.json` for the helpers). Once the workflow
(`.github/workflows/world-base.yml`) has published a build and its lock is
committed, every build bundles it, and CI's release test build fails
(`-Porbit.worldBase=require`) rather than ship without it. That APK has not
been built or measured yet (about 15 MB more by the workflow's budget).

## Travel modes

The route sheet starts with **Drive / Two-wheeler / Bike / Walk** (Drive until
another is picked; the last one is remembered, with each mode's options, in
`settings/TravelPrefs`, on the phone only). Every mode is routed by the same
Valhalla over the same pack tiles, on the phone or (opt-in) on the online
server. Picking another mode or option asks for routes again when some are
showing.

| | Drive | Two-wheeler | Bike | Walk |
| --- | --- | --- | --- | --- |
| Valhalla costing | `auto` | `motor_scooter` (scooters and light motorbikes; never on motorways) | `bicycle` | `pedestrian` |
| Options (costing options) | Avoid highways (`use_highways` 0.1), Avoid tolls (`use_tolls` 0) | Avoid highways (`use_primary` 0.1: trunk and primary roads) | Quiet streets (`use_roads` 0.1) | Shortest (`shortest`) or Quietest (`walkway_factor` 0.5, `use_living_streets` 0.9, `sidewalk_factor` 0.9) |
| Option tags | Recommended, Fastest, Shortest, No tolls | same | Recommended, Fastest, Shortest | Recommended, Shortest |
| Route colour | expected speed | expected speed | one plain colour | one plain colour |
| Puck | 3D car (arrow when off) | arrow | arrow | arrow |
| Camera | heading-up, zoom by speed, tilt near turns | same | heading-up, zoom 17–17.4, 30° tilt | north-up, flat, zoom 17.6–17.9 |
| Speed-limit sign, speed cameras, tolls | yes | yes | no | no |
| Parking near the destination | yes | no | no | no |
| Arrival | 40 m before the end | 30 m | 25 m (Ferrostar's own) | 25 m (Ferrostar's own) |
| Frame cap navigating (battery saver) | 30 (20) fps | 30 (20) | 20 (15) | 15 (10) |

How the mode reaches Valhalla (`routing/TravelCosting.kt`): Ferrostar 0.59.0's
Valhalla adapter writes `"costing": <profile>` and copies the keys of its
options JSON on top of the request, so costing options could ride there, but
the adapter is built once per Ferrostar core and the options change in the
sheet. So the view model gives the engine the mode's costing (a new core when
it changes; this covers the online server too), and the on-device provider sets
`costing` and `costing_options` on every request body from the choice the
routes were asked with (`TravelRouting.current`, set before the request and
again when the trip starts). Ferrostar's reroutes go through the same provider,
so they keep the mode and its options. Everything else in the body (format,
banners, voice, filters, locations, alternates, units) stays Ferrostar's.

Voice: guidance-core's phrasing is mode-neutral ("Head out", "Turn left onto
…", "Your destination is on the right") and is kept for every mode; lane
advice never shows on foot or by bike (Valhalla sends no lanes there);
Valhalla's own text, used where guidance-core has none, already says "Walk …" or
"Bike …". Speed-camera announcements are off on foot and by bike.

Pack tiles: `package-region.sh` clips the OSM extract by bounding box only
(`osmium extract --bbox`, no tag filter) and builds the tiles with Valhalla's
default config, so footways, cycleways, pedestrian streets and moped access are
in every pack. Checked with `PackTravelModesTest` (same setup as
`PackRoutingTest` below): Amsterdam Centraal → Vondelpark over the Amsterdam
pack's tar, with and without each mode's options (Valhalla 3.9.3):

| Mode | Defaults | With the options | First spoken instruction |
| --- | --- | --- | --- |
| Drive | 8.2 km / 14.2 min (3 routes) | 8.2 km / 14.2 min | "Drive southeast on Michiel de Ruijtertunnel, S100." |
| Two-wheeler | 6.8 km / 13.5 min (3) | 5.4 km / 11.9 min | "Drive northwest on De Ruijterkade." |
| Bike | 4.2 km / 14.8 min (1) | 4.2 km / 14.8 min | "Bike northwest on De Ruijterkade. …" |
| Walk | 3.6 km / 43.5 min (3, Shortest) | 3.9 km / 46.2 min (Quietest) | "Walk southeast on the walkway. …" |

```bash
ORBIT_PACK_VALHALLA_URL=http://localhost:8012 ./gradlew testDebugUnitTest --rerun --tests '*PackTravelModesTest'
```

GPS interval: Ferrostar subscribes to the location stream with its default 1 s;
the navigation engine asks the GPS for the trip's mode instead
(`TravelMode.navigationFixIntervalMs` through
`SwitchingLocationProvider.fixIntervalMs`): a fix every 2 s on foot, 1 s in the
other modes, Ferrostar's own pace in simulation. On foot, GPS-outage bridging
starts after 4.5 s without a fix instead of 2.5 s
(`DeadReckoningProvider.outageAfterMs`), so a late walking fix is not
estimated.

Not wired yet: arrival radii below Ferrostar's fixed 25 m (12 m on foot, 20 m
by bike: `TravelMode.arrivalRadiusM`, needs the navigation controller's arrival
condition per mode), the costing options with the online server (only the
costing reaches it; the options need `NavigationEngine.routeOptions` to take
them), and mode words in guidance-core's own phrasing ("Walk …", "Cycle …").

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
- **Errors** are shown as plain words (in Private mode; otherwise the first,
  second and fifth go to the online server): no covering region (download it,
  or turn off Private mode), a region without routing data (update it), no
  road near a point, no route found, a trip that leaves the chosen region (a
  cross-region pick that found no road at one end), or the native library
  failing to load.

Tests:

- JVM unit tests (`app/src/test/.../routing/`): config writing (paths, no network
  keys, idempotent rewrite), engine reuse and replacement, region choice, error
  wording, the provider's flow with a stand-in adapter, and the request body
  against one captured from Ferrostar 0.59.0's Rust adapter; per travel mode
  (`TravelCostingTest`): costing and costing options in the body, the rest of
  Ferrostar's body unchanged, and a reroute carrying the trip's mode.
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

**World places** (`search/WorldIndex`, `WorldSearch`): when the build
bundles the world base, the same keystroke also asks the world place index
(countries, states and provinces, cities and towns, with their other
names), and its hits are listed under the region's, without a city or town
the active region's box holds (its own index answers there) and without a
place a region hit already names (same name within 15 km). Offline, so also
in Private mode and before anything is downloaded. See
[Bundled world base](#bundled-world-base).

**Online search** (`search/OnlineSearch`, not in Private mode): with the
map outside every downloaded region (`OnlineSearchPolicy`: the map centre,
else the position, in no region's box), after the offline results are on
screen, the query goes to the Photon server in
Settings (default `https://photon.komoot.io/api`), as its fair-use policy
asks: 0.4 s after the last keystroke, for 3 letters or more, at most one
request in flight (a newer keystroke cancels the older request), with
`lang=en`, a limit of 6 and the map centre rounded to 2 decimals as the
location bias (with Photon's `zoom=10` and `location_bias_scale=0.1`, so
nearness counts far more than a place's fame), and the User-Agent
`Orbit/<version> (+repo URL)`. Its hits are
listed under the offline ones, marked **Online** with the distance and the
district, city and
country, without places the offline index already listed (same name within
300 m). Matches more than 150 km from the map centre (`OnlineNearness`:
Photon's answer when nothing near matches) come last, at most 3, under
**Far away**, or **No matches near you · far away** when nothing nearer was
found. "Searching online…" and "Online search could not be reached" are
said in the list. With the map inside a downloaded region nothing is sent
as you type: the list ends with **Search online for "…"** (48 dp row), and
only a tap sends that query, once (**Try online search again** after a
failure). The search box works without a downloaded region when online
search is on.
The index file is parsed by one load per region (`search/PlaceSearch`, on the
IO dispatcher in the view model's scope), not by the keystroke that asked
first: typing fast while it loads cancels only the waiting, every keystroke
awaits the same load, and the file is parsed once. A failed load is retried
on the next keystroke; an updated search file (new size or time) is read again.
On a desktop JVM a single query took 12 ms on the full Amsterdam index (30k
places, first query, cold) and 2 ms on Delhi NCR (37k places), measured by
`LocalDataTest` against the local data stack; phones are a few times slower. The same pass over the file builds a coarse grid of named
places (`PlaceDensity`) that guidance uses as its urban/rural signal.

### Categories and Search along route

Chips under the empty search box: **Fuel, EV charging, Parking, Food, Coffee,
Toilets, ATM, Pharmacy, Hospital, Supermarket, Police, Coworking** (`search/categories`,
`ui/SearchCategories.kt`). A chip lists the nearest places of that kind from
the downloaded region, nearest first, with the straight-line distance and a
compass direction ("350 m · NE"), measured from the GPS fix or, without one,
from the map centre (the list says so). One tap opens the place card
(Directions, Save, Share); the same chip again closes the list.

- **What a category is**: a set of OSM tags (`SearchCategory`: Coffee is
  `amenity=cafe` + `shop=coffee`, ATM is `amenity=atm` + `atm=yes` on banks,
  Pharmacy `amenity=pharmacy` + `healthcare=pharmacy`…) read from the search
  index's `"tags"` section, plus the road-features index for Fuel, EV charging
  and Parking, which also lists unnamed stations and car parks (a place in
  both indexes within 40 m is listed once, with the features' facts: "Paid ·
  Underground · 200 spaces", "4 charging points", the fuel brand). Unnamed
  toilets, ATMs and pharmacies are in the search index under their kind's
  name ("Toilets", "ING ATM"). Coworking is `amenity=coworking_space` +
  `office=coworking`; with Overture places, the builder also gives that tag
  to Overture's coworking spaces and to places whose name says coworking
  (Delhi NCR: 12 OSM places, 134 in all at the default row limit).
- **One list of tags**: the pack builder (`infra/scripts/build_search_index.py`)
  writes only the chips' tags (`CATEGORY_TAGS`) to the `"tags"` section,
  before `"items"`, not every amenity or shop value: Amsterdam's index has
  5,214 tag references instead of 15,990 (Delhi NCR 7,408 instead of
  21,142). `CategoryTagsAgreementTest` (app) and
  `infra/scripts/test_build_search_index.py` fail when `SearchCategory` and
  `CATEGORY_TAGS` differ, so a new chip needs both changed.
- **Duplicates**: the builder keeps one entry per name and kind per ~100 m
  cell for shops, food and amenities (two branches of a chain a few streets
  apart are both listed) and per ~1 km cell for stations, stops, airports,
  landmarks, parks, roads and areas (a station's platforms and stop
  positions share its name: "Centraal Station" is 3 entries, not 15).
- **Older packs**: a search index built before the `"tags"` section still
  answers Fuel, EV charging and Parking (road features), Food and Hospital
  (the index kinds `food`, which includes cafés there, and `hospital`, which
  includes clinics). Coffee, Toilets, ATM, Pharmacy and Supermarket then say
  that an updated region download adds them. Loading such an index keeps
  only its `food` and `hospital` entries for the chips (one map lookup per
  entry), not a copy of the whole index; a `"tags"` section after the items
  is not read (the builder always writes it first). The pack builder writes the
  section since this change; the Region packs workflow rebuilds and
  republishes `packs-latest` when `infra/scripts` changes, and the app offers
  the update on the Offline regions screen.
- **Chips added later** (`SearchCategory.listedOnly`: Coworking): the
  builder lists every chip tag in `"tags"`, `[]` where the region has
  none, so a pack whose section lacks the chip's tags was built before it and
  the chip says that an updated region download adds it, instead of "no
  coworking spaces nearby".
- **Search along route**: with a route shown (an entry above the route
  options) or while navigating (the search button on the HUD), the same chips
  list places **ahead of the car within 1 km of the route** (600 m by bike,
  400 m on foot), as "2.4 km ahead · 350 m off route". They are ranked by
  detour, the extra distance to leave the route and come back, estimated as
  twice the straight-line distance from the route line, plus 2 % of the
  distance ahead as a tie-break (of two places with the same detour the
  nearer comes first; one right on the road ranks ahead of one 300 m off it
  unless it is more than 30 km further). While driving, places less than 100 m
  ahead are left out (too late to turn). The list is computed once per tap
  for where the car is then, never on every fix; tap the chip again to
  refresh it. A list opened in the route preview closes when navigation
  starts (it was measured from the route's start; the HUD's search button
  lists places ahead of the car). **Go there instead** makes the place the
  new destination (one destination for now, the panel says so; stops along
  the way are later). During a trip the route to it is computed first and
  the same trip goes on to it: the distance driven, trip time and mute switch
  carry over, and the app says "Destination changed: now going to …" on
  screen and, unless muted, by voice. If no route is found, guidance to the
  old destination continues and the app says the destination did not change.
- **Cost**: nothing is read or computed until a chip is tapped. The category
  places are picked out of the search index in the pass that already builds
  the text index, and merged with the road features (already read for
  navigation) on the first tap, about 20–30 ms for Amsterdam on a desktop JVM.
  Queries are a pass over one category's places (nearest) or over the cells
  of a ~1 km grid that the route passes near (along route): under 2 ms per
  query for 100k index entries plus 20k road features on the JVM
  (`CategoryBenchmarkTest`; the budget is 50 ms). `CategoryRealDataTest`
  prints what each chip finds in a real index
  (`ORBIT_SEARCH_INDEX=…/amsterdam.json ORBIT_FEATURES_INDEX=…/amsterdam-features.json`).
- Not yet: multi-stop routes (a stop instead of a new destination), opening
  hours, sorting by name or brand filters, and a run on a phone or emulator
  (the panels are built and the logic unit-tested).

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
  not fed yet: Ferrostar's route model carries no OSM tags or lane counts.
  The lane counts now exist on the phone for on-device routes
  (`lanes/RouteExtras`, from `trace_attributes`, used by the
  [lane view](#lane-view)); the turn card does not use them yet.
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
- **Emergency during a trip.** The drive screen's round map buttons start
  with a red Emergency button, there for the whole trip (driving, walking,
  cycling, and in free drive) in the day and night themes, never in the
  mini-map window. It opens the same emergency card as Emergency in the map's
  More menu, over the drive, which goes on underneath: call the local
  emergency number (the phone app opens with it dialled), send the last
  measured position by SMS (never a simulated drive's), and the nearest
  hospital, police station and fuel station from the offline map. "Go" during
  a trip makes that place the destination at once, on a new route from where
  you are, without the stops still ahead; if no route is found the trip goes
  on as it was and says so. In free drive, "Go" ends the free drive and shows
  the route to start. Close or Back returns to the drive. No new location
  requests and no network (`ui/DriveEmergency`, `trip/EmergencyGo`). When the
  room between the turn card and the trip bar is short (a small phone,
  landscape, a junction picture), the buttons wrap into a second column
  beside the first, never over the car's ring (`HudLayout.buttonsRoom`).

### Lane view

`lanes/` draws, on the navigation map, the lanes of the next maneuver, from
the route data only (no lanes are guessed). What the route data gives, from
the fixtures in `app/src/test/resources/lanes` (Valhalla 3.9.3 over the
Amsterdam and Macau packs' tiles, as on the phone, and the FOSSGIS server's
answer for Delhi NCR):

| Data | Where it comes from | Reaches the app |
| --- | --- | --- |
| Lanes at the maneuver: arrows, valid, preferred | OSM `turn:lanes` → Valhalla `intersections[].lanes`; Ferrostar keeps the banner's copy (`active`, `active_direction` on valid lanes) | always (Ferrostar), e.g. A10 exit 14: 5 lanes, the right two valid, the outer one preferred |
| Lanes at intersections before it | same, per intersection on the step | on-device and online-fallback routes (`lanes/RouteExtras` reads the raw answer `OfflineRouteProvider` holds) |
| Lane count without arrows (OSM `lanes`) | Valhalla `trace_attributes` `edge.lane_count` (+ `traversability`, `road_class`) | on-device routes only: one call per route over the pack's tiles, no network |
| Lane counts of the other ways out at each node | same call, `node.intersecting_edge.lane_count` / `driveability` / `use` (`lanes/RouteExtras.parseJunctions`) | on-device routes only; estimated lanes at a split where the router has none (`guidance/LaneEstimates`, guidance-core `LaneSplit`: only when the counts add up, drawn dashed with a "≈", never spoken) |
| Exit number, route numbers, places | sign elements → OSRM `exits`, `destinations` ("A10: Amersfoort, Utrecht"), banner text and exit-number component | always (banner), fuller with the raw answer |
| Country | leg `admins` (packs built with the country stand-in, the online server) | with the raw answer; else the offline country table |
| Lane access (`access:lanes`, `vehicle`/`motor_vehicle`/`motorcar:lanes`, `bus:lanes`, `psv:lanes`, `hov:lanes`) | not in Valhalla's answers (its `valid` only says a lane leads where the route goes); the pack's features index has `lane_closed` rows (one per way and direction: a letter per lane and the way's line) | packs built from 2026-11-29 on, any route (`lanes/LaneClosures`); live closures need traffic data Orbit does not have |

With **Routing → Always online** Ferrostar fetches the route itself, so only
its own model is there: lanes at the maneuver and the banner's sign text
(ribbon length then the default 250 m on motorways, 80 m elsewhere).

What is drawn (`lanes/LaneGeometry`, `map/LaneLayers`), from zoom 16, for
the next maneuver within 1.2 km (motorway-like) or 500 m:

- **Ribbon.** One polygon per lane, 3.5 m wide, along the route from where the
  lane count starts to hold (the intersections' lists and the trace's edges;
  at most 300 m on motorways, 150 m elsewhere, never past the previous
  maneuver) to the maneuver. Lane surfaces are polygons in metres, so they
  match the road's width at every zoom; the markings and arrows grow with
  exponential (base 2) zoom interpolation, as the map's scale does. Preferred
  lanes in the route colour, other valid lanes lighter, the rest in a road
  colour; white dashed dividers (3 m dash, 9 m gap on motorways, 4 m elsewhere)
  and solid edges. On a one-way carriageway the route line is its middle; on a
  two-way road the lanes lie on the driving side (left in left-hand traffic,
  as in Delhi NCR); unknown is centred. A lane count without arrows draws the
  plain carriageway under the route line, with no lane advice.
- **Arrows.** Orbit's own road-marking arrows (straight, left, right, slight,
  sharp, U-turn curling towards the centre line, merge), map-aligned on each
  lane, 7.5 m long on motorways and 5 m elsewhere, in rows 60 and 150 m before
  motorway exits and forks, 25 and 60 m before other junctions (only where
  the ribbon reaches); the route's arrow bright, the others dimmed. A lane
  marked "left;through" gets both arrows, which share their base.
- **Closed lanes.** A lane a private car may not use (OSM per-lane `no`,
  `private`, `delivery`…, or `designated` for buses, PSV or car-pools with
  cars not explicitly allowed; Orbit assumes a lone driver) is tinted red
  with a red ✕ in place of its arrows, and the turn card's lane strip draws
  the same ✕ (Compose Canvas, red on a white outline for day and night;
  TalkBack: "lane 3 closed lane, bus only"). A closed lane is never advised:
  it loses `valid` and `active` for the map, the turn card and the voice;
  when the router preferred only closed lanes, the open ones that lead there
  become the preferred ones. A `lane_closed` row applies only where the
  route drives that way into the maneuver (within 6 m, same direction) and
  its lane count equals the router's lane list; when closing would leave no
  lane that leads where the route goes, nothing changes. Time-dependent
  rules (`…:lanes:conditional`) are left out on purpose: no ✕ rather than
  one that is wrong half the day. Unit-tested and previewed on the JVM
  (`amsterdam-a10-exit14-bus-lane`, made-up data on the real route), not
  seen on a phone yet.
- **Signboard.** At the gore, facing the viewer and lifted like a gantry:
  "Exit 14", the route numbers and up to three places, in the country's
  guide-sign colours (guidance-core `GuideSigns`: green in CN, US, CA, AU,
  NZ, IN, JP and TW motorways, blue in NL, DE, FR, GB, ES motorways, yellow on
  German main roads, neutral grey where Orbit has no rule). At a fork after
  a sign that listed more places, the places left over are the other branch:
  a second, smaller sign beside the route's. Text is drawn only in scripts the
  map has glyphs for: Latin, Greek and Cyrillic are bundled, CJK ideographs
  and Hangul are drawn with the phone's font by MapLibre (so Chinese works
  offline); kana, Devanagari, Arabic, Thai and the rest need the online glyph
  server, and offline such a line is left out (the turn card still shows it).

The model is built once per route and reroute, the GeoJSON when the shown
maneuver changes; per GPS fix only the next maneuver is looked up. The map
visuals are decorative copies of the turn card's lane strip and the spoken
guidance, which stay the accessible source. `LanePreviewTest` draws the
fixtures' lane views as PNGs (`ORBIT_LANE_PREVIEW_DIR=/tmp/lanes ./gradlew
testDebugUnitTest --tests '*LanePreviewTest*'`). Not seen on a phone or
emulator yet: the geometry, sign text and colours are unit-tested and
previewed on the JVM, the MapLibre layers only checked as style JSON.

**Pack contract (proposed, for infra):** a region entry in `packs.json` may
carry `"country": "NL"` (the profile's `COUNTRY`, ISO 3166-1 or 3166-2).
Guidance already prefers a declared country over the bounding-box lookup
(`CountryLocator.resolve`); the packs parser and `region.json` need to keep
the field once the builder writes it.

## Android Auto

Orbit shows on the car screen through Android Auto on the phone (phone-projected), built with the AndroidX
car app library (`androidx.car.app:app` and `app-projected` 1.7.0, Apache-2.0; no Play Services, no
network). The code is in `app/src/main/java/org/orbitmaps/app/car/`.

- **Map.** The same MapLibre map, style and downloaded regions as the phone (`CarMapSurface`): the host
  hands over a surface, a virtual display is bound to it and a `Presentation` holds a `MapView` driven by
  the phone's `MapController`. It follows the car (heading-up, speed zoom, tilted) while navigating and
  free driving, north-up otherwise, in the day or night style. Drag and pinch work in the host's pan mode;
  leaving pan mode, or the recenter button, puts the map back on the car.
- **Home.** A places list with Home, Work, starred places and recent destinations from the phone's saved
  places, and Search and Drive in the action strip. Search is the offline index only (the active region and
  the bundled world places); nothing is sent. Picking a place shows the offline routes (up to three) on the
  map and in a list with Start. "Drive" is a free drive (the car, a following map and your speed; the road and
  limit show in the phone app).
- **Navigation.** The navigation template shows the next maneuver with its distance and road, the lane strip
  when the router gave one, and the trip's remaining time, distance and arrival; Stop, voice on/off, recenter
  and pan. It reads the app's one navigation state (`NavigationServiceManager.guidance`, the same notice the
  phone's notification shows), so a trip already running on the phone shows on the car the moment it
  connects and the phone and car never disagree. The host is told when navigation starts and ends
  (`NavigationManager`) and gets the trip (`Trip`, `Step`, `TravelEstimate`) as it changes; the template is
  rebuilt only when something it shows changes (distances are rounded as on the phone, times to the minute).
- **Voice.** The same spoken prompts as the phone. While a car is connected they are spoken as navigation
  guidance and hold a short transient audio focus that lets the music duck (`CarAudio`); phone-only trips are
  untouched.
- **Trips started in the car** run in the same engine and foreground service as the phone's, so they keep
  going if the phone app is closed; the car ends them at arrival. Opening the phone app during such a trip
  does not yet show the trip's HUD on the phone (the notification does).
- **Permissions.** Two normal permissions from the car app library, `androidx.car.app.NAVIGATION_TEMPLATES`
  and `androidx.car.app.ACCESS_SURFACE`, are in the privacy allow-list
  (`tools/privacy/permissions.txt`) and the charter. Location is the phone's existing permission; the car
  home screen has an Allow location row that asks on the phone.

Pure logic with unit tests: maneuver and lane mapping (`CarManeuvers`), distances and trip estimate
(`CarGuidance`), the camera and insets (`CarCamera`), the places list (`CarPlaceRows`). The rest
(templates, surface, session) needs a car or the Desktop Head Unit and is not covered by unit tests.

### Testing with the Desktop Head Unit (DHU)

No car needed. The DHU is Google's desktop emulator of a car screen; it talks to Android Auto on the phone.

1. On the phone: install and open Android Auto, then Settings, tap **Version** ten times to enable developer
   mode. Open the three-dot menu, **Developer settings**, and turn on **Unknown sources** (needed for any
   build that did not come from Google Play: Orbit's release APKs, the F-Droid build and the test builds),
   then **Start head unit server** from the same menu.
2. On the computer: install **Android Auto Desktop Head Unit Emulator** with the SDK Manager (SDK Tools), and
   forward the port: `adb forward tcp:5277 tcp:5277`.
3. Run the DHU from the SDK (`$ANDROID_HOME/extras/google/auto/desktop-head-unit`). Orbit is in the DHU's app
   list (the navigation category). To feed it a position without driving, use the DHU console
   (`gps ...`, `play`) or run Orbit's simulation setting (Settings, Simulate) on the phone.
4. Debug builds accept any host; release builds only Android Auto and the car makers' built-in host
   (`res/values/car_hosts.xml`).

If Orbit is missing from the car's app list: check **Unknown sources** is on and that the app has been
opened once on the phone; Android Auto caches the list, so restart the head unit server after installing.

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

## Positioning

GPS only (`LocationManager`, no Play Services fused provider; while browsing
it also listens, at no cost, to fixes other apps obtained, and greys the dot
when the position is a minute old or more: see docs/architecture.md,
Positioning). Browsing keeps one GPS request for as long as the map wants the position: it is
never dropped and asked for again when the dot turns grey or current, or when a passive, cached or
network position is shown, so the GPS keeps searching without a restart (`location/BrowseRequest`);
battery saver changes its interval in place. Fixes within 5 m of the last are skipped in the app
while a current GPS fix is shown (`location/SameSpot`), not by a distance filter on the request.
While the browse map has no GPS fix (an old position or none, once the GPS has
searched 20 s on the map; at once when you tap Show my position), a slim bar beside Show my position says
**No GPS yet** with the old position's age (`ui/NoGpsBar`, `location/NetworkAuto`), and offers
**Once** and **Always**. Once is one request to the phone's network location
(`location/NetworkLocation`, `getCurrentLocation` on Android 11+, one listener removed after the
first fix below), 15 s at most. Always turns on Settings › Privacy › **Use Wi-Fi & mobile network
when there is no GPS** (off by default) and asks once now; from then on Orbit asks by itself once
when the map loses its GPS fix and then at most once a minute while that lasts
(`location/NetworkAutoWatch`: one scheduled check, no polling), only in the foreground on the browse
map, never while navigating or in a free drive, never in Private mode (turning it on stops it at
once), and it stops with the first GPS fix. Orbit sends nothing; on many phones that service looks
the Wi-Fi and cell towers up online, as the bar's (i) and the setting say. The rough position is the
live dot with a circle as wide as its accuracy (`map/MapPuck.ring`, ≥ 30 m, the
`orbit-puck-accuracy` layer), and the bar becomes a quiet label: "Rough position ±150 m · network",
"GPS still searching". It replaces an old position but never a GPS fix less than a minute old
(`location/NetworkFix.outcome`), the positioner starts afresh there, and the first GPS fix replaces
it. A tap moves the map there; a position Orbit asks for by itself only the first time in a stretch
without GPS, and only when the map was not moved since. × hides the bar until the next old position.
Without a network location (some phones have none) the bar is not shown and the old position is said
as before; switched off, Once says so. The (i), and a tap on the rough-position label, show a GPS
status line to screenshot: "GPS: searching 3 min · no GPS fix since Orbit opened · 9 satellites
seen, 0 used · strongest 22 dB-Hz" (`location/GpsStatusLine`; the satellite status is listened to
only while the line is on screen, with no GPS request of its own), or "switched off on the phone". With a small
pipeline between the fixes and the map in `location/fusion/` (plain Kotlin,
unit-tested with synthetic fix sequences: red-light jitter, tunnel, U-turn,
low-accuracy urban fixes, a road driven twice):

- **Stationary deadband** (`StationaryDeadband`): below ~1 m/s with the fixes
  jittering within their accuracy, the car is held where it stopped. The view
  model then hands the UI the very same HUD and `Location` objects, so the
  camera does not move and the map does not redraw at a red light (the web
  app's "0 renders when stopped"). It lets go at 1.8 m/s (one fix with a good
  accuracy, or two in a row) or once the car has crept past 1.5 × the jitter
  radius. Browsing uses the same deadband for the puck.
- **Heading arbiter** (`HeadingArbiter`): course over ground when moving fast
  enough with a good bearing accuracy (≥ 2.5 m/s and ≤ 25°; 5 m/s on phones
  that report no bearing accuracy) → the route's bearing 30 m ahead of the
  snapped position while navigating → the rotation-vector sensor → no heading
  at all (the puck shows no arrow; `HudState.heading` is null). Angular
  low-pass, the short way round; a standing car keeps its heading. The sensor
  (`location/RotationHeadingSensor`) is registered only while navigating with
  the screen on and nothing better is available (off the route and slow), at
  5 Hz (slower than `SENSOR_DELAY_UI`) with batching, and unregistered 10 s
  after the need ends, timed on its own so it also goes off when no fix
  follows; never while browsing (the map is north-up), in simulation or in
  the background. `location/CompassLifecycle` owns the registration: arrival,
  Ferrostar's trip completion, End in the notification, ending the trip in
  the app and the app going to the background each unregister it at once
  (unit-tested with a fake sensor and clock). True north via `GeomagneticField`
  (computed on the phone). Upright in a mount the heading is the back of the
  phone; flat in landscape it gives none.
- **Route snapping** (`RouteSnapper`): Ferrostar keeps snapping every fix for
  its own progress, step advance and prompts. The displayed car uses
  Ferrostar's snapped point, re-projected onto the route geometry near the
  previous position (so a road driven twice snaps to the right pass).
  `HudState.travelled` is always metres along the route geometry
  (`RouteInfo.cum`, `RouteInfo.lineLength`), the units of the camera, the
  snapper and the road features: snapped, the snapper's along-distance; not
  snapped, Ferrostar's progress converted from Valhalla's route length
  (`RouteInfo.toLineMetres`; the two differ by a fraction of a percent).
  `remainingM` and `distanceToNext` stay Ferrostar's. A fix farther from the
  route than 10 m + 2 × its accuracy (25–80 m) is shown where it is
  (`HudState.onRouteLine = false`), and nothing is snapped once Ferrostar
  reports a deviation. Poor fixes (accuracy > 15 m) are blended with the
  position predicted from speed, weighted by accuracy; the car does not slide
  back on jitter, only on a course pointing back (a U-turn).
- **GPS outages** (`DeadReckoner`, `location/DeadReckoningProvider`): after
  2.5 s without a fix while navigating, Ferrostar is fed positions along the
  route at the last speed, decaying (time constant 20 s), for up to 45 s, and
  never past the end of the current step (whether the car turned there is
  unknown). They start only from a recent fix that lay on the route — never a
  position off it — and carry an accuracy of 40 m or more, above Ferrostar's
  32 m step-advance and 25 m deviation limits, so distances count down and
  prompts are spoken but no step is advanced and no reroute starts on a
  guess. `HudState.estimated` marks them; the next real fix takes over. The
  timer only exists inside the navigation location stream and is re-armed by
  every fix, so with GPS working it never fires.
- **Camera and puck** (`nav/FollowCamera`, `ui/MainScreen`). The follow
  camera uses `CameraModel.target(route, hud, speed)`: on the route line the
  route camera (look-ahead bearing, zoom by speed, tilt into maneuvers); off
  it, centred on the raw position and turned to the arbiter's heading (the
  route's bearing when there is none). While the deadband holds the car
  (`HudState.held`) no camera move is sent at all, and neither is a pose
  equal to the last one, so a red light draws no map frame. Panning or the
  overview resets it; the next fix moves the camera back. The puck sits at
  the camera's focal point, so it is on the shown position: snapped on the
  line, raw off it. It shows what positioning knows: dimmed, with a subtle
  "GPS lost — estimating" chip in place of the GPS chip, while dead-reckoned
  (`HudState.estimated`); a plain dot without direction when there is no
  heading (`HudState.heading == null`); the arrow or 3D car otherwise, along
  the road on the route line and along the heading off it. After a pan or in
  the overview, MapLibre's own puck layer takes over (`map/MapPuck`): the same
  shown position and direction, a dot without a heading, and dimmed (icon
  opacity from the feature's `estimated` flag) while estimated.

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
  | `google.com/maps/@lat,lon,15z`, `…/place/Name/…!3dlat!4dlon`, `maps.google.com/?q=lat,lon`, `?query=`, `?destination=`, `/dir/…/<last stop>` | the position (the place pin before the view), or offline search for a name (a `/dir/` link's `@lat,lon` view ranks the search) |
  | `openstreetmap.org/#map=z/lat/lon`, `?mlat=&mlon=`, `/search?query=`, `/directions?route=` | the position (the marker first), or offline search |
  | `osm.org/go/<code>` | decoded offline (OSM short-link algorithm) |
  | `osmand.net/go?lat=&lon=`, `osmand.net/map?pin=lat,lon#z/lat/lon` | the position |
  | `om://map?ll=lat,lon&n=Name`, `maps.apple.com/?ll=…&q=…`, `waze.com/ul?ll=…`, `waze.com/ul/h<geohash>` | the position (in shared text) |
  | plus codes: `9F469VFR+6V`; short `9VFR+6V Amsterdam` | decoded offline; a short code uses the GPS fix or map centre, never the town name |
  | shared text: `52.3731, 4.8922`, `19.4326° N, 99.1332° W`, `52°22'23.2"N 4°53'32.0"E`, `N 52° 22.386' E 4° 53.532'`, `lat 35.68 lon 139.77` | the position (hemisphere letters decide the order); bare decimals need four decimals or a coordinate-like context, see below |
  | `maps.app.goo.gl/…`, `goo.gl/maps/…`, `openstreetmap.org/node/…`, `omaps.app/…` | not readable offline: Orbit says so; with a place name next to the link (Google Maps shares "Name, address, link"), the name is searched offline instead |

  Shared text is not read as a position by accident: a bare decimal pair
  ("Meet at 12.30, 5.45 pm", "Total: 10.50, 20.75 EUR") counts only with
  four decimals on both numbers or a coordinate-like context (degrees or
  hemisphere letters, a lat/lon or GPS label, a map link in the same text),
  within latitude/longitude ranges and never 0,0. Shared text, its subject
  and links are read up to 8 KB (`SharedText.MAX_TEXT`), capped before they
  are copied from the intent, and parsed off the main thread.

  A position outside the downloaded regions still opens its card, with a note
  to download the region; a search needs a downloaded region. During
  navigation, a link is not opened (the app asks to end the trip first).
  The parsers are unit-tested with real-world variants (`app/src/test/.../places/`).

## Accessibility

Screen-reader first, details and the TalkBack test script in
[docs/accessibility.md](../../docs/accessibility.md).

- **TalkBack**: every control is labelled and has its role and state; setting
  rows are one switch, choices are radio groups (also the walking Shortest /
  Quietest chips; the other route option chips are checkboxes), titles are headings,
  drawings are silent. In the navigation HUD, swiping goes turn card, alerts,
  speed, trip pill, map buttons, trip bar in any layout, and a polite live
  region on the turn card says each new maneuver, a reroute or a speed camera
  once, never the distance countdown (`ui/Accessibility.kt`, `HudAnnouncer`;
  with voice guidance on it only says reroutes). Arrival and "End
  navigation?" are panes, and so is every full-screen page (Offline regions,
  Settings, Saved places, About): the map screen under a page is out of
  TalkBack's reach (`Modifier.pageRoot`). Offline regions' status line is a
  polite live region ("Loading the region list…", then "2 regions
  available"). Content descriptions the emulator tests use are kept as they
  were.
- **Fresh tree for UiAutomator**: Compose sends no accessibility events while
  only a UiAutomation client (UiAutomator, `uiautomator dump`) listens, so its
  cached tree could stay on "Loading the region list…" after the list had
  loaded. Offline regions and the first-start card send one subtree-changed
  event through the view system when what they list changes
  (`ReportContentChange`, never per download percent); details in
  [docs/accessibility.md](../../docs/accessibility.md#the-accessibility-tree-stays-current).
- **Touch targets**: at least 48 dp everywhere (`MinTouch`); small chips keep
  their look inside the larger target.
- **Large text**: everything scales with the font size; turn distance and time
  left stop at 1.5 times, turn-card words at 1.6 times, signs at 1.3 times
  (`FontScaleCap`), and labels wrap instead of being cut. `HudLayoutTest`
  checks the HUD at 200 %.
- **Contrast**: `OrbitContrastTest` checks WCAG AA (4.5:1 text, 3:1 icons) for
  the night and day tokens over the worst map colour behind each frosted
  panel; coloured text uses the `*Ink` tokens, white text the `*Fill` tokens.
- **Reduce motion**: with "Remove animations" on, no camera-edge pulse, no
  frost fade and camera moves in one step (`ui/theme/Motion.kt`), also when an
  overview fits a single point (`MapController.fit`); the over-speed glow is a
  steady red edge, a new limit gets a ring instead of growing, and the
  overview's countdown is the number only.
- **Speed alerts and the overview for TalkBack**: "Over the speed limit of 80
  km/h" (or "… estimated …") once per time over, "Average speed check, limit
  80 km/h, for 5.0 km" on entering a zone and its average on leaving, each a
  polite live region said once; the zone panel reads as one item ("Speed 78
  km/h. Average speed check: average 76 km/h, 3.2 km left"), the callout as
  "Ahead: speed camera, limit 80 km/h, in 900 m". The overview sheet is a pane
  ("Route overview") whose summary is said once when it opens; "Stay in
  overview" is a switch, and "Back to driving" keeps the same words while
  its number counts down.
- Not yet run with TalkBack on a device or emulator; the map canvas itself is
  not readable by a screen reader (search, cards and sheets are).

## Battery

- MapLibre renders only when something changes; while navigating the camera eases
  once per GPS fix instead of being driven every frame. Frame cap: 30 fps
  navigating by car or two-wheeler (20 in battery saver), 20 by bike (15), 15 on
  foot (10), 60 browsing (30 in battery saver); a free drive has the car
  trip's cap (30, 20 in battery saver). Battery
  saver follows the system power-save mode too.
- The car, compass ring and HUD are Compose overlays: camera motion only redraws
  their layers, it does not recompose the screen. The HUD recomposes at most once
  per GPS fix; the camera-edge pulse animates a layer's alpha only while a camera is
  close (a steady tint in battery saver); the satellite panel adds no GNSS work.
  The turn card's countdown bar glides at most about 30 times a second and
  only redraws itself (no recomposition per frame).
- Keep-screen-on only while guiding, not on the arrival card (the phone's own
  timeout applies there). GPS stops when the app is not visible
  unless you are navigating or recording; browsing keeps one GPS request and skips fixes within
  5 m of the last in the app (`location/SameSpot`).
- Standing still (a red light, a queue), the stationary deadband holds the car:
  no camera move and no map redraw per fix. No extra sensors run while
  navigating normally; the rotation-vector sensor runs only off the route at
  low speed with the screen on, at 5 Hz, and is unregistered at arrival, at
  the end of a trip (also from the notification) and in the background.
  On foot the GPS is asked for a fix every 2 s instead of 1 s.
- Navigation map mode hides the minor point-of-interest layers, so the follow
  camera places and draws fewer symbols per frame (a layer flip, no reload).
- Speed alerts and the overview: the over-speed glow is composed only while
  over the limit and moves or fades its layers at most 30 times a second
  (nothing recomposes or redraws, and the map draws no frame for it); no cost
  at all otherwise. The posted limits along the route and the average-speed
  zones are built once per route, the overview's light and toll counts every
  50 m, the grey driven part every 25 m, the line to the destination once per
  fix (none of them while standing still). The tone's generator exists only
  for the tone. Matching the pack's road features to a route (now with
  traffic signals, thousands per city) looks only at the route segments near
  each feature and runs off the main thread.
- 3D buildings cost GPU work on every frame the camera moves (more geometry,
  a depth pass), nothing while the map is still. Settings → Map → **3D
  buildings** switches them off, and battery saver always does: the flat
  footprints are drawn instead (a layer flip, no reload). See
  [docs/battery.md](../../docs/battery.md#3d-buildings).
- The lane view's GeoJSON changes at most twice per maneuver (shown, cleared),
  its layers start at zoom 16, and battery saver keeps only its signboard; its
  lane counts come from one on-device `trace_attributes` call per route, at
  routing time.
- No background work, no polling, no wake locks besides the navigation service.
  Region downloads run in a foreground service only while one is queued (it
  holds no wake lock and stops when the queue is empty); the network callback
  is registered only while a download waits for a network.

## Privacy

- **No analytics, no crash reporting, no ads, no account, no Google Play Services.**
  MapLibre Native has no telemetry; there is nothing to opt out of.
- Outside **Private mode** (the default), three online services fill in where
  no region is downloaded; all three are off in Private mode, and each is a
  setting (empty turns it off):
  1. map tiles from OpenFreeMap (`tiles.openfreemap.org`) while the map shows
     an area no downloaded region holds (or zoomed out below 5): the TileJSON,
     the vector tiles in view and the glyph ranges the app does not bundle,
     with Orbit's neutral User-Agent in place of MapLibre's (which names the
     Android version and processor; `map/MapHttp`, `MapHttpUserAgentTest`);
  2. place search on Photon (`photon.komoot.io`) while typing with the map
     outside every downloaded region, or once when you tap **Search online**
     inside one: the query, the language, a limit and the map centre rounded
     to about 1 km;
  3. routes on the Valhalla server in Settings when no downloaded region
     covers them, and their reroutes: start, destination, costing; on a
     reroute the current position and direction.
  What comes from them is labelled (Online map, Online results, Online
  route). Details: [privacy charter](../../docs/privacy-charter.md#network-calls).
- Release builds only (not in Private mode): the daily update check and the
  update download, see [Updates from inside the app](#updates-from-inside-the-app).
- Started by you, outside Private mode only: a short map link you agree to
  open (one request to the link service), **Send** or **Send now** for a map
  report (an anonymous OpenStreetMap note; in Private mode the reports wait
  on the phone), and, if you turned it on, the weekly **Check for map
  updates** (`packs.json` only).
- Besides these, the `INTERNET` permission is used for three more things, all started by you:
  1. downloading region packs (from the pack server in Settings): the region
     list when you open Offline regions, the files when you tap Download or
     Update. The region suggestion compares your position with that list on
     the phone; the position is not sent;
  2. with Routing set to **Always online** (not in Private mode): every route
     request goes to the Valhalla server in Settings — the start and
     destination of the route you asked for, nothing else. Rerouting after a
     wrong turn sends your current position and the destination;
  3. on the transit sheet, **Check for timetables** (fetches `packs.json`) and
     **Download timetables** (the region's timetable file), from the same pack
     server; nothing else is sent.
- Inside a downloaded region (the map at zoom 5 or closer; search unless
  you tap **Search online**; routing unless it is set to **Always online**),
  and everywhere in Private mode, the map,
  search, routing, rerouting, road alerts, spoken guidance, speed-limit
  inference and transit journey planning do not use the network. Ferrostar's
  on-device core is given an HTTP client that refuses every request, the
  Valhalla config written for the pack has no tile URL, and the online
  fallback is only called when no region covers a route outside Private
  mode. The emulator tests run in Private mode and assert 0 bytes sent while
  navigating.
- Location comes from GPS only and is never stored on a server; it is sent
  only as the start of an online route (no region covers it, or Always
  online), as the map centre rounded to about 1 km with an online search,
  and as the point of a map report you send.
- Saved places and recent destinations stay in one file in the app's private
  storage (see [Places](#places)); recents can be cleared or switched off, and
  a removal also reaches the file's recovery copy (`PlacesStore.forgets`; the
  same for deleted tracks, `TracksStore.forgets`). The trip diary is off until
  you turn it on. The full list of what is kept on the phone is in the
  [charter](../../docs/privacy-charter.md#data-kept-on-the-phone-android). Map
  links from other apps are read on the phone, never fetched, and Share hands a
  plain `geo:` URI to the app the user picks.
- On a locked phone the guidance notification always shows the turn; the
  destination's name follows the lock-screen setting
  (`NotificationCard.lockScreen`, a private notification with a public version).
- No cloud backup or device transfer of app data (`allowBackup=false`, data
  extraction rules exclude everything). HTTPS only, except the local dev hosts
  `10.0.2.2` / `localhost` (and any host in debug builds, for a LAN dev server).

## About and licences

Settings → **About Orbit and licences** opens `ui/AboutScreen.kt`: version
(`versionName` and the build's short git commit), mission, "No account, no
ads, no trackers", the source repository, privacy charter and issue tracker
(plain text; a tap opens the browser you pick), then every attribution the app
owes. What it lists and why is in
[docs/data-sources.md](../../docs/data-sources.md#android-about-orbit-and-licences).
The page reads only local files and makes no network request. Coming back
from a licence text returns to the same place in the list, and while the
component list is read the section says "Reading the component list…".

- **Map data and rules** (`ui/about/DataCredits.kt`): OpenStreetMap (ODbL,
  with what that means for packs), OpenMapTiles schema, water polygons,
  Natural Earth, timezone-boundary-builder, Noto Sans (OFL), Orbit's style and
  icons; guidance-core's speed-limit, driving-side and sign sources. A new data
  source in the pack builder needs a row there and in docs/data-sources.md.
- **Transit feeds** (`ui/about/TransitCredits.kt`): for each installed region
  with a timetable file, the feeds' attribution, publisher, licence and URL
  from the file's `META` section (only that section is read, not the
  timetables).
- **Open-source components**: `orbitLicenses<Variant>`
  ([`tools/licenses/licenses.gradle.kts`](tools/licenses/licenses.gradle.kts),
  wired in `app/build.gradle.kts`) walks the variant's resolved runtime
  classpath and the core-library desugaring runtime, reads each module's POM
  licence (following parent POMs) through Gradle's own resolution — offline
  from the Gradle cache — finds each module's **copyright notice** and writes
  `build/generated/orbit-licenses/<variant>/licenses/dependencies.json`, merged
  into the APK as `assets/licenses/dependencies.json` (about 150 entries,
  60 KB). Full licence texts are bundled once in `app/src/main/assets/licenses/`
  (Apache-2.0, MIT, BSD-2/3-Clause, ISC, OFL-1.1, GPL-2.0 with the Classpath
  Exception, ODbL-1.0).
- **Copyright notices** (MIT, BSD and ISC require each component's own notice
  next to the licence text): the "Copyright ..." lines of the licence and
  notice files inside the resolved jar or AAR (also its `classes.jar`); else
  the POM's organisation, its developers' organisations or names (parents
  included); else "Copyright (c) <project> contributors, <project URL>".
  `extraNotices` in the script adds holders the metadata misses (Mapbox for
  the MapLibre forks, Oracle for the OpenJDK classes in desugar_jdk_libs). The
  About screen shows the notice under each component, and the page of an MIT,
  BSD, ISC or GPL licence lists the notices of its components above the terms.
- **Cost**: the ~150 POM resolutions and archive scans run once. Results are
  cached in `app/build/orbit-licenses/cache/<script hash>/`: one entry per
  module, shared by debug and release, and one list per runtime classpath,
  keyed by the hash of its sorted coordinates. An unchanged classpath reads one
  file on every later assemble; a version bump resolves only the changed
  modules; editing the script starts a new cache (`clean` removes it).
- **The check**: `DependencyLicensesTest` (part of `testDebugUnitTest`) fails
  the build when a runtime dependency has no recognised licence, a licence
  without a bundled text, or no copyright notice. To fix one, read the
  dependency's POM, then extend `spdxOf()` (or `alternatives` for a
  dual-licensed module) in the script, or add the licence text to the assets
  and to `LicenseTexts`.

```bash
./gradlew --no-daemon :app:orbitLicensesRelease   # writes the list only
./gradlew --no-daemon :app:testDebugUnitTest --tests 'org.orbitmaps.app.ui.about.*'
```

Gaps: native code compiled into MapLibre Native, Ferrostar and valhalla-mobile
is not itemised (the page links to each project); most artifacts ship no
licence file, so most notices come from POM metadata (holder names, no years)
rather than the upstream LICENSE file; the About page has not been seen on a
phone or emulator yet (its models are unit-tested).

## Not done yet

- On-device routing has run on the CI emulator (route, simulated drive,
  reroute) but no phone results are published yet; the emulator tests were
  then changed to start in Private mode and have not been re-run since. Routes across two regions, and regions whose packs do not include
  routing tiles, go to the online server outside Private mode.
- The online world map, Photon search and the online routing fallback are
  unit-tested (source choice, Private mode gating, request building and
  parsing against a loopback server) but have not been run on a device or
  emulator against the real servers: the emulator tests run in Private mode.
  The stacked map sources (regions, online map, world base, changed in place)
  are unit-tested on models of the style, not yet seen on a phone. The
  bundled world base waits for the first World base workflow run (see
  [Bundled world base](#bundled-world-base)). Offline pre-built packs for
  every country (generated, not hand-written profiles) are the next step.
- Lane inference on the turn card does not use the on-device lane counts yet.
  Junction views from full junction geometry (the other roads at forks and
  exits are placed by rule today, and other junctions show only the route's
  own path), flyover vs road-below switching, the route itself raised onto a
  flyover's deck (design note in
  [docs/architecture.md](../../docs/architecture.md#3d-flyovers-design-note)).
  The lane view has not been seen on a phone or emulator (unit-tested and
  previewed on the JVM only). The guidance-core voice prompts and
  the estimated speed-limit sign have not been heard or seen on a phone yet
  (unit-tested only).
- Positioning (deadband, heading arbiter, snapping, tunnel dead reckoning) is
  unit-tested with synthetic fixes only: not yet driven with a real phone, and
  the rotation-vector heading (axes, declination, mount poses) is unchecked on
  hardware. The camera, the dimmed and direction-less pucks and the
  "estimating" chip are unit-tested in their models (`FollowCamera`,
  `PuckLook`, `ShownHud`, `MapPuck`) but have not been seen on a phone or
  emulator yet, nor has the navigation map mode (its layer set is unit-tested
  against the exported styles). "Heading-up" for the compass is
  taken as "navigating" (the view model does not see the follow/overview
  state). No road snapping while browsing (no road graph on the phone outside
  the routing tiles).
- The route overview (sheet, countdown, chevrons, grey driven part, pin), the
  line to the destination, the over-speed glow and tone, the new-limit cue,
  the camera / limit callout and the average-speed panel are unit-tested in
  their models (`OverSpeedMonitor`, `LimitChangeDetector`, `AheadCallout`,
  `LimitProfile`, `ZoneTracker`, `AheadCounts`, `Overview`, `CrowFly`,
  `TravelledLine`, `HudLayout`) and build, but have not been seen or heard on
  a phone or emulator yet. Traffic-light counts and average-speed zones need
  region packs rebuilt with the new features index. How many zones OSM has is
  not known (no network here to count them); in mainland China the 区间测速
  sections Amap shows are probably mapped rarely, if at all.
- Transit: live times, arrive-by queries, walking legs along streets (straight
  lines today), trip shapes (rides are drawn stop to stop).
- Travel modes: arrival radii below 25 m, costing
  options with the online server and mode words in guidance-core's phrasing (see
  [Travel modes](#travel-modes)); walking and cycling navigation have not run on
  a phone yet.
- Multi-stop routes, CarPlay / Android Auto, other UI languages, offline
  neural voices.
- Places: the place card, saved places, recents and opening links are built and
  unit-tested (storage, recents, parsers), not yet used on a phone or emulator.
  A clear-recents switch in Settings (the Saved places page has it), names for
  dropped pins from the offline index, Organic Maps `ge0` short links and
  editing a saved place's position are not done.
- Search and routing use one region at a time (the app switches when you
  drive into another installed region); the map draws every downloaded
  region in view. The download service, Wi-Fi rule, storage
  check and first-start card have not run on a phone yet (the queue, retries,
  storage check, Wi-Fi rule and region suggestion are unit-tested); a queue
  does not survive the app process being killed (partial files do: the region
  shows under Not finished and Continue resumes it). No update check without opening Offline regions
  (no background network).
- A real release: CI signs the minified release build for testers only
  (`.beta`, public test key until the project key is added as secrets); no tagged
  release, Exodus report or traffic capture yet, and the F-Droid build needs the
  prebuilt native libraries looked at ([docs/fdroid/README.md](../../docs/fdroid/README.md)).
  Battery benchmark against Organic Maps (docs/battery.md).
- iOS is a later milestone.

## Layout

```
app/src/main/java/org/orbitmaps/app/
  OrbitApp.kt, MainActivity.kt, AppViewModel.kt   app wiring and UI state
  packs/      packs.json contract, download + verify + store (incomplete until verified), download queue (retries, Wi-Fi rule, storage check off the main thread), region catalog for Offline regions (continents, search, Near you, Update all)
  routing/    on-device Valhalla: config writer, engine, Ferrostar route provider, mode setting, costing per travel mode
  map/        style loading (assets/styles), MapLibre controller, navigation map mode, map puck, lane view layers
  nav/        Ferrostar engine, HUD model, camera, maneuvers, notification bridge
  service/    foreground services: navigation, region downloads
  car/        Android Auto: car app service and session, map on the car surface, templates, car camera, places list
  location/   GPS-only location provider, GPS-outage bridging, rotation-vector heading and its lifecycle, satellites
              fusion/: positioning (deadband, heading arbiter, route snapping, dead reckoning)
  search/     offline place search (search-core), place density grid
              categories/: category chips and search along route (nearest, detour ranking, grid)
  places/     saved places and recents (atomic JSON file), map-link, shared-text, plus-code parsers
  guidance/   guidance-core per route: inferred limits, lanes, phrasing, junctions; country lookup
  lanes/      lane view: lane and sign data from the route (and on-device trace_attributes), ribbon, arrows, signboard geometry
  transit/    timetable file download + verify, journey planning (transit-core), sheet state
  features/   road features along a route: highway ahead, average-speed zones, lights and tolls ahead
  update/     in-app updater of test builds: update.json, daily check, download + verify, system installer
  ui/         Compose screens and HUD (ui/transit: public transport sheet and map layer; ui/update: update banner and dialog)
app/src/updater/AndroidManifest.xml   test builds only: REQUEST_INSTALL_PACKAGES, FileProvider, install-result receiver
app/src/main/assets/
  styles/     exported from apps/web (do not edit by hand)
  car/        3D car sprites exported from apps/web
  glyphs/     Noto Sans PBF glyph ranges (SIL OFL)
```
