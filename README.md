<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/brand/orbit-logo-on-dark.svg">
    <img src="docs/brand/orbit-logo-on-light.svg" alt="Orbit: a blue orbit ring around a white dot, and the word Orbit" width="272">
  </picture>
</p>

<h3 align="center">Maps that stay on your phone.</h3>

<p align="center">
  Worldwide offline maps and turn-by-turn navigation for Android.<br>
  Private by design, open source, built to go easy on the battery.
</p>

<p align="center">
  <a href="LICENSE"><img alt="Licence: Apache-2.0" src="https://img.shields.io/badge/licence-Apache--2.0-blue"></a>
  <a href="https://github.com/namanwtf/orbit/actions/workflows/android.yml"><img alt="Android build status" src="https://github.com/namanwtf/orbit/actions/workflows/android.yml/badge.svg"></a>
  <a href="https://github.com/namanwtf/orbit/actions/workflows/android-e2e.yml"><img alt="Android end-to-end emulator test status" src="https://github.com/namanwtf/orbit/actions/workflows/android-e2e.yml/badge.svg"></a>
  <img alt="Android first, iOS later" src="https://img.shields.io/badge/platform-Android%20first-3DDC84">
  <img alt="0 trackers, no accounts, no ads" src="https://img.shields.io/badge/trackers-0-success">
</p>

<p align="center">
  <a href="https://github.com/namanwtf/orbit/releases/latest"><img alt="Download Orbit for Android (latest release)" src="https://img.shields.io/badge/Download-Orbit%20for%20Android-2563EB?style=for-the-badge&logo=android&logoColor=white"></a>
</p>

Orbit is a maps and navigation app for the whole world that does its work on
your phone. The map, place search and turn-by-turn directions run **offline**
from region packs you download, on open data only (OpenStreetMap and open
timetables). Until you download a region, the map, search and directions still
work anywhere on Earth from open, self-hostable servers, and one switch,
**Private mode**, turns every online feature off. There are no accounts, no
ads, no trackers and no Google Play Services, and every network call the app
can make is listed in a public [privacy charter](docs/privacy-charter.md).
Navigation is the part Orbit is built around: lane-level guidance, junction
views, direction signs, speed limits and alerts, highway mode and a route
overview, as far as open data allows.

