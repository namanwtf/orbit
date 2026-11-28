# Roadmap

Orbit is a worldwide, open-source maps and navigation app: as private and light
as Organic Maps, deeper than OsmAnd, as delightful as Waypoint, with
Amap/Google-grade guidance. The why is in [strategy.md](strategy.md); each
milestone below ends with **exit criteria** tied to the targets there.

Test regions are only test regions: Delhi NCR (left-hand traffic, sparse lane
data, missing transit feeds) and Amsterdam (dense transit, rich tagging). Any
region builds from a profile in `infra/regions/`.

**Priorities.** Orbit is global: defaults (driving side, units, sign styles,
formats) follow the country and device, never one market. **Android first;
iOS later.** Core navigation, offline packs, UX, battery and privacy come
first; English first, with many-language support (UI and voices, including
Indian languages) later.

Related: [architecture](architecture.md) · [privacy charter](privacy-charter.md)
· [battery benchmark](battery-benchmark.md) · [battery approach](battery.md) ·
[data sources](data-sources.md).

## Milestone 1 — web prototype ✅ done

- Region profiles; one Valhalla tileset for all regions; region picker.
- Amap-style navigation HUD: compass ring, 3D car, turn card with lanes, trip
  rail, speed + limit, satellite panel, route options, speed cameras, highway
  panel, parking, overview, voice, themes, frosted UI.
- Worldwide public transport via MOTIS (Transitous in dev) with honest coverage.
- OSM-derived search and road-feature indexes (seed of offline packs).
- Battery discipline: frames follow on-screen motion; 0 renders when stopped.

## Milestone 2 — Android app, offline-first (in progress)

Legend: ✅ done (in the app, unit-tested) · 🟡 built, not yet verified on a
phone, or partly done · ⬜ not started. "Emulator" means the `Android e2e`
workflow (API 34 AOSP image, no Play Services); its first runs, on
2026-11-28, got as far as an on-device route and stopped at the start of the
simulated drive, so no run has passed end to end yet. Nothing has run on a
phone yet.

- ✅ Kotlin/Compose shell around **Ferrostar** core 0.59 + **MapLibre Native**
  13.8; the web HUD ported: turn card with lanes, speed + posted limit with
  the country's sign style, trip rail, compass ring, 3D car sprites, satellite
  panel (Android `GnssStatus`), highway panel, speed-camera alerts, junction
  view from the route geometry, overview, arrival screen, frosted panels,
  theme **Auto** (dark at night where you are or in device dark mode).
- **Offline packs v1** per region:
  - ✅ PMTiles map, road features, `packs.json` v2 contract, SHA-256-checked
    downloads with resume; Amsterdam and Delhi NCR published to
    `packs-latest` by the Region packs workflow. Emulator: download and map ✅.
  - 🟡 **On-device routing** — Valhalla on the phone through valhalla-mobile
    0.6.6 over the region's `<id>-valhalla.tar`, default for routes and
    reroutes; online server opt-in. Unit-tested on the JVM, the pack's tar
    routed on a desktop Valhalla with the app's config, and the emulator
    test routes on the device and drives the route to arrival; reroutes on a
    device and a phone run are still to do.
  - 🟡 **Offline search with `search-core`** (typos, abbreviations,
    transliteration) over the pack's search index — replaces the planned
    SQLite FTS5 index. Emulator: a search found its result.
  - ⬜ City packs (packs today: Amsterdam 74 MB, Delhi NCR 129 MB, most of it
    routing tiles) and "download along route".
- 🟡 **Guidance from `guidance-core`** per route: inferred speed limits where
  OSM has none, lane strips, English phrasing, junction schematics in the HUD
  model, drawn on screen (estimated limits with their own sign style, junction
  cards) and used for the spoken prompts; unit-tested, the emulator drive
  runs with it, not yet heard or seen on a phone.
- 🟡 **Offline transit screen** (with milestone 3): journeys from a region's
  timetable file with `transit-core`; built and unit-tested, not run on a
  device. The published packs now carry timetable files (Amsterdam from the
  Dutch national open GTFS, Delhi NCR).
- Real GPS: ✅ `LocationManager` GPS provider only, 1 s navigating / 5 s
  browsing / off in the background; ⬜ heading arbiter (course → route →
  compass, honest "—"), stationary deadband, route + road snapping,
  single-owner camera loop; real main/side-road and flyover switching.
- 🟡 Screen-off guidance: foreground service with one ongoing notification +
  voice (built, not yet checked on a device); ⬜ lock-screen card.
