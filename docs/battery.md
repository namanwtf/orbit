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
  while it is open; it opens by itself for the first 10 s of a ride.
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
- No 3D building extrusions, no hillshade, no terrain in navigation mode. The style has few layers.
- Theme follows real day/night and the device's dark mode (Auto); the night palette also lowers OLED panel power after dark. Users can force Day or Night.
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
| Frame cap | `MapView.setMaximumFps`: **30 fps navigating**, 60 browsing; in battery saver 20 navigating, 30 browsing. Display refresh (90/120 Hz) is never the target. |
| Battery saver | Orbit's own switch, and it follows the system power-save mode too (`PowerManager`). |
| Overlays | The car, compass ring and HUD are Compose layers over the map: camera motion only redraws their layers, it does not recompose the screen; the HUD recomposes at most once per GPS fix. |
| Car | The web app's 3D car as pre-rendered sprites, one per 5° of map pitch (under 7 KB each): no 3D work on the phone. |
| Speed-camera pulse | Animates one layer's alpha, only while a camera is close; a steady tint in battery saver. |
| Frosted panels | On Android 12+ a 1/8-size copy of the map, taken when the map comes to rest, is blurred with `RenderEffect`; never while the map moves or while navigating. Below Android 12, in battery saver and in the driving HUD: a translucent fill, no blur. |
| Background | No map frames while the app is not visible. |

### GPS

| Situation | Fix interval |
| --- | --- |
| Navigating | 1 s (every fix; Ferrostar needs them for step advance and off-route detection) |
| Browsing | 5 s with a 5 m distance filter (10 s in battery saver) |
| App not visible and not navigating | **Off** — no location updates at all |

Only the `LocationManager` GPS provider is used (no Play Services fused
provider, no network location). The GNSS status callback for the satellite
panel is registered only while the panel is on screen.

### Screen off and background

- Guidance with the screen off runs in a **location foreground service** with
  one silent ongoing notification (next maneuver, distance, ETA, End). It is
  re-posted only when its text changes, at most every 4 s for the countdown.
  The map is not rendered while the screen is off.
- Keep-screen-on only while navigating; it is cleared when navigation ends.
- No wake locks besides the foreground service, no alarms, no polling, no
  background work; downloads run only while the app process lives.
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
| Map frames in the background (5 s) | 0 |

First full run (2026-11-28, emulator, Amsterdam): **0 map frames and 0 UI
frames** in 10 s of idle browsing and again stopped at the destination;
about 2.6 map frames per second while driving (the camera eases once per fix,
well under the 30 fps cap); after navigation and in the background 0 wake
locks, 0 pending alarms, the guidance service stopped, keep-screen-on
cleared and 0 map frames. An emulator renders in software, so these are
counts, not power: the real-phone benchmark below is still to do. Method and
limits: [apps/android/tools/README.md](../apps/android/tools/README.md#emulator-end-to-end).

### Not done yet on Android

- **Power on a real phone:** the Orbit vs Organic Maps benchmark
  ([method](battery-benchmark.md)) has not been run; there are no mAh numbers
  yet.
- **GPS rate by situation:** 1 Hz on highways and straight sections, higher
  near complex junctions, much lower when stationary (the accelerometer
  detects "stopped").
- **Thermal awareness:** lower the frame cap when the OS reports thermal
  pressure.
- Power profiling per release, with numbers tracked in CI-adjacent device runs.
