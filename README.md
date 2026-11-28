# Orbit

**Open-source maps and navigation, built only on open data.** The aim is
turn-by-turn UX on the level of the best commercial navigation apps, for the
whole world, using OpenStreetMap and other open data with open-source software.
Orbit is the first app in a planned suite of open-source apps (working name
"Nucleus").

Orbit is built for the whole world. Any area can be built with one region
profile (`infra/regions/<id>.env`); the test regions today are **Delhi NCR**
(India, left-hand traffic, sparse lane data) and **Amsterdam** (Netherlands,
dense transit). Public transport is worldwide through MOTIS and open GTFS.

> Goal: as private and light as Organic Maps, deeper than OsmAnd, as delightful as Waypoint, with Amap-grade guidance — worldwide. See [docs/strategy.md](docs/strategy.md).
>
> Status: **milestone 1** — a web navigation prototype with a simulated drive on
> real routes. Not for real driving yet. See [docs/roadmap.md](docs/roadmap.md).

## What's in milestone 1

- A **navigation screen** (`apps/web`): dark, heading-up map with
  - a car arrow inside a compass ring whose **N always points to true north**;
  - a **turn card** with distance, maneuver icon, street, and a **lane strip** built from Valhalla's lane data (OSM `turn:lanes`);
  - a **speed bubble** with the posted limit (OSM `maxspeed`);
  - a **vertical trip bar** on the right: the remaining route as colored segments, the driven part in grey, the car moving up to the flag;
  - a bottom bar with km left, minutes and arrival time, an end button, and playback controls;
  - an **upper road / lower road** (flyover / road below) toggle, a stub for now;
  - a camera that glides, zooms by speed and tilts approaching maneuvers;
  - **Simulate drive** on real Valhalla routes (e.g. Connaught Place → Noida Sector 18 via the DND Flyway), falling back to bundled sample routes when Valhalla isn't reachable.
- A **satellite panel** (NavIC, GPS, Galileo, BeiDou, GLONASS) for the first 10 s of a ride — simulated sky in the browser, real `GnssStatus` on Android later.
- **Public transport worldwide** (MOTIS / Transitous, open GTFS): itineraries with line colours, platforms, live times, walking legs — and an honest "no data here yet" where feeds are missing.
- **Any region**: a region picker; one Valhalla tileset routes every built region.
- **Place search** with instant suggestions from Orbit's own OSM index (no proprietary search API).
- **Route options** (up to 3, tagged Recommended / Fastest / Shortest / Fewest lights / No tolls), **speed-camera alerts**, a **highway panel** (tolls, exits, services ahead), **parking near the destination** and an **overview** button — all from OpenStreetMap.
- An [Amap UX study](docs/amap-ux-study.md) tracking which patterns Orbit has and what open data allows next.
- **Themes:** Auto by default — dark after sunset or when the device is in dark mode, light otherwise; users can force Day or Night.
- **Battery discipline:** frames only when the picture changes, a frame cap tied to on-screen speed, zero renders while stopped. See [docs/battery.md](docs/battery.md).
- A **data pipeline** (`infra/`): OSM extract → Delhi NCR clip → Planetiler PMTiles + Valhalla routing tiles, served with Docker Compose.

Route colors are a **placeholder**: no open live-traffic data exists for Delhi,
so they show each road's expected speed (speed limit or road class). The legend
says so. Traffic-light countdowns are out of scope.

## Run it (in the cloud, not on your laptop)

Everything runs in a Linux environment with Docker: a **GitHub Codespace** (this
repo has a devcontainer), Gitpod/DevPod, or any cloud VM.

### Option A — GitHub Codespaces (recommended)

1. On GitHub: **Code → Codespaces → Create codespace on `main`** (4-core machine). The devcontainer installs Node 22, Docker and osmium, and runs `npm ci`.
2. In the Codespace terminal, build the data (~10–15 min, mostly downloads):
   ```bash
   ./infra/scripts/build-all.sh
   ```
3. Start everything:
   ```bash
   docker compose -f infra/docker-compose.yml up
   ```
4. Open the forwarded port **5173** (Codespaces opens it for you). Pick a trip → **Simulate drive**.

### Option B — any cloud VM with Docker

```bash
git clone https://github.com/namanwtf/orbit && cd orbit
```

```bash
./infra/scripts/build-all.sh
```

```bash
docker compose -f infra/docker-compose.yml up -d
```

Then open `http://<vm>:5173` (or tunnel the port with `ssh -L 5173:localhost:5173 <vm>`).

### Option C — UI only, no data build (2 minutes)

```bash
cd apps/web && npm ci && npm run dev
```

No basemap (a banner says so). Routes come from the bundled Valhalla samples, so the whole navigation UI still works.

Useful URL switches: `?debug=1` shows the render/FPS overlay, `?sample=1` skips
Valhalla, `?rate=10` sets playback speed, `?seek=15000` starts 15 km into the route.

## Repository layout

| Path | What |
| --- | --- |
| [`apps/web`](apps/web) | Vite + React + TypeScript + MapLibre GL JS navigation client |
| [`apps/mobile`](apps/mobile) | Planned Android/iOS app (Ferrostar + MapLibre Native), milestone 2 |
| [`infra`](infra) | Data pipeline scripts and `docker-compose.yml` (tiles + Valhalla + web) |
| [`docs`](docs) | [Strategy](docs/strategy.md), [roadmap](docs/roadmap.md), [battery approach](docs/battery.md), [data sources and licenses](docs/data-sources.md) |
| `.github/workflows/ci.yml` | Lint, typecheck, tests and build for `apps/web`; shellcheck and compose validation for `infra` |

## Stack

OpenStreetMap (+ Overture Maps later) → **Planetiler** → **PMTiles** vector tiles
(OpenMapTiles schema) · **Valhalla** routing (OSRM-format output with lanes,
banner and voice instructions, the format Ferrostar uses) · **MapLibre GL JS** on
the web, **MapLibre Native + Ferrostar** on mobile later · **Photon/Pelias** for
search later · Sentinel-2 + Copernicus DEM for satellite and terrain later.

## Maps of India

India's external boundaries must match the official Survey of India depiction.
Milestone 1 never draws country borders and keeps the camera inside Delhi NCR.
The plan for wider coverage is in [docs/data-sources.md](docs/data-sources.md#indias-borders).

## Data, attribution and license

Map data © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright),
available under the ODbL. Tile schema © OpenMapTiles. Full list:
[docs/data-sources.md](docs/data-sources.md).

Orbit's code is licensed under the [Apache License 2.0](LICENSE).
