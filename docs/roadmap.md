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

Legend: ✅ done (in the app, unit-tested, and where it says so passing on the
emulator) · 🟡 built and unit-tested, not yet run on an emulator or phone, or
partly done · ⬜ not started. "Emulator" means the `Android e2e` workflow
(API 34 AOSP image, no Play Services): the drive test (`OrbitE2ETest`) and
three scenarios (`ScenarioE2ETest`: map link, walk, reroute) pass end to end
(2026-11-29). **Nothing has run on a real phone yet**, so every item below
still needs that run.

- ✅ Kotlin/Compose shell around **Ferrostar** core 0.59 + **MapLibre Native**
  13.8; the web HUD ported: turn card with lanes, speed + posted limit with
  the country's sign style, trip rail, compass ring, 3D car sprites, satellite
  panel (Android `GnssStatus`), highway panel, speed-camera alerts, junction
  view, overview, arrival screen, frosted panels, theme **Auto** (dark at
  night where you are or in device dark mode; Day or Night only when picked).
  Emulator: turn card in day and night, arrival.
- **Offline packs v1** per region:
  - ✅ PMTiles map, search index, road features, routing tiles and an
    optional timetable file, `packs.json` v2 contract, SHA-256-checked
    downloads with resume, gzip copies of search, features and routing tiles
    decompressed while downloading; Amsterdam and Delhi NCR published to
    `packs-latest` by the Region packs workflow. Emulator: download and map.
  - ✅ **On-device routing** — Valhalla on the phone through valhalla-mobile
    0.6.6 over the region's `<id>-valhalla.tar`, default for routes and
    reroutes; online server opt-in. Emulator: the route, a simulated drive to
    arrival, and a reroute after a wrong turn on fed GPS fixes, all computed
    on the device with 0 bytes sent.
  - ✅ **Offline search with `search-core`** (typos, abbreviations,
    transliteration) over the pack's search index — replaces the planned
    SQLite FTS5 index. Emulator: `Vondelp` finds *Vondelpark*.
  - 🟡 **Category and along-route search**: chips (fuel, EV charging,
    parking, food, coffee, toilets, ATM, pharmacy, hospital, supermarket)
    with the nearest places, or the places ahead within 1 km of the route
    ranked by detour; **Go there instead** switches the destination.
  - 🟡 **First start and downloads**: welcome card, the region you are in
    suggested first (compared on the phone), sizes before downloading,
    storage check, Wi-Fi-only rule for downloads over 50 MB, a `dataSync`
    foreground service with one progress notification, retries with backoff,
    a first download installed only when complete. Emulator: first start and
    the download through the UI; the service in the background, the Wi-Fi
    rule and the storage refusal are unit-tested only.
  - ⬜ City packs (≤ 50 MB on the phone; today Amsterdam 37 MB to download,
    68 MB on the phone, Delhi NCR 55 MB / 126 MB, most of it routing tiles)
    and "download along route".
- 🟡 **Travel modes**: Drive, Two-wheeler (`motor_scooter`), Bike, Walk, each
  with its own route options, route colour, puck, camera, alerts, arrival
  distance, frame cap and (on foot) a 2 s GPS interval. Emulator: a simulated
  walk with the arrow puck and no speed sign; the other modes only in JVM
  tests and on the pack's tiles on a desktop Valhalla.
