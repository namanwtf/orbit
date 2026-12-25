<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/brand/orbit-logo-on-dark.svg">
    <img src="docs/brand/orbit-logo-on-light.svg" alt="Orbit: a blue orbit ring around a white dot, and the word Orbit" width="272">
  </picture>
</p>

<h3 align="center">Maps that stay on your phone.</h3>

<p align="center">
  Worldwide offline maps and turn-by-turn navigation — private by design,<br>
  open source, and built to go easy on the battery.
</p>

<p align="center">
  <a href="LICENSE"><img alt="Licence: Apache-2.0" src="https://img.shields.io/badge/licence-Apache--2.0-blue"></a>
  <a href="https://github.com/namanwtf/orbit/actions/workflows/android.yml"><img alt="Android build status" src="https://github.com/namanwtf/orbit/actions/workflows/android.yml/badge.svg"></a>
  <a href="https://github.com/namanwtf/orbit/actions/workflows/android-e2e.yml"><img alt="Android end-to-end emulator test status" src="https://github.com/namanwtf/orbit/actions/workflows/android-e2e.yml/badge.svg"></a>
  <img alt="Android now, iOS planned" src="https://img.shields.io/badge/platform-Android%20now%20%C2%B7%20iOS%20planned-3DDC84">
  <img alt="571 regions, 186 countries" src="https://img.shields.io/badge/offline-571%20regions%20%C2%B7%20186%20countries-2563EB">
  <img alt="0 trackers, no accounts, no ads" src="https://img.shields.io/badge/trackers-0-success">
</p>

<p align="center">
  <a href="https://github.com/namanwtf/orbit/releases/latest"><img alt="Download Orbit for Android (latest release)" src="https://img.shields.io/badge/Download-Orbit%20for%20Android-2563EB?style=for-the-badge&logo=android&logoColor=white"></a>
</p>

Orbit is a maps and navigation app for the whole world that does its work on
your phone. Download a region once and the map, search and turn-by-turn
directions run **fully offline** from open data. Everywhere else, a world map
built into the app shows the way with a one-tap download for the region you are
in. There are no accounts, ads, trackers or Google Play Services — and one
switch, **Private mode**, turns every online feature off. Orbit stays offline
unless you tap something that plainly says it goes online.

