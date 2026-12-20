# iOS

Orbit's iPhone app shares Orbit's engine and logic with Android and keeps a
native SwiftUI interface. This page explains that shape, what exists today,
and how to build and extend it.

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

## Build it on a Mac

Apple targets need macOS with Xcode. On a Mac:

```bash
cd packages/guidance-core
./gradlew assembleGuidanceCoreReleaseXCFramework   # -> build/XCFrameworks/release/GuidanceCore.xcframework
./gradlew iosSimulatorArm64Test                    # run the shared tests on the simulator
```

On Linux the iOS targets are disabled (`kotlin.native.ignoreDisabledTargets`),
so `./gradlew jvmTest` builds and tests the JVM side only — which is what the
Linux CI and local development on this repo use.

## Next steps

In order:

1. **Shared core — done for guidance.** `guidance-core` is multiplatform and
   green on macOS CI. Convert `search-core` and `transit-core` the same way
   when the iOS app needs offline search and transit.
2. **SwiftUI app shell (`apps/ios`).** A SwiftUI app that links the
   `GuidanceCore` XCFramework, MapLibre Native (iOS) for the map, and Ferrostar
   (Swift) for route following — drawing a region pack's `pmtiles` with the
   shared style JSON and running an on-device route, to mirror the Android
   app's core trip.
3. **Grow the app toward parity**, screen by screen, reusing the shared core so
   directions, lane guidance and search rank identically on both phones.

The shared core is converted and verified first, on purpose: the Swift app is
built against a known-good XCFramework rather than one that has never compiled
for Apple.

## What a release will need later

Shipping to iPhones (not just building in CI) will need an Apple Developer
Program account and a Mac for signing and device testing, then TestFlight for
beta and the App Store for release. None of that is required to build and test
the shared core, which is why the core goes first.