- 🟡 **Guidance from `guidance-core`** per route: inferred speed limits where
  OSM has none (drawn with their own "estimated" sign style), junction
  schematics for forks and exits (drawn in the junction card), English
  phrasing (spoken), lane strips (in the HUD model; the turn card draws the
  router's lanes); the emulator drive runs with it, not yet heard or seen on
  a phone.
- 🟡 **Points of interest** with Orbit's own icon set in the map style;
  navigation map mode hides all but fuel, charging and parking while a trip
  runs.
- 🟡 **Places and map links**: place card (Directions, Save, Share as a plain
  `geo:` URI), Home, Work, starred places and recents in one file on the
  phone; `geo:`, `google.navigation:`, Organic Maps, OsmAnd, OpenStreetMap and
  Google Maps links, plus codes and coordinates in shared text, all read
  offline. Emulator ✅ for a `geo:` link to the place card and route options;
  the other formats are unit-tested only.
- 🟡 **Offline transit screen** (with milestone 3): journeys from a region's
  timetable file with `transit-core`; built and unit-tested, not run on a
  device. Both published regions carry a timetable file (Amsterdam from the
  Dutch national open GTFS; Delhi NCR, where the open feeds cover little).
- **Real GPS**: ✅ `LocationManager` GPS provider only, 1 s navigating (2 s on
  foot) / 5 s browsing (10 s in battery saver) / off in the background;
  🟡 positioning layer: stationary deadband, heading arbiter (course → route →
  rotation-vector compass → no heading), route snapping, tunnel dead
  reckoning, the follow camera on the shown position and honest puck states
  (dimmed while estimated, a dot without heading) — unit-tested with
  synthetic fixes; the emulator reroute test feeds GPS fixes through it, but
  no real drive yet. 🟡 main/side-road and flyover switching (evidence over a
  short window, on-device map matching only when two roads are close,
  prompt reroute off a parallel road) and road snapping in free drive —
  replay-tested with synthetic traces, no real drive yet.
- 🟡 Screen-off guidance: foreground service with one ongoing notification +
  voice (built, not yet checked on a device); ⬜ lock-screen card.
- 🟡 **Accessibility pass** ([accessibility.md](accessibility.md)): TalkBack
  labels, roles and reading order, polite HUD announcements, 48 dp touch
  targets, large text up to 200 %, WCAG AA contrast tokens checked in tests,
  reduce motion; not yet tried with TalkBack on a device.
- 🟡 **About and licences**: version, privacy summary, data attribution,
  transit feed credits and every runtime dependency with its licence and
  copyright notice, listed at build time; a test fails the build when a
  dependency has no recognised licence. Not yet seen on a device.
- ✅ **Release test builds**: CI builds the minified release APKs and signs
  them for testers (`org.orbitmaps.app.beta`, artifact
  **orbit-release-test-apk**; [releasing.md](releasing.md)); F-Droid metadata
  in `fastlane/`. ⬜ a tagged release signed with the project key, F-Droid
  build.
- **[Privacy charter](privacy-charter.md)** ✅ published, with every network
  call and permission listed; ✅ tracker, permission and size check in CI on
  every build; ✅ socket and bytes-sent check in the emulator workflow (0
  connections to anything but the test pack server, 0 bytes sent while
  driving or rerouting offline); ⬜ Exodus scan and traffic capture per
  release (no release yet).
- **Battery benchmark** ([method](battery-benchmark.md)): ✅ method published;
  ✅ idle-frame, wake-lock and alarm checks in the emulator workflow (0 map
  and 0 UI frames idle and at the destination, ~2.6 fps while driving, no
  wake locks or alarms after navigation); ⬜ the Orbit vs Organic Maps run on
  a reference phone.
- APK size: ✅ release (minified) 26.0 MB for arm64, under the 40 MB budget
  checked in CI; the debug build is 42.0 MB.

Exit: 0 trackers; 0 network calls while navigating offline; APK ≤ 40 MB;
city pack ≤ 50 MB; battery ≤ Organic Maps on the reference phone. Today: the
tracker check, the APK budget and the emulator's "0 network calls while
navigating offline" check pass in CI. **Still to do for the M2 exit:**

1. A run on a real phone: install the release test build, download a
   region, search, route, drive (and walk) with real GPS, screen off, a
   reroute; TalkBack once through the main flows.
2. The battery benchmark against Organic Maps on the reference phone
   ([method](battery-benchmark.md)), published.
3. A city pack of ≤ 50 MB **on the phone** (Amsterdam's download is 37 MB,
   but it takes 68 MB stored; routing tiles are two thirds of it).
4. For every release: an Exodus scan of the signed APK and a traffic capture
   on a phone, attached to the release ([charter](privacy-charter.md#for-every-release)).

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
✅ timetable files in the published region packs (Amsterdam, Delhi NCR);
🟡 walking over a pedestrian (OSM foot) graph for transfers and first/last-mile
instead of straight-line estimates, step-free paths included — built and
unit-tested in `transit-core` (the router takes an optional `WalkGraph`), not
yet wired to the region's foot graph or run on a device;
🟡 station UX — platforms, interchange times and station exits carried through
the pack and shown on journey legs, and the step-free status of stops, vehicles
and station exits (new `ENTA` pack section) carried and shown; not yet seen on a
device;
🟡 the app's offline transit screen and the feed credits on its About screen
(see milestone 2); ⬜ live times, feed contributions.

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
search, with category and along-route search on top (🟡 not yet run on a
device); ✅ `guidance-core` (default speed limits by country, lane inference,
junction schematics, English phrasing) running in the app once per route;
🟡 estimated speed limits and junction schematics drawn and the phrasing
spoken, not yet seen or heard on a phone; 🟡 estimated lanes at forks and
exits from the lane counts of the on-device trace (`edge.lane_count` and
`node.intersecting_edge.lane_count`), only where they add up, drawn as an
estimate and never spoken (unit-tested only); 🟡 landmark phrases ("after the fuel station") from
the pack's road features, in the same phrasing; 🟡 two-wheeler profile
(Valhalla `motor_scooter`, see milestone 2); 🟡 EV profile (an electric-car
travel mode on Valhalla `auto` — no EV costing exists — with EV route options,
the charge-on-arrival estimate and charging stops ahead from the pack; built
and unit-tested, not yet run on a device or against a desktop Valhalla); ⬜
neural voice, cruise mode, contribution loop.

Exit: lane prompts ≥ 300 m ahead where lanes are known/inferred; speed limit on
≥ 95 % of driven km in test regions; search ≥ 90 % top-3 on the public set.

## Milestone 5 — iOS (later), planet-scale packs, community traffic

- iOS app (SwiftUI + Ferrostar + MapLibre Native), CarPlay and Android Auto.
- Planet pack builder: weekly deltas, CDN-friendly, self-hostable mirrors.
- Opt-in, privacy-preserving traffic: on-device map matching, per-edge speeds
  only, k-anonymity, trip ends dropped; aggregates published as open data;
  feeds Valhalla live/predicted traffic.
- Worldview-aware international boundaries: done for India (Settings › Map ›
  Borders, docs/data-sources.md "India's borders"); still to do: the same
  depiction in Valhalla's admin database.
- Satellite (Sentinel-2 mosaics we build ourselves) and terrain (Copernicus DEM).

## Later

- Atom (external assistant) integration: later milestone.
- Many languages: UI translations and offline voices in 25+ languages,
  including Indian languages (Hindi, Bengali, Tamil, Telugu, Marathi).
- Walking/cycling extras (kcal, steps, unlit-road warnings), wheelchair routing.
- AR walking, HUD mirror mode, landscape/tablet layouts.
