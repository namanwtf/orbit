# infra — data pipeline, region packs and services

Builds map, search and routing data for any region on Earth, packages it as
offline **region packs** for the apps, publishes those from GitHub Actions, and
serves the data locally with Docker Compose for development. Open data only
(OpenStreetMap, Natural Earth, open GTFS timetables). Nothing in `infra/data/`
is committed: every file there is downloaded or built by these scripts.

## Requirements

A Linux machine with Docker: a GitHub Codespace (the repo's devcontainer), any
cloud VM, or a CI runner. About **4 CPUs, 8 GB RAM, 10 GB free disk** for a
city region. Optional: `osmium-tool` on the host (the devcontainer installs it).
Without it the scripts build a small Debian image with osmium. Python 3
(standard library only).

## Regions

A region profile in `infra/regions/<id>.env` describes one area:

| Setting | Meaning |
| --- | --- |
| `REGION_NAME` | Display name in the apps' region list |
| `BBOX` | `min_lon,min_lat,max_lon,max_lat` |
| `OSM_EXTRACT_URL` | Geofabrik extract that covers the box |
| `OSMFR_PATHS` | openstreetmap.fr extracts used when Geofabrik is unreachable (merged when several) |
| `COUNTRY`, `COUNTRY_NAME` | ISO 3166-1 alpha-2 code and English name of the country the region lies in (routing rules, see below). `COUNTRY` is also the region's `country` in `packs.json`, from which the apps take driving side, units and sign styles |
| `DRIVING_SIDE` | `left` or `right`; checked on the built routing tiles |
| `MAP_LANGUAGES` | `name:xx` languages kept in the vector tiles, e.g. `en,ja` |
| `ADMIN_SOURCE_URL` | Optional wider extract for state polygons (default: the regional clip) |

Profiles today, on five continents, both driving sides:

| id | Region | Country | Drives on | Source (Geofabrik / openstreetmap.fr fallback) | Notes |
| --- | --- | --- | --- | --- | --- |
| `amsterdam` | Amsterdam | NL | right | `noord-holland` / `noord_holland` | Dense data and transit; test region |
| `delhi-ncr` | Delhi NCR | IN | left | `india/northern-zone` / Delhi + Haryana + Uttar Pradesh | Sparse lane data; test region |
| `tokyo` | Tokyo | JP | left | `japan/kanto` / `japan/kanto` | Dense rail, named intersections |
| `nairobi` | Nairobi | KE | left | `kenya` / `kenya` | Sparse data, informal transit |
| `sao-paulo` | São Paulo | BR | right | `brazil/sudeste` / `brazil/southeast/sao-paulo` | Large metro area |
| `mexico-city` | Mexico City | MX | right | `mexico` / Mexico City + State of Mexico | Metro spans two states |

Add a region by writing a profile (pick a Geofabrik extract that contains the
box, and the matching openstreetmap.fr paths), then:

```bash
REGION=<id> ./infra/scripts/build-all.sh          # dev data for the web app
./infra/scripts/package-region.sh <id>            # offline pack for the apps
```

### Country rules for routing

Valhalla gives each road its country's rules from the country polygon the road
lies in, matched on the country's English name: driving side, whether
junctions are named (Japan), default access (e.g. bicycles on motorways). It
only uses **complete** country polygons, and regional or even country extracts
almost never contain one (the Netherlands, India, Japan and Brazil all reach
islands or disputed areas outside them). Without one, Valhalla 3.9 silently
marks **every road as left-hand traffic** — Amsterdam included.

So `prepare-admins.sh` builds the admin extract from the region's real state
polygons (admin_level 4, from the clip) plus a stand-in country polygon around
the region and those states (`country_boundary.py`), tagged with `COUNTRY` and
`COUNTRY_NAME`. `COUNTRY_NAME` must be the English name Valhalla's admin rules
use (`Netherlands`, `India`, `Japan`, `Kenya`, …). After every Valhalla build,
`check-routing.sh` drives a few kilometres at each region's centre (one-shot
`valhalla_service`, no server, no network) and fails when the route's driving
side differs from `DRIVING_SIDE`. A region must lie within one country; for a
cross-border region leave `COUNTRY` empty and point `ADMIN_SOURCE_URL` at an
extract with complete country polygons.

