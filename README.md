# Orbit

**A private, light, battery-friendly maps and navigation app for the whole
world — offline-first, built only on open data.**

Orbit aims to be as private and light as Organic Maps / CoMaps, deeper than
OsmAnd, as well designed as Waypoint, with Amap-grade turn-by-turn guidance —
everywhere on Earth, using OpenStreetMap, Overture Maps and open GTFS
timetables. The app and its pack builder are open source, and every server
it talks to can be replaced by one you host yourself.

- **The world from the first start.** The map, search and directions work
  anywhere on Earth right away, from open, self-hostable servers
  (OpenFreeMap, Photon, Valhalla); download a region and it all runs on the
  phone with no network. **Private mode** turns every online feature off in
  one switch.
- **Android first.** The Android app is in active development (v0.1).
- **iOS later.** Planned for a later milestone; not in scope yet.
- **The web build is the prototype and playground** where UI and guidance ideas
  are tried before they move into the app.

> **Status:** early. The Android app builds and passes its unit tests. On the CI emulator (Android 14, no Play Services) a whole trip has passed end
> to end — region download, offline search, a route computed on the device, a
> simulated drive to arrival, with 0 bytes sent while driving and 0 idle
> frames — and so have three shorter scenarios: a `geo:` link from another app,
> a simulated walk, and a reroute on the device after a wrong turn. The
> emulator tests now start the app in Private mode and have not been re-run
> since that change. Much of the rest (the online world map, search and
> routing with Private mode, positioning, the download service, category
> search, accessibility, the About screen) is built and unit-tested only.
> Test builds are being tried on a real phone by the project owner; no
> phone results are published yet. It is a test build: do not rely on it
> for real driving. See
> [Status](#status) and the [roadmap](docs/roadmap.md).

## What makes Orbit different

| | |
| --- | --- |
| **Privacy charter** | Binding, public commitments: 0 trackers, no accounts, no ads or affiliate links, offline never paywalled, every network call listed, every online feature labelled and off with one **Private mode** switch, a published traffic capture per release. → [docs/privacy-charter.md](docs/privacy-charter.md) |
| **World map from the first start** | Outside downloaded regions the map comes from [OpenFreeMap](https://openfreemap.org) (open source, no key, no tracking), search from [Photon](https://github.com/komoot/photon) and routes from a Valhalla server, each one a setting you can point at your own server. Everything online is labelled (Online map, Online results, Online route). Inside a downloaded region the map (at zoom 5 or closer; zoomed further out the world map takes over), search and routing run on the phone: a search there goes online only when you tap **Search online**, a route only with Routing set to **Always online**. |
| **Battery transparency** | A reproducible battery benchmark against Organic Maps on the same phone, published per release — not just a "light" label. → [docs/battery-benchmark.md](docs/battery-benchmark.md), [docs/battery.md](docs/battery.md) |
| **Offline packs** | Per-region packs (map, search, road features, routing tiles, optional timetables) with sizes and SHA-256 checksums in a public manifest, downloaded as gzip where that saves bytes; once downloaded, the map, search, alerts and routing — including reroutes — run on the phone with no network. Corridor ("along my route") packs and weekly deltas are planned. |
| **Routing on the phone** | Valhalla runs on the device over the region's routing tiles for Drive, Two-wheeler (scooters and light motorbikes), Bike and Walk, for every route and reroute a downloaded region covers. Beyond them the same request goes to an online Valhalla server, shown as **Online route**; in Private mode never. |
| **Global transit** | Public transport everywhere open GTFS exists. The Android app plans journeys offline from a region's timetable file (`transit-core`); the web prototype uses MOTIS online. Both published regions carry a timetable file (Amsterdam: the Dutch national GTFS; Delhi NCR: what the open feeds cover, which is little — Delhi Metro and DTC are not in them). Coverage gaps are shown honestly. |
| **Amap-grade guidance** | Turn card with lanes, speed and posted limit, speed-camera alerts, highway mode (service areas and toll gates ahead, with reminders), junction view, trip rail, heading-up camera that tilts into maneuvers. The app runs `guidance-core` on every route: speed limits inferred where OSM has none (drawn in a lighter "estimated" sign style), junction schematics at forks and exits, and the English phrasing the voice speaks (the turn card still shows the router's text and lanes). |
| **Search in any script** | Online results from Photon under the offline ones where no region is downloaded (not in Private mode); inside a downloaded region only when you tap **Search online**. An offline index on the phone, answered by `search-core`: typos, abbreviations, name variants, and input in Latin, Devanagari, Cyrillic, Greek or CJK that finds names in the local script. Category chips (fuel, charging, parking, food, toilets, …) list the nearest places, or the places ahead along your route ranked by detour. |
| **Your places stay yours** | Home, Work, starred places and recent destinations in one file on the phone; links from other apps (`geo:`, Organic Maps, OsmAnd, OpenStreetMap and Google Maps links, plus codes, coordinates) are read offline and never fetched. |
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
| **M2** — Android v0.1 | Kotlin + Compose + MapLibre Native + Ferrostar; offline region packs; GPS without Play Services; screen-off guidance; privacy charter and battery benchmark published | **In progress.**<br>**Passes on the CI emulator:** region download from a pack server, map, offline search, **on-device routing** (Valhalla over the pack's tiles, the default) including a **reroute** after a wrong turn, a simulated drive to arrival and a simulated walk, opening a `geo:` link from another app; 0 bytes sent while driving or rerouting, 0 idle frames, no wake locks or alarms after navigation.<br>**Built and unit-tested, not yet run on a phone:** the world map from the first start (OpenFreeMap outside downloaded regions), online search (Photon) and online routing where no region covers a route, all labelled and all off in Private mode; travel modes (Drive, Two-wheeler, Bike, Walk); the positioning layer (stationary deadband, heading arbiter, route snapping, tunnel dead reckoning) with the follow camera and honest puck states; places (place card, saved places, recents) and the other map-link and shared-text formats; points of interest with Orbit's own icons, hidden while navigating except fuel, charging and parking; first-run welcome, region suggestion and downloads in a foreground service (Wi-Fi only, storage check, resume, retries); category and along-route search; an accessibility pass (TalkBack labels and order, 48 dp targets, large text, AA contrast, reduce motion); About and licences; screen-off guidance; offline transit screen.<br>**Release test builds:** minified and signed for testers in CI (`org.orbitmaps.app.beta`); APK (arm64) 26.0 MB release, 42.0 MB debug; 0 trackers in CI's check.<br>**Packs** (`packs-latest`, 2026-11-28): Amsterdam 37 MB to download, 68 MB on the phone; Delhi NCR 55 MB / 126 MB (most of it routing tiles; timetables are a separate download).<br>**Not done:** published results from a real phone (the owner has started trying test builds on one), a re-run of the emulator tests since they switched to Private mode, the battery benchmark against Organic Maps, a city pack ≤ 50 MB on the phone, an Exodus scan and traffic capture per release |
| **M3** — offline public transport | Transit packs from open GTFS, on-device RAPTOR router, station UX | **In progress** — pack builder and router library exist; both published regions carry a timetable file (Amsterdam 1.3 MB from the Dutch national GTFS; Delhi NCR 33 kB, as the open feeds cover little there); the app's transit screen fetches it on request and plans journeys from it (built and unit-tested, not yet run on a device). No live times, walking along streets or station UX yet |
| **M4** — guidance core and search core | Speed-limit and lane inference, junction schematics; transliteration-aware, typo-tolerant search with a public benchmark | **In progress** — search core (with benchmark) is the app's search, with category and along-route search on top; guidance core runs in the app per route: estimated speed limits and junction schematics are drawn, its English phrasing is spoken (not yet seen or heard on a phone); lane inference waits for OSM lane counts from the router |
| **M5** — planet-scale packs, iOS | Planet pack builder with weekly deltas; iOS app; opt-in privacy-preserving traffic | **Planned** (iOS is later) |

Many-language support (UI and offline voices, including Indian languages) is
planned after the core navigation, UX, battery and privacy work; English comes
first. Details: [docs/roadmap.md](docs/roadmap.md).

## Getting started

Nothing here needs a local toolchain: the app is built by GitHub Actions, and
everything else runs in a cloud dev environment.

### 1. Install the Android test build

1. **On your phone**, open
   [orbit-arm64-v8a.apk](https://github.com/namanwtf/orbit/releases/download/android-test-latest/orbit-arm64-v8a.apk)
   (the **android-test-latest** pre-release, rebuilt on every push to
   `main`) and allow installs from your browser when Android asks.
   Almost every phone is `arm64-v8a`; `x86_64` is for emulators.
2. It is the minified build that will ship (`org.orbitmaps.app.beta`, version
   ending in `-test-signed`), signed with the public test key: every newer
   test build installs over the previous one and keeps the downloaded regions.
3. Or from the Actions tab: workflow **Android** → the latest successful run →
   artifact **orbit-release-test-apk** (or **orbit-debug-apk**, the debug build
   `org.orbitmaps.app.debug`, which installs next to it); unzip and install the
   APK for your phone's CPU (`adb install -r <apk>` works too). Details:
   [docs/releasing.md](docs/releasing.md).
4. The app opens on the world map (from OpenFreeMap, labelled **Online
   map**); search and directions work anywhere. The welcome card has the
   **Private mode** switch: on, nothing goes online and only downloaded
   regions are used. For offline use, open **Offline regions** and download a region (today
   Amsterdam, 37 MB to download and 68 MB on the phone, or Delhi NCR, 55 MB
   and 126 MB; most of it is routing tiles). With location allowed, the region you
   are in is listed first; a download over 50 MB on mobile data asks first
   (**Use mobile data** or **Wait for Wi-Fi**), and it keeps going in the
   background with one progress notification. Packs come from the `packs-latest` release, produced by
   the **Region packs** workflow (step 2). A region download includes its
   routing tiles, so routes inside it are computed on the phone (Settings →
   Routing: **On device first**, the default).

The app needs Android 8.0 or newer. The APK for arm64 is 26.0 MB as a
minified release build (42.0 MB as a debug build), as measured by CI on
2026-11-29. More in the [Android app's README](apps/android/README.md).

### CI artifacts

| Artifact | Workflow | What |
| --- | --- | --- |
| **orbit-release-test-apk** | **Android** ([`android.yml`](.github/workflows/android.yml)), job *signed release test APK* | The minified release APKs per ABI, signed for testers (`org.orbitmaps.app.beta`; the public test key, `-test-signed`, until the project key is in the repository secrets: newer builds install over older ones). Pushes to `main` (and the `milestone-1` development branch) also publish them to the **android-test-latest** pre-release: [orbit-arm64-v8a.apk](https://github.com/namanwtf/orbit/releases/download/android-test-latest/orbit-arm64-v8a.apk), with `README.txt` and `SHA256SUMS.txt` (kept 30 days). See [docs/releasing.md](docs/releasing.md) |
| **orbit-debug-apk** | **Android** ([`android.yml`](.github/workflows/android.yml)) | Debug APKs for arm64-v8a, armeabi-v7a and x86_64 (kept 30 days). The same run runs the unit tests, builds the minified release APKs and runs the tracker, permission and size check |
| **orbit-e2e-screenshots** | **Android e2e** ([`android-e2e.yml`](.github/workflows/android-e2e.yml)) | Screenshots from the emulator test: first start, offline regions, map in day and night, search, route options, turn card, arrival, and from the scenarios (place card from a `geo:` link, walking, after a reroute) |
| **orbit-e2e-report** | **Android e2e** | The emulator run's metrics (frames, wake locks, alarms, bytes sent), socket samples, the pack server's request log and logcat. The drive test and the three scenarios pass on the emulator (2026-11-29) |

### 2. Build region packs

Packs are built by the **Region packs** workflow
([`packs.yml`](.github/workflows/packs.yml)) and published as assets of the
`packs-latest` release, with `packs.json` as the manifest the apps read. It
runs weekly and by hand (Actions → *Region packs* → *Run workflow*, with
region ids such as `amsterdam tokyo`) once it is on the default branch; until
then it also runs, for the default regions (Delhi NCR and Amsterdam), on every
push to `main` or `milestone-1` that changes the workflow file, the pack scripts
(`infra/scripts`), a region profile or the transit builder. Each region has
its map tiles, search index, road features, routing tiles and timetable file,
plus gzip copies of the search index, road features and routing tiles that
the app downloads instead. The current `packs-latest` holds those two
regions:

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

## Changelog

What changed, newest first: [CHANGELOG.md](CHANGELOG.md).

## Contributing

Bug reports, data issues, transit feed requests and pull requests are welcome.
Start with [CONTRIBUTING.md](CONTRIBUTING.md); everyone taking part follows the
[Code of Conduct](CODE_OF_CONDUCT.md). Report security problems privately as
described in [SECURITY.md](SECURITY.md).

## Licence

Orbit's code is licensed under the [Apache License 2.0](LICENSE). Data has its
own licences, listed above.
