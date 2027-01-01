# Battery and GPU discipline

A navigation screen is on for the whole trip, often on a phone that is also
charging badly in a hot car. Orbit treats every frame as a cost. This page
explains what the web client (milestone 1) does, what the Android app
(milestone 2) does today and how CI checks it, and what is still planned.

## The principle: render only when the picture changes

MapLibre GL JS already redraws only when something changes. It does not run a
render loop while the map is idle. What drains batteries in navigation apps is
the code that drives the map: a camera nudged on every vsync (60–120 Hz) even
when the car is crawling or standing at a red light. So Orbit's work goes into
the driver of change, the [`FrameLoop`](../apps/web/src/map/frameLoop.ts).

| Situation | What the loop does |
| --- | --- |
| Car moving | Frame rate follows on-screen speed: about 1.5 px of movement per frame, between 8 fps and the cap. A car at 20 km/h at zoom 18 needs far fewer frames than a fast pan. |
| Cap | 30 fps by default, 15 fps in **Battery saver**. Display refresh (60/90/120 Hz) is never the target. |
| Camera still settling (turning or zooming toward a maneuver) | Keeps a modest rate (≥ 20 fps at the default cap) until the smoothing filter settles, then drops back. |
| Car stopped (red light, arrival) and camera settled | **Parks.** No `requestAnimationFrame` at all, only a timer for when the car will move again. Zero map renders. |
| Simulation paused | Fully stopped. Zero renders. |
| Tab hidden / screen off | Fully stopped (Page Visibility API). |

The time step after a park uses real elapsed time, so the simulation stays
correct without waking up to "catch up".

### React is kept off the hot path

Per-frame work (camera, car marker) is imperative and lives in
[`NavController`](../apps/web/src/map/navController.ts). React receives HUD
snapshots at most 5 times per second through `useSyncExternalStore`. The
vertical progress bar moves with CSS transitions between those snapshots, so the
compositor interpolates instead of JavaScript.

### Cheap updates of the route

- Grey "already driven" + colored "ahead" is a single `line-gradient` step
  expression over `line-progress`. It is recomputed every 500 ms and never on
  every frame. The route geometry is uploaded once and never re-sliced per frame.
- The white maneuver highlight is re-sliced only when the current step changes.

### Panels and extras

- The satellite panel recomputes its (simulated) sky once a second and only
  while it is open; it opens by itself once when a real trip starts and closes
  itself after 10 s untouched (one tick a second while open, nothing after).
- The 3D car costs no per-frame 3D work: three.js renders Orbit's low-poly car
  once into a small transparent image with an orthographic camera tilted like
  the map, and a MapLibre marker shows that image. It is re-rendered only when
  the map pitch crosses a 5° step (a handful of times per trip). three.js is a
  lazy chunk loaded when navigation starts; the offscreen renderer is disposed
  when navigation ends.
- Route chevrons and traffic-light icons are symbol layers with overlap allowed,
  so they skip collision placement on every camera move.
- Theme switches re-colour layers in place (no style reload, no tile refetch).

### Map setup

- `pixelRatio` capped at 2. 3× phone screens otherwise push 2.25× more pixels for no visible gain on a moving map.
- `canvasContextAttributes: { antialias: false, powerPreference: 'low-power' }`.
  MapLibre defaults to `high-performance`, which picks the discrete GPU on dual-GPU laptops.
