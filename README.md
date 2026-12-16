<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/brand/orbit-logo-on-dark.svg">
    <img src="docs/brand/orbit-logo-on-light.svg" alt="Orbit: a blue orbit ring around a white dot, and the word Orbit" width="272">
  </picture>
</p>

<h3 align="center">Maps that stay on your phone.</h3>

<p align="center">
  Worldwide offline maps and turn-by-turn navigation, on your phone.<br>
  Private by design, open source, built to go easy on the battery.
</p>

<p align="center">
  <a href="LICENSE"><img alt="Licence: Apache-2.0" src="https://img.shields.io/badge/licence-Apache--2.0-blue"></a>
  <a href="https://github.com/namanwtf/orbit/actions/workflows/android.yml"><img alt="Android build status" src="https://github.com/namanwtf/orbit/actions/workflows/android.yml/badge.svg"></a>
  <a href="https://github.com/namanwtf/orbit/actions/workflows/android-e2e.yml"><img alt="Android end-to-end emulator test status" src="https://github.com/namanwtf/orbit/actions/workflows/android-e2e.yml/badge.svg"></a>
  <img alt="Android now, iOS planned" src="https://img.shields.io/badge/platform-Android%20now%20%C2%B7%20iOS%20planned-3DDC84">
  <img alt="0 trackers, no accounts, no ads" src="https://img.shields.io/badge/trackers-0-success">
</p>

<p align="center">
  <a href="https://github.com/namanwtf/orbit/releases/latest"><img alt="Download Orbit for Android (latest release)" src="https://img.shields.io/badge/Download-Orbit%20for%20Android-2563EB?style=for-the-badge&logo=android&logoColor=white"></a>
</p>

Orbit is a maps and navigation app for the whole world that does its work on
your phone. Download a region once and the map, search and turn-by-turn directions
run offline from open data (OpenStreetMap and open timetables). Everywhere else
a world map built into the app shows the way, with a one-tap download for the
region, and Orbit stays offline unless you tap something that says it goes
online (**Search online**, **Get this route online**) or turn on the online map,
search or routes in Settings. There are no accounts, ads, trackers or Google
Play Services, and one switch, **Private mode**, turns every online feature off.

> **Install it from the [latest release](https://github.com/namanwtf/orbit/releases/latest).**
> Orbit runs on Android today; an iPhone app is planned.
> Orbit is still young and improving with every release. This page marks which
> features have been seen on a phone, on the CI emulator or only in unit tests,
> so you know how far to trust each one.

## What it does

**Navigation**

- Turn-by-turn directions computed on the phone, with spoken guidance and
  automatic rerouting; screen-off guidance, a turn-card notification and a
  floating mini-map (picture-in-picture) when you leave the app mid-trip.
- Lane guidance, junction views, direction signs in the country's colours,
  speed limits with an over-speed warning, speed cameras and average-speed
  zones, as far as OpenStreetMap has the data.
- Highway mode (next service area, toll gate, fuel and charging ahead) and a
  route overview with arrival time, traffic lights and toll gates.
- Routes with up to seven stops, an "Optimise order" button, and "Add as stop"
  from search along the route.
- Drive, two-wheeler, bike and walk modes, each with its own options. Walking
  routes mark steps and footbridges and have an "Avoid steps" option; routes
  can avoid ferries and unpaved roads or prefer easy, well-lit ways.
- Public transport journeys from open timetables where a feed exists, with
  metro gates (no live times).
- Free drive: press Drive with no destination and get the car, the road
  you are on, speed, limit, cameras and the next fuel or charging stop.
- Automatic day and night themes, a satellite (GPS) panel, and Android Auto.
- Eighteen built-in map styles to pick from in Settings: six worlds that change
  the map's whole feel (parchment and ink, a neon grid, green phosphor, cartoon
  outlines, pixel tiles, asphalt with lane paint) and twelve colour looks (Ink,
  Paper, Blueprint, High Contrast and more), each previewed in a gallery; the
  route keeps its own colours in every style.

**Search and places**

- Offline search across all downloaded regions at once, nearest first. It
  forgives typos, understands street addresses, plus codes and coordinates, and
  finds names in the local script.
- Category chips (fuel, charging, parking, food, pharmacy, ATM, police and
  more) with an "Open now" filter; place cards with Call, Website, opening
  hours and plus code.