- **[Privacy charter](privacy-charter.md)** ✅ published, with every network
  call and permission listed; ✅ tracker, permission and size check in CI on
  every build; ✅ socket and bytes-sent check in the emulator workflow (full
  pass: 0 foreign connections, 0 bytes sent while driving offline); ⬜ Exodus scan and traffic capture per release (no release
  yet).
- **Battery benchmark** ([method](battery-benchmark.md)): ✅ method published;
  ✅ idle-frame, wake-lock and alarm checks in the emulator workflow (0 map
  and 0 UI frames idle and at the destination, ~2.6 fps while driving, no
  wake locks or alarms after navigation); ⬜ the Orbit vs
  Organic Maps run on a reference phone.
- APK size: ✅ release (minified) 25.6 MB for arm64, under the 40 MB budget
  checked in CI; the debug build is 41.3 MB.

Exit: 0 trackers; 0 network calls while navigating offline; APK ≤ 40 MB;
city pack ≤ 50 MB; battery ≤ Organic Maps on the reference phone. Today: the
tracker check, the APK budget and the emulator's "0 network calls while
navigating offline" check pass in CI; the city-pack size and the battery
comparison still need smaller packs and a real phone.

## Milestone 3 — offline public transport, worldwide (in progress)

- Transit packs built from the Transitous feed list / Mobility Database (open
  GTFS), routed on device (RAPTOR / Connection Scan) with walking on the OSM
  graph; optional live times from a MOTIS server (self-hosted or Transitous
  within its policy).
- Station UX: platforms, exits, interchange times, step-free options.
- Coverage work: contribute missing open feeds upstream (e.g. Delhi Metro, DTC,
  Noida Metro where licences allow), so the whole ecosystem benefits.

State: ✅ the GTFS → transit pack builder (`infra/packs/transit`) and
`transit-core` (RAPTOR with walking transfers, step-free option) with tests;
🟡 the app's offline transit screen (see milestone 2); ⬜ timetable files in
the published region packs, walking on the OSM graph, live times, station UX,
feed contributions.

Exit: offline itineraries for every city in the open feed list; live times
where a feed exists; coverage shown honestly in the app.

## Milestone 4 — guidance quality everywhere (in progress: search and guidance cores)

- Inference engines: default speed limits by country/road type; lane geometry
  from `lanes`/links; junction schematics drawn from OSM geometry; per-lane
  route ribbon.
- Search v2: transliteration (Latin ↔ local scripts), typo tolerance,
  address parsing; public query benchmark.
- Offline neural voice (sherpa-onnx) with usable licences, English first.
- Two-wheeler profile (Valhalla `motor_scooter`), landmark instructions,
  cruise mode, EV profile.
- Contribution loop: quests along recent routes (lanes, maxspeed, names) → OSM.

State: ✅ `search-core` with its public query benchmark, used by the app's
search; ✅ `guidance-core` (default speed limits by country, lane inference,
junction schematics, English phrasing) running in the app once per route,
🟡 its results not yet drawn on screen or spoken, and lane inference waiting
for OSM lane counts from the router; 🟡 landmark phrases ("after the fuel
station") from the pack's road features, in the same phrasing; ⬜ neural
voice, two-wheeler and EV profiles, cruise mode, contribution loop.

Exit: lane prompts ≥ 300 m ahead where lanes are known/inferred; speed limit on
≥ 95 % of driven km in test regions; search ≥ 90 % top-3 on the public set.

## Milestone 5 — iOS (later), planet-scale packs, community traffic

- iOS app (SwiftUI + Ferrostar + MapLibre Native), CarPlay and Android Auto.
- Planet pack builder: weekly deltas, CDN-friendly, self-hostable mirrors.
- Opt-in, privacy-preserving traffic: on-device map matching, per-edge speeds
  only, k-anonymity, trip ends dropped; aggregates published as open data;
  feeds Valhalla live/predicted traffic.
- Worldview-aware international boundaries (e.g. the Survey of India depiction
  for users in India) before any country-scale view.
- Satellite (Sentinel-2 mosaics we build ourselves) and terrain (Copernicus DEM).

## Later

- Atom (external assistant) integration: later milestone.
- Many languages: UI translations and offline voices in 25+ languages,
  including Indian languages (Hindi, Bengali, Tamil, Telugu, Marathi).
- Walking/cycling extras (kcal, steps, unlit-road warnings), wheelchair routing.
- AR walking, HUD mirror mode, landscape/tablet layouts.