- `fadeDuration: 0`: no label fade animations, which would otherwise keep rendering after a camera move.
- No 3D building extrusions (the web prototype's default), no hillshade, no terrain in navigation mode. The style has few layers. The Android app draws 3D buildings, with a switch and off in battery saver ([below](#3d-buildings)).
- Theme follows real day/night and the device's dark mode (Auto); the night palette also lowers OLED panel power after dark. Users can force Day or Night. On the car screen, the car's night mode always wins so the display doesn't glare (a forced Day is dark while the car says night); the car map restyles at the next sunrise or sunset, not on a fixed timer.
- `refreshExpiredTiles: false`: no background tile refetching during a drive.

## Measured (milestone 1)

Measured with Playwright against the real stack (nginx PMTiles + Valhalla), in
headless Chromium with SwiftShader (vsync 60 Hz), using the `?debug=1` counters
exposed on `window.__orbit`:

| State | Map renders |
| --- | --- |
| Car stopped at a simulated red light, 3 s | **0** |
| Simulation paused, 3 s | **0** |
| Moving at 20 km/h, 5 s | 112 (≈ 22/s; the loop cap was 20, tile loads add a few) |
| Naive loop (camera every vsync) for comparison | ≈ 60/s regardless of speed |

These are counts, not watts. Real power measurements need devices (Android
`dumpsys batterystats`, Perfetto GPU counters) and are planned for milestone 2;
the method is in [battery-benchmark.md](battery-benchmark.md).

To reproduce: run the stack, open `http://localhost:5173/?debug=1`, start a drive
and watch the overlay (loop state, fps cap, ticks, map renders, parked time).

## Android (milestone 2)

The Android app (MapLibre Native + Ferrostar + Compose) applies the same rule
— render only when the picture changes — with the tools the platform gives.
What is in the code today (details in the
[Android README](../apps/android/README.md#battery)):

### Frames

| Situation | What the app does |
| --- | --- |
| Map idle (browsing, no input; stopped at the destination) | MapLibre Native renders only when something changes: no render loop, no per-frame camera driver. Target: 0 map frames and 0 UI frames. |
| Navigating | The camera eases **once per GPS fix** (port of the web camera: zoom by speed, extra tilt and zoom near maneuvers) instead of being driven every vsync. |
| Standing still in navigation (red light, queue) | The **stationary deadband** holds the car: the view model hands the UI the very same HUD and `Location` objects, so the follow camera sends no move and the map draws no frame per fix (the web app's "0 renders when stopped"). A pose equal to the last one is never sent either. |
| Frame cap | `MapView.setMaximumFps` per travel mode: **30 fps navigating** by car or two-wheeler, 20 by bike, 15 on foot, 60 browsing; in battery saver 20, 15, 10 and 30. A free drive gets the car trip's cap (30, 20 in battery saver), not browsing's: its follow camera glides without a pause while the car moves, so the cap is the rate it draws at (`map/FrameCap`). Display refresh (90/120 Hz) is never the target. |
| Navigation map mode | While a trip runs, the minor point-of-interest layers are hidden and only fuel, charging and parking stay, so each camera move places and draws fewer symbols. It is a layout flip on a few layers, never a style reload; they come back when the trip ends. |
| 3D buildings | Drawn from zoom 15 (Settings → Map → **3D buildings**, on by default); flat footprints instead when switched off and always in battery saver ([below](#3d-buildings)). A layout flip on two layers, never a style reload. |
| Battery saver | Orbit's own switch, and it follows the system power-save mode too (`PowerManager`). Lower frame caps, slower browsing GPS, flat buildings. |
| Overlays | The car, compass ring and HUD are Compose layers over the map: camera motion only redraws their layers, it does not recompose the screen; the HUD recomposes at most once per GPS fix. The turn card's countdown bar glides to each fix's value in steps at least 33 ms apart and only redraws itself (`ui/CountdownEase`): about 13 redraws per fix instead of one per display refresh (25 at 60 Hz, 50 at 120 Hz). |
| Car | The web app's 3D car as pre-rendered sprites: one per 5° of map pitch for the follow car, and a pitch×relative-yaw grid for the map-puck chase car so it stays a real vehicle at every map rotation. Both are pre-rendered (a few KB each): no 3D work on the phone. |
| Speed-camera pulse | Animates one layer's alpha, only while a camera is close; a steady tint in battery saver. |
| Over-speed glow | Composed **only while over the limit**; gone (no composable, no frame) as soon as the speed is back under. While on, it moves one layer and fades two (`graphicsLayer` translation and alpha; the gradients are drawn once) at most 30 times a second, so nothing recomposes or redraws and the map draws no frame for it. A steady red edge with reduced motion and in battery saver. The tone is one `ToneGenerator` beep, the generator released right after. |
| Speed-limit cue, callout, zone panel | Part of the HUD's once-per-fix update: the new-limit cue is one 260 ms scale (none with reduced motion), the callout and the zone panel change only with the fix. The posted limits along the route and the average-speed zones are built once per route, never per fix. |
| Route overview and route extras | The overview's light and toll counts are recounted every 50 m; the countdown recomposes the sheet once a second, and only while counting. On the map: the grey driven part is a GeoJSON update every 25 m of driving, the line to the destination a two-point update per fix, the chevrons and the pin change only with the route; none of them per frame, none while standing still (the held HUD is the same object). |
| Road features along a route | With traffic signals a city's features index has thousands of rows: matching them to a route projects each one only onto the route segments in its grid cell and the ones around it, off the main thread, once per route and reroute. |
| Frosted panels | On Android 12+ a 1/8-size copy of the map, taken when the map comes to rest, is blurred with `RenderEffect`; never while the map moves or while navigating. Below Android 12, in battery saver and in the driving HUD: a translucent fill, no blur. |
| Background | No map frames while the app is not visible: MapLibre's render thread is paused from `onStop`, and every change Orbit makes to the map waits until the screen starts again ([below](#background-map-frames)). |

### 3D buildings

The owner's comparison with Amap on a real phone: flat footprints looked like
boxes drawn only to show the data is OpenStreetMap's. The Android styles now
extrude the buildings (`building-3d`, a `fill-extrusion` layer from
OpenMapTiles' `render_height`, from zoom 15, rising to full height at 16) as
pale blocks with soft lighting; the look and the layer order are described in
the [Android README](../apps/android/README.md#what-v01-does).

The trade-off. Extrusions are more geometry per tile (walls as well as
roofs) and MapLibre draws them in a 3D pass with a depth buffer, on every
frame the camera moves: while navigating that is every eased camera move,
once per GPS fix at up to the frame cap. They cost nothing while nothing
changes: MapLibre renders on demand, so an idle map, a car held by the
stationary deadband at a red light or the destination screen still draws 0
frames, and the CI idle-frame check (≤ 2 map and UI frames over 10 s idle,
[below](#checked-in-ci-emulator)) measures the same thing as before. What
it does not measure is the cost per frame while moving, which only the
real-phone benchmark can ([battery-benchmark.md](battery-benchmark.md)).
Tiles get a little more layout work when they load (extrusion buckets).

The switch. Settings → Map → **3D buildings** (on by default), and battery
saver (Orbit's switch or the phone's power-save mode) always turns them off:
the flat footprints, which are in the style hidden, are shown instead.
`MapController.setBuildings3d` flips the visibility of the two layers in
place (no style reload, no tile refetch; through `MapGate`, so nothing
reaches the map in the background); a style loaded or re-stacked meanwhile
is composed with the current choice (`map/Buildings`). Only the primary
source's full layer set has buildings: the edge sources and the world base
never draw them, so a region edge does not double the extrusion work.

### GPS

| Situation | Fix interval |
| --- | --- |
| Navigating by car, two-wheeler or bike | 1 s (every fix; Ferrostar needs them for step advance and off-route detection) |
| Navigating on foot | **2 s** (`TravelMode.navigationFixIntervalMs`); GPS-outage bridging starts after 4.5 s without a fix instead of 2.5 s, so a late walking fix is not estimated |
| Simulation | No GPS fixes are needed; Ferrostar's simulator sets the pace |
| Browsing | 5 s (10 s in battery saver), **one request for the whole time** the map wants the position: never dropped and asked for again when the dot turns grey or current, or when a passive, cached or network position is shown (`location/BrowseRequest`); battery saver changes the interval of the running request in place, with no moment without it. Fixes within 5 m of the last are skipped in the app before any positioning work while a current GPS fix is shown (`location/SameSpot`), instead of a distance filter on the request, so the request never has to change for the first fix at the same spot |
| Settings and Offline regions (not navigating) | **Off** once a position is known (Offline regions orders "Near you" by it, to about 1 km); on while a track is recording (not for a stopped or restored one waiting to be saved; `GpsLocationProvider.browseWanted`) |
| Recording a track, app not visible (screen off), not navigating | The browsing stream goes on: 5 s (10 s in battery saver), nothing faster, fixes within 5 m of the last skipped in the app; standing still no fix reaches the positioning or the track. It stops as soon as the recording stops |
| App not visible, not navigating and not recording | **Off** — no location updates at all |
| Car screen (Android Auto), no trip | 3 s; fixes within 5 m of the last one are not passed to the car map (`car/CarBrowseFixes`). **Off** while guidance runs (the trip's own stream moves the map) and on again when it ends |

Only the `LocationManager` GPS provider is used (no Play Services fused
provider). The phone's network location (Wi-Fi and cell towers) is asked only
while the browse map has no GPS fix: one request when you tap **Once** on the
"No GPS yet" bar, and with **Always** (Settings › Privacy › **Use Wi-Fi &
mobile network when there is no GPS**, off by default) at most one request
every 60 s by itself (`location/NetworkAutoWatch`): one delay scheduled at a
time, none while a current GPS fix is shown, only in the foreground on the
browse map (never navigating, in a free drive, in the background or in
Private mode), each request a single `getCurrentLocation` that ends with the
first position or after 15 s. No wakelock, no alarm, no listener left
registered. The network provider uses no GNSS and little power (a Wi-Fi scan
the phone often has cached, and the cell it is already on); with the GPS
searching anyway, one such request a minute adds little.

Why one browse request and no distance filter on it: before this, the browse
request was removed and registered again each time the dot turned grey (no
fix for a minute) or current again (a GPS, passive, cached or network fix),
and on each start of the browse stream. With a passive or network position
arriving about once a minute while the GPS searched (a station, an airport,
Always on), that was two new requests a minute (52 in 30 minutes in the unit
test's replay, `BrowseRequestTest`; now 1). Each time, Orbit's request was
removed before the new one was added: with no other app using the GPS,
Android stops the GPS engine and starts it again, a fresh search that after a
long journey needs minutes of uninterrupted tracking to get the first fix, and
each registration is one more location request on the phone's battery record.
The distance filter is applied in the system, after the phone has woken for
the fix, so handing every fix to Orbit costs one callback every 5 s, and the
same-spot fix only renews the position's age (`StaleWatch.note`); a GNSS
restart costs far more. The time since the request started, the last fix and
the satellite status are on the **No GPS yet** bar's (i) ("GPS: searching 3
min · no GPS fix since Orbit opened · 9 satellites seen, 0 used · strongest
22 dB-Hz", `location/GpsStatusLine`, counts in memory in `location/GpsRequests`).

The GNSS status callback (satellite status,
no positioning work of its own) is registered only while the navigation
screen is shown on a real drive (`location/SatelliteFeed`). Not in simulation,
not in the mini-map window, not with the screen off or in the background, and
while the No GPS bar's GPS status line is on screen (its (i) open, or a tap on
the rough-position label), only while Orbit is started; it adds no GPS request. With
the satellite panel closed it only counts the satellites in the fix for the
turn card's chip: nothing is built per satellite, and the chip (and, from
Android 11, the main thread) hears of it only when the count changes. The
per-satellite details for the sky plot and table are built once a second only
while the panel is open. Positioning (`location/fusion`, `location/roads`)
does not use the satellite status at all.

### Positioning and sensors

The positioning pipeline between the fixes and the map
(`location/fusion/`, see [architecture](architecture.md#positioning-android))
is plain arithmetic once per fix; it adds no sensor and no timer of its own
in the normal case:

- **Deadband** (above): no camera move and no redraw while the car stands.
- **Dead reckoning** in a tunnel: its timer exists only inside the
  navigation location stream and is re-armed by every fix, so with GPS
  working it never fires; it feeds estimated positions for at most 45 s.
- **Compass** (rotation-vector sensor): off by default. Registered only while
  navigating with the screen on and nothing better gives a heading (slow and
  off the route), at 5 Hz (slower than `SENSOR_DELAY_UI`) with batching, and
  unregistered 10 s after the need ends. `location/CompassLifecycle` also
  unregisters it at once at arrival, at Ferrostar's trip completion, on End
  in the notification or the app, and when the app goes to the background.
  Never while browsing (the map is north-up), in simulation or in the
  background.

### Screen off and background

- Guidance with the screen off runs in a **location foreground service** with
  one silent ongoing notification (next maneuver, distance, ETA, End). It is
  re-posted only when its text changes, on a gap that follows how near the next
  turn is: about 1 s on the final approach (≤ 150 m) so the countdown is not
  stale where it matters, 4 s on the run-up, and 8 s on a straight stretch far
  (≥ 2 km) from any turn, where nothing the driver must act on is changing. A
  new maneuver always posts at once. The map is not rendered while the screen
  is off.
- **Track recording** with the screen off runs in its own **location
  foreground service** (`service/RecordingService`) with one silent ongoing
  notification ("Recording a track", Stop). It is started from the screen
  when you start recording (so Android allows it without the background
  location permission), does no work of its own (no timer, no wake lock, no
  notification updates), and only lets the browsing GPS stream above go on
  in the background. It is not started while guidance or a free drive runs
  (their service already keeps the position coming), and stops with the
  recording, or when Orbit is swiped away or its picture-in-picture window
  closed (the recording is on disk and offered again at the next start). It
  follows battery saver turning on while Orbit is in the background. If a trip ends while Orbit is in the background and Android
  does not allow the recording's service to start from there, the recording
  waits for fixes until Orbit is opened again; the time in between becomes
  a gap, not a straight line.
- The recording in progress is written to `files/tracks/recording.json` only
  at boundaries: after at least max(30, a tenth of the recording) new kept
  points and no sooner than 5 minutes after the last write
  (`RecordingStore.shouldWrite`), and always when Orbit leaves the screen
  and on Stop or Continue (one atomic write each; never per fix). Closing Orbit, swiping it
  away or the phone switching off keeps what was written, and Orbit offers
  to continue or save it at the next start. A recording continued after a
  gap (or a jump in position) starts a new segment: the straight line across
  the gap is neither drawn nor counted in the length, and the GPX export
  writes one `<trkseg>` per segment.
- A **free drive** ends by itself after 15 minutes without moving (slower
  than about 5 km/h, or no fix at all), the same "long stop" as the break
  reminder's (`drive/FreeDriveIdle`): GPS, its foreground service and
  keep-screen-on all stop. Judged on the fixes it already gets and its one
  GPS-lost timer; no polling.
- Keep-screen-on only while guiding (a trip until arrival, or a free drive);
  it is cleared at arrival, so the arrival card waiting for Done does not
  keep the screen lit past the phone's own timeout (`ui/ScreenOnPolicy`).
- The speech engine (TextToSpeech, a bound service in its own process) is
  bound from "Directions" or the start of a free drive and freed when Orbit
  leaves the screen with nothing that can speak: no trip on its way (the
  arrival screen does not count), no trip run from the car screen, no free
  drive. A trip or free drive that ends with Orbit not on screen, or leaving
  Orbit on the arrival screen, frees it 30 s later, after the last words
  (`NavigationEngine.voiceInUse`).
- No wake locks besides the navigation foreground service, no alarms, no
  polling, no background work besides a region download or a track recording
  you started.
- **Region downloads** run in a `dataSync` foreground service only while one
  is queued, with one silent progress notification; it holds **no wake
  lock** (with the screen off a download may slow down while the phone
  sleeps) and stops itself when the queue is empty. Waiting for Wi-Fi
  registers a network callback only while a download waits; retries back off
  from 2 s to 5 min instead of polling, and an offline phone waits for a
  network without spending attempts.
- Routing, search, guidance-core and transit planning run on the device on
  request (once per route, keystroke or query), never per frame. The routing
  engine is kept for the region routed last and requests are serialised.
- Offline packs on the device: no radio wake-ups for tiles, search or routing.

### Checked in CI (emulator)

The `Android e2e` workflow
([`android-e2e.yml`](../.github/workflows/android-e2e.yml), API 34 AOSP
emulator, no Play Services) measures the proxies an emulator can measure — it
has no battery, so no mAh:

| Measured | Limit |
| --- | --- |
| Map frames (MapLibre's frame callback) and UI frames (`dumpsys gfxinfo`) over 10 s while browsing with no input, and again stopped at the destination with the navigation screen on | ≤ 2 each |
| Map frame rate while driving | ≤ 30 fps |
| After leaving navigation and in the background: the app's wake locks, pending alarms, the guidance service, the keep-screen-on flag | none |
| Map frames in the background (5 s, starting 3 s after Home) | ≤ 1 |

First full run (2026-11-28, emulator, Amsterdam): **0 map frames and 0 UI
frames** in 10 s of idle browsing and again stopped at the destination;
about 2.6 map frames per second while driving (the camera eases once per fix,
well under the 30 fps cap); after navigation and in the background 0 wake
locks, 0 pending alarms, the guidance service stopped, keep-screen-on
cleared and 0 map frames (a later run counted 1 background frame; see
[background map frames](#background-map-frames)). An emulator renders in software, so these are
counts, not power: the real-phone benchmark below is still to do. Method and
limits: [apps/android/tools/README.md](../apps/android/tools/README.md#emulator-end-to-end).

### Background map frames

A CI run counted **1 map frame** in the 5 s background window that starts
3 s after Home, after leaving navigation (earlier runs: 0). What was checked,
and what changed:

- **MapLibre (13.8.0, read from the library's classes):** `MapView.onStop`
  pauses the render thread and waits until it has paused; the render thread
  draws nothing while paused, and `MapLibreMap.snapshot` does nothing once
  stopped. `MapView.onPause`/`onResume` change nothing for the SurfaceView
  renderer. So after `onStop` no change can produce a frame; it would only
  be drawn on return.
- **Orbit's state:** every flow the screen reads uses
  `collectAsStateWithLifecycle`, which stops collecting at `ON_STOP`, so no
  new view-model state reaches the map in the background.
- **What could still touch the map in the background** (before this
  change): coroutines in the composition keep running while the activity is
  stopped. The frosted-panel snapshot after a camera-idle callback (a
  snapshot makes MapLibre render a frame), the 600 ms "take a new copy"
  timer after the route or theme changes, the route overview's 10 s timer
  that hands back to the follow camera, and MapLibre's own camera-idle
  callback fired while the map stops. None of them was gated.
- **Lifecycle wiring:** MapView got start, resume, pause and stop from the
  lifecycle, but `onDestroy` only when the composition went away and
  `onLowMemory` never.

Now (`map/MapGate`, `map/MapViewLifecycle`, `ui/MapHost`):

- Every map change from `MapController` (GeoJSON sources: puck, route,
  alternates, destination, road features; the navigation POI layer flip;
  the route gradient; style loads; the transit journey layer; every camera
  move) goes through a gate that is open only between `ON_START` and
  `ON_STOP`. While it is closed, the data is still recorded, nothing reaches
  MapLibre, and only the latest change per source, layer and camera is kept
  and applied when the screen starts again.
- The gate closes just before `MapView.onStop` and opens just after
  `MapView.onStart`. Each MapView call is made once and in order
  (unit-tested), `onDestroy` comes from the lifecycle or the composition,
  whichever is first, and `onLowMemory` follows the system's memory callbacks
  (critical while running, or in the background and next to be killed; not
  merely hidden, so coming back does not reload every tile).
- Snapshots for the frosted panels are taken only while the screen is
  **resumed**, and a fresh one is requested on resume.

**Cause: likely, not proven.** Nothing in Orbit's code could make a frame
after `MapView.onStop`, and these changes make sure of it. The likely source
of the one frame is the gap between Home (`ON_PAUSE`) and `ON_STOP`. MapLibre
keeps rendering until `onStop`, and the system stops the previous activity
only once the launcher is idle (with a 10 s timeout), which can be several
seconds on a software-rendered emulator. In that gap a browsing GPS fix
moving the puck, or a tile or glyph load finishing, still draws one frame. A
backdrop snapshot in that gap is now refused. Changes are not held back at
`ON_PAUSE`: a dialog over the map (a permission prompt) also pauses the
activity, and the map under it should stay correct. The other possibility
is a last frame from MapLibre itself as the surface goes away. This has not
been run on the emulator or on a phone yet. Recording the time of `ON_PAUSE`
and `ON_STOP` next to the frame count in the CI report would tell the two
apart.

### Not done yet on Android

- **Power on a real phone:** the Orbit vs Organic Maps benchmark
  ([method](battery-benchmark.md)) has not been run; there are no mAh numbers
  yet.
- **Measured on a phone:** the deadband, the walking GPS interval, the
  navigation map mode and the compass lifecycle are unit-tested (the compass
  with a fake sensor and clock); none has been measured on a real phone.
- **GPS rate by situation:** 1 Hz on highways and straight sections, higher
  near complex junctions, much lower when stationary (today the deadband
  stops the redraws at a standstill, but the GPS keeps its 1 s rate).
- **Thermal awareness:** lower the frame cap when the OS reports thermal
  pressure.
- Power profiling per release, with numbers tracked in CI-adjacent device runs.
