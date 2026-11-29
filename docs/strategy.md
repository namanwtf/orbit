# Orbit strategy: better than every open map app

**Goal:** the best maps and navigation app in public — as private and light as
Organic Maps / CoMaps, deeper than OsmAnd, as delightful as Waypoint, with
Amap/Google-grade guidance — for the whole world, built only on open data and
open source.

This page is the reasoning behind the [roadmap](roadmap.md). Competitor facts
were researched in Nov 2026; sources are linked, and anything we could not
verify is marked *(unverified)*.

## 1. Where the incumbents stand

| | Organic Maps / CoMaps | OsmAnd | Waypoint | Google / Amap (UX bar) |
| --- | --- | --- | --- | --- |
| Licence | Apache-2.0 code ([GitHub](https://github.com/organicmaps/organicmaps)) | GPL-3.0 | GPL-3.0 | Closed |
| Privacy | 0 trackers ([Exodus](https://reports.exodus-privacy.eu.org/en/reports/480308)); CoMaps: no network calls after map download ([WirelessMoves](https://blog.wirelessmoves.com/2025/10/comaps-for-android-part-2-privacy-and-location-sharing-done-right.html)) | 0 trackers on F-Droid | No account, but sends position to Overpass/Photon/OSRM while guiding | Heavy collection |
| Offline | Full (own `.mwm` format) | Full (own OBF), free tier capped at 7 downloads ([docs](https://www.osmand.net/docs/user/purchases/android)) | None | Google: driving only, maps expire ([help](https://support.google.com/maps/answer/6291838?hl=en)) |
| Battery | "Light", **no published measurement** | 12 %/h navigating, screen on — their own docs ([troubleshooting](https://www.osmand.net/docs/user/troubleshooting/general/)); "heavy" reputation | ? | ? |
| Guidance | Speed limits, cameras; lanes shown late ([diary](https://api.openstreetmap.org/user/Popolon/diary/400166)); no junction views | Optional lanes, speed alerts; no junction views | No lanes | Lane-level, 3D junctions, signal countdowns |
| Transit | OSM-based beta (2026), timetables unclear *(unverified)* | OSM stops, no real-time | Transitous (online) | Excellent, online only |
| Search | Offline but fragile matching ([report](https://lemmy.nekusoul.de/post/606884)) | Offline, slow, complex | Photon (online) | Best |
| UX | Clean but shallow | Powerful but "too complex" — their own survey ([survey](https://docs.osmand.net/blog/survey-26)) | Delightful, game themes | Best |
| Size | APK ~65 MB (F-Droid) – 139 MB (Play); Turkey 635 MB ([discussion](https://www.github.com/orgs/organicmaps/discussions/8173)) | Large; Bayern ~1.1 GB | Small (online) | Large |

The trust lesson: Maps.me was sold and shipped 9 trackers
([Exodus](https://reports.exodus-privacy.eu.org/en/reports/367655)); Organic
Maps' affiliate links and governance led to the CoMaps fork
([It's FOSS](https://itsfoss.com/news/organic-maps-fork-comaps/)); Magic Earth
and Mapy.com put offline maps behind paywalls. Users reward binding promises.

## 2. The gaps nobody fills — Orbit's bets

1. **Amap-grade guidance that is fully offline and private.** Junction views,
   lane-level path rendering, early lane prompts, speed limits everywhere. The
   blocker is data (explicit `maxspeed` was on ~12 % of OSM roads in 2022,
   [SotM](https://media.ccc.de/v/sotm2022-18524-inferring-default-speed-limits);
   `turn:lanes` is sparse) — so Orbit ships **inference** (default speed limits
   by country and road type, lane geometry from `lanes`/link roads) *plus* a
   contribution loop that fixes the data where users drive.
2. **Offline public transport, worldwide.** Transitous is online and
   rate-limited; Google is online-only; Transito proves on-device GTFS routing
   works but is transit-only. Orbit: downloadable per-city **timetable packs**
   built from the Transitous feed list / Mobility Database, routed on device
   (RAPTOR / Connection Scan), multimodal with walking on the same map —
   real-time optional.
3. **Battery transparency.** Nobody publishes measured drain. Orbit publishes a
   [reproducible battery benchmark](battery-benchmark.md) per release, against Organic Maps on the same
   device.
4. **Small, smart downloads.** City packs, corridor ("along my route") packs
   and weekly deltas instead of country-size blobs.
5. **Search that forgives.** Typos, abbreviations, any script: type a place in
   Latin or Devanagari and find it either way (transliteration-aware index).
6. **Two-wheeler and local driving reality.** Scooter/motorcycle routing,
   landmark instructions ("after the petrol pump"), left-hand traffic done right.
7. **Many languages, offline voice.** Neural TTS with *commercially usable*
   licences, including Indic languages.
8. **A modern UX that stays simple.** Amap-level HUD, beautiful themes, nothing
   overwhelming: depth on demand, never on screen by default.
9. **Accessibility.** Screen-reader-first flows; step-free walking routes.
10. **Governance users can trust.** Apache-2.0, no accounts, no ads, no
    affiliate links, offline never paywalled — written into a public charter.

## 3. Principles (non-negotiable)

- **[Privacy charter](privacy-charter.md).** 0 trackers on every build. No account for any feature.
  No network calls during navigation unless the user turns on an online feature
  (live transit, traffic contribution); every online call is listed in the app
  and in a published traffic capture per release.
- **Battery budget.** Every feature has a frame and wake-up budget (see
  [battery.md](battery.md)); regressions fail CI-adjacent device runs.
- **Open data only, attributed.** OSM, Overture, open GTFS, Copernicus.
- **Self-hostable everything.** Any server Orbit talks to (tiles, routing,
  transit, search) is open source and can be run by anyone.

## 4. Targets that make "better" a measurable claim

| Metric | Orbit target | Incumbent reference |
| --- | --- | --- |
| Trackers (Exodus, TrackerControl) | **0**, every build, published | OM/CoMaps 0; Maps.me 9 |
| Network calls while navigating offline | **0** unless opted in; public capture | CoMaps 0; Waypoint ≈1/min |
| Battery, 1 h car navigation, screen on, same phone | **≤ Organic Maps measured** and ≤ 8 %/h on a reference mid-range phone; screen-off voice ≤ 3 %/h | OsmAnd 12 %/h (own docs); OM unmeasured → we measure it |
| APK size (arm64) | **≤ 40 MB**; voices, packs downloadable | OM 65–139 MB |
| City pack | ≤ 50 MB (map + routing + search); country ≤ 60 % of OM's | OM Turkey 635 MB |
| Cold start to map | ≤ 1 s p50 | benchmark OM/OsmAnd |
| Offline search | ≤ 50 ms p95 per keystroke; ≥ 90 % top-3 on a public query set (typos, abbreviations, transliteration) | no published numbers |
| 500 km offline route | ≤ 2 s p95; reroute ≤ 1 s | OsmAnd HH: 13 s example |
| Lane prompts | ≥ 300 m / 15 s ahead on motorways when lanes are known or inferred | OM "last moment" |
| Speed limits | explicit + inferred on ≥ 95 % of driven km | OSM explicit ≈ 12 % |
| Transit | offline timetables for every city in the open feed list | nobody offline at scale |
| Voice | offline neural TTS, ≥ 25 languages incl. Hindi, Bengali, Tamil, Telugu, Marathi; ≤ 60 MB/voice | Mapy 10 offline languages |

## 5. Architecture to get there

Details: [architecture.md](architecture.md).

```
                 ┌─────────────── Orbit app (Android first, then iOS) ───────────────┐
 UI / HUD        │ Compose / SwiftUI · themes from tokens · accessibility-first        │
 Guidance        │ Ferrostar (Rust): route following, off-route, step advance          │
 Map             │ MapLibre Native (Vulkan / Metal) · PMTiles city & corridor packs    │
 Routing         │ Valhalla on device (valhalla-mobile) → later a compact HH/CH graph  │
 Transit         │ on-device RAPTOR/CSA over GTFS packs · optional live via MOTIS      │
 Search          │ search-core per pack: transliteration, typos · addresses later      │
 Voice           │ sherpa-onnx (Piper/Kokoro/Indic voices with usable licences)        │
 Inference       │ default speed limits · lane geometry · junction schematics          │
 Contribution    │ in-app edits + quests along recent routes → OSM (opt-in)            │
                 └─────────────────────────────────────────────────────────────────────┘
 Pack builder (infra/, open source, self-hostable): OSM + Overture + GTFS →
   tiles · routing graph · search index · transit timetables · per region, weekly deltas
 Optional online services (self-hostable): MOTIS live transit, Valhalla, Photon
```

What the web prototype already proves (milestone 1): region profiles and one
routing tileset for many regions; OSM-derived search and road-feature indexes
(the seed of offline packs); global transit through MOTIS with honest coverage
messages; Amap-style HUD; battery-disciplined rendering (0 renders while
stopped); themes from tokens.

Where the Android app stands (milestone 2, in progress): MapLibre Native and
Ferrostar with the ported HUD; region packs downloaded (gzip, resumable, in
a foreground service) and verified on the phone; Valhalla on the device
(valhalla-mobile) as the default router for Drive, Two-wheeler, Bike and
Walk; search-core (with category and along-route search), guidance-core and
transit-core compiled into the app; a GPS-only positioning layer (deadband,
heading arbiter, route snapping, tunnel dead reckoning); places and map
links read offline; an accessibility pass; About and licences. On the CI
emulator a region download, offline search, an on-device route and drive, a
walk, a `geo:` link and an on-device reroute pass with 0 bytes sent while
navigating; the rest is built and unit-tested, and nothing has run on a
phone yet. Measured against the targets above: APK 26.0 MB (≤ 40 MB ✓);
Amsterdam pack 37 MB to download but 68 MB on the phone (≤ 50 MB not yet
met); battery not yet measured. Status per item:
[roadmap.md](roadmap.md#milestone-2--android-app-offline-first-in-progress).

## 6. Risks and how we handle them

- **OSM data quality caps guidance** → inference + contribution loops; show
  what is inferred vs tagged.
- **Voice licences** (e.g. a popular Hindi Piper voice is trained on
  non-commercial data) → only ship voices with verified licences; system TTS
  fallback.
- **Battery claims** → only from a published, reproducible benchmark.
- **Transit coverage gaps** (Delhi Metro is not in Transitous today) →
  contribute feeds upstream; label coverage honestly in the app.
- **Sustainability** → donations, grants (e.g. NLnet funds CoMaps), optional
  paid hosting for organisations — never ads, trackers or paywalled offline.