- Opens map links shared from other apps: `geo:` links, coordinates, plus
  codes and Google Maps links (full, API and short links). Short links need one
  request to see where they point, so Orbit asks first and never does it in
  Private mode.
- Saved places in named, coloured lists with notes, Home and Work, back up to
  GeoJSON or GPX, and import from a Google Takeout export.
- Where I parked, Share ETA, an emergency card that works with no signal (from
  the More menu, or the red Emergency button on the drive screen without
  ending the trip), and "Report a problem" on a place, sent as an anonymous
  OpenStreetMap note.
- GPX tracks (record, import, export) and a trip diary with fuel cost and CSV
  export.

**Offline regions**

- Download only what you need: map, search index, road features and routing
  tiles, with optional timetables and terrain (hillshade and contour lines).
- Offline routes that cross between up to three downloaded regions.
- Keep maps on the phone or an SD card; background, resumable downloads;
  optional weekly check that tells you when a region has an update.
- A small world base is built into the app, so the map is never blank.

**Driving extras**

- Home-screen widget, an "Orbit Drive" quick-settings tile and launcher
  shortcuts (Drive, Home, Work, Search).
- Landmarks in directions ("turn left after the bank"), break reminders and a
  trip cost estimate.

**Privacy and battery**

- No accounts, ads, trackers or Play Services; Private mode; location stays on
  the phone. Every network call is listed in the
  [privacy charter](docs/privacy-charter.md).
- The map redraws only when something changes, GPS runs only while needed, and
  a CI check counts idle frames. A real-phone battery benchmark is still to do.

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
4. **Updates:** tap **Check now** in Settings › **Updates** to look for a newer
   version and install it from inside the app — the official build from the
   project's official releases, a test build from the test pre-release.
   **Check for updates automatically** (off until you turn it on) checks once a
   day. It is off in Private mode, and it only ever fetches from the project's
   GitHub releases; debug builds have no update check at all.

`SHA256SUMS.txt` sits next to the APKs. More about builds, signing and the
release checklist: [docs/releasing.md](docs/releasing.md).

**F-Droid:** the project is setting up its own F-Droid repository with the same
signed releases, and later the main F-Droid store: [docs/fdroid.md](docs/fdroid.md).

## Screenshots

Every picture below is a screenshot from the Android emulator, taken by the
CI end-to-end test (Android 14, no Play Services, Amsterdam region pack,
simulated GPS, so drives and walks are simulated). Map data from
OpenStreetMap contributors.

