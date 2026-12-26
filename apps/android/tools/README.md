# apps/android/tools — automated quality checks

These checks run in GitHub Actions on every push that touches
`apps/android/`. All are plain Python 3 (standard library) plus the Android
SDK's own tools; nothing is downloaded at check time.

| Check | Where it runs | Fails when |
| --- | --- | --- |
| [Privacy and size](#privacy-and-size-check) | `Android` workflow: the debug APKs in the build job, the release APKs in the *tracker scan* job | a tracker / analytics / crash-reporting / Play Services class or host is in the APK; a permission outside the allowlist, or an advertising permission (`AD_ID`, ad services); arm64 APK over 45 MB (release) or 60 MB (debug) |
| [Reproducible build](#reproducible-build-check) | `Android` workflow, *reproducible release build* job | a second, clean build of the release APKs in another directory differs from the build job's in any entry, byte or zip field (signatures stripped) |
| [Store listing](#store-listing-check) | `Android` workflow, build job | the F-Droid listing in `fastlane/` is missing a part or breaks a length or image size limit |
| [Emulator end to end](#emulator-end-to-end) | `Android e2e` workflow, API 34 AOSP emulator (no Google Play Services) | the scripted session or a scenario (map link, walk, reroute) breaks; map or UI frames while idle; wake locks, alarms or the guidance service left after navigation; connections to anything but the test servers; data sent while routing, driving or rerouting offline |

## Privacy and size check

```bash
cd apps/android
./gradlew assembleDebug
ANDROID_HOME=/path/to/sdk python3 -I tools/privacy/privacy_check.py app/build/outputs/apk/debug/*.apk
python3 -I tools/privacy/test_privacy_check.py     # its own tests, synthetic APKs, no SDK needed
```

- **Trackers** — [`privacy/trackers.txt`](privacy/trackers.txt): 87 SDK
  signatures in the style of [Exodus Privacy](https://reports.exodus-privacy.eu.org/en/trackers/)
  (Firebase, Play Services, Crashlytics, Sentry, Facebook, AppsFlyer, Adjust,
  Mixpanel, Amplitude, Bugsnag, …): Java package prefixes and the hosts those
  SDKs report to. Classes are listed twice — by the SDK's `dexdump` and by a
  small DEX reader in the script — and the counts must agree; CI passes
  `--require-dexdump`, so a missing `dexdump` fails instead of falling back to
  the DEX reader alone. A *defined*
  class under a prefix fails; a prefix that is only *referenced* is a warning;
  a tracker host in any DEX string or native library fails.
- **Permissions** — [`privacy/permissions.txt`](privacy/permissions.txt),
  read with `aapt2 dump permissions` on the merged manifest. `allow` = needed
  and listed in the [privacy charter](../../../docs/privacy-charter.md);
  `tolerate` = present but unwanted, a warning (an error with `--strict`);
  `deny` = never, in any build, and cannot be allowed as well: the
  advertising ID (`com.google.android.gms.permission.AD_ID`), Android's ad
  services (`ACCESS_ADSERVICES_*`), the Play install referrer and Play push
  messaging;
  `allow-test-build` = allowed only in an APK whose application id ends in
  `.beta` (the test channel), an error in any other: today
  `REQUEST_INSTALL_PACKAGES`, for the in-app updater of test builds.
  Nothing is tolerated today. `ACCESS_NETWORK_STATE` (merged in from MapLibre
  Native's library manifest) is allowed: the "Wi-Fi only" download setting and
  MapLibre's connectivity listener use it. `ACCESS_WIFI_STATE`, which the same
  library manifest asks for, is not requested: the app's manifest removes it
  from the merged manifest (`tools:node="remove"`), as no code in the APK uses
  `android.net.wifi`, and an APK that declares it fails.
- **Size** — an APK with arm64-v8a libraries over `--max-arm64-mb` (default
  45 MB, the release budget; CI gives the unminified debug APKs 60 MB) fails.

`--summary "$GITHUB_STEP_SUMMARY"` appends a Markdown table to the job summary.

What it does not cover: code that talks to a tracker through a plain HTTP
client and a host built at run time, or a tracker this list does not know.
The release procedure in the charter (Exodus scan of the release APK, traffic
capture) stays manual.

## Reproducible build check

```bash
python3 -I tools/repro/compare_apks.py FIRST SECOND [--summary FILE]
python3 -I tools/repro/test_compare_apks.py      # its own tests, synthetic APKs
```

[`repro/compare_apks.py`](repro/compare_apks.py) compares two builds of the
release APKs (two APK files, or two directories paired by file name with
`-unsigned` ignored). The v1 signature files are skipped and the v2/v3 APK
Signing Block is not an entry; everything else must match: the same entries in
the same order, the same uncompressed bytes, the same zip metadata
(compression, sizes, timestamp, CRC, attributes, extra field). Two unsigned
APKs must also be identical as files. For a DEX file that differs it says
whether the two define the same classes. In CI, the *reproducible release
build* job builds the release APKs again from a checkout in another directory
without the build cache and compares them with the build job's
([releasing.md, "Reproducible builds"](../../../docs/releasing.md#reproducible-builds)).

## Store listing check

```bash
python3 -I tools/fdroid/check_metadata.py
python3 -I tools/fdroid/test_check_metadata.py   # its own tests
```

[`fdroid/check_metadata.py`](fdroid/check_metadata.py) checks the listing
F-Droid reads from `fastlane/metadata/android/<locale>/`: title (50
characters), short description (80), full description (4000), a changelog for
the versionCode in `app/build.gradle.kts` (500; older ones over the limit are
warnings), a 512 × 512 PNG icon, a 1024 × 500 feature graphic and at least two
phone screenshots. See [docs/fdroid/README.md](../../../docs/fdroid/README.md).

## Emulator end to end

Two test classes in `app/src/androidTest/java/org/orbitmaps/app/e2e/`
(AndroidJUnit4 + UiAutomator, so they use the app as a person would):
the full drive (`OrbitE2ETest`), then [shorter scenarios](#scenarios)
(`ScenarioE2ETest`). The drive test:

1. first start, **Offline regions**, download the test region from the pack
   server (`http://10.0.2.2:8000/packs/` = the CI runner);
2. map in the **day** and **night** themes;
3. offline search (`Vondelp` → *Vondelpark*), **Directions**, route options;
4. **Simulate**: turn card in night and day, simulation at 4×, to arrival;
   by day, the street and place names on the map while driving; on the
   final approach, the car parks near the destination as a suggestion in the
   callout bottom-left, opened into its list;
5. **Done**, then the Home button.

Screenshots at each of these moments go to `/sdcard/orbit-e2e/screenshots/`
and become the artifact **orbit-e2e-screenshots**; all numbers go to
`/sdcard/orbit-e2e/metrics.json` and the job summary
([`e2e/summary.py`](e2e/summary.py): one row per test with its result,
checks and screenshots, then each test's tables).

| Area | Measured | Limit |
| --- | --- | --- |
| Battery | Map frames (MapLibre's frame callback) and UI frames (`dumpsys gfxinfo`) over 10 s: browsing with no input, and stopped at the destination with the navigation screen on | ≤ 2 each |
| Battery | Map frame rate while driving | ≤ 30 fps (the navigation cap) |
| Battery | After leaving navigation and again in the background: wake locks for the app's uid (`dumpsys power`, held in 3 samples 1 s apart), pending alarms (`dumpsys alarm`), the guidance service (`dumpsys activity services`), keep-screen-on flag | none |
| Battery | Map frames in the background (5 s) | 0 |
| UI | Map and search bar dark or light after each theme change (mean luminance) | within 15 s; the night-to-day switch while navigating within 19 s, or 120 s on ANGLE (below) |
| App | Search: the region's place index read after the search box is focused (the app's own ready state, `AppViewModel.placeIndexReady`; the list says "Reading places in …" meanwhile), then the result for the query | read within 60 s (about 10 to 20 s on CI: a debug build on a software-drawing emulator); then the result within 15 s of typing |
| App | No "Orbit isn't responding" (an ANR): a dialog on screen fails the step; an `ANR in org.orbitmaps.app.debug` in a test's log fails that test (run-e2e.sh). Another app's dialog (on the emulator, usually "Quickstep isn't responding" after boot) is closed with Wait and listed as `system_dialogs_closed`; for the run such dialogs are turned off (`hide_error_dialogs`) and the home screen is given time to settle first | none of Orbit's |
| UI | Navigating, after the night-to-day switch: the app's live map style (MapLibre's loaded style, its background layer) is the day style | within 19 s |
| UI | Navigating by day at the follow camera's zoom (15 at 4×): the map style's names placed in view (MapLibre's rendered symbol features; the route chevrons and the car not counted) and drawn (`DriveLabelInk`: the labels' grey inside cells where a name is placed and none of the app's layers, off the app's panels (their accessibility bounds, and cells at least half grey with their neighbours: the turn card's dark glass reaches past its node) and the compass ring around the car; only while the open map is light, since on a dark map everything is that grey). Frame: `navigating-day` | ≥ 5 placed at zoom ≥ 14.5; name ink in ≥ 5 cells of 12 dp, at luminance ≥ 0.6 |
| UI | Final approach, slowed to 1× from 2 km before the destination (the view model's speed at once, then the trip bar's button): the car parks near the destination as a suggestion on the way (the same callout as fuel and service areas), bottom-left above the trip bar (left half, lower half, not full width); its "+N" opens the full list in its own panel over the map (the sheet ending with Continue, never in the callout slot) with at least two car parks seen whole (each counted once, at least 40 dp tall), Close folds it back into the callout; then a tap on the car park opens the add-a-stop choice and Cancel closes it. The route and the region are fixed, so no callout, no "+N", or the car arriving before any of these fails. Frames: `parking-callout`, `parking-sheet` | all before the arrival |
| Privacy | Peers of every TCP/UDP socket of the app's uid, sampled from `/proc/net/{tcp,tcp6,udp,udp6}` every 0.5 s for the whole run | only the pack server's IP (10.0.2.2) and loopback |
| Privacy | Connections opened during the simulated drive (offline part) | 0 |
| Privacy | Bytes sent by the app's uid during the drive (`TrafficStats`; idle keep-alive connections are closed just before, so their teardown is not counted) | 0 |
| Privacy | The route request body (with `-e routing online`) | saved as `route-request.json` |

Coverage of the socket check, honestly: sockets that exist at a sample. A
connection opened and closed within 0.5 s can be missed (closed sockets lose
their uid), and DNS lookups go through the system resolver, not the app's
uid. Pack downloads and route requests last longer and OkHttp keeps
connections open for minutes, and the check fails unless it saw the pack
server connection (self-test). For the drive, `TrafficStats` closes that gap:
it counts every byte the uid sends, however short the connection, so any
request while driving fails the bytes check (it cannot say where it went;
the socket check and the logcat in the report usually can).

**Routing on the runner.** By default the app routes on the device over
the pack's Valhalla tiles, exactly as for users: no routing server at all.
With `-e routing online` the drive test uses the app's Online server mode
instead, and since a CI runner has no Valhalla it answers the app's route
request itself, on `127.0.0.1` inside the app process, with a recorded
Valhalla response:
`app/src/androidTest/assets/e2e/route-amsterdam.json` (Centraal Station →
Vondelpark, 5.6 km, with two alternatives). The whole app path still runs:
Ferrostar's request, its parser, route options, guidance, simulation.
Record it again with [`e2e/record_route_fixture.py`](e2e/record_route_fixture.py)
from any Valhalla with Amsterdam (`--driving-side right`: Valhalla tile sets
built without a complete Netherlands polygon mark every road left-hand, and
the fixture should show what correct tiles return). Pass `-e routeUrl
http://10.0.2.2:8002` to use a real Valhalla instead.

### Scenarios

`ScenarioE2ETest`, after the drive test. [`e2e/run-e2e.sh`](e2e/run-e2e.sh)
runs each method in its own `am instrument` (a fresh app process); each one
installs the region through `PackStore` when it is missing (the drive test
installs it through the UI when both run on one device), resets the settings,
routing mode (on device) and travel mode (Drive), and writes
`metrics-<test>.json` and `<test>-NN-<name>.png` screenshots. Each test resets
its own state, so `./gradlew connectedDebugAndroidTest` (all in one process)
is meant to work too, but CI runs only the one-process-per-test path above.
On CI the drive test and the scenarios run on one emulator, with
`-gpu swangle_indirect` (ANGLE on SwiftShader's Vulkan). With the older
OpenGL ES translator of `swiftshader_indirect`, MapLibre's OpenGL ES renderer
places symbols but draws none: no street or place names, POI icons, road
shields, route chevrons, dashed or patterned lines. With ANGLE they all draw.

**The one longer limit on ANGLE: the light map on screen after the
night-to-day switch while navigating.** That switch is checked in two parts:

1. The app: its live map style (read back from MapLibre: the background
   layer of the loaded style, `StyleTheme`) is the day style within 19 s of
   the switch, on every renderer (`theme_navigating_day_style_ms`).
2. The drawing: a patch of the map is light on screen. ANGLE draws on the
   CPU, and while the follow camera moves the map gets 0.1 to 0.2 frames a
   second or fewer, so the day style reached the screen 40 s to over 61 s
   after the switch on CI. [`e2e/run-e2e.sh`](e2e/run-e2e.sh) reads the GL
   renderer and, on ANGLE only, gives the drive test
   `-e navDayThemeLimitMs 120000`: the map must be drawn light within 120 s
   of the switch instead of 19 s (`theme_navigating_day_since_switch_ms` in
   metrics.json is the time it took).
3. The street names (`DriveLabels`): with the map held still the check reads
   frames until the names settle (placed the same from one frame to the next).
   The names arrive over the first few frames after the drag, far apart on
   ANGLE, so a held minute leaves too few read; `run-e2e.sh` gives the drive
   test `-e navLabelsLimitMs 180000` on ANGLE so it keeps reading for up to
   180 s instead of 60 s. A quick renderer settles in the first few frames and
   returns at once, so the larger budget only ever helps a slow one, and the
   stability thresholds (names placed, name cells, names kept, new-name share)
   are unchanged (`navigating_day_label_frames` lists the reads).

That is slow software frames on the emulator, not a slow app; every other
check keeps its limit.
Guidance ends the way a person ends it: **Done** after arrival, otherwise the
trip pill's red **End navigation** button, which stops at once (the "End
navigation?" dialog only follows Back).

**Status.** The scenarios have not yet run on an emulator or a phone: they
build, but the selectors, the arrow/car puck check, the mock-location setup
on the API 34 image and the reroute timing are untested until the first
workflow run.

| Test | What a person does | Checked |
| --- | --- | --- |
| `placeFromMapLink` | another app opens `geo:52.3600,4.8852?q=52.3600,4.8852(Rijksmuseum)`; **Directions** on the place card | the manifest offers Orbit for `geo:` links; the card names *Rijksmuseum*, with coordinates, at the link's position; route options from the GPS position (Centraal) end at the place; routed on the device, 0 bytes sent, no connection opened |
| `walkWithTurnCard` | the same link, **Directions**, **Walk** in the route sheet, **Simulate** for 20 s | routes asked for on foot (the sheet's walking note), Walk remembered; turn card shown; no speed-limit sign and no speed-camera alert (sampled every 2.5 s); the puck is the 44 dp arrow, not the 64 dp car sprite |
| `rerouteOnDevice` | the same link, **Directions**, **Start** (guidance on GPS, not the simulator); the GPS follows the route for a few hundred metres, then turns off it and stops where it is once the new route is there (driving on off the roads would take it away from the route it already stands on); then it drives onto the new route | no reroute while on the route; a new route within 45 s of leaving it, starting where the car is and still ending at the place; routed on the device; back on a route with the turn card; 0 bytes sent and no connection opened while guiding and rerouting |
| `addStopAhead` | the same link, **Directions**, **Start** (guidance on GPS that holds the car at the start of the route); one petrol station ("Test petrol station") seeded about 1 km ahead, 15 m right of the route, on a motorway stretch laid over the city route (`features/HighwaySeam`, read in debug builds only); the station on the highway card, then **All places ahead**, the station row, **Add as stop**, **Undo**. The phone's accessibility "Time to take action" is raised for the run (the Undo confirmation honours it) and deleted afterwards | the choice opened from the card; the detour worked out on the phone; stops 0 → 1 after Add as stop (routing and trip), with the "Stop added" confirmation and Undo and one marker in the stop source; guidance kept running; stops 1 → 0 after Undo and no marker. Frames: `highway-sheet`, `add-stop-choice`, `stop-added`, `undone` |
| `mapStylesAndBorders` | the same link, the place card closed; the day map at zoom 16 around the place; the **Fuel** chip at zoom 14, then again; **More › Settings › Map style**: the gallery from the top, scrolled to the end, **Use** on High Contrast; the map in High Contrast, then Ink, Paper and Blueprint (set through the settings store), then Auto; **Settings › Map › Borders**: **India view**; the map at zoom 4 over South Asia | street and place names at zoom 16: at least 5 symbol features placed (read back from MapLibre) and at least 0.05 % of the map in the labels' grey on screen (`LabelInk`); the Fuel chip draws its places as pins (the pin layer's symbols placed, read back from MapLibre), opens no nearby list and shows as selected, the map at rest with the pins on (idle frames), no pins left after the second tap; the gallery lists all 18 styles by name (6 worlds, then 12 colour looks); Auto shows In use before the pick and High Contrast after it (and is saved); each look's map colours on screen (`LookOnScreen`: Ink dark and grey, Paper light and grey, Blueprint dark blue, High Contrast dark with yellow roads); Auto again gives the light day map; India view picked and saved, with its note; at zoom 4 India view's layers shown and their lines rendered (read back from MapLibre), country lines shown, local lines hidden. The look and the view go back to Auto and the phone's default afterwards. Frames: `labels-day-z16`, `category-pins`, `style-gallery-top`, `style-gallery-scrolled`, `look-high-contrast`, `look-ink`, `look-paper`, `look-blueprint`, `borders-setting`, `borders-india-view-z4` |
| `mapWorlds` | the same link, the place card closed; **More › Settings › Map style**: the Worlds group at the top and one page down; then each world (Quest Map, Neon Grid, Tactical, Cartoon, Pixel Land, Rally, set through the settings store) on the browse map at zoom 12 and zoom 16 around the linked place | the Worlds header first and all 6 worlds listed; per world and zoom, the world's extra layers, every texture image and a solid background colour in the live MapLibre style; its colours on screen (`WorldOnScreen`: Quest Map light parchment, Neon Grid dark with magenta or cyan lines, Tactical dark green, Cartoon light with navy outlines, Pixel Land mostly its 16 colours, Rally grey asphalt with red or yellow paint); the search bar's frosted panel light by day and dark at night; the map drawn opaque under the whole screen (at most 0.2 % see-through pixels, from under the chips to above the navigation bar) and, for a light world, no pure black there either, past the tiles' edge too. Every colour is read as the display shows it: a see-through screenshot pixel is taken over black. Auto goes back afterwards. Frames: `worlds-gallery-top`, `worlds-gallery-more`, `world-<id>-city`, `world-<id>-street` |
| `map3dDecksAndCity` | a `geo:` link east of Centraal, the place card closed; the browse map tilted over the Dam, then over Piet Heinkade's bridge from the south; **Directions** and **Start** on fed GPS from De Ruijterkade: the car held 45 m before the bridge where the route first passes under it at ground, then mid-deck once the route rides it; then **Directions** and **Start** from the south end of the IJ-tunnel to Noord, the car held 45 m before the bridge the tunnel passes under | buildings drawn in the tilted city; the deck drawn; the route's ribbon drawn on the deck while the car is on it; the deck drawn over the route passing under it and the tunnel route one continuous line (no dashes). Each frame by day and by night, as this build draws it (`-after`) and again with the old paint set back on the same map in the test (`-before`: 10 m blocks in one colour, thin decks in the bridge colour, no pillars, shadow or ribbon, the tunnel route dashed, the old light; the car's lift stays this build's). Frames: `city-*`, `deck-*`, `under-street-*`, `flyover-*`, `under-tunnel-*` |
| `regionCutToItsBoxDrawnInFull` | a second region written into the pack folder (`WideRegion`: the Netherlands' box, a catalogue extract whose one zoom-0 tile is empty) made the active region; the default `geo:` link, the place card closed; the browse map over the Dam at zoom 17.5, tilted 50° and turned 30°, by day then by night | the test region, cut to its box, made the active region within 30 s of the link (the app's active region read back: as Delhi NCR in Noida over Haryana); buildings, street names and points of interest drawn (read back from MapLibre), and the full layer set on the test region's source, not the wide extract's (as Haryana's box holds Noida while its map has nothing there). The wide extract is removed afterwards. Frames: `city-day`, `city-night` |
| `signBoardOnMap` | another app opens a `geo:` link to the first place inside the test region whose route from Centraal has a junction with a destination sign the map draws, tried in order: Schiphol (A10 exits, full Amsterdam pack), Nieuwe Hemweg at Westerpark and Amstelstation (S-road signs in the centre clip); `-e signLink`/`-e signLinkName` to give one. **Directions**, then **Start** (guidance on GPS); the GPS drives along the route at about 110 km/h and stops 130 m short of that junction; then the theme goes to night | the signboard layer rendered on screen (read back from MapLibre) by day, then on the night map after the style reload; on the route there. Skipped with a note when none of the routes has such a sign. Frames: `signboard-day`, `signboard-night` |
| `routeBadge` | another app opens a `geo:` link to the first of a few places across the centre (Van Eeghenstraat at Vondelpark, Muiderpoort, Sarphatipark, Erasmuspark, Olympiaplein, Artis; those inside the test region) for which the phone's router gives more than one route from Centraal; **Directions**; then the theme goes to night | the other routes' time badges rendered on the map (read back from MapLibre), the badge's pill added with the style's load (by day, and again after the night style's reload), and the pill read back from the screen's pixels: a rim along its top and bottom edges at the sprite's own height and round ends (a sprite scaled whole into an oval fails). The camera is moved to the badge when the route fit left it under the sheet. Fails, naming each trip's route count, when no trip has another route. Frames: `preview-day`, `preview-night` |
| `stalePosition` | the same link, the place card closed; fed GPS at Centraal, then no fix at all (as indoors); **Show my position**; the theme goes to night; then fixes again | the dot is blue (screen pixels) while fixes come; within 100 s of the last fix the app calls the position old, the puck's source has the old-position flag and the dot's core reads grey with no blue on screen, by day and by night; **Show my position** says *Showing where you were … ago*; with fixes again the position is current and the dot blue within 30 s; through it all the app kept its one GPS request (`location/GpsRequests`, read in the app's process: none registered anew, none removed, never without one). Frames: `dot`, `message`, `dot-night`, `dot-live-again` |
| `networkOnAsk` | the same link, the place card closed; fed GPS at Centraal, then no fix at all (as indoors); a network location on the phone (a test provider, silent until asked); in Private mode (as every scenario starts) **Show my position** on the old position; then Private mode off; the bar's (i); **Once**; the network answers ±150 m about 140 m away; then no more network fixes, the theme goes to night, the position old again; × on the bar, **Show my position**; **Always**; the network answers again; then silent, no tap, until Orbit asks by itself, when it answers a third place; then GPS fixes again | in Private mode the old position is said as before (*Showing where you were …*) with no bar and nothing asked of the network; with Private mode off the slim **No GPS yet** bar shows by itself with the position's age, **Once** and **Always**, its × left of **Show my position** on the same row, its (i) opens the note (*Orbit sends nothing …*) with the GPS status line (*GPS: searching N min · last GPS fix … · …*, at least a minute by then), and no network fix is sent before a tap; after Once the shown position is the network's (within 2 m, accuracy 150 m) and current, the bar says *Rough position ±150 m · network* / *GPS still searching*, the accuracy circle is rendered (MapLibre's rendered features of `orbit-puck-accuracy` at 0.85 of the 150 m radius on screen, none at 1.25) and the dot's core reads blue on screen; by night the network's position turns old within 100 s like any fix and the bar offers again; × hides it and Show my position brings it back; Always turns the setting on and the same checks pass again; within 100 s Orbit asks by itself, not sooner than 58 s after Always, its answer is shown with the label (no buttons) and the map is not re-centred; with GPS fixes again the bar goes. Through the whole sequence (old, a network position, old again, one by itself, GPS again) the app kept its one GPS request (`location/GpsRequests`: +0 registered, +0 removed, never without one), and `dumpsys location` lists its 5 s GPS request with the dot old, after Once and after the request by itself. Frames: `private-message`, `bar-day`, `bar-note-day`, `gps-status-day`, `approx-day`, `bar-night`, `approx-night`, `auto-night`, `gps-back` |

**GPS in the reroute test.** The simulator cannot leave its route, so this
test drives real guidance with fixes it feeds itself through the platform's
test location provider ([`MockGps`](../app/src/androidTest/java/org/orbitmaps/app/e2e/MockGps.kt)):
the app's package is made the mock-location app for the test
(`appops set … android:mock_location allow`, reset afterwards), and
LocationManager's `gps` provider then delivers the test's fixes to every
listener, so the app's own path runs unchanged (GpsLocationProvider →
DeadReckoningProvider → Ferrostar's off-route detection → OfflineRouteProvider).
One fix per second, 4 m accuracy (Ferrostar ignores fixes worse than 25 m);
the wrong turn is planned from the route's geometry alone
([`OffRoute`](../app/src/androidTest/java/org/orbitmaps/app/e2e/OffRoute.kt):
a straight line at right angles, right side first, kept at least 70 m from
the route), so it works in any region and on either driving side. The GPS
starts at Amsterdam Centraal (`-e start lat,lon` for another region).
Feeding `adb emu geo fix` from the shell script would also work but needs
the script and the test to agree on timing; the test provider does not.

Arguments for the scenarios (`E2E_ARGS`, besides those of the drive test):
`link` (a `geo:` URI with `q=lat,lon(label)`), `linkName` (the label the card
must show), `walkSeconds` (20), `start` (`lat,lon`), `reroute` (`false` skips
the reroute test). `E2E_SCENARIOS` picks the scenarios (method names,
space-separated, `none` for the drive test only); the workflow's manual run
has a `scenarios` input for it. The job summary lists each test's time.

**The test region pack.** The workflow's `pack` job uses Amsterdam from the
`packs-latest` release when it exists; otherwise it builds a 6 × 5.5 km clip
around the route with `infra/scripts` (download, clip, Planetiler tiles,
search and road-feature indexes; about 6 MB) and
[`e2e/make_e2e_pack.py`](e2e/make_e2e_pack.py) writes its `packs.json`. The
result is cached per week. [`e2e/e2e_server.py`](e2e/e2e_server.py) serves it
on the runner (with Range requests) and logs every request the app makes.

### A test that hangs

[`e2e/run-e2e.sh`](e2e/run-e2e.sh) watches each instrumentation. When a test
goes quiet (nothing from its runner and no new `OrbitE2E` line in the device
log for 6 minutes, `E2E_HANG_SECS=360`; the drive, the longest test, takes
about 5 minutes in all), the job log gets a `=== hang dump ===`: the Java
stacks of Orbit's threads (`debuggerd -j`, as the shell user, else through
`su` on the emulator's userdebug image, else `run-as`; the main thread in full,
then the threads in the app's or Ferrostar's code or on a lock, picked by
[`e2e/hang_threads.py`](e2e/hang_threads.py)), the top of
`dumpsys activity processes`, system_server's main thread and Orbit's last
log lines. The whole dumps are in the report artifact (`hang-<test>-N.txt`).
It only looks: the test runs on (a stack dump pauses the app's threads for a
moment), with a second look after another quiet spell.

### Run it yourself

With an emulator or a phone on adb, from the repository root:

```bash
cd apps/android && ./gradlew assembleDebug assembleDebugAndroidTest && cd ../..
python3 -I apps/android/tools/e2e/e2e_server.py --root <pack dir> --port 8000 --log out/server-requests.jsonl &
apps/android/tools/e2e/run-e2e.sh apps/android/app/build/outputs/apk out
python3 -I apps/android/tools/e2e/summary.py out --server-log out/server-requests.jsonl
python3 -I apps/android/tools/e2e/test_summary.py     # the summary's own tests, no device needed
python3 -I apps/android/tools/e2e/test_hang_threads.py  # the hang dump's thread picker, no device needed
```

`<pack dir>` holds `packs.json` and one region, e.g. from
`make_e2e_pack.py from-manifest --manifest infra/data/packs/packs.json --region amsterdam --files-dir infra/data/packs --out <pack dir>`.
On a phone, use `adb reverse tcp:8000 tcp:8000` and `PACKS_URL=http://127.0.0.1:8000/packs/`.
Instrumentation arguments (`E2E_ARGS="-e name value …"`): `packsUrl`,
`routing` (`online` for the server mode), `routeUrl`, `routeFixture`,
`query`, `destination`, `simSpeed` (1/2/4), `idleSeconds`, `maxIdleFrames`,
`maxDriveTxBytes` (also the limit for the scenarios' routing and reroute),
`allowIps`, `outDir`, `navDayThemeLimitMs` (19000; run-e2e.sh passes 120000
on ANGLE, see above), `navLabelsLimitMs` (120000; run-e2e.sh passes 180000
on ANGLE, see above), and the [scenario arguments](#scenarios).
`E2E_SCENARIOS="placeFromMapLink"` runs only that scenario after the drive
test.

### Debug-only settings hook

Debug builds have a broadcast receiver to set Orbit's settings from adb (only
callers holding `DUMP`, i.e. adb shell, can use it; release builds do not
contain it), e.g. to point a test install at a local pack server:

```bash
adb shell am broadcast -n org.orbitmaps.app.debug/org.orbitmaps.app.debugtools.DebugConfigReceiver \
  -a org.orbitmaps.app.debug.CONFIGURE --es packs_url http://10.0.2.2:8000/packs/ --es theme NIGHT --ez simulate true
```

See `app/src/debug/java/org/orbitmaps/app/debugtools/DebugConfigReceiver.kt` for all extras.

### Not covered yet

- Real energy (mAh): an emulator has no battery. The frame, wake-lock and
  alarm counts are the proxies CI can measure; the device method in
  [battery-benchmark.md](../../../docs/battery-benchmark.md) stays manual.
- Screen-off guidance and voice output. GPS is covered only through fed
  fixes (the reroute test); the long drive is simulated.
- Rerouting on the simulated drive (Ferrostar's simulator stays on its
  route); the reroute test uses real guidance on fed GPS fixes instead.
- Delhi NCR (left-hand traffic): the scripts take the region, query,
  destination and fixture as arguments, but only Amsterdam is wired into the
  workflow.
