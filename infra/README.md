# infra — data pipeline and services

Builds the Delhi NCR map and routing data and serves it with Docker Compose.
Nothing in `infra/data/` is committed. Every file there is downloaded or built
by these scripts.

## Requirements

A Linux machine with Docker: a GitHub Codespace (the repo's devcontainer), any
cloud VM, or a CI runner. About **4 CPUs, 8 GB RAM, 10 GB free disk**. Optional:
`osmium-tool` on the host (the devcontainer installs it). Without it the scripts
build a small Debian image with osmium.

## Regions

Everything is per region and works anywhere on Earth. A region profile in
`infra/regions/<id>.env` sets `REGION_NAME`, `BBOX`, the Geofabrik extract,
the openstreetmap.fr fallback paths and (optionally) a wider admin source.
Profiles today: `delhi-ncr`, `amsterdam`. Add one and run:

```bash
REGION=<id> ./infra/scripts/build-all.sh
```

Each region gets its own tiles and search/feature indexes; Valhalla is one
tileset over all built regions, and `data/tiles/regions.json` lists them for the
web app's region picker.

## Build everything

```bash
./infra/scripts/build-all.sh
```

Steps (each script can be run on its own; settings are in `scripts/config.sh` and can be overridden with environment variables):

| Script | What it does | Output |
| --- | --- | --- |
| `download-osm.sh` | Downloads Geofabrik's India **northern-zone** extract. If Geofabrik is unreachable (`OSM_SOURCE=auto`, the default), falls back to openstreetmap.fr's Delhi + Haryana + Uttar Pradesh extracts and merges them, keeping the newest version of each object. | `data/sources/source.osm.pbf` |
| `clip-region.sh` | Clips to the Delhi NCR box `76.8,28.3,77.6,28.9` with osmium (`smart` strategy, so roads crossing the edge stay whole). | `data/osm/delhi-ncr.osm.pbf` (~50 MB) |
| `prepare-admins.sh` | Downloads an all-India extract once and keeps only `admin_level` 2 and 4 boundaries. Valhalla needs complete country and state polygons to know that India drives on the **left**. | `data/osm/admins-india.osm.pbf` (~6 MB) |
| `build-pmtiles.sh` | Planetiler (OpenMapTiles profile), z0–14, limited to the region. All inputs are downloaded on the host first; the container runs with `--network none`. | `data/tiles/delhi-ncr.pmtiles` (~27 MB) |
| `download-fonts.sh` | Glyph PBFs (Noto Sans) for labels. | `data/fonts/` |
| `build-valhalla.sh` | Valhalla tools from the official image: admins, time zones, tiles, tar extract. | `data/valhalla/` (config, tiles, tar) |
| `build-search-index.sh` | Named places, POIs, metro stations and roads → a compact JSON index for instant search suggestions; plus a road-features index (speed cameras, toll booths, services, motorway exits, parking, fuel, EV charging) for camera alerts, the highway panel and parking suggestions. | `data/search/delhi-ncr.json` (~1.5 MB, ~0.4 MB gzipped), `data/search/delhi-ncr-features.json` (~80 KB) |
| `fetch-sample-routes.mjs` | (Optional) Queries a running Valhalla for the demo trips and refreshes the bundled fallback routes in `apps/web/src/sample/`. | JSON in the web app |

Timings measured on a 4-vCPU cloud container: clip under 1 min, admin filter ~1 min, Planetiler 42 s, Valhalla ~2 min including time zones. Downloads (~3.5 GB, mostly the all-India extract and Natural Earth) take most of the time.

## Serve

```bash
docker compose -f infra/docker-compose.yml up
```

| Service | Port | What |
| --- | --- | --- |
| `tiles` | 8080 | nginx: `/tiles/delhi-ncr.pmtiles` (HTTP range requests) and `/fonts/…` |
| `valhalla` | 8002 | `valhalla_service` on the built tiles (read-only mount, never rebuilds) |
| `web` | 5173 | Vite dev server for `apps/web`, proxying `/data` → tiles and `/valhalla` → Valhalla |

Only port 5173 needs to be opened in a cloud dev environment.

## Behind an HTTPS proxy

Some sandboxes only allow outbound traffic through a proxy that containers
can't reach. The scripts download everything with `curl` on the host, so only
one step needs network inside a container: Valhalla's time-zone build. Pass the
proxy through:

```bash
DOCKER_RUN_ARGS="--network host -e https_proxy=$HTTPS_PROXY -v /path/to/proxy-ca.crt:/etc/ssl/certs/ca-certificates.crt:ro" \
  ./infra/scripts/build-valhalla.sh
```

or skip time zones with `BUILD_TIMEZONES=0`. India has a single time zone.

## Known caveats

- The image tags are `latest` (Planetiler 0.10.x SNAPSHOT and Valhalla 3.9.3 at the time of writing). Pin digests once the pipeline settles. Planetiler recently switched its water and lake inputs to Parquet; the URLs in `config.sh` follow that.
- With the openstreetmap.fr fallback, Planetiler logs a handful of "missing node location" warnings for ways that cross state-extract borders and were edited between the extracts' dates. The affected ways are dropped from the tiles (a few out of ~1 million). The Geofabrik path doesn't have this.
- The OSM India country relation is incomplete even in the all-India extract (it references members outside it), so Valhalla logs it as degenerate and skips it. Driving side still comes out right: `trace_attributes` returns `drive_on_right: false` in Delhi, Noida, Gurugram, Faridabad and Ghaziabad, and routes have `driving_side: left`. Re-check this when adding regions outside India.
