# Orbit

**A private, light, battery-friendly maps and navigation app for the whole
world — offline-first, built only on open data.**

Orbit aims to be as private and light as Organic Maps / CoMaps, deeper than
OsmAnd, as well designed as Waypoint, with Amap-grade turn-by-turn guidance —
everywhere on Earth, using OpenStreetMap, Overture Maps and open GTFS
timetables. The app and its pack builder are open source, and every server
it talks to can be replaced by one you host yourself.

- **Android first.** The Android app is in active development (v0.1).
- **iOS later.** Planned for a later milestone; not in scope yet.
- **The web build is the prototype and playground** where UI and guidance ideas
  are tried before they move into the app.

> **Status:** early. The Android app builds and passes its unit tests in CI.
> Its newest parts — routing on the phone, offline search with `search-core`,
> `guidance-core` and offline transit — are built and unit-tested. On the CI
> emulator (Android 14, no Play Services) the whole trip passes end to end:
> region download, offline search, a route computed on the device, a simulated
> drive to arrival, with 0 bytes sent while driving and 0 idle frames. Nothing
> has run on a real phone yet. It is a test build: do not rely on it for real
> driving yet. See [Status](#status) and the [roadmap](docs/roadmap.md).

## What makes Orbit different

| | |
| --- | --- |
| **Privacy charter** | Binding, public commitments: 0 trackers, no accounts, no ads or affiliate links, offline never paywalled, every network call listed, online features opt-in, a published traffic capture per release. → [docs/privacy-charter.md](docs/privacy-charter.md) |
| **Battery transparency** | A reproducible battery benchmark against Organic Maps on the same phone, published per release — not just a "light" label. → [docs/battery-benchmark.md](docs/battery-benchmark.md), [docs/battery.md](docs/battery.md) |
| **Offline packs** | Per-region packs (map, search, road features, routing tiles) with sizes and SHA-256 checksums in a public manifest; once downloaded, the map, search, alerts and routing — including reroutes — run on the phone with no network. Corridor ("along my route") packs and weekly deltas are planned. |
| **Routing on the phone** | Valhalla runs on the device over the region's routing tiles, by default. A routing server is an opt-in setting, labelled as online, never a silent fallback. |
| **Global transit** | Public transport everywhere open GTFS exists. The Android app plans journeys offline from a region's timetable file (`transit-core`); the web prototype uses MOTIS online. No published region carries a timetable file yet. Coverage gaps are shown honestly. |
| **Amap-grade guidance** | Turn card with lanes, speed and posted limit, speed-camera alerts, highway panel, junction view, trip rail, heading-up camera that tilts into maneuvers. The app runs `guidance-core` on every route (speed limits inferred where OSM has none, lane strips, English phrasing, junction schematics); the screen does not draw those results yet. |
| **Search in any script** | An offline index on the phone, answered by `search-core`: typos, abbreviations, name variants, and input in Latin, Devanagari, Cyrillic, Greek or CJK that finds names in the local script. |
| **No accounts, no ads** | Nothing to sign up for, nothing sold, no Google Play Services. Apache-2.0. |
| **Global by default** | Driving side, km/h or mph, sign styles and clock format follow the country and the device, not one market. Region profiles on five continents, both driving sides. |

The reasoning and the measurable targets behind each point are in
[docs/strategy.md](docs/strategy.md).

## Screenshots

### Android app

Taken by the CI emulator test (Android 14 without Google Play Services,
Amsterdam pack, routes computed on the device). Small previews; the full-size
images are in the **orbit-e2e-screenshots** artifact of the *Android e2e*
workflow.

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/android/first-start.jpg" width="200" alt="First start: welcome card, offline and private"><br><sub>First start</sub></td>
    <td align="center"><img src="docs/screenshots/android/offline-regions.jpg" width="200" alt="Offline regions with the region you are in suggested first"><br><sub>Offline regions</sub></td>
    <td align="center"><img src="docs/screenshots/android/place-card.jpg" width="200" alt="Place card opened from a geo: link"><br><sub>Place card (from a map link)</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/android/route-options.jpg" width="200" alt="Route options with travel modes, computed on the phone"><br><sub>Route options, on device</sub></td>
    <td align="center"><img src="docs/screenshots/android/navigating.jpg" width="200" alt="Navigating after an offline reroute: turn card, speed limit, trip rail"><br><sub>Navigating after an offline reroute</sub></td>
    <td></td>
  </tr>
</table>

### Web prototype

Milestone 1, Delhi NCR test region.

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/nav-lanes-uer2.jpg" width="240" alt="Navigation with a turn card, lane strip, speed and posted limit"><br><sub>Turn card, lanes, speed limit</sub></td>
    <td align="center"><img src="docs/screenshots/route-preview.jpg" width="240" alt="Route preview with route colours by road speed"><br><sub>Route preview</sub></td>
    <td align="center"><img src="docs/screenshots/search.jpg" width="240" alt="Place search with instant suggestions"><br><sub>Place search</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/nav-dnd-flyway.jpg" width="240" alt="Navigation on a flyover"><br><sub>Flyover / road-below switch</sub></td>
    <td align="center"><img src="docs/screenshots/nav-day.jpg" width="240" alt="Navigation in the day theme"><br><sub>Day theme</sub></td>
    <td align="center"><img src="docs/screenshots/nav-satellites.jpg" width="240" alt="Satellite panel listing GNSS constellations"><br><sub>Satellite panel</sub></td>
  </tr>
</table>

## Status

| Milestone | Scope | State |
| --- | --- | --- |
| **M1** — web prototype | Navigation HUD, simulated drives on real routes, region profiles, worldwide transit via MOTIS, OSM search and road-feature indexes, battery-disciplined rendering | **Done** |
| **M2** — Android v0.1 | Kotlin + Compose + MapLibre Native + Ferrostar; offline region packs; GPS without Play Services; screen-off guidance; privacy charter and battery benchmark published | **In progress** — map, region packs, navigation HUD, simulation and screen-off guidance in the app; **on-device routing** (Valhalla over the pack's routing tiles, the default), **offline search with `search-core`**, **`guidance-core` limits** and the **offline transit screen** are built and unit-tested, not yet run on a phone (on the CI emulator: region download, offline search and an on-device route work; the simulated drive does not complete yet). APK (arm64): release 25.6 MB, debug 41.3 MB. Battery benchmark not yet run |
| **M3** — offline public transport | Transit packs from open GTFS, on-device RAPTOR router, station UX | **In progress** — pack builder and router library exist; the app's transit screen plans journeys from a timetable file (built, not yet run on a device); published packs carry no timetables yet |
| **M4** — guidance core and search core | Speed-limit and lane inference, junction schematics; transliteration-aware, typo-tolerant search with a public benchmark | **In progress** — search core (with benchmark) is the app's search; guidance core (speed limits, lanes, junction schematics, phrasing) runs in the app per route, its results not yet drawn on screen |
| **M5** — planet-scale packs, iOS | Planet pack builder with weekly deltas; iOS app; opt-in privacy-preserving traffic | **Planned** (iOS is later) |

Many-language support (UI and offline voices, including Indian languages) is
planned after the core navigation, UX, battery and privacy work; English comes
first. Details: [docs/roadmap.md](docs/roadmap.md).

## Getting started

Nothing here needs a local toolchain: the app is built by GitHub Actions, and
everything else runs in a cloud dev environment.

### 1. Install the Android test build

1. Open the repository's **Actions** tab → workflow **Android** → the latest
   successful run.
2. Download the artifact **orbit-release-test-apk** (the minified build that
   will ship, signed for testing) and unzip it. **orbit-debug-apk** has the
   debug build instead.
3. Install the APK for your phone's CPU (almost every phone is `arm64-v8a`):
   open it on the phone and allow installs from that source, or run
   `adb install orbit-<version>-arm64-v8a.apk` (debug:
   `adb install -r app-arm64-v8a-debug.apk`). The test build
   (`org.orbitmaps.app.beta`) and the debug build (`org.orbitmaps.app.debug`)
   install side by side. A test build whose version ends in `-test-signed` has
   a new signing key every run: uninstall the older one before installing a
   newer one. Details: [docs/releasing.md](docs/releasing.md).
4. In the app, open **Offline regions** and download a region (today
   Amsterdam, 74 MB, or Delhi NCR, 129 MB; most of it is routing tiles). Packs come from the `packs-latest` release, produced by
   the **Region packs** workflow (step 2). A region download includes its
   routing tiles, so routes are computed on the phone (Settings → Routing:
   **On device**, the default).

The app needs Android 8.0 or newer. The APK for arm64 is 41.3 MB as a debug
build (25.6 MB as a minified release build). More in the
[Android app's README](apps/android/README.md).

### CI artifacts

| Artifact | Workflow | What |
| --- | --- | --- |
| **orbit-debug-apk** | **Android** ([`android.yml`](.github/workflows/android.yml)) | Debug APKs for arm64-v8a, armeabi-v7a and x86_64 (kept 30 days). The same run builds the minified release APKs and runs the tracker, permission and size check |
| **orbit-e2e-screenshots** | **Android e2e** ([`android-e2e.yml`](.github/workflows/android-e2e.yml)) | Screenshots from the emulator test (offline regions, map in day and night, search, route options, turn card, arrival); **orbit-e2e-report** has the metrics, socket samples and log. It passes end to end on the emulator since 2026-11-28 |

### 2. Build region packs

Packs are built by the **Region packs** workflow
([`packs.yml`](.github/workflows/packs.yml)) and published as assets of the
`packs-latest` release, with `packs.json` as the manifest the apps read. It
runs weekly and by hand (Actions → *Region packs* → *Run workflow*, with
region ids such as `amsterdam tokyo`) once it is on the default branch; until
then it also runs, for the default regions (Delhi NCR and Amsterdam), on every
push to `milestone-1` that changes the workflow file. The current
`packs-latest` holds those two regions:

    https://github.com/namanwtf/orbit/releases/download/packs-latest/packs.json

To build one by hand in a Codespace or cloud VM:

```bash
./infra/scripts/package-region.sh amsterdam      # output in infra/data/packs/
```

A new region is one profile in `infra/regions/<id>.env`. See
[infra/README.md](infra/README.md).

### 3. Run the web prototype in a Codespace

1. On GitHub: **Code → Codespaces → Create codespace** (4-core machine). The
   devcontainer installs Node 22, Docker and osmium, and runs `npm ci`.
2. Build dev data for a region (about 10–15 minutes, mostly downloads):
   ```bash
   REGION=amsterdam ./infra/scripts/build-all.sh
   ```
3. Start the tile server, Valhalla and the web app:
   ```bash
   docker compose -f infra/docker-compose.yml up
   ```
4. Open the forwarded port **5173**, pick a trip and press **Simulate drive**.

For the UI alone (no basemap, bundled sample routes) skip steps 2–3 and run
`cd apps/web && npm ci && npm run dev`. URL switches such as `?debug=1` are
listed in [apps/web/README.md](apps/web/README.md).

## Repository layout

| Path | What |
| --- | --- |
| [`apps/android`](apps/android) | The Android app: Kotlin, Jetpack Compose, MapLibre Native, Ferrostar |
| [`apps/web`](apps/web) | Web prototype and playground: Vite, React, TypeScript, MapLibre GL JS |
| [`packages/transit-core`](packages/transit-core) | Kotlin library: offline transit packs and a RAPTOR journey planner |
| [`packages/search-core`](packages/search-core) | Kotlin library: offline place search with transliteration and typo tolerance, plus a public query benchmark |
| [`packages/guidance-core`](packages/guidance-core) | Kotlin library: guidance logic shared by the apps — per-country default speed limits, lane inference where OSM has gaps, junction schematics, English maneuver phrasing |
| [`infra`](infra) | Pack builder and dev services: region profiles, PMTiles / Valhalla / search / transit pack scripts, Docker Compose |
| [`docs`](docs) | Strategy, roadmap, architecture, privacy charter, battery method, data sources |
| [`.github`](.github) | CI workflows, issue and pull request templates |

The three Kotlin libraries in `packages/` build on their own and are compiled
into the Android app from source as Gradle composite builds. How the pieces
fit together: [docs/architecture.md](docs/architecture.md).

## Data, licences and attribution

Map data © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright),
available under the [ODbL](https://opendatacommons.org/licenses/odbl/). Tile
schema © [OpenMapTiles](https://openmaptiles.org/). Transit data comes from its
publishers under their own open licences, credited in the app. Region packs are
derivative databases of OpenStreetMap and are distributed under the ODbL; the
scripts that build them are in this repository.

Orbit uses only open data — OpenStreetMap, Overture Maps (planned), open GTFS,
Copernicus — and open-source components. The full list with licences and
obligations, and how international boundaries are handled, is in
[docs/data-sources.md](docs/data-sources.md).

## Contributing

Bug reports, data issues, transit feed requests and pull requests are welcome.
Start with [CONTRIBUTING.md](CONTRIBUTING.md); everyone taking part follows the
[Code of Conduct](CODE_OF_CONDUCT.md). Report security problems privately as
described in [SECURITY.md](SECURITY.md).

## Licence

Orbit's code is licensed under the [Apache License 2.0](LICENSE). Data has its
own licences, listed above.
