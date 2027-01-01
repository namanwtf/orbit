# iOS

Orbit's iPhone app shares Orbit's engine and logic with Android and keeps a
native SwiftUI interface. This page explains that shape, what exists today,
and how to build and extend it.

> **Status: unverified scaffold.** The SwiftUI app under
> [`apps/ios`](../apps/ios) represents the real architecture but has **not been
> compiled** — it was written on a machine with no Apple toolchain. It is laid
> out so a developer on a Mac can generate the project, resolve the
> dependencies and build. Nothing below claims to build or run on a device yet;
> the checklist at the end is how that gets established.

## Why a shared core with a native UI

The map engine, the router and the on-device routing data are already
cross-platform:

- **MapLibre Native** — one C++ core with an iOS SDK and an Android SDK that
  read the *same* style JSON and the *same* `pmtiles` map packs.
- **Ferrostar** — one Rust core for route following, with Swift bindings and
  Kotlin bindings.
- **Valhalla** — one C++ router that runs on the phone on both platforms.
- **Region packs** — `pmtiles`, search, features, routing and transit files,
  plus the `packs.json` contract, are platform-neutral and shared as-is.

So the engine is shared already. What was Android-only is Orbit's *app layer*:
the Compose screens and the Kotlin logic around them. We keep the two apps in
step by sharing the logic and letting each platform draw its own UI:

- **Shared core — Kotlin Multiplatform.** The logic that is not about UI
  (speed-limit rules, lane inference, junction schematics, maneuver phrasing,
  search ranking, transit planning) is plain Kotlin in `packages/`. Kotlin
  Multiplatform compiles that same Kotlin to a native Apple framework, so the
  iPhone app calls it directly — no second copy to keep in step, and the public
  query benchmark and unit tests guard both platforms at once.
- **Native UI per platform.** Jetpack Compose on Android, SwiftUI on iOS. Each
  app feels at home on its platform and uses the controls, gestures and
  system integration its users expect, over the one shared core.

This is the long-term pattern the established open-source map apps use: a
single portable core, a native shell per platform. It avoids a cross-platform
UI toolkit (and its battery, memory and fidelity costs) while still writing the
hard logic once.

## What exists today

- **`packages/guidance-core` is Kotlin Multiplatform.** It builds for the JVM
  (consumed by the Android app through a Gradle composite build, exactly as
  before) and for the Apple targets (`iosArm64`, `iosSimulatorArm64`,
  `iosX64`), producing a static `GuidanceCore.xcframework`.
- **CI proves the Apple build.** Apple targets only compile on macOS, so
  `.github/workflows/ios.yml` runs on a macOS runner: it assembles the
  XCFramework and runs the shared tests on the iOS simulator. The Linux
  `guidance.yml` still runs the same tests on the JVM. Both guard the same
  source.
- **`apps/ios` — the SwiftUI app scaffold (new).** A structurally-real skeleton
  that mirrors the Android app: a pack store that reads the same `packs.json`
  v2 contract and PMTiles/Valhalla layout, a MapLibre Native map wrapper, a
  Ferrostar-backed navigation model, and a SwiftUI map screen and drive HUD.
  It is reproducible from text (XcodeGen, no committed `.xcodeproj`) and its
  core has unit tests. It has not been compiled — see the status note above.

## The app, part by part

`apps/ios` is split so the parts that need no Apple SDK are testable on any
machine, and the parts that draw or drive hardware live in the app target.

### `OrbitKit` — the non-UI core (local Swift package, testable)

Depends on nothing but Foundation, so `swift test` runs it anywhere — the peer
of the JVM unit tests that guard `PackStore`/`PackManifest` on Android.

| File | Mirrors (Android) | What |
| --- | --- | --- |
| `PackManifest.swift` | `packs/PackManifest.kt` | The `packs.json` v2 contract: regions, files, gzip/xz copies, map deltas, the safe-name and SHA-256 rules. The same bytes parse on both apps. |
| `PackStore.swift` | `packs/PackStore.kt` | The on-disk layout (`<root>/<id>/<file>`, `region.json`, `valhalla.json`), the versioned `storedName` rule for map files, the manifest fetch, and reading installed regions. The download/verify/resume/decompress/split pipeline is a documented stub. |
| `ValhallaConfig.swift` | `routing/ValhallaConfigWriter.kt` | Writes `valhalla.json` next to the routing tar/tile-folder, stripped of every network and out-of-sandbox key, cache capped. |
| `Geo.swift` | `map/MapStack.kt` (`Box`, `RegionTiles`) | Lng/lat, the region box, and the `pmtiles://file://…` source per region. |
| `Hud.swift` | `nav/Hud.kt` | The HUD model the turn card, speed pill and trip rail read (posted vs inferred limits kept apart). |

