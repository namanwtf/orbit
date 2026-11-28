# Battery and GPU discipline

A navigation screen is on for the whole trip, often on a phone that is also
charging badly in a hot car. Orbit treats every frame as a cost. This page
explains what the web client (milestone 1) does today and what carries over to
the mobile app.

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

## Mobile (milestone 2 and later)

The same rules carry over to MapLibre Native + Ferrostar, plus things a browser
can't do:

- **GPS rate follows the situation:** 1 Hz on highways and in straight
  sections, higher near complex junctions, and much lower when stationary
  (the accelerometer detects "stopped").
- **Screen-off mode:** voice prompts plus an ongoing notification with the
  next maneuver; the map is not rendered at all.
- **Thermal awareness:** lower the fps cap when the OS reports thermal pressure.
- **Offline tiles** on device: no radio wake-ups for tile fetches on a known route.
- Power profiling per release, with numbers tracked in CI-adjacent device runs
  ([method](battery-benchmark.md)).
