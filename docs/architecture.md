# Architecture

Orbit is an offline-first app. Everything a trip needs — map, search, road
features, routing, transit timetables — comes from **region packs** built from
open data and downloaded to the phone. Servers are optional or replaceable,
and anyone can self-host each one with open-source software. This page shows the parts, how data flows between them, and
where the web prototype fits. The product reasoning is in
[strategy.md](strategy.md#5-architecture-to-get-there).

The diagram is the target shape; the tables below say what exists today.

```
  open data                    pack builder (infra/)                 distribution
 ───────────                  ──────────────────────               ───────────────
  OpenStreetMap ─┐   region    ┌─ Planetiler ────────→ <id>.pmtiles ──┐
  Overture (plan)├─ profile ──→├─ Valhalla tools ────→ <id>-valhalla.tar
  open GTFS ─────┤  (bbox,     ├─ search indexer ────→ <id>-search.json ├─→ packs.json +
  Natural Earth ─┘  country)   ├─ features indexer ──→ <id>-features.json│   files on a
                               └─ transit builder ───→ <id>-transit.bin ─┘   release / mirror
                                  (transit: not yet in packs.json)
                                                                               │
                                                                               ▼ HTTPS, user-started
  ┌──────────────────────────── Android app (apps/android) ───────────────────────────────┐
  │ Compose UI · HUD · settings          ← state ←  AppViewModel                           │
  │ MapLibre Native  ← pmtiles://file:// ← PackStore (download, resume, verify SHA-256)    │
  │ Ferrostar core (route following, off-route, step advance) ← routing (Valhalla)         │
  │ search-core ← <id>-search.json      transit-core ← <id>-transit.bin                    │
  │ guidance-core (inference, country rules)   GPS (LocationManager) · TextToSpeech        │
  │ foreground service: screen-off guidance + one ongoing notification                     │
  └────────────────────────────────────────────────────────────────────────────────────────┘
        │ optional, opt-in, self-hostable
        ▼
  MOTIS (live transit) · Valhalla (online routing fallback) · pack mirror
```

## Parts

### Apps

| App | State | Stack |
| --- | --- | --- |
| `apps/android` | v0.1 in progress | Kotlin, Jetpack Compose, MapLibre Native, Ferrostar core; Android 8.0+; no Google Play Services |
| iOS | Later milestone | SwiftUI, MapLibre Native, Ferrostar — sharing packs and pack contract with Android |
| [`apps/web`](../apps/web) | Prototype (milestone 1 done) | Vite, React, TypeScript, MapLibre GL JS |

The Android app is organised by concern: `packs/` (manifest contract,
download, verify, store), `map/` (style loading, MapLibre controller), `nav/`
(Ferrostar engine, HUD model, camera, maneuvers), `service/` (foreground
guidance service), `location/` (GPS only), `search/`, `ui/` (Compose screens
and HUD). See `apps/android/README.md`.

### Shared Kotlin packages

Logic that is not about Android UI lives in plain Kotlin/JVM libraries under
`packages/`, so it can be unit-tested and benchmarked on any JVM in CI, reused
by every Kotlin client, and kept free of Android dependencies:

| Package | Does | Input |
| --- | --- | --- |
| `packages/search-core` | Offline place search: normalisation, transliteration across scripts, typo tolerance, ranking by importance and distance; public query benchmark | `<id>-search.json` |
| `packages/transit-core` | Offline public transport: reads transit packs and plans journeys with RAPTOR, walking transfers included | `<id>-transit.bin` |
| `packages/guidance-core` | Guidance logic: default speed limits by country and road type, lane inference, junction schematics, English maneuver phrasing with metric and imperial distances | Route + pack data |

Each package is its own Gradle build with its own wrapper, tests and CI
workflow, and depends on nothing beyond the Kotlin standard library. Today the
Android app does not use them yet; the next step is to include them in the app
build (Gradle `includeBuild`) so app and packages build together from source.
iOS will reach the same logic either through Kotlin Multiplatform or a port,
decided when iOS work starts.

### Pack builder

[`infra/`](../infra) turns open data into region packs. A region is one profile
(`infra/regions/<id>.env`: name, bounding box, country, driving side, OSM
extract). For each region it:

1. downloads the OSM extract and clips it to the box (osmium);
2. builds vector tiles with Planetiler (OpenMapTiles schema) into PMTiles v3;
3. builds a Valhalla routing tile extract, with country polygons so each road
   gets its country's rules (driving side, defaults);
4. builds the search index and the road-features index (speed cameras, tolls,
   services, exits, parking, fuel, charging) from the same clip;
5. writes the region's manifest entry with size and SHA-256 of each file.

The transit pack builder (`infra/packs/transit`)
turns the region's open GTFS feeds (from the Transitous feed lists) into a
compact timetable pack for `transit-core`. It runs on its own today; adding
transit packs to the published region packs and `packs.json` comes with app
integration (milestone 3).

The **Region packs** GitHub Actions workflow runs this per region and publishes
the files plus `packs.json` as assets of the `packs-latest` release:

    https://github.com/namanwtf/orbit/releases/download/packs-latest/packs.json

The manifest contract (shared by the pack builder, the Android app and the iOS
app) is documented in [infra/README.md](../infra/README.md) (section
*Manifest contract*).
Anyone can run the same scripts and host packs on their own mirror; the app's
pack URL is a setting.

### Servers (all optional or replaceable)

| Server | Used for | When |
| --- | --- | --- |
| Static file host (default: GitHub Releases, which is not open source; any nginx, CDN or object store can replace it) | Region packs | When the user downloads or updates a pack |
| Valhalla | Online routing | Android v0.1 only, until on-device routing lands; then an opt-in fallback |
| MOTIS | Live transit times; transit routing in the web prototype | Opt-in (planned in the app) |
| nginx + Valhalla + Vite (Docker Compose) | Local development stack | Development only |

No server holds user data. What each call sends is listed in the
[privacy charter](privacy-charter.md#network-calls).

## Data flow of a trip (Android)

1. **Get a region.** The user opens *Offline regions*; the app fetches
   `packs.json`, the user picks a region, files download with resume and are
   checked against size and SHA-256 before use.
2. **See the map.** MapLibre Native reads the PMTiles archive straight from app
   storage (`pmtiles://file://…`) with Orbit's styles (exported from the web
   theme tokens) and bundled glyphs. No tile server involved.
3. **Find a place.** The search index of the active region answers every
   keystroke on the device.
4. **Plan a route.** Today a Valhalla request (start, destination); on-device
   Valhalla over the pack's routing tiles is next. Ferrostar's Valhalla adapter
   turns the response (with lanes, banners, voice instructions) into its route
   model.
5. **Navigate.** GPS fixes (1 s while navigating) drive Ferrostar: step advance,
   off-route detection, reroute. The HUD shows the turn card with lanes, speed
   and limit, trip rail, alerts from the road-features index. The camera eases
   once per fix instead of every frame.
6. **Screen off.** A location foreground service keeps guidance and voice
   running and updates one ongoing notification only when its text changes;
   the map is not rendered.

## How the web prototype relates

The web prototype (`apps/web`) is where UI and guidance ideas are tried quickly
before they go into the app. It was milestone 1 and keeps its role as a
playground:

- **Same data and requests.** It reads the same PMTiles, search and features
  files (served by the local nginx) and sends the same Valhalla requests the
  app sends, so routes and guidance behave alike.
- **Single source of styles and assets.** The Android map styles are exported
  from the web theme tokens (`apps/web/src/map/style.ts` →
  `apps/web/scripts/export-style.mjs`), and the 3D car sprites are rendered
  from the web car model (`apps/web/scripts/export-car-sprites.mjs`).
- **Ported logic.** The route model, progress, camera and HUD layout were
  designed to port; the Android HUD and camera are ports of the web ones.
- **Not a product build.** It needs servers (tiles, Valhalla, MOTIS), so the
  privacy and battery commitments for the app do not apply to it as such;
  its battery work (render only on change, 0 renders when stopped) is
  documented in [battery.md](battery.md).

## Principles that shape the architecture

- **Offline first:** a feature that can work from a pack must work from a pack.
- **Small and light:** few dependencies, no Play Services, styles and sprites
  precomputed at build time instead of rendered at run time.
- **Battery budgets:** render only when the picture changes; GPS rate follows
  the situation; nothing runs in the background except active guidance.
- **Global defaults:** driving side, units, sign styles and formats come from
  the region's country and the device locale; no country is a special case in
  code.
- **Open and self-hostable:** every format is documented in the repository and
  every server can be run by anyone.