<table>
  <tr>
    <td align="center" valign="top" width="33%"><img src="docs/screenshots/android/map-day.jpg" width="220" alt="Day map of central Amsterdam with category chips for fuel, charging and parking"><br><sub><b>Map, day</b><br>Amsterdam, category chips<br><i>emulator</i></sub></td>
    <td align="center" valign="top" width="33%"><img src="docs/screenshots/android/map-night.jpg" width="220" alt="Night map of central Amsterdam with a dark search bar, category chips and map buttons"><br><sub><b>Map, night</b><br>same place after dark<br><i>emulator</i></sub></td>
    <td align="center" valign="top" width="33%"><img src="docs/screenshots/android/search.jpg" width="220" alt="Offline search for Vondel listing Vondelpark first, with distances"><br><sub><b>Offline search</b><br>typed as &quot;Vondelp&quot;<br><i>emulator</i></sub></td>
  </tr>
  <tr>
    <td align="center" valign="top" width="33%"><img src="docs/screenshots/android/place-card.jpg" width="220" alt="Place card for the Rijksmuseum with distance, coordinates, plus code, Directions, Save and Share"><br><sub><b>Place card</b><br>from a shared map link<br><i>emulator</i></sub></td>
    <td align="center" valign="top" width="33%"><img src="docs/screenshots/android/route-options.jpg" width="220" alt="Route sheet for Vondelpark with Drive, Two-wheeler, Bike and Walk, three routes with their times, and Start and Simulate"><br><sub><b>Route options</b><br>three routes, worked out on the phone<br><i>emulator</i></sub></td>
    <td align="center" valign="top" width="33%"><img src="docs/screenshots/android/walk-options.jpg" width="220" alt="Walking route sheet for the Rijksmuseum with three walking routes and Start and Simulate"><br><sub><b>Walking routes</b><br>footpaths and crossings<br><i>emulator</i></sub></td>
  </tr>
  <tr>
    <td align="center" valign="top" width="33%"><img src="docs/screenshots/android/navigating-day.jpg" width="220" alt="Day navigation on a light map with light panels: turn card with lanes, speed, speed limit and the white car following the route"><br><sub><b>Navigating, day</b><br>turn card, speed, limit sign<br><i>emulator, simulated drive</i></sub></td>
    <td align="center" valign="top" width="33%"><img src="docs/screenshots/android/navigating-night.jpg" width="220" alt="Night navigation on a dark map with dark panels: turn card, speed, speed limit sign, trip rail and the white car on the route"><br><sub><b>Navigating, night</b><br>the same drive after dark<br><i>emulator, simulated drive</i></sub></td>
    <td align="center" valign="top" width="33%"><img src="docs/screenshots/android/rerouted.jpg" width="220" alt="Day navigation over 3D buildings after a reroute, with red screen edges while over the limit and the white car on the route"><br><sub><b>New route, too fast</b><br>red edges over the limit<br><i>emulator, simulated drive</i></sub></td>
  </tr>
  <tr>
    <td align="center" valign="top" width="33%"><img src="docs/screenshots/android/walking.jpg" width="220" alt="Walking navigation with a turn card, the next step and the walking arrow on the route"><br><sub><b>Walking</b><br>turn card and next step<br><i>emulator, simulated walk</i></sub></td>
    <td align="center" valign="top" width="33%"><img src="docs/screenshots/android/arrived.jpg" width="220" alt="Arrival sheet with distance, time, average speed and parking near the destination"><br><sub><b>Arrived</b><br>trip summary, parking nearby<br><i>emulator</i></sub></td>
    <td align="center" valign="top" width="33%"><img src="docs/screenshots/android/offline-regions.jpg" width="220" alt="Offline regions screen with the region you are in suggested first"><br><sub><b>Offline regions</b><br>the region you are in comes first<br><i>emulator</i></sub></td>
  </tr>
</table>

On a real phone, the built-in world map, its night theme, the search bar, the
map buttons and the route sheet have been tried
([Shenzhen at night](docs/screenshots/phone/shenzhen-night.jpg), an earlier build).
Design previews made on a computer (3D buildings, the lane view, the car at
each camera tilt) are on a [separate page](docs/screenshots/previews.md).

The earlier web prototype's screenshots are [further down](#web-prototype).

## How sure are we?

Each feature falls into one of three groups:

- **Phone**: tried on a real phone by the project owner. So far that is the
  online world map, its night theme, the search bar, the map buttons and the
  route sheet ([Shenzhen screenshot](docs/screenshots/phone/shenzhen-night.jpg)).
- **Emulator**: passes the CI end-to-end test (Android 14, no Play Services,
  Amsterdam region pack, simulated GPS): offline search, on-device routing and
  rerouting, simulated drives and walks, the turn card, speed limit, `geo:`
  links and region downloads.
- **Unit tests**: built and unit-tested, not yet seen on a phone or emulator.
  This covers most of what is newer, including lane view, direction signs,
  junction views, highway mode, route overview, speed cameras, public
  transport, multi-stop routes, cross-region routes, terrain, SD card storage,
  Android Auto, the widget and tile, saved-place lists, trip diary, the
  emergency card and the map styles.

Still unproven: a real-phone battery result, a full trip on a phone, TalkBack
on a device, and a release with an Exodus report and a traffic capture. Orbit
has **no live traffic**, toll prices or live charger status, because there is no
open data for them and Orbit does not invent numbers.

## Worldwide coverage

Orbit is not tied to one market. The map, search and directions work anywhere
on Earth from the first start (the built-in world map; the online map, search
and routes when you ask or turn them on, outside Private mode); offline, a region
is a download of its map, search index, road features and routing tiles. The
region **catalogue** is built from Geofabrik's extract index, so every country
is one region and big countries are split into states, provinces or zones. It
is being built and published continent by continent.