## Region packs

A region pack is what the Android (and later iOS) app downloads to work fully
offline: map, search, road features, turn-by-turn routing and, where open
timetables exist, public transport.

```bash
./infra/scripts/package-region.sh amsterdam [tokyo …]
```

Output in `infra/data/packs/`, laid out like the release:

| File | Contents |
| --- | --- |
| `<id>.pmtiles` | Vector tiles, PMTiles v3, OpenMapTiles schema, z0–14 |
| `<id>-search.json` | `{"v":1\|2,"region":id,"attribution":…,"items":[[name,kind,lon,lat,rank(,latin)]…]}` |
| `<id>-features.json` | `{"v":1,"items":[[kind,lon,lat,label,extra]…]}`, kinds `camera toll services rest_area exit parking fuel charging` |
| `<id>-valhalla.tar` | Valhalla tile extract (uncompressed, `index.bin` first) for **this region only** |
| `<id>-transit.bin` | Public transport timetables (Orbit transit pack, format ORTP v1, read by `packages/transit-core`). **Optional**: only regions whose open GTFS feeds have service inside the box have one (see [Transit timetables](#transit-timetables)) |
| `<id>.region.json` | This region's manifest entry (CI merges these) |
| `packs.json` | Manifest of every region packaged here |

`package-region.sh` runs the region pipeline first where needed (`BUILD=auto`,
the default: a step runs only when its output is missing or older than its
inputs, so right after `build-all.sh` only the routing tiles are built;
`BUILD=1` runs everything; `BUILD=0` only packages). The per-region Valhalla
tiles are built in `infra/data/packs-work/<id>/`, so the multi-region dev
tileset in `infra/data/valhalla/` is never touched.

The pack **version** is the date of the OpenStreetMap data (`YYYYMMDD`, from the
extract's replication timestamp, which `clip-region.sh` keeps in the clip
header), or today when the extract carries none; set `PACK_VERSION` to
override. Apps should treat a changed `sha256` as an update too.

### Manifest contract

`packs.json` (shared by this pipeline, the Android app and the iOS app;
checked by `packs_manifest.py validate`):

```json
{"v": 2, "generated": "2026-11-28T16:15:38Z", "regions": [{
  "id": "amsterdam", "name": "Amsterdam", "country": "NL",
  "bbox": [4.7, 52.27, 5.1, 52.46], "center": [4.9, 52.365], "version": "20261127",
  "files": {
    "map":      {"name": "amsterdam.pmtiles",       "bytes": 26675138, "sha256": "…"},
    "search":   {"name": "amsterdam-search.json",   "bytes": 1260117,  "sha256": "…"},
    "features": {"name": "amsterdam-features.json", "bytes": 324294,   "sha256": "…"},
    "routing":  {"name": "amsterdam-valhalla.tar",  "bytes": 46868480, "sha256": "…"},
    "transit":  {"name": "amsterdam-transit.bin",   "bytes": N,        "sha256": "…"}}}]}
```

- `country`: ISO 3166-1 alpha-2, upper case, from the profile's `COUNTRY`.
  Left out for a cross-border region (empty `COUNTRY`); manifests published
  before the field existed have none, and still merge and validate.
- `files.map`, `search`, `features`, `routing` are always there;
  `files.transit` only for regions with timetables. Apps ignore file kinds
  they do not know; the validator rejects them (a builder bug).
- `validate --files-dir` also opens each file: PMTiles v3 header, index
  shapes, the Valhalla tar layout, and for transit the ORTP v1 header, its
  section directory, the sections the router needs and a `META` section
  naming the same region.

File names are relative to the manifest's URL. `packs_manifest.py` also merges
entries into a manifest (`merge --base old.json --out packs.json entry.json…`;
regions not rebuilt are kept, `--drop <id>` removes one) and its tests run
with `python3 -I infra/scripts/test_packs_manifest.py`.

Pack sizes as built (tiles + search + features + routing): Amsterdam 27 + 1.3 +
0.3 + 47 ≈ 75 MB, Mexico City 23 + 5.2 + 0.2 + 91 ≈ 119 MB, Nairobi 13 + 0.9 +
0.1 + 28 ≈ 41 MB. Transit files are capped at `TRANSIT_MAX_MB` (16 MB).

### Transit timetables

`package-region.sh` builds `<id>-transit.bin` with the transit pack builder
in [`packs/transit`](packs/transit/README.md) (Python 3.11+, standard library
only), from the feeds `packs/transit/regions.json` lists for the region:

| Region | Feeds | Licence |
| --- | --- | --- |
| `amsterdam` | OpenOV, the Dutch national GTFS (`gtfs.ovapi.nl/nl/gtfs-nl.zip`, mirror `gtfs.openov.nl`): every Dutch operator, the feed Transitous uses | CC0-1.0 |
| `delhi-ncr` | Transitous `in.json` (Delhi Metro and DTC are not in it yet, so usually no service in the box → no transit file) | per feed |
| `tokyo`, `nairobi`, `sao-paulo`, `mexico-city` | Transitous `jp`, `ke`, `br`, `mx` | per feed |

The pack keeps stops inside `BBOX` (trips keep their in-box stops) and the
service days of a window: `TRANSIT_DAYS` (28) days from `TRANSIT_START`
(`yesterday`, UTC, so trips after midnight of the previous service day
work). Trips outside the window are skipped before their stop times are read,
which keeps a national feed cheap to clip. If the file would exceed
`TRANSIT_MAX_MB` (16 MB) the window is halved (down to 7 days), then GTFS trip
ids are dropped. Publisher and licence of every feed go into the file's
metadata (`python -m orbit_transit info <file>`), and the apps show its
`attribution`.

| Outcome | Result |
| --- | --- |
| Feeds have service in the box | `<id>-transit.bin`, `files.transit` in the entry |
| Region not in `regions.json`, or its feeds have no service in the box (builder exit 3) | No transit file; the pack is built as usual |
| Feeds cannot be downloaded/read (exit 4), or the pack does not fit even for a week (exit 5) | Warning (a `::warning::` annotation in Actions), no transit file; fatal with `TRANSIT_STRICT=1` |
| Configuration error (exit 2) or a crash | The build fails |

Settings (environment, defaults in `scripts/config.sh`): `TRANSIT=0` leaves
transit out; `TRANSIT_GTFS="a.zip dir/ …"` builds from local GTFS instead of
the region's feeds; `TRANSIT_START`, `TRANSIT_DAYS`, `TRANSIT_MAX_MB`;
`TRANSIT_CACHE_DIR` (default `data/sources/transit/`: downloaded feeds, reused
until deleted). With `BUILD=auto` the transit file is rebuilt when it is older
than 12 hours (timetables change upstream and the window moves), with
`BUILD=1` always, with `BUILD=0` only when missing (and always when
`TRANSIT_GTFS` is set).

Offline test of the packaging path (most GTFS hosts are unreachable from
sandboxes; GitHub runners reach them), with the synthetic GTFS fixtures and
an existing Amsterdam build, skipping every heavy step. The fixture
calendars run through 2026; later, add e.g. `TRANSIT_START=2026-03-02`.

```bash
# The fixture city lies in Nairobi: no service in the Amsterdam box, so the
# pack has no transit file and the build still succeeds.
BUILD=0 TRANSIT_GTFS=infra/packs/transit/fixtures/gtfs-mini ./infra/scripts/package-region.sh amsterdam

# A synthetic city centred on Amsterdam: the pack gets amsterdam-transit.bin.
(cd infra/packs/transit && python3 -m orbit_transit.synth /tmp/synth-ams --size 16)
BUILD=0 TRANSIT_GTFS=/tmp/synth-ams ./infra/scripts/package-region.sh amsterdam
```

### Publishing from GitHub Actions

`.github/workflows/packs.yml` builds and publishes packs as assets of the
release **`packs-latest`**; the apps read

    https://github.com/namanwtf/orbit/releases/download/packs-latest/packs.json

and download the files next to it.

- **Run it:** Actions → *Region packs* → *Run workflow*, with the region ids
  (default `delhi-ncr amsterdam`).
- **Weekly:** a scheduled run every Monday 02:23 UTC rebuilds with fresh OSM
  data. Turn it off by setting the repository variable `PACKS_SCHEDULE` to
  `off` (or disable the workflow in the Actions tab); `PACKS_REGIONS` sets the
  regions it builds.
- **Jobs:** *plan* checks the region ids and tests the manifest tool and the
  transit builder; *build*
  runs `package-region.sh` once per region (a matrix on `ubuntu-latest`, up
  to 4 in parallel, Geofabrik downloads, routing check included); *publish*
  merges the new entries into the published `packs.json` (regions not rebuilt,
  or whose build failed, keep their previous entry), validates sizes and
  checksums, and uploads region files first and the manifest last with the
  `gh` CLI (`GITHUB_TOKEN`, `contents: write`). It creates the release when
  it does not exist yet.
- **Caches:** Planetiler's water polygons, Natural Earth and lake centrelines
  (~1.3 GB, key `planetiler-inputs-v1`; bump to refresh), Valhalla's time
  zone database (monthly) and each region's GTFS downloads and feed lists
  (`transit-gtfs-<id>-<ISO week>`: reruns in the same week reuse them, a new
  week downloads fresh timetables). OSM extracts are always downloaded fresh.
- **Transit:** built in the same matrix job (GTFS hosts are reachable from
  the runners), uploaded with the other files when the region has one, and
  summarised (feeds, licences, service window, counts) in the job summary.
- **Size limits:** release assets can be up to 2 GB each, far above city packs.

While assets are being replaced, a client may briefly see an old `packs.json`
with a new file: on a checksum mismatch, fetch the manifest again and retry.

To serve packs locally the way the release does, `docker compose` exposes
`infra/data/packs/` at `http://localhost:8080/packs/`.

### Towards country and planet scale

Packs are independent per region, so the matrix scales out by adding profiles;
a run's cost is dominated by the source download and Planetiler. City packs
are 40–120 MB, about two thirds of it routing tiles. Next steps toward country and planet coverage: per-country
profiles with `PLANETILER_JAVA_OPTS` raised, a self-hosted or larger runner
for the biggest countries, Valhalla's own tile hierarchy for splitting a
country's routing tiles into downloadable chunks, and real complete country
polygons (from one planet admin extract) replacing the stand-ins.

## Dev data: build everything for one region

```bash
REGION=amsterdam ./infra/scripts/build-all.sh
```

Steps (each script can be run on its own; settings are in `scripts/config.sh` and can be overridden with environment variables):

| Script | What it does | Output |
| --- | --- | --- |
| `download-osm.sh` | Downloads the profile's Geofabrik extract. If Geofabrik is unreachable (`OSM_SOURCE=auto`, the default), falls back to the openstreetmap.fr extracts in `OSMFR_PATHS` and merges them, keeping the newest version of each object and the oldest data timestamp. | `data/sources/<id>-source.osm.pbf` |
| `clip-region.sh` | Clips to `BBOX` with osmium (`smart` strategy, so roads crossing the edge stay whole and boundary relations are completed), keeping the data timestamp. | `data/osm/<id>.osm.pbf` |
| `prepare-admins.sh` | State polygons + a stand-in country polygon for Valhalla's country rules (see above). | `data/osm/<id>-admins.osm.pbf` (~0.1–1 MB) |
| `build-pmtiles.sh` | Planetiler (OpenMapTiles profile), z0–14, limited to the region. All inputs are downloaded on the host first; the container runs with `--network none`. | `data/tiles/<id>.pmtiles` |
| `download-fonts.sh` | Glyph PBFs (Noto Sans and others) for labels. | `data/fonts/` |
| `build-valhalla.sh` | Valhalla tools from the official image: admins, time zones, tiles, tar extract, then `check-routing.sh`. One tileset over all built regions (`VALHALLA_REGIONS` / `VALHALLA_DIR` narrow it; `package-region.sh` uses that). | `data/valhalla/` |
| `check-routing.sh` | Routing smoke test per region: a route at the centre, on the expected driving side. | — |
| `build-search-index.sh` | Named places, POIs, stations and roads → a compact JSON index for instant search; plus the road-features index (speed cameras, tolls, services, exits, parking, fuel, EV charging). | `data/search/<id>.json`, `data/search/<id>-features.json` |
| `write-regions-manifest.sh` | Lists every built region for the web app's region picker. | `data/tiles/regions.json` |
| `package-region.sh` | Offline region pack + `packs.json` entry, transit timetables included (see above). | `data/packs/` |
| `fetch-sample-routes.mjs` | (Optional) Queries a running Valhalla for the demo trips and refreshes the bundled fallback routes in `apps/web/src/sample/`. | JSON in the web app |

Timings on a 4-vCPU cloud container for Amsterdam: clip under 1 min,
Planetiler under 1 min, Valhalla ~20 s, whole pack from an existing clip
~1.5 min. Downloads take most of the time on a fresh machine (Planetiler's
inputs are ~1.3 GB once).

## Serve

```bash
docker compose -f infra/docker-compose.yml up
```

| Service | Port | What |
| --- | --- | --- |
| `tiles` | 8080 | nginx: `/tiles/<id>.pmtiles` (HTTP range requests), `/tiles/regions.json`, `/search/`, `/packs/`, `/fonts/…` |
| `valhalla` | 8002 | `valhalla_service` on the built dev tileset (read-only mount, never rebuilds) |
| `web` | 5173 | Vite dev server for `apps/web`, proxying `/data` → tiles and `/valhalla` → Valhalla |

Only port 5173 needs to be opened in a cloud dev environment.

## Behind an HTTPS proxy

Some sandboxes only allow outbound traffic through a proxy that containers
can't reach. The scripts download everything with `curl` on the host, so only
one step needs network inside a container: Valhalla's time-zone build (once;
later builds reuse `data/sources/timezones.sqlite`). Pass the proxy through:

```bash
DOCKER_RUN_ARGS="--network host -e https_proxy=$HTTPS_PROXY -v /path/to/proxy-ca.crt:/etc/ssl/certs/ca-certificates.crt:ro" \
  ./infra/scripts/build-valhalla.sh
```

or skip time zones with `BUILD_TIMEZONES=0` (routes then carry no local times).

## Known caveats

- Transit packs for regions fed by a whole country's Transitous file (for a
  large country such as Japan, many feeds) download every feed in it before
  clipping; that is slow, and a region-specific `"feeds"` list in
  `packs/transit/regions.json` is the better long-term choice, as for
  Amsterdam.

- The image tags are `latest` (Planetiler 0.10.x SNAPSHOT and Valhalla 3.9.3 at the time of writing). Pin digests once the pipeline settles. Planetiler recently switched its water and lake inputs to Parquet; the URLs in `config.sh` follow that.
- With the openstreetmap.fr fallback, Planetiler logs a handful of "missing node location" warnings for ways that cross extract borders and were edited between the extracts' dates. The affected ways are dropped from the tiles (a few out of ~1 million). The Geofabrik path doesn't have this.
- Valhalla logs `NOT NULL constraint failed: admin_access.admin_id … name change for <country>` for every country in its access table that is not in the admin database. That is expected for regional builds.
- Dev tilesets built before the country stand-ins had left-hand traffic in Amsterdam. Rebuild with `build-valhalla.sh` after `prepare-admins.sh`.
