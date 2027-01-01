# apps/ios — Orbit for iPhone (scaffold)

A SwiftUI app that mirrors the Android app's architecture over one shared core:
offline region packs, a MapLibre Native map reading the region's PMTiles in
place, Ferrostar for route following, and a native drive HUD. It shares the
packs and the `packs.json` v2 contract with Android byte for byte.

**This is an unverified scaffold.** None of it has been compiled — there is no
Apple toolchain on the machine it was written on. It is laid out so a developer
on a Mac can generate the project, resolve dependencies, and build. Treat the
pinned dependency versions as a starting point to confirm.

## Layout

| Path | What |
| --- | --- |
| `OrbitKit/` | The non-UI core as a local Swift package: the pack contract (`PackManifest`), the pack store (`PackStore`), region/tile plumbing (`Geo`), the Valhalla config writer (`ValhallaConfig`) and the HUD model (`Hud`). Mirrors the plain-Kotlin logic under `apps/android/.../packs`, `.../map`, `.../nav`. Has unit tests (`swift test`). |
| `App/Sources/` | The SwiftUI app: entry point (`OrbitApp`), app model (`AppModel`), the map screen (`MapScreen`), the MapLibre map wrapper (`MapLibreMapView`), route following (`NavigationModel`) and the drive HUD (`DriveHud`). |
| `CarPlay/Sources/` | The CarPlay scene delegate — the peer of Android Auto (`apps/android/.../car`). |
| `project.yml` | XcodeGen project definition. The `.xcodeproj` is generated from it, never committed. |

## Build on a Mac

See [docs/ios.md](../../docs/ios.md) for the full build-and-run plan, what is
real vs. stubbed, the CarPlay path, and a verify-on-a-Mac checklist.