**Published as of 2026-11-29** (`packs.json` of 12:38 UTC, newer builds may differ; 154 regions to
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
routing tiles (their xz copies, and the binary search index's, once a region
is rebuilt with them), from the manifest; timetables are a separate, small download.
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

Outside downloaded regions the route sheet offers **Download maps along the
route** (the regions and their size) and **Get this route online**; the online
map, search and routes are each one tap or one switch away (all labelled, none
of them in Private mode), so a trip across a border works as soon as you are
online.

## Privacy at a glance

[Binding commitments](docs/privacy-charter.md), checked in CI where they can
be: **0 trackers** and a permission list enforced on every build, no accounts,
no ads or affiliate links, offline never paywalled, location stays on the
device, Private mode, every server address a setting. Since 2026-12-11 Orbit
stays offline unless you ask: nothing goes online unless you tap something that
says it does or turn on a switch, all off by default (an install that had them
on gets a one-time card with **Keep them on as before**).

| Network call | Host (a setting) | By default | How to turn it on | With Private mode on |
| --- | --- | --- | --- | --- |
| Online map tiles outside downloaded regions | `tiles.openfreemap.org` | Off: the built-in world map and a Download button | Settings › Privacy › **Online map outside downloaded regions** | Never |
| Online search | `photon.komoot.io` (query, rounded map centre) | Only when you tap **Search online** | Also as you type: Settings › Privacy › **Also search online as you type** | Never |
| Online route where no region covers the trip | `valhalla1.openstreetmap.de` (start, destination, mode) | Only when you tap **Get this route online** (then its reroutes too) | Automatically: Settings › Privacy › **Use online routing automatically** | Never |
| Region list and pack downloads | `github.com` release assets | Only when you open Offline regions or start a download | — | Only when you open Offline regions or start a download |
| Update check and download (release builds) | `github.com` release assets (official: latest release; test: `android-test-latest`) | Only when you tap **Check now** | Daily: Settings › Updates › **Check for updates automatically** | Never |
| Weekly map update check | `github.com` release assets (`packs.json`) | Off | Settings › Offline maps › **Check for map updates** | Never |
| Short map links shared from other apps | the link's own host, one request | After you agree | Settings › Privacy › **Always open short links** | Never |
| Report a problem on a place | `api.openstreetmap.org` (one anonymous note you read first and send yourself) | Only when you tap Send | — | Never |
| Help improve the map: answers to questions about nearby places | `api.openstreetmap.org` (one anonymous note per answer, saved on the phone until you tap Send) | Only when you tap Send | — | Never |
| Label glyphs for scripts the app does not bundle | none by default | Off | Set a glyph server in Advanced, with the online map on | Never |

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
with another offline map app on the same phone. What the code does today
([details](docs/battery.md)):

| | |
| --- | --- |
| Map frames | Nothing redraws while the map is idle or stopped at a red light; the camera eases once per GPS fix |
| Frame caps | Navigating 30 fps by car or two-wheeler, 20 by bike, 15 on foot, 60 browsing; 20, 15, 10 and 30 in battery saver |
| GPS | Only the GPS provider; the network location only while the map has no GPS fix: once when you tap **Once** on the "No GPS yet" bar, or by itself at most once a minute after you tap **Always** (Settings › Privacy; never in Private mode, while navigating or in the background). 1 s navigating (2 s on foot), 5 s browsing, 10 s in battery saver, off in the background |
| 3D | "3D map" (More menu or Settings → Map, on by default) stands the buildings up and tilts once when you zoom in close; off for a flat map. "3D buildings while driving" is its own switch. Both flat in battery saver |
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
[docs/ROADMAP.md](docs/ROADMAP.md).

| Milestone | Scope | State |
| --- | --- | --- |
| **M1** web prototype | Navigation HUD, simulated drives, region profiles, transit through MOTIS, battery-disciplined rendering | **Done** |
| **M2** Android v0.1 | Offline packs, on-device routing, search, navigation, positioning, Private mode, accessibility, signed test builds, privacy charter, battery method | **Released as 1.x and improving.** Signed releases with in-app updates are out. The emulator drive and three scenarios (map link, walk, reroute) passed on 2026-11-29 with 0 bytes sent while driving and the idle-frame check within its limit (the check briefly failed after the route overview change and was fixed the same day). **Not done:** results from a real phone, the battery benchmark against another offline map app, a city pack of 50 MB or less on the phone, an Exodus scan and traffic capture per release |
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