### The app target

| File | Mirrors (Android) | What |
| --- | --- | --- |
| `App/Sources/OrbitApp.swift` | `OrbitApp` + `MainActivity` | `@main` entry; builds the app model, shows the map screen. |
| `App/Sources/AppModel.swift` | `AppViewModel` (pack/map wiring) | Owns the `PackStore`, lists installed regions, derives the map's region sources, loads the catalogue. |
| `App/Sources/MapLibreMapView.swift` | `map/MapHost.kt`, `MapController.kt` | `UIViewRepresentable` over `MLNMapView`; points it at a region's PMTiles (offline) or the online world map. |
| `App/Sources/NavigationModel.swift` | `nav/NavigationEngine.kt` + `Hud.from(...)` | Turns a Ferrostar trip state into a `HudState`; drives a simulated demo trip until on-device routing and location are wired. |
| `App/Sources/MapScreen.swift`, `DriveHud.swift` | `ui/` screens, `NavHud`, `GlassTurnCard`, `DriveSpeedPill` | The map screen and the drive HUD, in SwiftUI. |
| `CarPlay/Sources/OrbitCarPlaySceneDelegate.swift` | `car/OrbitCarAppService.kt` (Android Auto) | The CarPlay scene: one engine, a second surface. |

## Dependencies and versions

Pinned in [`apps/ios/project.yml`](../apps/ios/project.yml) as a **starting
point to confirm on a Mac** — the exact resolvable set has not been proven here.