> **Orbit 1.0.0 is released.** Install it from the
> [latest release](https://github.com/namanwtf/orbit/releases/latest). It is
> early and still improving; the parts that run on a phone, on the CI emulator
> or only in unit tests are marked throughout this page.

## Download Orbit for Android

1. On your phone, open the
   [latest release](https://github.com/namanwtf/orbit/releases/latest) and
   download **orbit-&lt;version&gt;-arm64-v8a.apk**. Almost every phone is
   `arm64-v8a`; `x86_64` is for emulators, `armeabi-v7a` for old 32-bit phones.
2. Android asks once to **allow installs from your browser** (Settings → Install
   unknown apps). Then open the file and install. Orbit needs Android 8.0 or
   newer.
3. This is the official release (`org.orbitmaps.app`), signed with the project's
   release key. It opens on the world map, **Private mode** is one switch on the
   welcome card, and **Offline regions** lists what you can download. (Testers
   who want the development builds can instead use the rolling
   **android-test-latest** pre-release, `org.orbitmaps.app.beta`; see
   [docs/releasing.md](docs/releasing.md).)
4. **Updates:** the app can check once a day for a newer version and install it
   from inside the app (Settings › **Updates**) — the official build from the
   project's official releases, a test build from the test pre-release. The daily
   check is off until you turn it on (**Check now** works any time), it is off in
   Private mode, and it only ever fetches from the project's GitHub releases;
   debug builds have no update check at all.

`SHA256SUMS.txt` sits next to the APKs. More about builds, signing and the
release checklist: [docs/releasing.md](docs/releasing.md).

## Screenshots

Three kinds of image appear on this page, and each caption says which it is: a
**phone** screenshot (a real device), an **emulator** screenshot (taken by the
CI end-to-end test on Android 14 without Google Play Services; drives are
simulated) and a **desktop preview** (Orbit's map style or lane geometry
rendered on a computer, not a phone). Orbit's own map style is shown with
data from OpenStreetMap contributors.

<table>
  <tr>
    <td align="center" valign="bottom"><img src="docs/screenshots/phone/shenzhen-night.jpg" width="200" alt="Night map of central Shenzhen with Chinese and English labels, points of interest, a search bar and map buttons"><br><sub><b>World map outside downloaded regions</b><br>Shenzhen, night theme<br><i>phone</i></sub></td>
    <td align="center" valign="bottom"><img src="docs/screenshots/android/map-day.jpg" width="200" alt="Day map of central Amsterdam with category chips for fuel, charging and parking"><br><sub><b>Map, day theme</b><br>Amsterdam, category chips<br><i>emulator</i></sub></td>
    <td align="center" valign="bottom"><img src="docs/screenshots/android/route-options.jpg" width="200" alt="Route options for Drive, Two-wheeler, Bike and Walk with three routes and their times"><br><sub><b>Route options</b><br>four travel modes, computed on the phone<br><i>emulator</i></sub></td>
    <td align="center" valign="bottom"><img src="docs/screenshots/android/navigating-night.jpg" width="200" alt="Night navigation with a turn card, speed limit sign, trip rail and the pearl-white navigation car on the route"><br><sub><b>Navigating, night</b><br>turn card, limit sign, new car<br><i>emulator, simulated drive</i></sub></td>
  </tr>
</table>

<table>
  <tr>
    <td align="center" valign="bottom"><img src="docs/screenshots/android/navigating-day.jpg" width="150" alt="Navigation on a dark map with a turn card, speed limit and the pearl-white car following the route"><br><sub>Navigating, dark map, new car<br><i>emulator, simulated drive</i></sub></td>
    <td align="center" valign="bottom"><img src="docs/screenshots/android/rerouted.jpg" width="150" alt="Day navigation over 3D buildings after a reroute, with red screen edges while over the limit and the pearl-white car on the route"><br><sub>After an on-device reroute, over-speed glow<br><i>emulator</i></sub></td>
    <td align="center" valign="bottom"><img src="docs/screenshots/android/walking.jpg" width="150" alt="Walking navigation with a turn card and a junction view"><br><sub>Walking, with a junction view<br><i>emulator</i></sub></td>
    <td align="center" valign="bottom"><img src="docs/screenshots/android/arrived.jpg" width="150" alt="Arrival sheet with distance, time, average speed and parking near the destination"><br><sub>Arrival, parking nearby<br><i>emulator</i></sub></td>
    <td align="center" valign="bottom"><img src="docs/screenshots/android/search.jpg" width="150" alt="Offline search for Vondel listing Vondelpark first, with distances"><br><sub>Offline search, typed as "Vondelp"<br><i>emulator</i></sub></td>
    <td align="center" valign="bottom"><img src="docs/screenshots/android/offline-regions.jpg" width="150" alt="Offline regions screen with the region you are in suggested first"><br><sub>Offline regions, "Near you" first<br><i>emulator</i></sub></td>
  </tr>
</table>

**Desktop previews** (not phone screenshots): Orbit's map style with 3D
buildings, and the lane view's geometry drawn by a small test renderer (the
second one is a synthetic expressway exit, not a real road). The lane view and
direction signs are not yet seen on a phone or emulator.

<table>
  <tr>
    <td align="center" valign="bottom"><img src="docs/screenshots/preview/buildings-day.jpg" width="170" alt="Tilted day map of Amsterdam with pale 3D buildings and many point-of-interest icons"><br><sub>3D buildings, day<br><i>desktop preview</i></sub></td>
    <td align="center" valign="bottom"><img src="docs/screenshots/preview/buildings-night.jpg" width="170" alt="Tilted night map of Amsterdam with dark 3D buildings and glowing icons"><br><sub>3D buildings, night<br><i>desktop preview</i></sub></td>
    <td align="center" valign="bottom"><img src="docs/screenshots/preview/buildings-nav-night.jpg" width="170" alt="Navigation camera at 60 degrees tilt over dark 3D buildings with the route line"><br><sub>Navigation tilt, route on top<br><i>desktop preview</i></sub></td>
    <td align="center" valign="bottom"><img src="docs/screenshots/preview/lane-view-fork.jpg" width="170" alt="Lane view at a motorway fork: five lanes, the route lanes in blue, road arrows and a blue direction sign"><br><sub>Lane view at a fork, Amsterdam<br><i>geometry preview</i></sub></td>
    <td align="center" valign="bottom"><img src="docs/screenshots/preview/lane-view-expressway-exit.jpg" width="170" alt="Lane view at an expressway exit with a green direction sign showing Chinese place names"><br><sub>Green sign, Chinese names (synthetic)<br><i>geometry preview</i></sub></td>
  </tr>
</table>

**Navigation car.** The car on the navigation screens is Orbit's own pearl-white
sedan with a glowing tail-light bar, drawn in 13 tilt steps (0 to 60 degrees) so
it sits on the road as the camera tilts. This strip shows the sprites on a mock
road; it is a preview image, not a phone or emulator screenshot.

<p align="center"><img src="docs/screenshots/car-sprites.jpg" width="520" alt="The 13 sprites of Orbit's pearl-white sedan seen from above at camera tilts from 0 to 60 degrees, on a mock road, on a light and on a dark background"><br><sub>Navigation car sprites, 0 to 60 degrees<br><i>sprite preview on a mock road</i></sub></p>

The earlier web prototype's screenshots are [further down](#web-prototype).

## Why Orbit

Orbit takes ideas from the open maps that came first and from the navigation
apps people love, and is honest about where it stands. Facts about the other
apps are from their source code and documentation, November 2026
([docs/competitor-architecture.md](docs/competitor-architecture.md),
[docs/strategy.md](docs/strategy.md)).

| | Organic Maps / CoMaps | OsmAnd | Waypoint | Google / Amap (the guidance bar) | **Orbit** |
| --- | --- | --- | --- | --- | --- |
| Maturity | Years of daily use | Years of daily use | Released app | Mature, closed | **Early test build** |
| Source | Apache-2.0 | GPL-3.0 | GPL-3.0 | Closed | Apache-2.0 |
| Offline maps and routing | Yes, own map format | Yes, own map format | No, online only | Limited (Google: driving only, maps expire) | Yes, open formats (PMTiles, Valhalla tiles) |
| World map on first start | In the app | Mini map in the app | Online map | Online | Online map, plus a 14 MB world base in the app (unit-tested, to be verified on a phone) |
| Privacy | No trackers (CoMaps) | No trackers on F-Droid | Position goes to several online services | Heavy data collection | Public charter, 0 trackers in CI, **Private mode** switch, every call listed |
| Guidance depth | Speed limits, cameras; no junction views | Optional lanes, speed alerts | No lanes | Lane-level, 3D junctions, signal countdowns | Lanes, lane view, junction view, direction signs, highway mode, average-speed zones (mostly not yet seen on a phone) |
| Live traffic | No | No | No | Yes | **No** (no open data) |
| Battery evidence | "Light", no published measurement | Own docs: about 12 %/h navigating, screen on | Not stated | Not stated | Method and CI idle-frame check published, **no benchmark yet** |

What Orbit adds, concretely: Amap-style guidance that works offline and in
Private mode; an offline search that copes with typos and local scripts; a
reproducible [battery benchmark method](docs/battery-benchmark.md) that will be
published per release; and a charter with checks in CI instead of promises.
What is **not** proven yet: a real-phone battery result, a full trip on a
phone, TalkBack on a device, and a release with an Exodus report and a traffic
capture. Waypoint and OsmAnd are GPL: they were studied for ideas only, and no
code, style or assets were copied. Organic Maps' and CoMaps' map files are not
used.

## Features

How sure are we? Each row says where the feature has been seen working:

- **phone**: tried on a real phone by the project owner. So far this is the
  online world map, its night theme, the search bar, map buttons and the route
  sheet opening (the Shenzhen screenshot above); no other phone results are
  published yet.
- **emulator**: passes the CI emulator test (Android 14, no Play Services,
  Amsterdam region pack, simulated GPS).
- **unit tests**: built and unit-tested (about 740 JVM tests in the app and
  about 100 more in the three shared libraries), not yet seen on a phone or
  emulator.

### Map and world

| Feature | Status |
| --- | --- |
| **World map from the first start** from [OpenFreeMap](https://openfreemap.org), labelled *Online map*; day, night and automatic themes; labels in the local script | phone |
| **Bundled world base** (14 MB: world map to zoom 7, 12,000 places, region borders) so the map is never blank offline or in Private mode | unit tests |
| **Stacked sources**: downloaded regions, the online map and the world base drawn together, switching in place | unit tests |
| **3D buildings** from zoom 15 (Settings → Map; flat in battery saver), **points of interest** with Orbit's own icons | emulator |
| Driving side, km/h or mph, sign styles and clock format follow the country and device | unit tests |

### Offline regions, worldwide

| Feature | Status |
| --- | --- |
| **Offline regions** screen: search with accents ignored, *Near you* first, continents and countries, **Update all**, "Zwolle is in Overijssel" town search | emulator (download), rest unit tests |
| Region packs: map, search index, road features, routing tiles, optional timetables; sizes and SHA-256 in a public manifest, gzip where it saves bytes, resumable | emulator |
| Background downloads with one progress notification, a storage check, Wi-Fi-only for downloads over 50 MB | unit tests |
| **"Download this region?"** banner and **"Download N regions on this route"** | unit tests |

See [Worldwide coverage](#worldwide-coverage) for what is published today.

### Search and places

| Feature | Status |
| --- | --- |
| **Offline search** (`search-core`): typo-tolerant, abbreviations, name variants; 95.3 % top-3 on the public query set, keystroke p95 under 4 ms | emulator |
| Input in Latin, Devanagari, Cyrillic, Greek or CJK finds names in the local script | unit tests |
| **World search** with nothing downloaded: countries, states, cities from the bundled index | unit tests |
| **Category chips** (fuel, charging, parking, food, toilets, ATM, pharmacy, hospital, supermarket) and **search along the route** ranked by detour | unit tests |
| Online search from [Photon](https://github.com/komoot/photon), marked *Online*, never in Private mode | unit tests |
| Home, Work, starred places and recents in one file on the phone; `geo:` links from other apps | emulator (`geo:`), rest unit tests |
| Links from Organic Maps, OsmAnd, OpenStreetMap and Google Maps, plus codes and coordinates, read offline and never fetched | unit tests |

### Navigation and guidance

| Feature | Status |
| --- | --- |
| **Routing on the phone** (Valhalla over the pack's tiles), including reroutes; a simulated drive to arrival | emulator |
| **Turn card** with lanes, distance, road name, **trip rail**, compass ring, 3D car, day and night | emulator |
| **Lane view**: the tilted map draws the road lane by lane near a junction, route lanes in colour, arrows painted on them, from open lane data only | unit tests, desktop preview |
| **Direction signs** on the map at exits and forks in the country's sign colours (green in China, the US, India and Japan, blue on Dutch and German motorways); Chinese names drawn offline | unit tests, desktop preview |
| **Junction view** at forks, exits and roundabouts (the branch not taken is placed by rule and drawn fainter) | unit tests |
| **Highway mode**: next service area and toll gate, a list of all ahead, spoken **Remind me** (no toll prices: no open data) | unit tests |
| **Route overview** with the driven part in grey, arrows, time, distance, arrival, traffic lights and toll gates ahead | unit tests |
| **Speed limits**: posted or inferred (lighter "estimated" sign), sign style by country; **speed warning** above the limit (red speed, edge glow and one tone over posted limits) | emulator (limit, red speed), glow and tone unit tests |
| **Speed cameras** with countdown and **average-speed zones** with live average and distance left (needs rebuilt packs; coverage in OpenStreetMap is unknown) | unit tests |
| **Spoken guidance** through Android's text-to-speech, English first; screen-off guidance with one notification | unit tests |
| Positioning from GPS only: held still at a stop, heading from course, route or compass, snapped to the route, estimated through short gaps | unit tests |

### Travel modes, transit, accessibility and updates

| Feature | Status |
| --- | --- |
| **Drive, Two-wheeler, Bike, Walk**, each with its own route options, colour, puck, camera, alerts and frame cap | emulator (drive, walk), rest unit tests |
| **Public transport**: journeys planned offline from a region's timetable file (RAPTOR). Timetable files exist for Amsterdam, Tokyo, São Paulo and Delhi NCR; no live times | unit tests |
| **Accessibility**: TalkBack labels and order, 48 dp targets, large text to 200 %, AA contrast checked in tests, reduce motion | unit tests |
| **In-app updates** for release builds (official and test), off in Private mode | unit tests |
| **About and licences** screen listing every open-source component and data source | unit tests |

## Worldwide coverage

Orbit is not tied to one market. The map, search and directions work anywhere
on Earth from the first start (online, outside Private mode); offline, a region
is a download of its map, search index, road features and routing tiles. The
region **catalogue** is built from Geofabrik's extract index, so every country
is one region and big countries are split into states, provinces or zones. It
is being built and published continent by continent.

**Published today** (`packs.json` of 2026-11-29 12:38 UTC, 154 regions to
choose from, median 73 MB; 15.5 GB to download and 28.0 GB on a phone if you
installed all of them):

| Area | Regions | Download per region |
| --- | --- | --- |
| **China**: 31 provinces, plus a Shenzhen city pack | 32 | 22–302 MB |
| **Hong Kong** and **Macao** (left-hand traffic) | 2 | 34 MB and 3 MB |
| **India**: Central (4 states), Northern (8), Eastern (4), Western (4) and Southern (8) zones split into states and territories, the North-Eastern Zone whole, plus a Delhi NCR city pack | 30 | 0.2–331 MB; North-Eastern Zone 154 MB; Delhi NCR 49 MB |
| **Japan**: Kantō (7 prefectures) and Chubu (9) split into prefectures, six other regions whole, plus a Tokyo city pack | 23 | 24–337 MB; Tokyo city 94 MB |
| **Brazil**: Nordeste (9 states), Sudeste (4) and Sul (3) split into states, Centro-Oeste and Norte whole, plus a São Paulo city pack | 19 | 25–434 MB; São Paulo city 82 MB |
| **Netherlands**: 12 provinces, plus an Amsterdam city pack | 13 | 24–118 MB; Amsterdam 30 MB |
| **Mexico**: 31 states and the capital, plus a Mexico City city pack | 33 | 11–99 MB |
| **Kenya**: the country, plus a Nairobi city pack | 2 | 299 MB; Nairobi 20 MB |

Download sizes are the map, the gzip copies of search, road features and
routing tiles, from the manifest; timetables are a separate, small download.
The ten regions that were re-cut (the Netherlands, Mexico, Brazil's Nordeste,
Sudeste and Sul, India's Central, Northern, Eastern, Western and Southern
Zones, and Japan's Kantō and Chubu) stay in the manifest marked as replaced by
their parts, so an older download is offered the new pieces. The Japanese
prefecture borders come from OpenStreetMap itself and are kept in the
repository (`infra/regions/borders/`).
**Still too big:** two regions are over 400 MB: the states of São Paulo
(434 MB) and Minas Gerais (426 MB). They are single states, so state borders
cannot split them further.

**The plan:** every country through the world catalogue (about 530 regions, an
estimate), run continent by continent: Africa, South America, Central America,
Oceania, Europe, North America and the rest of Asia. The pack builder runs on
GitHub Actions and needs no server of Orbit's own. Anyone can build a pack for
a place Orbit does not publish yet ([below](#region-packs)).

Outside downloaded regions the online fallbacks apply (map, search and routes,
all labelled, none of them in Private mode), so a trip across a border works
as soon as you are online.

## Privacy at a glance

[Binding commitments](docs/privacy-charter.md), checked in CI where they can
be: **0 trackers** and a permission list enforced on every build, no accounts,
no ads or affiliate links, offline never paywalled, location stays on the
device, Private mode, every server address a setting. The commitment to Private
mode changed on 2026-11-29 (the online map is on by default); the change is
open for comment in [issue #3](https://github.com/namanwtf/orbit/issues/3).

| Network call | Host (a setting) | With Private mode on |
| --- | --- | --- |
| Online map tiles outside downloaded regions | `tiles.openfreemap.org` | Never |
| Online search while typing outside regions | `photon.komoot.io` (query, rounded map centre) | Never |
| Online route where no region covers the trip | `valhalla1.openstreetmap.de` (start, destination, mode) | Never |
| Region list and pack downloads | `github.com` release assets | Only when you open Offline regions or start a download |
| Update check (only if you turn it on, or tap Check now) and download (release builds) | `github.com` release assets (official: latest release; test: `android-test-latest`) | Never |
| Weekly map update check (only if you turn it on) | `github.com` release assets (`packs.json`) | Never |
| Label glyphs for scripts the app does not bundle | none by default | Never |

Inside a downloaded region the map, search and routing use no network at all
(search goes online only when you tap **Search online**), and nothing is sent
while you navigate offline; the emulator test checks sockets and bytes sent.
Still to come for every release: an Exodus report and a published traffic
capture.

## Battery at a glance

The rule is to **render only when the picture changes**. A CI check counts map
and UI frames while the app idles, and an emulator test checks that no wake
locks or alarms are left after navigation. There is **no published
battery benchmark yet**; the [method](docs/battery-benchmark.md) compares Orbit
with Organic Maps on the same phone. What the code does today
([details](docs/battery.md)):

| | |
| --- | --- |
| Map frames | Nothing redraws while the map is idle or stopped at a red light; the camera eases once per GPS fix |
| Frame caps | Navigating 30 fps by car or two-wheeler, 20 by bike, 15 on foot, 60 browsing; 20, 15, 10 and 30 in battery saver |
| GPS | Only the GPS provider, never the network location. 1 s navigating (2 s on foot), 5 s browsing, 10 s in battery saver, off in the background |
| 3D buildings | One switch (Settings → Map); flat footprints in battery saver |
| Panels | The frosted blur is skipped below Android 12, in battery saver and while driving |

CI measures the map's idle frames on an emulator (limit: at most 2 map frames
in 10 s with nothing happening); the workflow badge above shows the current state.

## Accessibility at a glance

TalkBack labels, roles and reading order, polite announcements while driving,
48 dp touch targets, large text up to 200 %, WCAG AA contrast checked in
tests, reduce motion (no pulsing, steady edge glow). It has not been tried with
TalkBack on a device yet; known gaps are in
[docs/accessibility.md](docs/accessibility.md).

## Architecture

![Open data goes through the pack builder, is published as region packs on GitHub Releases and downloaded by the Android app, which also bundles a world base; online fallbacks sit outside Private mode.](docs/brand/architecture.svg)

- **Apps:** [`apps/android`](apps/android) is the product. [`apps/web`](apps/web)
  is the playground where UI and guidance ideas are tried first.
- **Shared Kotlin libraries** in [`packages/`](packages), compiled into the app
  from source: `search-core`, `guidance-core`, `transit-core`.
- **Pack builder** in [`infra/`](infra): region profiles, the world catalogue,
  PMTiles, Valhalla, search, road features and timetable scripts, run by the
  *Region packs* workflow and published as release assets with a manifest.
- **No Orbit server.** Every address the app uses is a setting, and every
  service is open source or a plain static file host.

How the pieces fit: [docs/architecture.md](docs/architecture.md).

**Tech stack:** Kotlin, Jetpack Compose, [MapLibre Native](https://maplibre.org),
[Ferrostar](https://github.com/stadiamaps/ferrostar) for guidance, on-device
[Valhalla](https://github.com/valhalla/valhalla) through valhalla-mobile,
PMTiles map packs built with Planetiler, OpenMapTiles schema. The web
prototype uses Vite, React, TypeScript and MapLibre GL JS.

### Repository layout

| Path | What |
| --- | --- |
| [`apps/android`](apps/android) | The Android app: Kotlin, Jetpack Compose, MapLibre Native, Ferrostar |
| [`apps/web`](apps/web) | Web prototype and playground: Vite, React, TypeScript, MapLibre GL JS |
| [`packages/transit-core`](packages/transit-core) | Offline transit packs and a RAPTOR journey planner |
| [`packages/search-core`](packages/search-core) | Offline place search with transliteration and typo tolerance, plus a public query benchmark |
| [`packages/guidance-core`](packages/guidance-core) | Per-country speed limits, lane inference, junction schematics, sign colours, English phrasing |
| [`infra`](infra) | Pack builder and dev services: region profiles, world catalogue, scripts, Docker Compose |
| [`docs`](docs) | Strategy, roadmap, architecture, privacy charter, battery, data sources, [brand](docs/brand/README.md) |
| [`.github`](.github) | CI workflows, issue and pull request templates |

## Build and test

Nothing needs a local toolchain: GitHub Actions builds the app, and a cloud dev
environment (Codespaces) runs everything else. To build yourself:

```bash
cd apps/android && ./gradlew testDebugUnitTest assembleDebug assembleRelease   # JDK 21, Android SDK + NDK
cd apps/web && npm ci && npm run lint && npm run typecheck && npm test && npm run build
cd packages/search-core && ./gradlew test         # likewise guidance-core and transit-core
```

Checks and the matching workflows per area are in
[CONTRIBUTING.md](CONTRIBUTING.md#tests-per-area). CI artifacts:

| Artifact | Workflow | What |
| --- | --- | --- |
| **orbit-release-test-apk** | [Android](.github/workflows/android.yml) | Minified release APKs signed for testers; pushes to `main` also publish them to **android-test-latest**. arm64 is 39.3 MB, under the 45 MB budget |
| **orbit-debug-apk** | Android | Debug APKs; the same run does the unit tests and the tracker, permission and size check |
| **orbit-e2e-screenshots**, **orbit-e2e-report** | [Android e2e](.github/workflows/android-e2e.yml) | Screenshots, frame counts, wake locks, alarms, sockets and bytes sent from the emulator run |

### Testing regions

Two regions are used as reference tests because they differ in every way that
matters to navigation, not because they are the product. **Amsterdam**
(right-hand traffic, dense data, a national timetable, blue motorway signs) and
**Delhi NCR** (left-hand traffic, sparse lane data, thin open transit feeds).
Hong Kong and Macao add left-hand traffic next to right-hand China, and
Shenzhen is where the owner tries the app on a phone.

### Region packs

Packs are built by the **Region packs** workflow
([`packs.yml`](.github/workflows/packs.yml)) weekly or by hand
(Actions → *Region packs* → *Run workflow*) and published to the `packs-latest`
release, with the manifest at
[`packs.json`](https://github.com/namanwtf/orbit/releases/download/packs-latest/packs.json).
The input is a scope: region ids (`amsterdam tokyo`) or a catalogue scope such
as `catalog:asia/china`. To build one by hand:

```bash
./infra/scripts/package-region.sh amsterdam      # output in infra/data/packs/
```

A new city is one profile in `infra/regions/<id>.env`; the whole catalogue is
derived from Geofabrik's index. See [infra/README.md](infra/README.md).

### Web prototype

Milestone 1 and still the playground for ideas that later move into the app.
It runs in a Codespace (`docker compose -f infra/docker-compose.yml up`, then
port 5173), or on its own with `cd apps/web && npm ci && npm run dev`; URL
switches are in [apps/web/README.md](apps/web/README.md). Screenshots of the
web build, Delhi NCR test region:

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/nav-lanes-uer2.jpg" width="210" alt="Web prototype: navigation with a turn card, lane strip, speed and posted limit"><br><sub>Turn card, lanes, speed limit</sub></td>
    <td align="center"><img src="docs/screenshots/route-preview.jpg" width="210" alt="Web prototype: route preview with route colours by road speed"><br><sub>Route preview</sub></td>
    <td align="center"><img src="docs/screenshots/search.jpg" width="210" alt="Web prototype: place search with instant suggestions"><br><sub>Place search</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/nav-dnd-flyway.jpg" width="210" alt="Web prototype: navigation on a flyover"><br><sub>Flyover / road-below switch</sub></td>
    <td align="center"><img src="docs/screenshots/nav-day.jpg" width="210" alt="Web prototype: navigation in the day theme"><br><sub>Day theme</sub></td>
    <td align="center"><img src="docs/screenshots/nav-satellites.jpg" width="210" alt="Web prototype: satellite panel listing GNSS constellations"><br><sub>Satellite panel</sub></td>
  </tr>
</table>

## Status and roadmap

Android is first, English first, iOS later. Details and exit criteria:
[docs/roadmap.md](docs/roadmap.md).

| Milestone | Scope | State |
| --- | --- | --- |
| **M1** web prototype | Navigation HUD, simulated drives, region profiles, transit through MOTIS, battery-disciplined rendering | **Done** |
| **M2** Android v0.1 | Offline packs, on-device routing, search, navigation, positioning, Private mode, accessibility, signed test builds, privacy charter, battery method | **In progress.** The emulator drive and three scenarios (map link, walk, reroute) passed on 2026-11-29 with 0 bytes sent while driving and the idle-frame check within its limit (the check briefly failed after the route overview change and was fixed the same day). **Not done:** results from a real phone, the battery benchmark against Organic Maps, a city pack of 50 MB or less on the phone, an Exodus scan and traffic capture per release, a signed project release |
| **M3** offline transit | Timetable packs from open GTFS, on-device router, station UX | **In progress**: pack builder, router and offline transit screen exist (unit-tested); no live times, walking along streets or station UX |
| **M4** guidance and search cores | Speed-limit and lane inference, junction schematics, lane view, signs, typo-tolerant search with a public benchmark | **In progress**: search and guidance cores run in the app; most guidance visuals and the voice are not yet seen or heard on a phone |
| **M5** planet scale, iOS | Whole-world packs with weekly deltas, iOS, opt-in privacy-preserving traffic | **Planned**; the catalogue is being published continent by continent |

Many UI languages and offline voices (including Indian languages) come after
the core navigation, battery and privacy work.

### What Orbit will not do

- No accounts, ads, affiliate links, sponsored results, analytics or tracking
  SDKs, and no Google Play Services.
- No paywall on offline maps, search or navigation.
- No live traffic, toll prices or live charger status: there is no open data
  for them, and Orbit does not invent numbers. Opt-in, privacy-preserving
  traffic is a later milestone.
- No copying from closed or GPL apps, and no use of another app's name, logo,
  screenshots or map data.

## Data, licences and attribution

Map data © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright),
available under the [ODbL](https://opendatacommons.org/licenses/odbl/). The tile
schema is © [OpenMapTiles](https://openmaptiles.org/). Region packs are
derivative databases of OpenStreetMap, distributed under the ODbL, and the
scripts that build them are in this repository. Orbit uses only open data and
open-source components, including:

- [OpenStreetMap](https://www.openstreetmap.org) extracts from
  [Geofabrik](https://download.geofabrik.de) and
  [openstreetmap.fr](https://download.openstreetmap.fr), and
  [Natural Earth](https://www.naturalearthdata.com) (public domain) for the
  world base;
- [OpenFreeMap](https://openfreemap.org) tiles, [Photon](https://github.com/komoot/photon)
  search and the FOSSGIS Valhalla server as the optional online fallbacks;
- [MapLibre](https://maplibre.org), [Ferrostar](https://github.com/stadiamaps/ferrostar),
  [Valhalla](https://github.com/valhalla/valhalla), Planetiler and Noto Sans
  (SIL OFL);
- open GTFS feeds from their publishers, credited in the app.

The full list with licences and obligations, and how international boundaries
are handled, is in [docs/data-sources.md](docs/data-sources.md); the app's
**About** screen shows it too.

## Contributing

Bug reports, data issues, transit feed requests, region profiles and pull
requests are welcome. Start with [CONTRIBUTING.md](CONTRIBUTING.md); everyone
taking part follows the [Code of Conduct](CODE_OF_CONDUCT.md). Report security
problems privately as described in [SECURITY.md](SECURITY.md). What changed,
newest first: [CHANGELOG.md](CHANGELOG.md). Documentation index:
[docs/README.md](docs/README.md). Name, logo and colours:
[docs/brand](docs/brand/README.md).

## Licence

Orbit's code is licensed under the [Apache License 2.0](LICENSE). Data has its
own licences, listed above.
