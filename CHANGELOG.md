# Changelog

What changed in Orbit, newest first. Every push to `main` or `milestone-1`
adds a line under **Unreleased**; a release moves those lines under its
version. Format: [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).
Dates are UTC.

## Unreleased

### In progress
- Online world map from the first launch (OpenFreeMap vector tiles), online
  place search (Photon) and online routing where no region is downloaded,
  with a **Private mode** switch that turns every online feature off.
- Offline packs for the whole world, Organic Maps style: every country, big
  ones split into states or provinces, generated from Geofabrik's catalogue;
  a region browser with search, "Near you" and continent / country groups.

### Added
- `docs/competitor-architecture.md`: how Organic Maps, OsmAnd and Waypoint
  work, read from their source, and the plan Orbit takes from it (a world map
  inside the app, regions cut by fixed borders, a signed catalogue). (2026-11-29)
- This changelog; every push adds a line here (CONTRIBUTING.md). (2026-11-29)

### Changed
- CI publishes the test APK (`android-test-latest`) and region packs from
  `main` as well as `milestone-1`. (2026-11-29)
- Region packs: Tokyo, Nairobi, São Paulo, Mexico City and Shenzhen are
  published next to Amsterdam and Delhi NCR. (2026-11-29)

## 2026-11-29 — merged into `main` (#1)

The first full merge: the web prototype, the Android app, region packs and
the shared libraries.

### Android app (`apps/android`)
- **Map and packs:** MapLibre Native map with Orbit's day and night styles;
  offline region packs (map with points of interest and Orbit's own icons,
  search, road features, Valhalla routing tiles, transit timetables), checked
  against `packs.json` (size + SHA-256), downloaded compressed, resumable, in a
  background service with Cancel, a storage check and a Wi-Fi-only option.
- **Routing:** on the phone (valhalla-mobile) for routes and reroutes; Drive,
  Two-wheeler, Bike and Walk; online server as an opt-in.
- **Navigation:** turn card with lanes and junction view, posted or estimated
  speed limit (sign style by country), trip rail, frosted panels, compass,
  satellite panel, highway panel, camera alerts, overview, arrival sheet,
  voice; points of interest hidden while driving except fuel, charging and
  parking.
- **Positioning:** held still at a stop, heading from course / route / compass
  (or none), snapped to the route, estimated through short GPS gaps.
- **Search and places:** offline search with typo tolerance; category chips
  and search along the route; saved places and recents (on the phone only);
  opens `geo:` and map links from other apps without a network lookup.
- **Polish:** first-start welcome with a region suggested from GPS,
  accessibility pass (TalkBack, 48 dp targets, contrast, reduce motion),
  About and licences screen, redesigned route option cards.
- **Builds:** signed test APK for phones, `org.orbitmaps.app.beta`, at
  [android-test-latest](https://github.com/namanwtf/orbit/releases/download/android-test-latest/orbit-arm64-v8a.apk);
  newer test builds install over older ones. Release APK 26.0 MB (arm64),
  0 trackers.

### Fixed (found by the emulator test)
- A crash when navigation started (a text pattern Android rejects).
- The US speed-limit sign shown in Amsterdam (country from the phone's SIM
  instead of the position).
- Walking turn card read "onto Turn left onto the walkway.".
- The regions screen's accessibility tree went stale (TalkBack and test tools).

### Region packs (`infra/`)
- Pipeline from OpenStreetMap extracts to packs, published by the Region packs
  workflow to the `packs-latest` release; country codes; compressed downloads;
  transit timetables from open GTFS.

### Libraries (`packages/`)
- **search-core:** 95.3 % top-3 on the public query set, keystroke p95 under
  4 ms.
- **guidance-core:** default speed limits for 30+ countries, lane inference,
  junction schematics, phrasing.
- **transit-core:** RAPTOR journey planner over offline timetable packs.

### Web prototype (`apps/web`)
- Navigation screen with simulated drives on real routes, worldwide transit
  through MOTIS, themes, and battery-disciplined rendering.

### Project
- Apache-2.0 licence; privacy charter; battery benchmark method; CI for every
  part, including an emulator end-to-end test (download, search, route on the
  phone, drive, map link, walk, reroute) with privacy and battery checks.