> **Install from the [latest release](https://github.com/namanwtf/orbit/releases/latest).**
> Orbit runs on Android today; an iPhone app is planned. It is young and
> improving with every release — this page marks which features have been seen
> on a phone, on the CI emulator, or only in unit tests, so you know how far to
> trust each one.

## Screenshots

Every picture below is a screenshot from the Android emulator, taken by the CI
end-to-end test (Android 14, no Play Services, Amsterdam region pack, simulated
GPS — so drives and walks are simulated, and the satellite panel shows its
waiting state because the emulator has no real GPS). Map data © OpenStreetMap
contributors.

<table>
  <tr>
    <td align="center" valign="top" width="25%"><img src="docs/screenshots/android/map-day.jpg" width="200" alt="Day map of central Amsterdam with category chips for fuel, charging and parking"><br><sub><b>Map, day</b><br>category chips<br><i>emulator</i></sub></td>
    <td align="center" valign="top" width="25%"><img src="docs/screenshots/android/map-night.jpg" width="200" alt="Night map of central Amsterdam with a dark search bar, category chips and map buttons"><br><sub><b>Map, night</b><br>same place after dark<br><i>emulator</i></sub></td>
    <td align="center" valign="top" width="25%"><img src="docs/screenshots/android/map-3d.jpg" width="200" alt="Tilted 3D map of central Amsterdam with sculpted, raised buildings"><br><sub><b>3D map</b><br>raised, sculpted buildings<br><i>emulator</i></sub></td>
    <td align="center" valign="top" width="25%"><img src="docs/screenshots/android/search.jpg" width="200" alt="Offline search for Vondel listing Vondelpark first, with distances"><br><sub><b>Offline search</b><br>typed as &quot;Vondelp&quot;<br><i>emulator</i></sub></td>
  </tr>
  <tr>
    <td align="center" valign="top" width="25%"><img src="docs/screenshots/android/place-card.jpg" width="200" alt="Place card for the Rijksmuseum with distance, coordinates, plus code, Directions, Save and Share"><br><sub><b>Place card</b><br>from a shared map link<br><i>emulator</i></sub></td>
    <td align="center" valign="top" width="25%"><img src="docs/screenshots/android/route-options.jpg" width="200" alt="Route sheet for the Rijksmuseum with Drive, Two-wheeler, Bike and Walk, routes with their times, and Start and Simulate"><br><sub><b>Route options</b><br>worked out on the phone<br><i>emulator</i></sub></td>
    <td align="center" valign="top" width="25%"><img src="docs/screenshots/android/navigating-day.jpg" width="200" alt="Day navigation over 3D buildings: turn card, speed, speed limit and the car following the route"><br><sub><b>Navigating, day</b><br>turn card, speed, limit<br><i>emulator, simulated drive</i></sub></td>
    <td align="center" valign="top" width="25%"><img src="docs/screenshots/android/navigating-night.jpg" width="200" alt="Night navigation over 3D buildings: turn card, speed, speed limit sign and the car on the route"><br><sub><b>Navigating, night</b><br>the same drive after dark<br><i>emulator, simulated drive</i></sub></td>
  </tr>
  <tr>
    <td align="center" valign="top" width="25%"><img src="docs/screenshots/android/rerouted.jpg" width="200" alt="Day navigation with a junction view after a reroute, red screen edges while over the limit and the car on the route"><br><sub><b>New route, too fast</b><br>junction view, red over-limit<br><i>emulator, simulated drive</i></sub></td>
    <td align="center" valign="top" width="25%"><img src="docs/screenshots/android/satellite.jpg" width="200" alt="Satellite positioning panel open over the night drive screen"><br><sub><b>Satellite panel</b><br>GPS / GNSS status<br><i>emulator, simulated drive</i></sub></td>
    <td align="center" valign="top" width="25%"><img src="docs/screenshots/android/walk-options.jpg" width="200" alt="Walking route sheet with walking routes and Start and Simulate"><br><sub><b>Walking routes</b><br>footpaths and crossings<br><i>emulator</i></sub></td>
    <td align="center" valign="top" width="25%"><img src="docs/screenshots/android/walking.jpg" width="200" alt="Walking navigation with a turn card, the next step and the walking arrow on the route"><br><sub><b>Walking</b><br>turn card and next step<br><i>emulator, simulated walk</i></sub></td>
  </tr>
  <tr>
    <td align="center" valign="top" width="25%"><img src="docs/screenshots/android/arrived.jpg" width="200" alt="Arrival sheet with distance, time, average speed and parking near the destination"><br><sub><b>Arrived</b><br>trip summary, parking nearby<br><i>emulator</i></sub></td>
    <td align="center" valign="top" width="25%"><img src="docs/screenshots/android/offline-regions.jpg" width="200" alt="Offline regions screen with the region you are in suggested first"><br><sub><b>Offline regions</b><br>the region you are in comes first<br><i>emulator</i></sub></td>
    <td align="center" valign="top" width="25%"></td>
    <td align="center" valign="top" width="25%"></td>
  </tr>
</table>

<p align="center"><sub>
More: <a href="docs/screenshots/phone/shenzhen-night.jpg">a real phone (Shenzhen, earlier build)</a> ·
<a href="docs/screenshots/previews.md">design previews</a> ·
<a href="#web-prototype">web prototype</a>
</sub></p>

## Highlights

- **Works with no signal.** Map, search and turn-by-turn directions all run on
  the phone from a region you download once. No account, ever.
- **Private by default.** 0 trackers, no ads, no Play Services; nothing goes
  online unless you tap something that says so, and **Private mode** is one
  switch. Every network call is [listed and enforced in CI](docs/privacy-charter.md).
- **Easy on the battery.** The map redraws only when the picture changes, the
  frame rate is capped per travel mode, and a CI check counts idle frames. A
  **power-saving mode** lays the world flat and slows everything further.
- **The whole world, offline.** 571 regions across 186 countries and all seven
  continents, built from open data and published for one-tap download.
- **A real 3D city.** Sculpted buildings at estimated heights, raised flyovers
  with smooth climbing ramps, and a 3D car that keeps its shape from every
  camera angle and dims as it passes under an overpass.
- **Open source, no server of its own.** Every address the app talks to is a
  setting; the maps are built by a public pipeline on GitHub Actions.

## What it does

**Navigation**

- Turn-by-turn directions computed on the phone, with spoken guidance and
  automatic rerouting; screen-off guidance, a turn-card notification and a
  floating mini-map (picture-in-picture) when you leave the app mid-trip.
- Lane guidance, junction views, direction signs in the country's colours,
  speed limits with an over-speed warning, speed cameras and average-speed
  zones, as far as OpenStreetMap has the data.
- A 3D map with buildings raised to estimated heights, elevated flyovers whose
  ramps climb as smooth inclines, and a 3D car that stays a solid vehicle from
  every angle and dims when it drives beneath an overpass. A 2D/3D switch, and a
  flat mode for battery saving.
- Highway mode (next service area, toll gate, fuel and charging ahead) and a
  route overview with arrival time, traffic lights and toll gates; the estimate
  eases toward your real pace when you are slower than the road allows.
- Routes with up to seven stops, an "Optimise order" button, and "Add as stop"
  from search along the route.
- Drive, two-wheeler, bike and walk modes, each with its own options. Walking
  routes mark steps and footbridges and have an "Avoid steps" option; routes can
  avoid ferries and unpaved roads or prefer easy, well-lit ways.
- Public transport journeys from open timetables where a feed exists, with metro
  gates (no live times).
- Free drive: press Drive with no destination and get the car, the road you are
  on, speed, limit, cameras and the next fuel or charging stop.
- Automatic day and night themes, a satellite (GPS) panel, Android Auto, and a
  red Emergency button on the drive screen that opens the emergency card without
  ending the trip.
- Eighteen built-in map styles in Settings: six "worlds" that change the map's
  whole feel (parchment and ink, a neon grid, green phosphor, cartoon outlines,
  pixel tiles, asphalt with lane paint) and twelve colour looks (Ink, Paper,
  Blueprint, High Contrast and more), each previewed in a gallery; the route
  keeps its own colours in every style.

**Search and places**

- Offline search across all downloaded regions at once, nearest first. It
  forgives typos, understands street addresses, plus codes and coordinates, and
  finds names in the local script.
- Category chips (fuel, charging, parking, food, pharmacy, ATM, police and more)
  with an "Open now" filter; place cards with Call, Website, opening hours and
  plus code.
- Opens map links shared from other apps: `geo:` links, coordinates, plus codes
  and Google Maps links (full, API and short links). Short links need one request
  to resolve, so Orbit asks first and never does it in Private mode.
- Saved places in named, coloured lists with notes, Home and Work, back up to
  GeoJSON or GPX, and import from a Google Takeout export.
- Where I parked, Share ETA, an emergency card that works with no signal, and
  "Report a problem" on a place, sent as an anonymous OpenStreetMap note.
- GPX tracks (record, import, export) and a trip diary with fuel cost and CSV
  export.

**Offline regions**

- Download only what you need: map, search index, road features and routing
  tiles, with optional timetables and terrain (hillshade and contour lines).
- Offline routes that cross between up to three downloaded regions.
- Keep maps on the phone or an SD card; background, resumable downloads; a weekly
  update check (off until you turn it on). Updating a region fetches only the map
  parts that changed, so a refresh is much smaller than the first download.
- A small world base is built into the app, so the map is never blank — even
  before you download anything.

**Driving extras**

- Home-screen widget, an "Orbit Drive" quick-settings tile and launcher
  shortcuts (Drive, Home, Work, Search).
- Landmarks in directions ("turn left after the bank"), break reminders and a
  trip cost estimate.
- Indoors or on a train, a slim "No GPS yet" bar can ask the phone's network
  location for a rough position (never on its own in Private mode), and a GPS
  diagnostics line you can screenshot when a fix is slow.

## Worldwide coverage

Orbit is not tied to one market: the map, search and directions work anywhere on
Earth. The region **catalogue** is derived from Geofabrik's extract index, so
every country is a region and big countries are split into states, provinces or
zones; the pack builder runs on GitHub Actions and needs no server of Orbit's own.

**Published as of 2026-12-25** (`packs.json`; newer builds may differ): **571
regions across 186 countries and all seven continents.** Median map 60 MB; about
62 GB for every region's map, or 196 GB if you downloaded every region with all
layers. The smallest are a few MB; the largest single region is about 1.3 GB.

| Continent | Regions |
| --- | --- |
| Europe | 209 |
| Asia | 125 |
| North America | 102 |
| Africa | 56 |
| Oceania | 32 |
| South America | 29 |
| Central America | 11 |

The live list is always the
[manifest](https://github.com/namanwtf/orbit/releases/download/packs-latest/packs.json);
in the app, **Offline regions** suggests the region you are in first. Country and
state borders used to split big extracts come from OpenStreetMap and are kept in
the repository (`infra/regions/borders/`). A handful of single states are still
large enough that state borders cannot split them further.

Outside downloaded regions the route sheet offers **Download maps along the
route** and **Get this route online**; the online map, search and routes are each
one tap or one switch away (all labelled, none of them in Private mode), so a trip
across a border works as soon as you are online.

## Privacy at a glance

[Binding commitments](docs/privacy-charter.md), checked in CI where they can be:
**0 trackers** and a permission list enforced on every build, no accounts, no ads
or affiliate links, offline never paywalled, location stays on the device,
Private mode, every server address a setting. Orbit stays offline unless you ask:
nothing goes online unless you tap something that says it does or turn on a
switch, all off by default.

| Network call | Host (a setting) | By default | With Private mode |
| --- | --- | --- | --- |
| Online map tiles outside downloaded regions | `tiles.openfreemap.org` | Off (built-in world map + a Download button) | Never |
| Online search | `photon.komoot.io` (query, rounded map centre) | Only when you tap **Search online** | Never |
| Online route where no region covers the trip | `valhalla1.openstreetmap.de` (start, destination, mode) | Only when you tap **Get this route online** | Never |
| Region list and pack downloads | `github.com` release assets | Only when you open Offline regions or start a download | Only when you do the same |
| Update check and download (release builds) | `github.com` release assets | Only when you tap **Check now** | Never |
| Weekly map update check | `github.com` release assets (`packs.json`) | Off | Never |
| Short map links shared from other apps | the link's own host, one request | After you agree | Never |
| Report a problem / answer a map question | `api.openstreetmap.org` (one anonymous note you read first) | Only when you tap Send | Never |

Inside a downloaded region the map, search and routing use no network at all, and
nothing is sent while you navigate offline; the emulator test checks sockets and
bytes sent. Still to come for every release: an Exodus report and a published
traffic capture. Full detail: [privacy charter](docs/privacy-charter.md).

## Battery at a glance

The rule is to **render only when the picture changes**. A CI check counts map
and UI frames while the app idles (limit: at most 2 map frames in 10 s with
nothing happening), and an emulator test checks that no wake locks or alarms are
left after navigation. There is **no published battery benchmark yet**; the
[method](docs/battery-benchmark.md) compares Orbit with another offline map app on
the same phone. What the code does today ([details](docs/battery.md)):

| | |
| --- | --- |
| Map frames | Nothing redraws while the map is idle or stopped at a red light; the camera eases once per GPS fix |
| Frame caps | Navigating 30 fps by car or two-wheeler, 20 by bike, 15 on foot, 60 browsing; 20/15/10/30 in battery saver |
| GPS | GPS provider only; network location only while there is no fix, and never in Private mode, while navigating or in the background. Checked less often while parked |
| 3D | Buildings stand up and the map tilts once when you zoom in close; a flat mode, and battery saver, keep everything 2D with a flat car |
| Panels | The frosted blur is skipped below Android 12, in battery saver and while driving |

The workflow badge above shows the current idle-frame state.

## Accessibility at a glance

TalkBack labels, roles and reading order, polite announcements while driving,
48 dp touch targets, large text up to 200 %, WCAG AA contrast checked in tests,
reduce motion (no pulsing, steady edge glow). It has not been tried with TalkBack
on a device yet; known gaps are in [docs/accessibility.md](docs/accessibility.md).

## Download Orbit for Android

1. On your phone, open the
   [latest release](https://github.com/namanwtf/orbit/releases/latest) and
   download **orbit-&lt;version&gt;-arm64-v8a.apk**. Almost every phone is
   `arm64-v8a`; `x86_64` is for emulators, `armeabi-v7a` for old 32-bit phones.
2. Android asks once to **allow installs from your browser** (Settings → Install
   unknown apps). Then open the file and install. Orbit needs Android 8.0 or newer.
3. This is the official release (`org.orbitmaps.app`), signed with the project's
   release key. It opens on the world map, **Private mode** is one switch on the
   welcome card, and **Offline regions** lists what you can download. (Testers who
   want development builds can use the rolling **android-test-latest** pre-release,
   `org.orbitmaps.app.beta`; see [docs/releasing.md](docs/releasing.md).)
4. **Updates:** tap **Check now** in Settings › **Updates** to look for a newer
   version and install it from inside the app. **Check for updates automatically**
   (off until you turn it on) checks once a day, never in Private mode, and only
   ever from the project's GitHub releases; debug builds have no update check.

`SHA256SUMS.txt` sits next to the APKs. More about builds, signing and the release
checklist: [docs/releasing.md](docs/releasing.md).

**F-Droid:** the project is setting up its own F-Droid repository with the same
signed releases, and later the main F-Droid store: [docs/fdroid.md](docs/fdroid.md).

## How sure are we?

Orbit is young, so each feature falls into one of three groups:

- **Phone** — tried on a real phone by the project owner: the online world map,
  its night theme, the search bar, the map buttons, the route sheet, and the live
  3D map, car and flyovers under active tuning.
- **Emulator** — passes the CI end-to-end test (Android 14, no Play Services,
  Amsterdam region pack, simulated GPS): offline search, on-device routing and
  rerouting, simulated drives and walks, the turn card, speed limit, `geo:` links
  and region downloads, with 0 bytes sent while driving.
- **Unit tests** — built and unit-tested, not yet seen on a phone or emulator:
  most of what is newer, including lane view, direction signs, junction views,
  highway mode, route overview, speed cameras, public transport, multi-stop and
  cross-region routes, terrain, SD-card storage, Android Auto, the widget and
  tile, saved-place lists, trip diary, the emergency card and the map styles.

Still unproven: a real-phone battery result, a full trip on a phone, TalkBack on a
device, and a release with an Exodus report and a traffic capture. Orbit has **no
live traffic**, toll prices or live charger status, because there is no open data
for them and Orbit does not invent numbers.

## Architecture

![Open data goes through the pack builder, is published as region packs on GitHub Releases and downloaded by the Android app, which also bundles a world base; online fallbacks sit outside Private mode.](docs/brand/architecture.svg)

- **Apps:** [`apps/android`](apps/android) is the product. [`apps/web`](apps/web)
  is the playground where UI and guidance ideas are tried first.
- **Shared Kotlin libraries** in [`packages/`](packages), compiled into the app
  from source: `search-core`, `guidance-core`, `transit-core`.
- **Pack builder** in [`infra/`](infra): region profiles, the world catalogue,
  PMTiles, Valhalla, search, road features and timetable scripts, run by the
  *Region packs* workflow and published as release assets with a manifest.
- **No Orbit server.** Every address the app uses is a setting, and every service
  is open source or a plain static file host.

How the pieces fit: [docs/architecture.md](docs/architecture.md).

**Tech stack:** Kotlin, Jetpack Compose, [MapLibre Native](https://maplibre.org),
[Ferrostar](https://github.com/stadiamaps/ferrostar) for guidance, on-device
[Valhalla](https://github.com/valhalla/valhalla) through valhalla-mobile, PMTiles
map packs built with Planetiler, OpenMapTiles schema. The web prototype uses Vite,
React, TypeScript and MapLibre GL JS.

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
| **orbit-release-test-apk** | [Android](.github/workflows/android.yml) | Minified release APKs signed for testers; pushes to `main` also publish them to **android-test-latest** |
| **orbit-debug-apk** | Android | Debug APKs; the same run does the unit tests and the tracker, permission and size check |
| **orbit-e2e-screenshots**, **orbit-e2e-report** | [Android e2e](.github/workflows/android-e2e.yml) | Screenshots, frame counts, wake locks, alarms, sockets and bytes sent from the emulator run |

### Testing regions

Two regions are used as reference tests because they differ in every way that
matters to navigation, not because they are the product: **Amsterdam** (right-hand
traffic, dense data, a national timetable, blue motorway signs) and **Delhi NCR**
(left-hand traffic, sparse lane data, thin open transit feeds). Hong Kong and
Macao add left-hand traffic next to right-hand China.

### Region packs

Packs are built by the **Region packs** workflow
([`packs.yml`](.github/workflows/packs.yml)) on a rotating schedule or by hand
(Actions → *Region packs* → *Run workflow*) and published to the `packs-latest`
release, with the manifest at
[`packs.json`](https://github.com/namanwtf/orbit/releases/download/packs-latest/packs.json).
The input is a scope: region ids (`amsterdam tokyo`) or a catalogue scope such as
`catalog:asia/china`. To build one by hand:

```bash
./infra/scripts/package-region.sh amsterdam      # output in infra/data/packs/
```

A new city is one profile in `infra/regions/<id>.env`; the whole catalogue is
derived from Geofabrik's index. See [infra/README.md](infra/README.md).

### Web prototype

Milestone 1 and still the playground for ideas that later move into the app. It
runs in a Codespace (`docker compose -f infra/docker-compose.yml up`, then port
5173), or on its own with `cd apps/web && npm ci && npm run dev`; URL switches are
in [apps/web/README.md](apps/web/README.md). Screenshots of the web build, Delhi
NCR test region:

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
| **M1** web prototype | Navigation HUD, simulated drives, region profiles, transit, battery-disciplined rendering | **Done** |
| **M2** Android v0.1 | Offline packs, on-device routing, search, navigation, positioning, Private mode, accessibility, signed builds, privacy charter, battery method | **Released as 1.x and improving.** Signed releases with in-app updates are out; the emulator drive and three scenarios (map link, walk, reroute) pass with 0 bytes sent while driving. **Not done:** results from a real phone, the battery benchmark against another offline map app, an Exodus scan and traffic capture per release |
| **M3** offline transit | Timetable packs from open GTFS, on-device router, station UX | **In progress**: pack builder, router and offline transit screen exist (unit-tested); no live times, walking along streets or station UX |
| **M4** guidance and search cores | Speed-limit and lane inference, junction schematics, lane view, signs, typo-tolerant search with a public benchmark | **In progress**: search and guidance cores run in the app; most guidance visuals and the voice are not yet seen or heard on a phone |
| **M5** planet scale, iOS | Whole-world packs with smaller delta updates, iOS, opt-in privacy-preserving traffic | **In progress**: 571 regions across all seven continents are published, and region updates already download only the changed parts; iOS and traffic are still to come |

Many UI languages and offline voices (including Indian languages) come after the
core navigation, battery and privacy work.

### What Orbit will not do

- No accounts, ads, affiliate links, sponsored results, analytics or tracking
  SDKs, and no Google Play Services.
- No paywall on offline maps, search or navigation.
- No live traffic, toll prices or live charger status: there is no open data for
  them, and Orbit does not invent numbers. Opt-in, privacy-preserving traffic is a
  later milestone.
- No copying from closed or GPL apps, and no use of another app's name, logo,
  screenshots or map data.

## Data, licences and attribution

Map data © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright),
available under the [ODbL](https://opendatacommons.org/licenses/odbl/). The tile
schema is © [OpenMapTiles](https://openmaptiles.org/). Region packs are derivative
databases of OpenStreetMap, distributed under the ODbL, and the scripts that build
them are in this repository. Orbit uses only open data and open-source components,
including:

- [OpenStreetMap](https://www.openstreetmap.org) extracts from
  [Geofabrik](https://download.geofabrik.de) and
  [openstreetmap.fr](https://download.openstreetmap.fr), and
  [Natural Earth](https://www.naturalearthdata.com) (public domain) for the world base;
- [OpenFreeMap](https://openfreemap.org) tiles, [Photon](https://github.com/komoot/photon)
  search and the FOSSGIS Valhalla server as the optional online fallbacks;
- [MapLibre](https://maplibre.org), [Ferrostar](https://github.com/stadiamaps/ferrostar),
  [Valhalla](https://github.com/valhalla/valhalla), Planetiler and Noto Sans (SIL OFL);
- open GTFS feeds from their publishers, credited in the app.

The full list with licences and obligations, and how international boundaries are
handled, is in [docs/data-sources.md](docs/data-sources.md); the app's **About**
screen shows it too.

## Contributing

Bug reports, data issues, transit feed requests, region profiles and pull requests
are welcome. Start with [CONTRIBUTING.md](CONTRIBUTING.md); everyone taking part
follows the [Code of Conduct](CODE_OF_CONDUCT.md). Report security problems
privately as described in [SECURITY.md](SECURITY.md). What changed, newest first:
[CHANGELOG.md](CHANGELOG.md). Documentation index: [docs/README.md](docs/README.md).
Name, logo and colours: [docs/brand](docs/brand/README.md).

## Licence

Orbit's code is licensed under the [Apache License 2.0](LICENSE). Data has its own
licences, listed above.
