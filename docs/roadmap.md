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

- Kotlin/Compose shell around **Ferrostar** + **MapLibre Native**; the web HUD
  ported (it is designed for it: same route model, same Valhalla requests).
- **Offline packs v1** per region: PMTiles map, Valhalla graph (valhalla-mobile),
  SQLite FTS5 search, road features. City packs and "download along route".
- Real GPS: heading arbiter (course → route → compass, honest "—"), stationary
  deadband, route + road snapping, single-owner camera loop; real
  main/side-road and flyover switching.
- Screen-off guidance: ongoing notification + voice; lock-screen card.
- **[Privacy charter](privacy-charter.md)** published; Exodus + traffic capture per release.
- **Battery benchmark** published ([method](battery-benchmark.md)): Orbit vs Organic Maps, same phone, 1 h route.

Exit: 0 trackers; 0 network calls while navigating offline; APK ≤ 40 MB;
city pack ≤ 50 MB; battery ≤ Organic Maps on the reference phone.

## Milestone 3 — offline public transport, worldwide (in progress)

- Transit packs built from the Transitous feed list / Mobility Database (open
  GTFS), routed on device (RAPTOR / Connection Scan) with walking on the OSM
  graph; optional live times from a MOTIS server (self-hosted or Transitous
  within its policy).
- Station UX: platforms, exits, interchange times, step-free options.
- Coverage work: contribute missing open feeds upstream (e.g. Delhi Metro, DTC,
  Noida Metro where licences allow), so the whole ecosystem benefits.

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