| Dependency | Version | Notes |
| --- | --- | --- |
| Ferrostar (Swift) | `0.59.0` (exact) | Matches the Android app's Ferrostar core 0.59. Products: `FerrostarCore`, `FerrostarMapLibreUI`. |
| MapLibre Swift (`swiftui-dsl`) | `from: 0.6.0` | SwiftUI DSL over MapLibre Native; brings the native SDK transitively. |
| MapLibre Native iOS (`maplibre-gl-native-distribution`) | `from: 6.5.0` | The C++ map core (same renderer family as Android's MapLibre Native 13.8; iOS versions number separately). |
| `GuidanceCore.xcframework` | built from `packages/guidance-core` | The shared Kotlin Multiplatform logic; static framework referenced by relative path. |
| XcodeGen | latest (`brew install xcodegen`) | Generates the `.xcodeproj` from `project.yml`. |

Ferrostar, the MapLibre SwiftUI DSL and MapLibre Native are mutually
version-sensitive (Ferrostar's MapLibre UI pins a DSL range, which pins a native
range). If SwiftPM cannot resolve the three together, let Ferrostar's pins lead
and adjust the other two to match — then update the versions here.

## How packs are shared with Android

A region download is the **same files** on the **same server** for both apps,
described by the **same** `packs.json` v2 manifest. `OrbitKit.PackManifest` is a
faithful port of `packs/PackManifest.kt`, and `OrbitKit.PackStore` uses the same
on-disk rules:

- The map is a PMTiles archive read in place by MapLibre Native through
  `pmtiles://file://<path>` — the identical scheme and archive Android reads.
- Map files are stored under a versioned name (`amsterdam.<sha12>.pmtiles`) so
  an update is a new URL, never new bytes behind an archive MapLibre has open —
  the same `storedName` rule, ported exactly and unit-tested.
- Routing is the region's `<id>-valhalla.tar` with a `valhalla.json` written
  next to it, stripped of every network source — the same contract the
  on-device Valhalla reads.
- The store prefers the `xz` copy, then `gzip`, then the plain file, and a map
  update with a matching `delta` base can rebuild from the previous map —
  modelled in the manifest parser; the apply is ported with the download
  pipeline (see [pack-download-size.md](pack-download-size.md)).

Because the contract is shared, the same published region (Amsterdam, Delhi NCR,
and the world catalogue) serves both apps with no iOS-specific build step.

## What is real vs. stubbed

**Real (structure and the parts that need no device):**

- The `packs.json` v2 parse, with gzip/xz/delta recognition and the safe-name /
  SHA-256 validation — unit-tested (`OrbitKitTests`).
- The storage-layout rules (`storedName`, region folder, `region.json`
  reading), the PMTiles URL builder, and the Valhalla config shape.
- The manifest fetch over the network.
- The SwiftUI screen and HUD layout, reading a real `HudState`.
- The dependency graph and a reproducible project (XcodeGen + SwiftPM).

**Stubbed (needs the ported pipeline and/or a device, and is marked in code):**

- `PackStore.install` — the streaming download with resume, SHA-256
  verification, gzip/xz decompression on the fly, the Valhalla-tar → tile-folder
  split, and delta apply. Each has a tested Android counterpart to port. It
  throws `notImplemented` today.
- On-device routing: a Swift `OfflineRouteProvider` for Ferrostar over the
  region's Valhalla tiles, with the online fallback — not started.
- Location: a CoreLocation provider (1 s driving / 2 s on foot) feeding
  Ferrostar; the scaffold runs a simulated trip instead.
- Orbit's own style JSON bundled from the shared theme tokens — the wrapper
  uses a placeholder style URL until it is generated for iOS.
- The HUD polish: per-country sign styles, lane glyphs, 3D car, junction
  close-up, satellite panel.

## The CarPlay path

CarPlay is the iPhone peer of the Android app's Android Auto support
(`apps/android/.../car`). A CarPlay navigation app:

1. declares a `CPTemplateApplicationSceneSessionRoleApplication` scene (done in
   `Info.plist`, handled by `OrbitCarPlaySceneDelegate`);
2. renders the offline map (MapLibre Native) onto the CarPlay window, sharing
   the `AppModel`'s region sources with the phone;
3. drives the turn card and maneuvers through CarPlay's navigation templates,
   backed by the same `NavigationModel`.

Shipping CarPlay needs the **CarPlay navigation entitlement**
(`com.apple.developer.carplay-maps`), which Apple grants on request through the
Apple Developer portal; it cannot be self-assigned. The scaffold wires the scene
and opens a map template so the path is in place; the map rendering and the trip
templates are built after the phone drive screen is real on a device.

## Build it on a Mac

### 1. The shared core (already provable on macOS CI)

```bash
cd packages/guidance-core
./gradlew assembleGuidanceCoreReleaseXCFramework   # -> build/XCFrameworks/release/GuidanceCore.xcframework
./gradlew iosSimulatorArm64Test                    # run the shared tests on the simulator
```

On Linux the iOS targets are disabled (`kotlin.native.ignoreDisabledTargets`),
so `./gradlew jvmTest` builds and tests the JVM side only — which is what the
Linux CI and local development on this repo use.

### 2. The OrbitKit core tests (any machine with a Swift toolchain)

```bash
cd apps/ios/OrbitKit
swift test
```

### 3. The app (Mac with Xcode)

```bash
brew install xcodegen                 # once
cd apps/ios
xcodegen generate                     # writes Orbit.xcodeproj from project.yml
open Orbit.xcodeproj                   # resolve SwiftPM packages, then build/run
```

## Verify on a Mac — checklist

Nothing below has been done yet. This is the order to establish that the
scaffold is sound, smallest step first:

- [ ] `packages/guidance-core` assembles the XCFramework and its simulator tests
      pass (already green on macOS CI).
- [ ] `cd apps/ios/OrbitKit && swift test` passes (the pack-contract tests).
- [ ] `xcodegen generate` produces `Orbit.xcodeproj` with no errors.
- [ ] SwiftPM resolves Ferrostar + MapLibre Swift + MapLibre Native together;
      if not, adjust the versions in `project.yml` (let Ferrostar lead) and
      record the working set here.
- [ ] The app compiles for the simulator (fix the inevitable first-compile
      issues — this code has never seen a compiler).
- [ ] The app launches and shows a map (placeholder style is fine at first).
- [ ] Point `AppModel.defaultPackBaseURL` at the published packs and confirm the
      catalogue loads (`packs.json` parses through `OrbitKit`).
- [ ] Bundle Orbit's style JSON for iOS and draw a downloaded region's PMTiles
      offline.
- [ ] Port `PackStore.install` and download a region on device, verified.
- [ ] Wire on-device routing + CoreLocation and drive a route with the HUD.
- [ ] CarPlay: request the entitlement, render the map, drive a trip.

## What a release will need later

Shipping to iPhones (not just building in CI) will need an Apple Developer
Program account and a Mac for signing and device testing, then TestFlight for
beta and the App Store for release. None of that is required to build and test
the shared core, which is why the core goes first.
