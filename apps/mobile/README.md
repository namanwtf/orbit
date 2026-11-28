# apps/mobile — planned (milestone 2)

Nothing here yet. This folder will hold Orbit's Android and iOS apps.

## Plan

- **Navigation core: [Ferrostar](https://github.com/stadiamaps/ferrostar)** (Rust, BSD-3-Clause)
  handles route following, step advance, off-route detection and reroute
  triggers, with Kotlin and Swift bindings.
- **Map: [MapLibre Native](https://github.com/maplibre/maplibre-native)** renders the same
  PMTiles / OpenMapTiles data and a port of the web "night drive" style
  (`apps/web/src/map/style.ts`).
- **Routing: Valhalla**, called exactly like the web app does
  (`apps/web/src/nav/valhallaRequests.json`): OSRM-format responses with banner
  and voice instructions, which Ferrostar's Valhalla adapter reads directly.
- **UI:** Jetpack Compose (Android first, Android 10+) and SwiftUI, mirroring the web HUD: turn card with
  lanes, speed bubble, vertical trip bar, ETA bar, flyover/road-below switch
  (real this time, via map matching).
- **Battery:** adaptive GPS rate, frame cap tied to on-screen motion, screen-off
  mode with an ongoing notification and voice, thermal awareness. See
  [docs/battery.md](../../docs/battery.md).
- **Offline:** download a region's PMTiles and Valhalla tile tar.

Builds will run in CI (GitHub Actions: Gradle for Android, Xcode Cloud or macOS
runners for iOS), so nobody needs a local toolchain to get a test build.
