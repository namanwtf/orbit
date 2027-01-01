# infra — data pipeline, region packs and services

Builds map, search and routing data for any region on Earth, packages it as
offline **region packs** for the apps, publishes those from GitHub Actions, and
serves the data locally with Docker Compose for development. Open data only
(OpenStreetMap, Overture Maps places, Natural Earth, open GTFS timetables). Nothing in `infra/data/`
is committed: every file there is downloaded or built by these scripts.

## Requirements

A Linux machine with Docker: a GitHub Codespace (the repo's devcontainer), any
cloud VM, or a CI runner. About **4 CPUs, 8 GB RAM, 10 GB free disk** for a
city region. Optional: `osmium-tool` on the host (the devcontainer installs it).
Without it the scripts build a small Debian image with osmium. Python 3
(standard library only), plus pyarrow for the [Overture places](#overture-places)
in the search index: `build-search-index.sh` installs it into
`data/venv/overture` from `scripts/requirements-overture.txt` when `python3`
has none (or set `OVERTURE_PYTHON`; without pyarrow the index is built from
OSM only). The optional [open buildings](#open-buildings) use the same pyarrow.

## Regions

A region profile in `infra/regions/<id>.env` describes one area:

| Setting | Meaning |
| --- | --- |
| `REGION_NAME` | Display name in the apps' region list |
| `BBOX` | `min_lon,min_lat,max_lon,max_lat` |
| `TIMEZONE` | The region's IANA time zone (`Asia/Kolkata`): transit timetables are converted to it, and the apps show times in it. Required for transit |
| `OSM_EXTRACT_URL` | Geofabrik extract that covers the box |
| `OSMFR_PATHS` | openstreetmap.fr extracts used when Geofabrik is unreachable (merged when several) |
| `OSM_PRIMARY` | `geofabrik` (default) or `osmfr`: the region's own source. `osmfr` builds from `OSMFR_PATHS` and records it as the primary source, not a fallback (Delhi NCR: Geofabrik's `northern-zone` lacks Noida and Ghaziabad). A Geofabrik build of such a region (`OSM_SOURCE=geofabrik`) is marked as a fallback |
| `OSMFR_CANDIDATES`, `OSM_CLIP_POLY` | World-catalog profiles: openstreetmap.fr extracts that may contain the region, smallest first, `\|` between candidates (`asia/japan/chugoku\|asia/japan`), and the region's boundary polygon (`.poly`, relative to the profile). The first candidate whose polygon contains the region's is used, and the region is cut out of it along `OSM_CLIP_POLY` (see [Sources and fallback](#sources-and-fallback)) |
| `OSM_FALLBACK`, `OSM_PARENT_EXTRACT_URL` | What happens when `OSM_EXTRACT_URL` cannot be downloaded, a list tried in order: `osmfr` (default) uses `OSMFR_PATHS` (or `OSMFR_CANDIDATES`); `parent` clips the region from the parent extract `OSM_PARENT_EXTRACT_URL`, only from a verified copy already on disk; `none` nothing. World-catalog profiles: `parent osmfr` |
| `COUNTRY`, `COUNTRY_NAME` | ISO 3166-1 alpha-2 code and English name of the country the region lies in (routing rules, see below). `COUNTRY` is also the region's `country` in `packs.json`, from which the apps take driving side, units and sign styles |
| `DRIVING_SIDE` | `left` or `right`; checked on the built routing tiles |
| `MAP_LANGUAGES` | `name:xx` languages kept in the vector tiles, e.g. `en,ja` |
| `ADMIN_SOURCE_URL` | Optional wider extract for state polygons (default: the regional clip) |
| `ADMIN_COUNTRY`, `ADMIN_COUNTRY_NAME` | Optional: the country whose routing rules the stand-in country polygon carries when it is not `COUNTRY` (an extract of several countries that drive on the same side; default `COUNTRY` / `COUNTRY_NAME`) |
| `CLIP` | `0`: the source extract is the region, used as is instead of clipped to `BBOX` (world-catalog profiles; a fallback source is still cut along `OSM_CLIP_POLY`); default `1` |
| `PACK_RELEASE` | GitHub release the pack's files are published to (default `packs-latest`, next to the manifest) |
| `REGION_CONTINENT`, `REGION_PARENT`, `REGION_PATH`, `REGION_COUNTRIES` | Optional world-catalog fields passed on to the manifest (`continent`, `parent`, `path` with `\|` between names, `countries`) |

Profiles today, on five continents, both driving sides:

| id | Region | Country | Drives on | Source (Geofabrik / openstreetmap.fr fallback) | Notes |
| --- | --- | --- | --- | --- | --- |
| `amsterdam` | Amsterdam | NL | right | `noord-holland` / `noord_holland` | Dense data and transit; test region |
| `delhi-ncr` | Delhi NCR | IN | left | Delhi + Haryana + Uttar Pradesh from openstreetmap.fr (`OSM_PRIMARY=osmfr`) | Sparse lane data; test region |
| `tokyo` | Tokyo | JP | left | `japan/kanto` / `japan/kanto` | Dense rail, named intersections |
| `nairobi` | Nairobi | KE | left | `kenya` / `kenya` | Sparse data, informal transit |
| `sao-paulo` | São Paulo | BR | right | `brazil/sudeste` / `brazil/southeast/sao-paulo` | Large metro area |
| `mexico-city` | Mexico City | MX | right | `mexico` / Mexico City + State of Mexico | Metro spans two states |
| `shenzhen` | Shenzhen | CN | right | `china` / `china/guangdong` | Dense metro and expressways; Hong Kong not included |

These hand-written city profiles are test regions. Coverage of the whole world
comes from the [world catalog](#world-catalog): one generated profile per
country, or per state/province for big countries, with the same settings.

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
side differs from `DRIVING_SIDE`. When the centre is far from any road, it
drives from the region's main places instead (`routing_probes.py`): up to
three cities or towns from its search index, those with the most OSM
entries (streets, addresses, shops) within about 2 km first, then those
with the most names, and only places inside the region's polygon
(`OSM_CLIP_POLY`) or box. Each drive goes to the nearest other place on the
same patch of mapped land (index entries on a ~550 m grid, touching cells
joined), else to the farthest entry of that patch: a small island without a
road or ferry link drives on itself (Wuqiu, off Taiwan, drove to the next
islet until 2026-12-12 and failed the region). The grid cannot split a strait
narrower than about two cells: Gulangyu, a car-free island 600 m off Xiamen,
is on the same patch as Xiamen's old centre, whose drive went there on
2026-12-15. So a drive has up to three ends (the nearest places, each at
least 1 km from the ones before it, then the farthest entry of the patch),
and when Valhalla answers "Impossible route between points" (both ends lie
on roads, but no road joins them) it tries the next one; any other error
(no road within reach of an end) fails the drive at once, and so does a
drive whose every end is impossible. When the box's centre lies
outside the region's polygon (a region of separate pieces), the centre drive
starts in the middle of the polygon's largest piece. A region cut out of a bigger extract
carries the capitals of its neighbours as members of the boundary relations
the cut completes (Toronto and Ottawa in Quebec cut from the Canada
extract), with no road near them; until 2026-12-05 the check drove from the
index's first city and failed on such a place. Every drive that fails is
logged with its error. Every drive from a main place must route (routing
tiles that miss part of the region fail); the drive at the centre is
required only when it is the only one, since a country's centre may be far
from roads. `ROUTING_CHECK=any` passes a region when one drive routes (the
rule before 2026-12-07), for a region of islands, say.
`python3 -I infra/scripts/test_routing_probes.py` tests the choice of drives
and runs `check-routing.sh` with a stand-in `docker`. A region must lie within one country; for a
cross-border region leave `COUNTRY` empty and point `ADMIN_SOURCE_URL` at an
extract with complete country polygons.

### Two-wheeler access

The app routes two-wheelers (scooters and small motorbikes, the everyday
vehicle in India and much of Asia) with Valhalla's `motor_scooter` costing,
which uses each road's *moped* access. Valhalla's tag transform sets that from
the `moped`, `mofa` and `motor_vehicle` tags only, so a road tagged
`motorcycle=no` (many Indian expressways and access-controlled highways,
mapped as `highway=trunk` or `primary`) stayed open to two-wheelers.

The routing tiles are therefore built with `infra/valhalla/graph.lua`
(`VALHALLA_GRAPH_LUA`): Valhalla's own `lua/graph.lua` (MIT, licence in
`infra/valhalla/LICENSE`) with one rule added between `ORBIT BEGIN` and
`ORBIT END` lines. Where a way has no `moped` or `mofa` tag:

- a `motorcycle` value that closes the way to motorcycles (`no`,
  `agricultural`, `forestry`, `discouraged`) closes it to two-wheelers too;
  `motorcycle:forward` / `motorcycle:backward` decide their own direction,
  unless `moped:forward` / `mofa:forward` (or `:backward`) do;
- a value that keeps motorcycles in (`yes`, `private`, `destination`, …)
  changes nothing. The rule only ever closes roads: `private` and
  `destination` mean for two-wheelers what they already mean for
  motorcycles in Valhalla, which marks a road destination-only for every
  vehicle alike, from `access`, `vehicle`, `motor_vehicle` and `motorcar`;
- `motorroad=yes` closes the way to two-wheelers unless `motorcycle`
  explicitly lets motorcycles in. (Valhalla's own motorroad default already
  closed trunk and primary motorroads in countries without their own access
  rules, India among them; the rule makes it hold on every road class and
  in every country.)

A `moped` or `mofa` tag always wins. Barriers on nodes (`motorcycle=no` on a
gate) are not covered. Cars, lorries, motorcycles, bicycles and walking are
unchanged.

The copy belongs to one Valhalla version: its header names the version and
the SHA-256 of the upstream file, `config.sh` pins `VALHALLA_IMAGE` to that
version's image digest, and `build-valhalla.sh` stops when the image runs
another one (`VALHALLA_GRAPH_LUA=` builds with Valhalla's built-in rules
instead). To move to a newer Valhalla: take `lua/graph.lua` at the commit
that `valhalla_build_tiles --version` prints, put the header and the two
`ORBIT` blocks back in (each followed by one blank line), update the
`valhalla-version`, `upstream` and `upstream-sha256` header lines and the
image digest, and run the test. A changed copy rebuilds every pack's routing
tiles (it is part of `routing.options`).

`python3 -I infra/scripts/test_two_wheeler_access.py` checks that the copy
is upstream's file plus the marked blocks only, matches the pinned version
and is wired into the build. Where Docker has the pinned image and
osmium-tool is installed, it also builds a few synthetic roads (a trunk with
`motorcycle=no`, a motorroad, `moped=yes`, `motorcycle=destination`, a
directional tag, …) into tiles with the copy and with Valhalla's built-in
rules, and checks which road `motor_scooter`, `motorcycle` and `auto` routes
take.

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
| `<id>.pmtiles` | Vector tiles, PMTiles v3, OpenMapTiles schema, z0–14, slimmed to what the app styles draw (`MAP_SLIM`, see [Pack size](#pack-size)) |
| `<id>-search.json` | `{"v":1\|2\|3,"region":id,"attribution":…,"loc":[…],"items":[[name,kind,lon,lat,rank(,latin)(,details)]…]}`. v3 adds address entries (kind `address`, "H-34, Sector 29, Gurgaon") and, on places, a details object (phone `p`, hours `h`, website `w`, cuisine `c`, wheelchair `wc`, address `a` + locality `l` as an index into `loc`); see `build_search_index.py`. With [Overture places](#overture-places): their rows are ordinary rows whose details carry `"s":"o"`, and the file has a top-level `"overture"` (the release) and names the sources in `attribution`. `"tags"` (before `"items"`) maps each category chip's OSM tags to the positions of their places; every chip tag the builder knows is listed, `[]` where the region has none, so the app tells "none here" from "built before that chip" |
| `<id>-search-v2.bin` | The same place search as a binary index, with everything else the app takes from `-search.json` (rows, details, chip tags; `packages/search-core/FORMAT.md`), written by `build-search-binary.sh` (`SEARCH_BINARY=0`: none). The Android app downloads it instead of `-search.json` and opens it in place; apps that do not know it keep downloading `-search.json`. Packs built before it may list the first layout, `<id>-search.bin` |
| `<id>-features.json` | `{"v":1,"kinds":[…],"items":[[kind,lon,lat,label,extra]…]}`, kinds `camera toll services rest_area exit parking fuel charging signals avgspeed_start avgspeed_end lane_closed gateway`; `kinds` lists every kind the builder writes, so readers tell "none mapped" from "built before that kind" (older packs have no `kinds`). For `services` and `rest_area`, `extra` lists what the area offers as `;`-separated `key=value` fields: `a=` amenity letters in the order `p` parking, `f` fuel, `c` EV charging, `t` toilets, `r` food, `s` shop, `h` hotel; `fuel=` brand and `ev=` charging operator (two at most, joined by ` / `), e.g. `a=pfctrs;fuel=Sinopec;ev=State Grid`. Found from the area's own tags and the OSM objects inside it (within 150 m of a node). Packs built before this have `""` there (amenities unknown); readers ignore keys they do not know. `signals`: OSM `highway=traffic_signals` and signalled crossings (not emergency or flashing lights), one row per junction (nodes within 30 m merged), label and extra empty. `avgspeed_start` / `avgspeed_end`: the two ends of an average-speed check zone (`type=enforcement` + `enforcement=average_speed` relation: its `from` and `to` members, else its first and last `device`), both with extra `zone=<relation id>;maxspeed=80` (`;unit=mph` for mph); one-directional. A camera's own limit is `maxspeed=50`, or `maxspeed=30;unit=mph` in mph (packs built before carry the raw OSM value, e.g. `maxspeed=30 mph`, which the apps also read; a value that is not a number is left out). Cameras tagged `enforcement=average_speed` get `;enforcement=average_speed` after their `maxspeed=`. `lane_closed`: a way and direction where some, not all, lanes are closed to private cars (OSM `access`/`vehicle`/`motor_vehicle`/`motorcar:lanes` = no, private…, or `bus`/`psv`/`hov:lanes` = designated), at the way's last point, label empty, extra `lanes=--b;line=<polyline, 1e-5>` (a letter per lane left to right: `-` open, `x` no access, `b` bus/PSV, `h` car-pool); time-dependent rules give no row. `gateway`: where a major road (motorway to tertiary) crosses the region's boundary (`border_gateways.py`: the region's polygon, else its box), at that crossing, label the road's ref or name, extra `hw=primary;d=out|in|both;b=<bearing out of the region>`: the app routes a trip between two downloaded regions in parts, each with its own region's tiles, and joins the parts on a gateway (a pack keeps every road that crosses its boundary whole, so both regions hold the road). Old apps skip kinds they do not know. See `build_features_index.py` |
| `<id>-valhalla.tar` | Valhalla tile extract (uncompressed, `index.bin` first) for **this region only** |
| `<id>-transit.bin` | Public transport timetables (Orbit transit pack, format ORTP v1, read by `packages/transit-core`). **Optional**: only regions whose open GTFS feeds have service inside the box have one (see [Transit timetables](#transit-timetables)) |
| `<id>.region.json` | This region's manifest entry (CI merges these) |
| `packs.json` | Manifest of every region packaged here |
| `<file>.gz` | gzip copy of a file, for a smaller download: by default of `-search.json`, `-search-v2.bin`, `-features.json` and `-valhalla.tar` (`PACK_GZIP`, see [Pack size](#pack-size)). Apps decompress it while it downloads to check it; the Android app then keeps search and features as the `.gz` copy and the routing tiles as a folder of compressed tiles (see [Pack size](#pack-size)) |
| `<file>.xz` | xz copy of a file, smaller than its `.gz`: by default of `-search-v2.bin`, `-features.json` and `-valhalla.tar` (`PACK_XZ`, see [Pack size](#pack-size)). Apps that know it download it instead of the `.gz` and decompress it while it downloads into what the `.gz` gives: the same `-search-v2.bin`, the same folder of routing tiles, features kept as gzip |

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
    "routing":  {"name": "amsterdam-valhalla.tar",  "bytes": 45721600, "sha256": "…",
                 "gzip": {"name": "amsterdam-valhalla.tar.gz", "bytes": 15513502, "sha256": "…"}},
    "transit":  {"name": "amsterdam-transit.bin",   "bytes": N,        "sha256": "…"}}}]}
```

- `country`: ISO 3166-1 alpha-2, upper case, from the profile's `COUNTRY`.
  Left out for a cross-border region (empty `COUNTRY`); manifests published
  before the field existed have none, and still merge and validate.
- `files.map`, `search`, `features`, `routing` are always there;
  `files.transit` only for regions with timetables. Apps ignore file kinds
  they do not know; the validator rejects them (a builder bug).
- `gzip` (optional, on any file): a gzip-compressed copy published next to
  the file, `<name>.gz`, with its own `bytes` and `sha256`. The file's own
  `bytes` and `sha256` stay those of the **uncompressed** file, which is what
  the apps store and verify. Apps that know the field download the copy and
  decompress it as it streams in (Android: `java.util.zip`, no extra
  library); older apps ignore it and download the plain file, which is always
  published too. Release assets are served without `Content-Encoding`, so the
  compression has to be a separate file.
- `xz` (optional, only on `search-index-v2`, `features`, `routing`, `map`,
  `transit`, `terrain`, `contours`, `satellite`): an xz copy, `<name>.xz`,
  described like `gzip` (the already-compressed raster kinds `terrain`,
  `contours` and `satellite` rarely shrink enough to publish one). One `.xz` stream (LZMA2) that decodes within 16 MiB
  (`package-region.sh` uses an 8 MiB dictionary, about 9 MiB to decode;
  `validate` refuses a copy that needs more). Apps that know the field
  download it instead of the `gzip` copy and decompress it as it streams in,
  checked against the file's own `bytes` and `sha256` (Android: XZ for Java,
  0BSD), into the same stored form as from the `gzip` copy (routing as a
  folder of gzip tiles, features as a gzip file). Android 1.1.52 reads it on
  `search-index-v2` only, older apps not at all; they keep downloading the
  `gzip` copy, which stays published. The search file gets none.
- `validate --files-dir` also opens each file: PMTiles v3 header, index
  shapes, the Valhalla tar layout, and for transit the ORTP v1 header, its
  section directory, the sections the router needs and a `META` section
  naming the same region. A `.gz` or `.xz` copy found there is checked against
  its own size and checksum and must decompress to exactly the listed file.
- `url` (optional, on any file **and** on its `gzip` and `xz` copies): the absolute
  `https://` (or `http://`) URL to download that file from. See
  [File URLs](#file-urls-for-the-apps) below.
- `continent`, `parent`, `path`, `countries` (optional, world-catalog
  regions; apps ignore what they do not know): `continent` is a slug
  (`europe`, `asia`, `africa`, `north-america`, `south-america`,
  `central-america`, `australia-oceania`, `antarctica`; Russia counts as
  `europe`); `parent` the id of the group the region belongs to, which is
  not itself a region (`germany-bayern` for `germany-bayern-oberbayern`);
  `path` the display names of that group's levels, outermost first
  (`["Germany", "Bayern"]`, `["United States", "California"]`); `countries`
  the ISO codes of an extract spanning several countries, which therefore has
  no `country` (`["MY", "SG", "BN"]`). A whole country has neither `parent`
  nor `path`.
- `superseded_by` (optional): the ids of the regions that replace this one
  since the world catalog split it, e.g. `"netherlands"` →
  `["netherlands-drenthe", …, "netherlands-zuid-holland"]`; every id is a
  region of the same manifest (the validator checks it). The old region's
  files stay published, so an installed copy keeps working; an app that
  knows the field offers to replace it with the parts that cover it and
  no longer lists it for new downloads (the Android app reads it: see "Split
  regions" in `apps/android/README.md`). `packs_manifest.py
  merge --catalog catalog.json` (the workflow's *Publish the manifest*)
  sets it on a region whose id is now a group of the catalog (the
  `parent` of its regions, not a region itself), once all of its parts are
  in the manifest; a merge without `--catalog` keeps an existing mark, and
  dropping one of the parts removes it.
- `built_at` (optional): when the region's files were built, UTC
  (`"2026-12-06T09:14:00Z"`); `packs_manifest.py entry` writes the time it
  runs (or `--built-at`). `version` is the date of the OSM data, so a region
  rebuilt from the same extract (new search places, say) keeps its version;
  the Android app then says what changed and when it was built ("Updated
  place search (built 6 Dec 2026)") instead of "Newer data" with the date
  already installed. Regions kept from an older manifest may have none, and
  apps accept that.
- `source` (optional; apps ignore it): where the region's OSM data came
  from, `{"provider": "geofabrik" | "openstreetmap.fr", "urls": [the
  extract(s) downloaded], "clip": "none" | "polygon" | "bbox", "fallback":
  true | false}`. `fallback` is true when the region's own extract could not
  be downloaded; `clip` says how the region was cut out (`none`: the extract
  is the region; `polygon`: along the region's boundary polygon). The id,
  file names and URLs never depend on it. Packs built before the field
  existed have none.
- `origin`, `mirrors` (optional, **top-level**, not per-region; apps that do
  not know them ignore them and download from GitHub as before): `origin` is
  the release download base every file `url` sits under, and `mirrors` is a
  list of `{name, base_url}` self-hostable copies of that base. See
  [Self-hostable mirrors](#self-hostable-mirrors) and
  [Self-hosting a pack mirror](../docs/self-hosting-mirrors.md).

A world-catalog entry, as `package-region.sh` writes it in CI:

```json
{"id": "germany-bayern-oberbayern", "name": "Oberbayern", "country": "DE", "continent": "europe",
 "parent": "germany-bayern", "path": ["Germany", "Bayern"],
 "bbox": [10.71, 47.38, 13.12, 49.11], "center": [11.915, 48.245], "version": "20261128",
 "files": {
  "map": {"name": "germany-bayern-oberbayern.pmtiles", "bytes": N, "sha256": "…",
          "url": "https://github.com/namanwtf/orbit/releases/download/packs-europe-germany/germany-bayern-oberbayern.pmtiles"},
  "routing": {"name": "germany-bayern-oberbayern-valhalla.tar", "bytes": N, "sha256": "…",
              "url": "https://github.com/namanwtf/orbit/releases/download/packs-europe-germany/germany-bayern-oberbayern-valhalla.tar",
              "gzip": {"name": "germany-bayern-oberbayern-valhalla.tar.gz", "bytes": M, "sha256": "…",
                       "url": "https://github.com/namanwtf/orbit/releases/download/packs-europe-germany/germany-bayern-oberbayern-valhalla.tar.gz"}},
  "search": {…}, "features": {…}}}
```

#### File URLs (for the apps)

Hand-written city regions are published next to `packs.json` in
`packs-latest`; world-catalog regions are published in per-continent
releases (`packs-<continent>`, or `packs-<continent>-<country>` for the
regions of a split country), because one release holds at most 1000 assets.
There is still **one** manifest, `packs-latest/packs.json`, listing every
region; for files that do not sit next to it, the entry says where they are:

- For each file `F` of a region (`files.map`, `files.search`, …) the app
  downloads from `F.url` when present, otherwise from
  `<manifest base URL> + "/" + F.name` (today: `PackStore.join(baseUrl, F.name)`).
- For its gzip copy `G = F.gzip` (and its xz copy `F.xz` alike): from `G.url`
  when present, otherwise from `<manifest base URL> + "/" + G.name`.
- `F.name` stays what it was: the bare file name, unique per region, under
  which the app stores the file; `bytes` and `sha256` are checked exactly as
  before. A `url` ends with `"/" + name`, or with `"/" +` the file's content
  name: its name with `-` and the first 12 hex digits of its own sha256 before
  the extension (`amsterdam-3fa2b1c4d5e6.pmtiles`; the validator enforces
  both). The publish job uploads every file under its content name, so a new
  build never replaces a file a published `packs.json` points at. Apps must
  download from `url` and never build a name themselves.
- The pipeline sets `url` on every file of a region and on every copy, or on
  none (hand-written regions built locally). CI sets it on hand-written regions
  too, pointing into `packs-latest`, so older apps lose nothing.
- GitHub answers with a redirect to its object store; follow redirects
  (HTTPS only), as for the plain names today.
- **Older apps** (without `url` support) ignore the field and would fetch
  world-catalog files from `packs-latest`, where they are not: those downloads
  fail with HTTP 404 and the app shows the region as failed. Since files are
  uploaded under content names, the same holds for hand-written regions once
  they are rebuilt (only builds from before `url` support, November 2026).

`packs.json.gz`, published next to `packs.json`, is the same manifest
gzip-compressed (a world manifest is several hundred KB; gzip makes it about
a third of that), for apps that want to fetch it instead.

File names are relative to the manifest's URL unless a file has a `url`.
`packs_manifest.py` also merges entries into a manifest (`merge --base
old.json --out packs.json entry.json…`; regions not rebuilt are kept, `--drop
<id>` removes one, `--catalog catalog.json` sets `superseded_by`), plans release uploads (`assets`: files grouped by the
release in their `url`; a region with a file over GitHub's 2 GiB asset limit
or a missing file is left out and keeps its published files), and its tests
run with `python3 -I infra/scripts/test_packs_manifest.py`.

Optional terrain: with `TERRAIN=1`, `package-region.sh` also runs
`build-terrain.sh`, which builds `<id>-terrain.pmtiles` (Terrarium elevation
tiles up to z12, for a hillshade) and `<id>-contours.pmtiles` (contour lines every
20 m, z11-14, layer `contour`, attribute `ele`) from the Copernicus GLO-30
elevation model with `terrain.py` (GDAL, tippecanoe, numpy, Pillow and the
`pmtiles` package; the DEM is downloaded once into `data/sources/dem`) and lists
both in the manifest entry (`packs_manifest.py entry --terrain`). They are not
part of the default download: the app offers them per region ("Terrain", about
40 MB for a city region). Credit: "Contains modified Copernicus DEM data".
`TERRAIN=0` (the default) leaves them out, and a rebuilt region without them
no longer lists them. Tests: `python3 -I infra/scripts/test_terrain.py`.

Optional offline satellite imagery: with `SATELLITE=1`, `package-region.sh` also
runs `build-satellite.sh`, which builds `<id>-satellite.pmtiles` (true-colour
raster tiles up to `SATELLITE_MAXZOOM`, z13 by default, drawn by the app as a
baselayer) from open Copernicus **Sentinel-2 L2A** surface-reflectance scenes with
`satellite.py` and lists it in the manifest entry (`packs_manifest.py entry
--satellite`). It is self-built so the satellite layer works with no network,
unlike today's online source. The steps: `search` queries a STAC API
(`SATELLITE_STAC`, default [earth-search](https://earth-search.aws.element84.com/v1),
free and anonymous, which indexes the Sentinel-2 cloud-optimised GeoTIFFs on the
AWS open-data mirror) for the least-cloud scenes in a season window
(`SATELLITE_SEASON`, an inclusive `MM-MM`; `SATELLITE_YEAR`; `SATELLITE_MAX_CLOUD`);
`tiles` cloud-masks each scene with its SCL band, mosaics them least-cloud first,
true-colour corrects, reprojects to web mercator and tiles to JPEG (or WEBP,
`SATELLITE_FORMAT`). It is off by default and a **heavy** step: it needs the GDAL
python bindings (or rasterio), numpy, Pillow and the `pmtiles` package, and reads
gigabytes of scene bands over the network per region. It is not part of the default
download: the app offers it per region ("Satellite"). `satellite.py plan` prints a
tile count and a byte estimate and warns over `SATELLITE_BUDGET_MB` (200 MB
default), in line with the shrink-packs priority. Credit: "Contains modified
Copernicus Sentinel data". Tests (tile maths, the STAC query, scene selection, the
SCL cloud mask, true-colour correction, least-cloud compositing, size budgeting and
the archive writer on synthetic fixtures — not a real scene download):
`python3 -I infra/scripts/test_satellite.py`.

No credential is needed for the default earth-search endpoint. A STAC that needs one
(e.g. Microsoft's Planetary Computer, which signs asset URLs with a token) takes it
from the environment of the tool that reads the assets; **no key is hardcoded and
none is a secret in the repo**. A global offline satellite layer is a large data,
storage, bandwidth, licensing and hosting undertaking, so this builds the pipeline
and the pack/serving contract, not global tiles; see
[Data, storage and licensing](#satellite-data-storage-and-licensing) below for the
honest assessment and the decisions an owner must make.

#### Satellite: data, storage and licensing

- **Data source.** Copernicus Sentinel-2 L2A (surface reflectance, 10 m for the
  true-colour bands), open under the
  [Copernicus (Legal Notice on the use of Copernicus Sentinel Data)](https://sentinels.copernicus.eu/web/sentinel/terms-conditions)
  terms: free to use and redistribute with the credit "Contains modified Copernicus
  Sentinel data [year]". Mirrored as cloud-optimised GeoTIFFs on public open-data
  buckets (AWS `sentinel-s2-l2a`, Google, Microsoft Planetary Computer), indexed by
  STAC APIs such as earth-search.
- **Per-region storage (rough, JPEG q80, z0–13).** A city box (~0.5° × 0.5°, e.g.
  Delhi NCR) is on the order of tens of MB; a small country tens to low hundreds of
  MB; a large country or continent is multiple GB and will exceed a GitHub release
  asset (2 GiB) and any sane per-region budget. `satellite.py plan` prints the
  estimate per box so a region can be split or capped at a lower `SATELLITE_MAXZOOM`.
  Because it is optional and per-region, a user only ever downloads the regions they
  ask for, never a global layer.
- **Bandwidth to build.** Each region reads gigabytes of scene bands from the
  open-data bucket during `tiles` (many scenes × three 10 m bands + SCL); budget CI
  time and egress accordingly, or build regions on a host near the bucket.
- **Hosting decision (for the owner).** The built `.pmtiles` are published as release
  assets like every other pack, so per-region imagery needs no new infrastructure —
  but deciding *which* regions ship a satellite layer, at what max zoom and refresh
  cadence, and the total release size that implies, is a product/hosting call. A
  global, always-fresh layer is explicitly **out of scope** for this pipeline.

### Transit timetables

`package-region.sh` builds `<id>-transit.bin` with the transit pack builder
in [`packs/transit`](packs/transit/README.md) (Python 3.11+, standard library
only), from the feeds `packs/transit/regions.json` lists for the region:

| Region | Feeds | Licence |
| --- | --- | --- |
| `amsterdam` | OpenOV, the Dutch national GTFS (`gtfs.ovapi.nl/nl/gtfs-nl.zip`, mirror `gtfs.openov.nl`): every Dutch operator, the feed Transitous uses | CC0-1.0 |
| `delhi-ncr` | Transitous `in.json` (Delhi Metro and DTC are not in it; its Indian Railways and FlixBus feeds have no licence there, so no transit file) | per feed |
| `tokyo` | Toei's own GTFS from the ODPT catalogue (`api-public.odpt.org`, token-free): Toei Subway, the Arakawa tram and the Nippori-Toneri Liner ([train-toei](https://ckan.odpt.org/dataset/train-toei)) and Toei Bus ([b_bus_gtfs_jp-toei](https://ckan.odpt.org/dataset/b_bus_gtfs_jp-toei)); plus Transitous `jp`, where no other feed has an open licence and `tokyo-rail` is excluded (its MIT label covers the generator software, not the ODPT data it carries) | CC-BY-4.0 (credit: "Bureau of Transportation, Tokyo Metropolitan Government / Association for Open Data of Public Transportation") |
| `nairobi`, `sao-paulo`, `mexico-city` | Transitous `ke`, `br`, `mx` | per feed |

**Licences.** Only feeds with an open licence go in: the list in
`packs/transit/orbit_transit/feeds.py` (`OPEN_LICENSES`: CC0, PDDL, CC BY and
BY-SA, ODC-By, ODbL, MIT, the UK, Canadian, German, French and Norwegian open
government licences, each with its text's URL). A feed whose licence is empty,
unknown or non-commercial/no-derivatives is left out with a log line
(`feed jp-Toei-Bus: left out: no licence in the feed list`). A licence checked
by hand goes in `regions.json` under `"feed_licenses"`
(`{"<feed tag>": {"license": "CC-BY-4.0", "license_url": "<where it is stated>"}}`);
never fill one in without such a source. A feed whose list licence does not
hold for its data goes under `"exclude_feeds"` (`{"<feed tag>": "<why>"}`):
it is left out whatever its list says. A `"feeds"` entry with the tag of a
list feed (e.g. `jp-Toei-Bus`) replaces that entry. `packs_manifest.py validate` fails a
transit file that has a feed without a licence.

**Time zones.** GTFS times are local to each agency's time zone, counted from
noon minus 12 h of the service day. The pack has one zone, the region's
`TIMEZONE`, which the apps use for service days and clocks (they ignore the
agency zones). Every feed in another zone is converted per service day with
the zone rules (so daylight-saving changes and times past 24:00 come out
right; a trip that starts before the region's midnight moves to the previous
service day). A feed whose agency zone is unknown is left out with a log
line. `packs_manifest.py validate` fails a transit file whose agencies are
not in its `timezone`.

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
| Region not in `regions.json`, or no feed with an open licence has service in the box (builder exit 3) | No transit file; the pack is built as usual. If the published pack has transit (`TRANSIT_STRICT=auto` with `PUBLISHED_MANIFEST`, as in CI): the region fails and keeps its published files, unless `PACK_ALLOW_SHRINK` names it |
| A feed or feed list cannot be downloaded/read (exit 4), or the pack does not fit even for a week (exit 5) | If the published pack has transit: the region fails and keeps its published files (no pack with fewer feeds). Otherwise a warning (a `::warning::` annotation in Actions) and no transit file. `TRANSIT_STRICT=1` always fails, `0` always warns |
| Configuration error (exit 2) or a crash | The build fails |
| `PACK_KEEP_TRANSIT` names the region (the packs workflow's `keep_transit` input) | No transit is built and no feed downloaded. The entry keeps the published transit entry exactly as `PUBLISHED_MANIFEST` lists it (name, bytes, sha256, url, any `.gz`/`.xz` copies), marked `"carried_over": ["transit"]` until it is published; publishing never uploads that file again, and it stays in its release while the manifest names it, so its feeds, publishers and attribution are what they were. Map, search, features and routing are built and checked (size against the published files included) as usual. The build fails if the published manifest has no transit file for the region (or there is no published manifest, or `TRANSIT=0` / `TRANSIT_GTFS` is set); publishing leaves the region out if the published transit entry is no longer the one the build kept or its asset is not in the release |

Settings (environment, defaults in `scripts/config.sh`): `TRANSIT=0` leaves
transit out; `TRANSIT_GTFS="a.zip dir/ …"` builds from local GTFS instead of
the region's feeds, with `TRANSIT_GTFS_LICENSE` its licence (SPDX id; a pack
without one fails `validate`); `TRANSIT_STRICT` (`auto`, `1`, `0`, above); `TRANSIT_START`, `TRANSIT_DAYS`, `TRANSIT_MAX_MB`;
`TRANSIT_CACHE_DIR` (default `data/sources/transit/`: downloaded feeds, reused
until deleted); `PACK_KEEP_TRANSIT` (default empty: none; space-separated
region ids, no `all`) rebuilds those regions with their published transit
file kept as it is (above). Unlike `PACK_ALLOW_SHRINK`, which publishes a
region without its transit, it publishes the region with the same transit
file it has now; that file's timetable window does not move, so it runs out
on its last service day (`python -m orbit_transit info` shows it) until
the region's transit is built again. With `BUILD=auto` the transit file is rebuilt when it is older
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
BUILD=0 TRANSIT_GTFS=infra/packs/transit/fixtures/gtfs-mini TRANSIT_GTFS_LICENSE=CC0-1.0 ./infra/scripts/package-region.sh amsterdam

# A synthetic city centred on Amsterdam: the pack gets amsterdam-transit.bin.
(cd infra/packs/transit && python3 -m orbit_transit.synth /tmp/synth-ams --size 16)
BUILD=0 TRANSIT_GTFS=/tmp/synth-ams TRANSIT_GTFS_LICENSE=CC0-1.0 ./infra/scripts/package-region.sh amsterdam
```

### Pack data checks

Before a region's entry goes into `packs.json`, `package-region.sh` runs
`region_checks.py pack` on its files; a region that fails is not added and
the script fails (in CI the region keeps its published files). Settings in
`scripts/config.sh`:

| Check | Fails when | Setting |
| --- | --- | --- |
| Floors | Fewer search entries, road features, map tiles or routing tiles than the floor, or no routing tile at level 2 | `CHECK_MIN_SEARCH` (10), `CHECK_MIN_FEATURES` (0), `CHECK_MIN_MAP_TILES` (1), `CHECK_MIN_ROUTING_TILES` (1) |
| Coverage | A part of the box (or of `OSM_CLIP_POLY`) larger than the limit has Overture places (3 or more in a cell) but no OSM entry in the search index, or named roads or addresses (3 or more in a cell) none of which lies in a local routing tile. Entries outside the polygon, and sea, are not counted, so a region of separate pieces is judged on its pieces (catalog regions from openstreetmap.fr get their extract's polygon) | `CHECK_MAX_GAP`: share of the region, default 0.25 for hand-written profiles, 0.5 for world-catalog ones |
| Size | With `PUBLISHED_MANIFEST` (CI downloads the live `packs.json`), a map, search, features or routing file more than 25 % smaller than the published one (files under 1 MB are not compared; a search index without Overture places is not compared) | `CHECK_MAX_SHRINK` (0.25), `CHECK_SHRINK_MIN_BYTES`; `PACK_ALLOW_SHRINK` (`1`, `all`, or region ids; the packs workflow's `allow_shrink` input) for a deliberate change |

`clip-region.sh` also fails, and deletes the clip, when it has no nodes or
ways, lies outside the box, or covers less than `CLIP_MIN_COVER` (0.2) of the
box in either direction (`region_checks.py clip` on `osmium fileinfo`). The
last rule is for clips cut out of another extract (a box, a fallback source);
a world-catalog region's own extract, used as it is (`CLIP=0`), is cut by its
provider along the polygon its box comes from, so it is held to the first two
only: an island country's box is its sea (Nauru's data spans 9 % of its box
west to east, 7 % south to north). The coverage check
needs evidence: it does not see a gap where Overture has no places either
(when the Overture fetch failed); the size check covers that case for a
published region. It counts only cells with a town's worth of evidence, so a
region without roads between its towns is judged on its towns. One or two
Overture places in a cell are often misplaced listings or natural features,
and OSM's boundary stones, lakes, hills, huts and airstrips lie far from
any road: Kivalliq (Nunavut) failed both steps on 2026-12-15 although
nothing was missing (15 of 25 cells with an Overture place had no OSM entry,
a church in Lagos and a cycle path in Quebec among them; 19 of 27 cells
with three OSM entries had no routing tile, most of them boundary stones
along 60° N). Every cell with three or more Overture places had OSM data,
and every cell with three or more named roads had a routing tile; a part
the extract or the tiles miss still has its town's places and streets in
the other source. Each road is tested against its own tile: before, a cell
was covered only when a tile's centre lay in it, and Rankin Inlet's streets
lay in a tile centred in the next cell. `python3 -I infra/scripts/test_region_checks.py` tests the
checks, including the small Amsterdam box of the Android end-to-end test.

### Publishing from GitHub Actions

`.github/workflows/packs.yml` builds packs and publishes them as GitHub
release assets; the apps read one manifest,

    https://github.com/namanwtf/orbit/releases/download/packs-latest/packs.json

Hand-written city regions sit next to it in `packs-latest`; world-catalog
regions in `packs-<continent>` or `packs-<continent>-<country>` (see
[File URLs](#file-urls-for-the-apps)).

- **Run it:** Actions → *Region packs* → *Run workflow*, with a **scope**
  (space-separated, combined):

  | Scope | Builds |
  | --- | --- |
  | `amsterdam delhi-ncr …` | Those regions: hand-written profiles or world-catalog ids (default: the seven city regions) |
  | `catalog:all` | The whole world catalog (~470 regions, see [Size and time](#size-and-time)) |
  | `catalog:asia`, `catalog:europe`, `catalog:africa`, … | One continent (Russia is in `catalog:europe`) |
  | `catalog:europe/germany`, `catalog:asia/india`, `catalog:asia/china`, `catalog:north-america/us/california` | A Geofabrik path and everything under it |
  | `rotation`, `rotation:0`…`rotation:6` | Published regions in today's (or that weekday's) slot, see below |

  Unknown ids fail the *plan* job before anything is built. Its summary lists
  the regions, the number of jobs and the size of the source extracts.
  A second input, **source**, says where the OSM extracts come from:
  `auto` (default, and what scheduled and push runs use: each region's own
  Geofabrik extract, then the openstreetmap.fr fallback), `osmfr`
  (openstreetmap.fr only: rerun failed regions this way while Geofabrik
  refuses the runners) or `geofabrik` (no fallback). It sets `OSM_SOURCE`
  for every build job; see [Sources and fallback](#sources-and-fallback).
  **allow_shrink** (region ids, or `all`; default empty) lets those regions
  be published smaller than now ([Pack data checks](#pack-data-checks)).
  **keep_transit** (region ids; when empty, and for scheduled and push runs,
  the `PACKS_KEEP_TRANSIT` repository variable, else `delhi-ncr`, whose
  published timetables come from a feed whose licence is not on the
  open-licence list) rebuilds those regions with their published transit file kept
  exactly as it is: no transit is built and no feed downloaded for them, and
  the file and its manifest entry stay as published (`PACK_KEEP_TRANSIT`,
  see [Transit timetables](#transit-timetables)). The plan warns about an id
  the run does not build; a named region without a published transit file
  fails its build.
- **Daily rotation:** a scheduled run every day at 02:23 UTC rebuilds, with
  fresh OSM data, the published regions whose weekday slot (a hash of the
  id) is today's and whose data is more than five days old: the whole
  published world is rebuilt once a week, in seven slices of roughly equal
  size, never all at once; regions built by hand in between are skipped
  until their data is older. Never-published catalog regions are not built
  by the schedule. Turn it off by setting the repository variable
  `PACKS_SCHEDULE` to `off` (or disable the workflow); the variable
  `PACKS_SCHEDULE_SCOPE` replaces `rotation` as the scheduled scope.
- **Jobs:** *plan* tests the manifest tool, the world catalog, the workflow
  itself, the downloads and release helper and the transit builder,
  downloads Geofabrik's index (cached per ISO week) and builds the [world
  catalog](#world-catalog), then turns the scope into a build matrix. It
  fails before anything is built when a region id ends in a repeated segment
  group (`kenya-kenya`) or a catalog id has no generated profile for its
  extract. *build* runs `package-region.sh` for the regions
  of each matrix job (`ubuntu-latest`, 8 jobs at a time, `fail-fast` off,
  350 minutes per job, below GitHub's 6-hour limit; one region per job, or a
  few small ones per job when a scope has more than the 256 jobs a matrix
  may have; routing check included). A job downloads its extracts one after
  another, so at most 8 downloads from Geofabrik run at once (Geofabrik asks
  heavy users to limit parallel downloads); each download retries
  connection errors, timeouts and HTTP 408/429/5xx 6 times over ~10 minutes
  with exponential backoff and jitter (`DOWNLOAD_ATTEMPTS`,
  `DOWNLOAD_BACKOFF_SECONDS` in `config.sh`). Geofabrik can refuse
  connections from the runners for longer than that (`curl: (7) Failed to
  connect to download.geofabrik.de port 443` for 10+ minutes, while other
  jobs of the same run get through): a region whose extract still cannot be
  downloaded then falls back to openstreetmap.fr (with the same backoff),
  cut to the region's own borders ([Sources and
  fallback](#sources-and-fallback)), and fails with one clear message only
  when that fails too. The job summary and a warning name the source of a
  pack built from a fallback. A region that fails leaves nothing
  behind, so it keeps its published files; the other regions of the job
  still build. *publish* (`scripts/publish-packs.sh`) takes the run's
  `pack-*` artifacts ONE AT A TIME, so the disk only holds the biggest one
  (a whole-world run is ~145 GB, far more than a runner's disk): it
  downloads an artifact, plans its uploads and checks every file's size,
  sha256 and format against its region entry (`packs_manifest.py assets
  --verify`), makes sure the region's release exists
  (`scripts/gh-release-ensure.sh`: retries HTTP 403, 429 and 5xx with
  backoff, then once without `--target`, so the tag points at the default
  branch, which is fine for asset-only releases; `world-base.yml` and the
  Android test release use the same script), uploads its files and copies
  under their content names (skipping a file the release already holds with
  the same sha256; an asset the published `packs.json` names is never
  replaced), keeps only the small `<id>.region.json` (its urls now naming
  those assets) and deletes the rest. A region the published manifest has a
  newer build of (by `version`, then `built_at`; a `publish_run` of an older
  run) is skipped. A region whose
  download, check, release or upload fails keeps its published files and
  entry, and the job fails at the end; `packs-latest` is made sure of first,
  and without it nothing is uploaded. Nothing new is started after 280
  minutes (the job stops at 350): the regions not reached are reported, and
  another run with **publish_run** (below) publishes them. Then, holding the
  manifest lock (`scripts/release_assets.py lock`: the git ref
  `refs/locks/packs-manifest`, created through the REST API, which only one
  run can do; a lock left by a run that died is taken over after 25
  minutes; released in an `always()` step), it downloads the published
  `packs.json` (a failed download stops the job instead of merging onto
  nothing), checks that every file of the new entries is in its release
  (`present`; a region with a missing file keeps its published entry and the
  job fails at the end), merges the new entries onto it (regions not rebuilt,
  or whose build failed, keep their entry and their files' URLs; an older
  build never replaces a newer one; a published region that fails a check
  added since is kept with a warning while the apps can read it), validates
  it, and uploads the manifest (and `packs.json.gz`) last, as
  `packs.json.next` swapped in for the old one (`put`: no window where a
  failed upload leaves no manifest), then reads it back. Still under the
  lock, `prune` deletes the region files named by neither the new manifest
  nor the one it replaced (phones that read the old one a little earlier
  still find their files) and uploaded more than 6 hours ago (never those of
  a publish still running). The job summary lists each region's stored and
  download size and its release.
- **Publish an earlier run without rebuilding:** *Run workflow* with
  **publish_run** set to that run's id (its `pack-*` artifacts are kept for
  3 days, its `catalog` artifact for 7). *Plan* and the builds are skipped
  and **scope** is not used; *publish* takes that run's artifacts and
  catalog as if it had built them. From the command line:
  `gh api -X POST repos/<owner>/<repo>/actions/workflows/packs.yml/dispatches
  -f ref=main -f "inputs[publish_run]=<run id>"`.
- **Caches:** Planetiler's water polygons, Natural Earth and lake centrelines
  (~1.3 GB, key `planetiler-inputs-v1`; bump to refresh), Valhalla's time
  zone database (monthly), each job's GTFS downloads and feed lists
  (`transit-gtfs-<job>-<ISO week>`), Geofabrik's index (weekly) and OSM
  extracts by source URL and ISO week (`osm-<hash of the URLs>-<ISO week>`;
  `OSM_MAX_AGE_DAYS=7` lets `download-osm.sh` use a restored extract although
  Geofabrik has republished it since). A repository has 10 GB of cache by
  default, oldest evicted first, so only jobs whose extracts total 1.5 GB or
  less save them: a rerun of a failed build in the same week skips their
  download, big extracts are downloaded again. The count includes
  openstreetmap.fr fallback extracts (`osmfr-*`, md5-checked and age-checked
  like Geofabrik's), so a job that fell back to a country extract of 1–2 GB
  (Japan, Brazil, India) usually saves nothing; the 1.5 GB cap holds.
- **Transit:** built in the same matrix job (GTFS hosts are reachable from
  the runners), uploaded with the other files when the region has one, and
  summarised (feeds, licences, service window, counts) in the job summary.
  World-catalog regions have no transit feeds yet (`packs/transit/regions.json`
  lists the city regions).
- **Release limits:** an asset must be under 2 GiB (`assets` leaves a bigger
  region out with an error: split it), a release holds at most 1000 assets
  (a region publishes up to 8 files, so at most 125 regions per release; the
  catalog checks this, and the job warns when a release passes 900). A
  rebuilt region's old and new files are both kept until the next publish,
  so the catalog warns past 62 regions per release.

A published file is never replaced in place, so a client holding an older
`packs.json` keeps downloading the files it names until two publishes later.
A file that answers HTTP 404 means the client's manifest is older than that:
fetch the manifest again and retry.

To serve packs locally the way the release does, `docker compose` exposes
`infra/data/packs/` at `http://localhost:8080/packs/`.

### Self-hostable mirrors

`packs.json` can name alternative, self-hostable copies of the release tree so
the apps (and operators) can download packs from a CDN or a host you control
instead of GitHub. The manifest gains two optional, backward-compatible
top-level fields: `origin` (the release download base every file URL sits
under) and `mirrors` (a list of `{name, base_url}`, each a byte-for-byte copy
of everything under `origin`). The publish job writes `origin` always and
`mirrors` from the `PACKS_MIRRORS` repository variable (one `Name=https://base/`
per line). Because every file has an immutable, content-addressed name, a
mirror is a plain static file tree and is safe to cache forever behind a CDN.
`packs_manifest.py mirrors --manifest packs.json` lists exactly what a mirror
must serve. Full how-to: [Self-hosting a pack mirror](../docs/self-hosting-mirrors.md).

### Pack size

Target ([strategy](../docs/strategy.md)): a city pack of **≤ 50 MB** with map,
routing and search; a world-catalogue region of **~100–300 MB** to download
([competitor architecture](../docs/competitor-architecture.md): Organic Maps'
median map is 58 MB, but Orbit's packs carry routing and search too). These
settings in `scripts/config.sh` shrink packs; all of them keep what the apps
use.

| Setting | Default | Effect |
| --- | --- | --- |
| `MAP_SLIM` | `features` | `slim_tiles.py` rewrites Planetiler's tiles down to what the app styles (`apps/android/app/src/main/assets/styles/*.json`) draw: the attributes they read, the features their filters can accept (a filter part that depends on the zoom or the geometry counts as "may draw"), label points inside their own tile (MapLibre lays a symbol out only in the tile holding its anchor), no feature ids; geometry byte for byte. `attributes`: without the filters; `0`: off. The rules' hash is in `<id>.pmtiles.options`, so a style that reads another attribute or draws another class rebuilds the tiles (`BUILD=auto`); colours do not. `MAP_SLIM_KEEP_KEYS` keeps more attributes. Measured below: −18 to −40 % |
| `MAP_SIMPLIFY_TOLERANCE_AT_MAX_ZOOM` | `0.125` | Planetiler's `--simplify-tolerance-at-max-zoom` (its default 0.0625 px): no point of a z14 tile moves more than 1/8 px, ≤ 1 px at zoom 16 and ≤ 2 px at 17, where the z14 tiles are drawn overzoomed. −5.1 % measured on Noord-Holland |
| `MAP_PLANETILER_FLAGS` | `--exclude-ids=true --boundary-country-names=false` | No style reads feature ids or the country codes beside borders (`adm0_l`/`adm0_r`). −8.4 % of Planetiler's output on Noord-Holland; nothing more once slimmed (the slim step drops both too), but Planetiler then writes and merges less |
| `MAP_EXCLUDE_LAYERS` | `aeroway,aerodrome_label` | OpenMapTiles layers left out of the tiles: the ones no Orbit style draws (checked: `map_layers.py` lists the `source-layer`s of the Android styles and the web style, test files aside, and `build-pmtiles.sh` stops if an excluded layer is drawn). POIs are kept since the styles draw them (see [Pack size](#pack-size)); the styles now draw peaks (`mountain_peak`, name and height) and house numbers from zoom 17, so those are kept (house numbers add about a quarter to a dense city). Empty keeps all layers. |
| `PACK_VALHALLA_CONFIG_ARGS` | `--mjolnir-data-processing-build-bounding-circles False` | Extra `valhalla_build_config` flags for pack routing tiles (not the dev tileset). Edge bounding circles only speed up the search for edges near a location; routes are identical without them. |
| `PACK_GZIP` | `search features routing search-index-v2` | Kinds published with a `.gz` copy (`PACK_GZIP_LEVEL` 9). A copy saving less than `PACK_GZIP_MIN_SAVING` (10 %) is not published. |
| `PACK_XZ` | `search-index-v2 features routing` | Kinds (of `map features routing transit search-index-v2`) also published with an `.xz` copy (`xz -9e`, 8 MiB dictionary), which apps that know it download instead of the `.gz`. Amsterdam, `.gz` → `.xz`: routing 15.36 → 10.41 MB (−32 %), features 212 → 162 kB (−24 %), search index 10.36 → 8.50 MB (−18 %). The routing copy takes about 1 s per MB of tar to make on one core (Amsterdam's 45 MB tar: 43 s). A copy not at least `PACK_XZ_MIN_SAVING` (5 %) smaller than the `.gz` (or the file) is not published. Measured below. |

With `BUILD=auto`, a change of the map settings (layers, flags, tolerance,
slim mode and rules) or of the routing flags rebuilds the tiles (the
settings are recorded in `data/tiles/<id>.pmtiles.options` and
`data/packs-work/<id>/routing.options`). `slim_tiles.py rules` prints the
rules it derives from the styles, `slim_tiles.py stats <file>.pmtiles` a
map's size per zoom and layer; tests: `python3 -I
infra/scripts/test_slim_tiles.py`. A style that starts drawing something
the published packs left out (another POI class, country borders) shows it
once the packs are rebuilt with that style in the checkout.
**On the device** (Android, from this version) the gzip copies also shrink
what a region takes on the phone, with no change to the packs: the map stays
as published (MapLibre reads the PMTiles in place); the search index and road
features are kept as their `.gz` copy and read through a gzip stream; the
routing tar is split, while its copy downloads, into a folder of tiles each
gzip-compressed (`<id>-valhalla.<sha16>.tiles/<level>/…/<n>.gph.gz`, level 4),
which Valhalla reads through `mjolnir.tile_dir` and inflates into its tile
cache when a route first reaches a tile. The tiles are the tar's own bytes (a
unit test splits the published tars and compares every tile; the emulator
test routes fixed trips over the tar and over the folder and needs identical
answers), so routes do not change. The cost: the first route after the app
starts inflates the tiles it needs (not yet timed on a phone; the emulator
test reports both timings in `metrics-compactTiles.json`), and
inflated tiles take app memory up to a cap of twice the largest tile (at
least 64 MB), dropped least recently used between routes. Regions installed
before keep working as they are and become compact at their next update; a
pack without a copy is kept as published. An older app version cannot use a
compact region: after going back to one, remove the region and download it again.

| Stored on the phone (MB, measured, packs-latest 2026-12-08) | Map | Search | Features | Routing | **Region** |
| --- | ---: | ---: | ---: | ---: | ---: |
| Amsterdam, before (plain) | 18.43 | 52.63 | 0.94 | 45.18 | **117.18** |
| Amsterdam, after (compact) | 18.43 | 5.85 | 0.21 | 16.06 | **40.55** |
| Delhi NCR, before (plain) | 20.94 | 9.56 | 0.71 | 136.92 | **168.12** |
| Delhi NCR, after (compact) | 20.94 | 2.50 | 0.17 | 46.20 | **69.80** |

Routing after = the split folder's file bytes (Amsterdam 6 tiles, the largest
35.3 MB inflated; Delhi NCR 17 tiles, the largest 37.6 MB). Over all 583
regions of `packs.json` (estimate from the copies' sizes): 96 regions fit in
50 MB as published, 175 compact. Below 50 MB for a region like Delhi NCR
would take dropping routing data (which changes routes) or a smaller map.

**Download of the binary search index**, gzip and xz copies of the published
`-search-v2.bin` files (packs-latest, 2026-12-11; bytes; xz 5.4 `-9e -T1`
with an 8 MiB dictionary, as `package-region.sh` makes it; the old
`-search.json.gz` for comparison):

| Region | `-search-v2.bin` | `.gz` (gzip -9) | `.xz` | xz vs gz | old `-search.json.gz` |
| --- | ---: | ---: | ---: | ---: | ---: |
| Amsterdam | 19,722,760 | 10,357,858 | 8,504,080 | −17.9 % | 7,137,906 |
| Tokyo | 26,364,784 | 12,885,841 | 9,674,612 | −24.9 % | 7,214,032 |
| São Paulo | 21,780,000 | 10,907,126 | 8,487,540 | −22.2 % | 6,539,334 |
| Mexico City | 13,203,048 | 6,792,507 | 5,323,416 | −21.6 % | 4,118,649 |
| Shenzhen | 9,073,616 | 4,453,468 | 3,412,804 | −23.4 % | 2,283,212 |
| Nairobi | 3,587,880 | 1,879,559 | 1,462,988 | −22.2 % | 887,071 |

Other codecs tried on the same files: `zstd -19 --long` (and `--ultra -22`)
10-12 % over xz, `brotli -q 11 -w 24` 3-6 % over xz; xz with a delta filter
or other `lc`/`lp`/`pb` settings was larger; a 64 MiB dictionary saves under
0.1 %. The index stays above the old JSON download: it holds what the phone
used to build from the JSON (word lists, postings, typo trees), and that is
not redundancy a compressor can remove. Reordering its sections (the reader
finds them through the section table) changed the xz copy by under 1.5 %, so
the writer is unchanged. Decoding on a desktop JVM (XZ for Java 1.10,
SHA-256 included): Amsterdam 0.63 s, Tokyo 0.70 s, Nairobi 0.11 s, in about
10 MB of heap; a phone takes a few times longer, once per download, while the
file streams in. Other Amsterdam files (gzip -9 → xz): the map 18.50 → 18.50
MB (tiles are compressed already), transit 0.73 → 0.72 MB, features 211,998
→ 161,736 bytes (−24 %), routing tar 15,359,341 → 10,414,088 bytes (−32 %).
The app decodes the routing and features copies into the same stored forms as
their gzip copies (routing split into gzip tiles, features gzip-compressed
again on the phone at level 9: 211,633 bytes for Amsterdam). Desktop JVM, XZ
for Java 1.10, SHA-256 included: the Amsterdam routing copy decodes in
0.9-1.0 s against 0.17-0.19 s for its gzip copy; features 0.13 s with the
gzip step. A phone takes a few times longer, once per download.

**Before / after** on a 4-CPU sandbox, from the same OSM clips
(openstreetmap.fr extracts downloaded 2026-11-28, Valhalla 3.9.3, Planetiler
0.10.3, gzip 1.12 `-9 -n`): before = the previous settings (the Amsterdam tar
comes out byte-identical to the pack built earlier), after =
`package-region.sh` with the defaults above. MB = 10⁶ bytes. All figures
measured except where marked *estimate*.

| Amsterdam | Before | After, stored | After, download |
| --- | ---: | ---: | ---: |
| `amsterdam.pmtiles` | 26.68 | 18.25 | 18.25 (no copy) |
| `amsterdam-search.json` | 1.41 | 1.41 | 0.41 (`.gz`) |
| `amsterdam-features.json` | 0.32 | 0.32 | 0.06 (`.gz`) |
| `amsterdam-valhalla.tar` | 46.87 | 45.72 | 15.51 (`.gz`) |
| **Pack** | **75.3** | **65.7** | **34.2** |

| Delhi NCR | Before | After, stored | After, download |
| --- | ---: | ---: | ---: |
| `delhi-ncr.pmtiles` | 28.28 | 23.70 | 23.70 (no copy) |
| `delhi-ncr-search.json` | 1.94 | 1.94 | 0.53 (`.gz`) |
| `delhi-ncr-features.json` | 0.08 | 0.08 | 0.02 (`.gz`) |
| `delhi-ncr-valhalla.tar` | 139.75 | 136.29 | 43.81 (`.gz`) |
| **Pack** | **170.1** | **162.0** | **68.1** |

The Delhi NCR pack published from CI (Geofabrik `northern-zone` extract) is
smaller than this sandbox build from the merged openstreetmap.fr extracts:
22 MB map + 106 MB routing before. With the same ratios it becomes about
18 + 33 + 0.6 ≈ **52 MB to download** and ≈ 124 MB stored (*estimate*; the
next workflow run reports the real numbers in its summary). Amsterdam meets
the 50 MB download target; Delhi NCR, a 5,200 km² metro area with about
60,000 km of mapped roads, does not, and no pack meets it for storage yet.

Where the bytes are (Amsterdam, measured):

- **Map**: house numbers are 19 % of the tiles (26.68 → 21.69 MB without
  them), POIs, aeroways, peaks and aerodrome labels another 13 % (→ 18.25 MB).
  Delhi NCR: −16 %. gzip of the PMTiles file saves 0.1 % (its tiles are
  compressed already), so maps get no `.gz` copy.
- **Map, points of interest back in** (the styles now draw POI icons and
  labels; measured with `build-pmtiles.sh` on the same extracts, budget
  +25 %):

  | Map file (MB) | Without POIs | With POIs | With POIs and house numbers |
  | --- | ---: | ---: | ---: |
  | Amsterdam | 18.25 | **21.60 (+18.4 %)** | 26.60 (+45.8 %) |
  | Delhi NCR | 23.70 | **27.84 (+17.5 %)** | — |

  POIs are kept and house numbers stay out (they alone would add another
  ~23 % in a dense city). The densest Amsterdam z14 tile grows from 239 to
  548 KB (5,964 POIs). About half of the POI features are things no style
  draws (gates, bollards, private gardens, waste baskets, recycling points,
  guideposts, offices); dropping them while building the tiles would win
  back roughly half of the growth — a possible later step (Planetiler can
  only leave out whole layers today).
- **Routing tar** (6 graph tiles: the 3 local tiles hold 41.3 MB, arterial
  4.4 MB, highway 1.1 MB; shortcuts live in the last two): directed edges
  27.2 MB (58 %; 565,614 × 48 B), edge info — shapes, names, way ids — 8.5 MB
  (18 %), nodes 7.1 MB (15 %; 220,865 × 32 B), edge bins and admins 2.3 MB
  (5 %), edge bounding circles 1.15 MB (2.5 %), everything else < 1 %
  together (transitions 0.24, access restrictions 0.17, text 0.17, lanes
  0.05, signs 0.04 MB). Admin and time-zone databases are not in the tar;
  there is no elevation, transit or traffic data and no OSM node ids. The
  graph is the road network itself: Amsterdam has 10,700 km of ways in its
  box (footways 22 %, residential 14 %, service 14 %, cycleways 13 %), Delhi
  NCR 60,000 km (residential 57 %) — what the car, scooter, bicycle and
  walking profiles route on.
- **Routing, options measured** on Amsterdam (tar 46.87 MB):

  | Change | Tar | Taken? |
  | --- | ---: | --- |
  | Edge bounding circles off | 45.72 (−2.4 %; gzip copy −1.1 MB too) | **Yes**: 16 test routes (auto, motor_scooter, bicycle, pedestrian) give identical shapes, times and maneuvers; lane, sign and restriction counts are unchanged |
  | `include_driveways=false` | 46.44 (−0.9 %) | No: door-to-door routing |
  | `shortcuts=false` | 46.09 (−1.7 %) | No: shortcuts keep long car routes fast on the phone |
  | `hierarchy=false` (and no shortcuts) | 45.34 (−3.3 %) | No: slower, costlier route searches |
  | Clip without completing relations (`complete_ways`) | 46.87 (0 %) | No gain |
  | Clip cutting ways at the box (`simple`) | 46.61 (−0.5 %) | No: breaks roads at the edge |

  `include_construction` and `include_platforms` are already off by default.
- **Compression of the routing tar** (Amsterdam): gzip `-1` 19.0 MB (0.8 s
  here), `-6` 16.8 MB (3 s), `-9` 16.6 MB (19 s); xz `-6` 11.5 MB, but its
  decoder is not part of Android (it would need a library), so packs use
  gzip. Delhi NCR's tar takes 48 s at `-9`. Decompressing is cheap: `gunzip`
  of the Amsterdam copy takes 0.3 s here, and the Android store's JVM test
  installs the whole Amsterdam pack (34.2 MB over HTTP, inflated and
  SHA-256-checked as it arrives) from a local server in 0.4 s. On a phone it
  runs while the bytes arrive (not measured on a device yet).

#### The first world-catalogue packs (measured 2026-11-29)

The first catalogue builds (data of 2026-11-27) were far over the target:
Mexico 764 MB of map + 669 MB of routing to download, Brazil's Sudeste
867 + 448, India's Southern Zone 613 + 500, the Netherlands 606 + 324.
Measured on the published files (downloaded from the releases; this
sandbox reaches no OSM extract server), with `slim_tiles.py stats` (a
layer's share of a tile is its share of the tile's gzip size) and a reader
of Valhalla's tile headers (Valhalla 3.9.3):

| Kenya map, 224.7 MB | Before MB | Share | z14 | z13 | z12 | Slimmed MB |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| building | 76.5 | 34 % | 74.0 | 2.5 | 0 | 76.9 |
| transportation | 54.3 | 24 % | 32.2 | 13.2 | 8.0 | 52.3 |
| landcover | 20.2 | 9 % | 10.4 | 4.8 | 2.6 | 17.4 |
| waterway | 18.2 | 8 % | 10.0 | 6.2 | 1.4 | 16.6 |
| place | 14.4 | 6 % | 5.0 | 3.8 | 2.5 | 1.5 |
| park | 8.8 | 4 % | 4.7 | 1.9 | 0.9 | 1.1 |
| boundary | 8.2 | 4 % | 3.9 | 2.1 | 1.2 | 1.4 |
| transportation_name | 7.5 | 3 % | 4.6 | 1.7 | 0.8 | 6.5 |
| poi | 6.6 | 3 % | 6.5 | 0.1 | 0 | 2.4 |
| water, landuse, water_name | 9.8 | 4 % | 4.6 | 2.4 | 1.5 | 7.3 |
| **Tiles** (z14 / z13 / z12 / z0–11) | **224.4** | | 155.8 | 38.7 | 18.9 | **183.6** |

| Netherlands map, 605.7 MB | Before MB | Share | z14 | z13 | z12 | Slimmed MB |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| landcover | 160.7 | 27 % | 112.9 | 33.0 | 10.8 | 139.7 |
| building | 147.9 | 24 % | 124.8 | 23.1 | 0 | 148.7 |
| transportation | 85.1 | 14 % | 50.5 | 21.9 | 10.4 | 69.9 |
| water | 58.6 | 10 % | 28.6 | 17.3 | 9.7 | 46.2 |
| poi | 49.9 | 8 % | 49.4 | 0.3 | 0.2 | 13.1 |
| transportation_name | 43.9 | 7 % | 37.2 | 4.9 | 1.4 | 27.3 |
| landuse, waterway, place, park, boundary, water_name | 59.4 | 10 % | 31.0 | 17.3 | 6.6 | 24.6 |
| **Tiles** (z14 / z13 / z12 / z0–11) | **605.6** | | 434.3 | 115.2 | 39.2 | **469.7** |

Where it goes: z14 is 69–72 % of a map (it is drawn overzoomed up to the
highest zooms), z13 17–19 %. Buildings (z14; z13 holds merged blocks) and,
in the Netherlands, land cover are a quarter each, and nearly all of it is
geometry: kept as it is (3D buildings read `render_height` at zoom 15+ from
the z14 tiles). The attributes are the duplicate names (`name`, `name_en`,
`name_de`, `name_int`, `name:latin` plus `name:<lang>`: the styles read
`name`, `name:en`, `name_en`, `name:latin`), `surface`, `subclass` of land
cover, `route_1_*`…`route_4_*` of road names, the water `id`, and feature
ids. Each step of `MAP_SLIM` alone, on the same files:

| Change | Kenya | Netherlands |
| --- | ---: | ---: |
| tiles gzipped again at level 9, nothing changed | +0.1 % | 0.0 % |
| feature ids out (= Planetiler `--exclude-ids`) | −3.4 % | −7.9 % |
| attributes no style reads out (ids too) | −8.2 % | −12.9 % |
| label points outside their own tile out | −6.7 % | −6.3 % |
| features no style filter accepts out | −7.3 % | −8.4 % |
| **all of `MAP_SLIM=features`** | **−18.3 %** | **−22.4 %** |

The filters drop, for example, POIs no style shows (gates, bollards, waste
baskets, recycling points), hamlets, islands, state and country labels
(the styles write none), landuse other than residential, institutional and
cemetery, protected areas other than national parks and nature reserves,
admin boundaries other than states, busways, piers, bridges as areas and
roads under construction. An independent decoder (`@mapbox/vector-tile`)
reads every slimmed tile of a 320-tile sample of each map (random tiles and
the 20 largest) with exactly the features, attributes and geometry
expected; `pmtiles verify` accepts the archives.

All 8 regions, slimmed with the same rules (the z14 tolerance can only be
measured on a Planetiler run: −5.1 % on Noord-Holland, applied as an
*estimate* to the others; routing unchanged; MB = 10⁶ bytes):

| Region | Map before | Map slimmed | + tolerance (*est.*) | Routing `.gz` | Download before | Download after (*est.*) | Stored after (*est.*) |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| mexico | 764 | 522 (−32 %) | 496 | 669 | 1454 | 1185 | 2421 |
| brazil-sudeste | 867 | 691 (−20 %) | 656 | 448 | 1331 | 1120 | 1866 |
| india-southern-zone | 613 | 407 (−34 %) | 387 | 500 | 1122 | 896 | 1815 |
| netherlands | 606 | 470 (−22 %) | 446 | 324 | 940 | 780 | 1411 |
| japan-kanto | 296 | 225 (−24 %) | 214 | 297 | 602 | 520 | 1136 |
| china-guangdong | 258 | 154 (−40 %) | 146 | 146 | 408 | 297 | 553 |
| kenya | 225 | 184 (−18 %) | 174 | 121 | 347 | 297 | 474 |
| amsterdam | 21 | 15 (−29 %) | 14 | 15 | 38 | 31 | 63 |

(Downloads include the search and feature indexes' `.gz` and Amsterdam's
timetables.) So the map is not enough: the first five stay far over 300 MB,
and they are split (see [World catalog](#world-catalog): the Netherlands by
province, the others into openstreetmap.fr's states and prefectures).

**End to end on one province**, `package-region.sh` with all the new
settings (openstreetmap.fr's Noord-Holland extract of 2026-11-27, 224 MB,
tiles to the province's box; 4-CPU sandbox; Planetiler 0.10.3):

| Noord-Holland | Map MB | |
| --- | ---: | --- |
| Planetiler, previous settings | 81.14 | 2 min 30 s |
| + `--exclude-ids --boundary-country-names=false` | 74.31 (−8.4 %) | |
| previous settings, slimmed | 61.95 (−23.7 %) | the flags add nothing once slimmed |
| + `--simplify-tolerance-at-max-zoom=0.125`, slimmed (**new default**) | **58.81 (−27.5 %)** | slimming takes 6 s here, 36 s for the Netherlands' 606 MB |

The pack: 58.8 MB map + 46.8 MB routing `.gz` (136.1 MB tar) + 1.2 MB
search + 0.3 MB features = **107.0 MB to download**, 200.4 MB stored; the
routing check passes. The other provinces are of the same order (the whole
country is ~780 MB after slimming, over 12 provinces; *estimate*).

**Routing** (Kenya, 295.9 MB tar, 121.4 MB `.gz`): level 2 (local roads)
265.1 MB (90 %), level 1 20.3 MB, level 0 8.8 MB. Of level 2: directed edges
137.8 MB (52 %; 2.87 million × 48 B), edge info (shapes, names) 73.0 MB
(28 %), nodes 39.6 MB (15 %), edge bins 13.4 MB (5 %); signs, lanes,
restrictions and text under 0.2 MB. By use, edges and their edge info:
roads 54 % (residential 107,000 km, unclassified 169,000 km, service
117,000 km of mapped road), paths 12 %, tracks 8 %, service roads 3 %,
shortcuts 1.6 %, driveways 0.5 %, footways 0.5 %. In Noord-Holland (136 MB):
roads 25 %, footways 20 %, cycleways 9 %, service roads 6 %, paths 5 %,
tracks 3 %, parking aisles 3 %, driveways 2 %. Everything left is what the
car, scooter, bicycle and walking profiles route on; the only options left
(driveways 0.5–2 %, shortcuts 1.6 %, see Amsterdam above) cost door-to-door
routing or long-route speed for little, so the routing build is unchanged.
The tar holds only `index.bin` and the graph tiles (no admin, time-zone,
elevation, traffic or transit data). xz `-6` makes Kenya's copy 89.4 MB
instead of gzip's 121.4 (−26 %), but needs a decoder in the apps.

Further steps, not done: MapLibre Tiles (Planetiler
`--tile-format=mlt`, once MapLibre Native reads them), zopfli-encoded gzip
(a few % smaller, much slower to build), smaller extracts for the regions
still over ~300 MB (São Paulo state).

### Overture places

OpenStreetMap misses many businesses: in Delhi NCR it has no WeWork, Awfis
or Smartworks office at all. The [Overture Maps](https://overturemaps.org/)
places theme lists them, so `build-search-index.sh` adds Overture's places to
the search index (`OVERTURE=1`, the default):

1. `overture_places.py fetch` reads the places of the region from Overture's
   public GeoParquet release over HTTPS (no account; the newest release, or
   `OVERTURE_RELEASE`): only the files' footers and the row groups whose bbox
   statistics overlap the region (Delhi NCR: 22 of 6,912 row groups, 110 MB
   read in 32 s), and keeps the places inside the region's box, or inside its
   polygon (`OSM_CLIP_POLY`) for catalogue regions, as the OSM side is cut. It
   maps Overture's categories to the index's kinds and the category chips'
   tags, keeps phone, website and address, and drops what is not worth
   finding (below).
2. `build_search_index.py --overture` merges them with the OSM places: a
   place OSM already has keeps OSM's row and only gets the phone, website or
   address it lacks; the others become ordinary rows, ranked one below OSM's
   rank for the same kind, so an OSM place comes first when both match a
   query equally well.

Nothing else changes for readers: Overture rows are rows like the others
(the details object marks them `"s":"o"`), the file gets a top-level
`"overture"` (the release) and its `attribution` names the release, the
sources used and their licences. search-core and the apps read it as before.

**Fallback.** A fetch that fails (Overture unreachable, a bad release id) or
takes longer than `OVERTURE_TIMEOUT` (900 s), or no pyarrow, logs
`Overture places unavailable (…); the search index is built from OSM only`
and the build goes on; `<id>.json.options` then says `overture=unavailable`,
so the next `BUILD=auto` tries again. `OVERTURE=0` builds from OSM only. In
CI the repository variable `PACKS_OVERTURE=0` turns it off; each job's summary
shows how many Overture places a region's search got and from which release.

| Setting | Default | Effect |
| --- | --- | --- |
| `OVERTURE` | `1` | `0`: OSM only |
| `OVERTURE_MAX_ROWS` | `30000` | At most this many Overture rows per index, best first (`0`: no limit) |
| `OVERTURE_TIMEOUT` | `900` | Seconds for the fetch (and for the pyarrow install) |
| `OVERTURE_RELEASE` | newest | e.g. `2026-11-18.0` |
| `OVERTURE_MIN_CONFIDENCE` | `0.8` | Overture's confidence below which places are dropped |
| `OVERTURE_PYTHON` | `python3`, else `data/venv/overture` | A Python with pyarrow |

**What is kept, and why** (measured on Delhi NCR, release 2026-11-18.0:
394,718 places in the box):

- *Confidence ≥ 0.8.* Of the places whose name only one OSM place in the
  region carries (and only one Overture place), the share within 100 m of
  that OSM place is 50–67 % below 0.7, 71 % from 0.7 to 0.9, and 81–88 %
  above 0.9. Samples from 0.7 to 0.8 are mostly home-based listings and
  people's names; the band from 0.8 to 0.9 holds Microsoft's places, most of
  them at a flat 0.85, among them the Awfis and Smartworks branches.
  297,189 places dropped.
- *Categories.* Places that are not somewhere to go are dropped (private
  homes and holiday rentals, real-estate and insurance agents, home services,
  freelancers, astrologers, farms; 6,348 with the name filters): a dropped
  category anywhere in a place's hierarchy drops it. Transit stops,
  stations, airports and natural features come from OSM only. A place whose
  name says coworking ("… Coworking Space", "Business Centre") is an office
  whatever its category; an "… ATM" filed as a bank is an ATM. Overture's
  `coworking_space` category, and a name that says "coworking" or
  "workspaces", put a place under the Coworking chip
  (`amenity=coworking_space`): 217 candidates in Delhi NCR.
- *Names* that are not a place's name: "Home", "Best … near me", "LIC
  Agent: …", "OYO Home …"; Unicode letter styles are folded (𝐃𝐋𝐅 → DLF) and
  "Name | SEO text" is cut to "Name".
- *Details* are short: every place's details stay in the phone's memory. A
  website longer than 40 characters keeps only its home page
  (`branch.axisbank.com`), or nothing on a social or link platform; an
  address line is cut at a comma to 48 characters, without the place's own
  name or locality; the locality ("Gurugram 122002") is stored once per file.
  95 bytes of details per row on average (110 before these cuts).

**De-duplication against OSM.** An Overture place is an OSM place when they
share the normalised name or the brand (`brand`, `brand:wikidata`; an ATM
only with an ATM) within 100 m, or 250 m when either is a big site (a mall,
campus, office tower, hospital, hotel, park): of the places at 0.95 or more
with a unique OSM namesake, 88 % lie within 100 m of it and 96 % within
250 m. A name only one OSM place carries (and at most two Overture places,
6 characters or more) matches up to 1 km away (about a tenth of the places
both have lie 250 m to 1 km apart), and a place named like an OSM
neighbourhood or town within 3 km is that area (which gets no details).
Overture places that are one place are merged the same way (the more
confident one stays and takes the phone, website or address it lacks), and
one name gets one kind (the sources file the branches of a chain under
different categories).

*Near-identical names.* Names that differ only in a plural, spacing,
punctuation, a company suffix ("Pvt. Ltd.", "Limited"), a coworking word
("… Coworking Space") or a town or neighbourhood at the end ("Apollo
Hospitals, Noida") are one place within 100 m (`loose_keys`):
"Smartworks Corporate Park" 49 m from OSM's "Smartwork Corporate Park",
"IndianOil" and "Indian Oil", "Max Super Speciality Hospital" and "Max
Superspeciality Hospital", "Kailash Hospital" and "Kailash Hospital's
Limited". The other spelling is kept as a name variant of the place, so a
search for it still finds the place first. A stop, station, road or area
never matches this way (a "Greater Noida Authority Office" beside the bus stop
of that name stays), nor does a name whose remainder is itself a place name
("New Delhi - Vikaspuri" is not "New Delhi - Mansarovar Garden"). Two
Overture places with the same name and the same address line (10 characters
or more, with a number) are one listing put in two places by two sources, up
to 3 km apart ("Smartworks World Trade Tower" twice, 2 km apart). When the
OSM place is a plain office and the Overture one a coworking space, the OSM
place joins the Coworking chip.

*A listing put far from its place.* Some listings of a mall or hospital sit
kilometres away, in another part of the city ("Pacific Mall, Ghaziabad"
12.8 km from the mall; "Metro Hospital, Noida MRI & Diagnostic Centre" 9.7 km
from Metro Hospital). Such a point is doubtful when its PIN code is one that
three or more OSM features carry and none of them lies within 2.5 km of it
(95 % of Delhi NCR's Overture places lie within 2 km of one). A mall,
hospital, landmark or airport listing with a doubtful point is the place, up
to 15 km away, that another listing of that kind with a point that is not
doubtful and the same locality line ("Ghaziabad 201010") is, when both have
the same name (`loose_keys`) or the same phone number and first word of the
name (a number at most two such listings share; not "Dr" or "the"). It gives
that place the details it lacks. Shops, cafes, offices and schools never
merge this way: their names and numbers are a chain's. Delhi NCR: 10 listings.

Delhi NCR: 3,378 of the 91,170 candidates were OSM places (2,941 before the
near-identical names; 2,989 of them gave OSM rows details they lacked) and,
without a limit, 2,400 were duplicates of each other (1,741 before; 517 by a
near-identical name, 1,008 by the same address): 1,096 fewer rows.

**The row limit.** Every row costs phone memory while its pack is loaded, so
an index takes at most `OVERTURE_MAX_ROWS` Overture rows, by score: the
confidence, plus 0.05 for a chain (a brand, or a website that three or more
of the region's candidates share), where a source's blanket value counts as
0.9 (a value one source gives to at least a quarter of its places and five
times as many as either neighbouring value: Microsoft's 0.85, AllThePlaces'
0.8, DAC's 1.0, Uberall's 0.95). Without that, the limit would cut every
Microsoft place first. Among places of one score the limit goes round the
region's ~1 km cells (`spread_order`): every cell's best place before any
cell's second, so it cuts the busiest blocks first rather than whatever sorts
last by kind and name (Delhi NCR at 30,000 cut half of the 30,097 places
scored 0.95 by kind, details and then name: 619 of the 2,695 cells with
Overture places got none of them, and one block of Cyber City got 305; with
the spread, 413 cells get none and the busiest block 161). The rows are then
written best first, which keeps similar names together for gzip. Delhi NCR at
30,000 keeps 7 of the 9 Awfis offices and 8 of the 9 WeWork; without a limit
85,392 rows are added.

| Delhi NCR search index | Items | Raw | gzip -9 | search-core heap | App heap | Benchmark hit@1 / hit@3 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| OSM only | 69,071 | 4.42 MB | 1.12 MB | 9.2 MB | 17.3 MB | 99.4 % / 100 % |
| **+ Overture, limit 30,000 (default)** | **99,550** | **9.55 MB** | **2.45 MB** | **14.1 MB** | **34.9 MB** | **98.7 % / 100 %** |
| + Overture, limit 45,000 | 114,574 | 12.01 MB | 2.96 MB | 14.8 MB | 41.0 MB | 97.4 % / 99.4 % |
| + Overture, limit 60,000 | 129,580 | 14.37 MB | 3.71 MB | 17.3 MB | 49.3 MB | 96.8 % / 99.4 % |
| + Overture, no limit | 154,980 | 18.05 MB | 4.90 MB | 23.5 MB | 66.0 MB | 90.9 % / 98.7 % |

Heap is what stays after loading, measured on a desktop JVM: search-core's
`MemoryProbe` (the text index) and the app's `PlaceIndexMemoryRealDataTest`
(`PlaceIndex`: text index, details and category candidates). Each loads within
a 48 MB heap in search-core. The benchmark is the 154-query Delhi NCR set
(`NcrBenchmarkTest`). Above 30,000 every row added is one that scored lower
(at 60,000 the cut is at a score of 0.90; 56 % of the places left out
then have a website, against 88 % of those kept), the extra names crowd famous
places out of first place ("cyber hub" finds a tea stall in Cyber Hub first
without a limit), and each 10,000 rows costs the app about 5 MB of heap and
the download about 0.4 MB. So the limit stays a fixed 30,000 rows per index:
a rule per km² would give a big state pack far more rows than a phone should
hold, while a city never needs more than its share of the best-scored places.

Amsterdam (33,470 candidates, 6,217 of them OSM places): 26,936 rows added,
796,876 → 823,812 items, 52.82 → 57.00 MB raw, 5.86 → 7.13 MB gzip,
search-core heap 250.9 → 261.0 MB (before the search memory work). Greater
London's box (`-0.51,51.28,0.33,51.70`) has 294,108 candidates; the limit
keeps 30,000: 4.7 MB raw and 1.2 MB gzip at most (with no OSM place matched).
Heap: the default limit costs the app about 18 MB while a pack is loaded
(Delhi NCR, measured above: 17.3 → 34.9 MB, about 0.6 KB per Overture row:
0.16 KB in search-core's index, the rest the details and category tables),
whatever the region.

**Licences and attribution** ([Overture's attribution page](https://docs.overturemaps.org/attribution/),
places): Overture asks for the citation "Overture Maps Foundation,
overturemaps.org". Its sources are under the CDLA Permissive 2.0 (Meta,
Microsoft, PinMeTo, DAC, Uberall, BrightQuery, Birdeye, Krick, RenderSEO,
OpenTravel Alliance: no attribution required, the licence text goes with the
data), the Apache License 2.0 (Foursquare: keep its NOTICE, say what was
changed) and CC0 1.0 (AllThePlaces). The index's `attribution` reads, e.g.:

    © OpenStreetMap contributors (ODbL); Overture Maps Foundation, overturemaps.org:
    places 2026-11-18.0 with data from AllThePlaces, DAC, Meta, Microsoft, PinMeTo,
    Uberall (CDLA-Permissive-2.0, CC0-1.0 (AllThePlaces))

with `Apache-2.0 (Foursquare; see NOTICE)` added when Foursquare's places are
used (none in Delhi NCR: there they are all below 0.8). Foursquare's NOTICE
and the changes made are in the repository's [NOTICE](../NOTICE); the app's
About screen credits Overture and Foursquare, and the release notes name the
licences. The search file as a whole stays an ODbL database (it holds OSM
data); Overture's rows keep their own permissive terms, which allow that.

Tests: `python3 -I infra/scripts/test_overture_places.py` (categories,
names, details, region filter, release, the merge, near-identical names and
same-address duplicates, the limit and its spread, the shell switch and
fallback; the fetch test needs pyarrow and reads from a local
stand-in for Overture's bucket).

### Open buildings

**Off by default** (`MAP_OPEN_BUILDINGS=0`); **on for Delhi NCR**: its
profile (`infra/regions/delhi-ncr.env`) sets `MAP_OPEN_BUILDINGS=1`, as the
owner approved on 2026-12-08, so its next map build has the footprints
(an explicit `MAP_OPEN_BUILDINGS=0` still wins). Footprints under 50 m² are
left out (`MAP_OPEN_BUILDINGS_MIN_AREA`). Turning it on for another
published region needs that region's map to be rebuilt, which the owner
approves first.

Many Indian cities have few buildings in OpenStreetMap, so the 3D map
(style layer `building-3d`, from zoom 15) is flat in large parts of them.
[Overture Maps](https://overturemaps.org/)' buildings theme merges OSM's
buildings with footprints Microsoft and Google detected in imagery, which
cover such places. With `MAP_OPEN_BUILDINGS=1`, `build-pmtiles.sh` runs
`add-open-buildings.sh` after the slimming:

1. `open_buildings.py fetch` reads the region's footprints from Overture's
   release like the places fetch (footers, the row groups whose bbox
   statistics overlap the box, only the columns used; `OVERTURE_RELEASE`,
   pyarrow from `OVERTURE_PYTHON`). It keeps those **no source of which is
   OpenStreetMap** (Overture prefers OSM's building where both have one, so
   OSM's are in the OSM layer already), above ground, under an open licence
   (ODbL, CC BY 4.0, CDLA Permissive, CC0, PDDL; anything else is counted
   and dropped). Heights: Overture's `height`, else `num_floors` × 3 m, as
   `render_height` (and `min_height` as `render_min_height`); a footprint
   with neither gets a plausible estimate from its Overture type/class and
   footprint area (see "Estimated building heights" below;
   `--no-estimate-heights` leaves it unset so the style's default applies).
   The row-group boxes of the release are kept in
   `data/sources/overture-buildings.index.json` (3 MB): the next fetch of
   the same release reads only the files it needs (Noida test box: 481.7 →
   22.4 MB read, 34 → 6 s).
2. `open_buildings.py merge` writes them into the `building` layer of the
   z14 tiles (the pack's max zoom; the style draws buildings from zoom 15,
   overzoomed from z14): projected to the tile grid, clipped to the tile
   plus Planetiler's 4 px buffer, after the tile's own buildings, with the
   same attribute names. Footprints with the same attributes become one
   MultiPolygon feature, as Planetiler does with OSM's buildings (−20 % on
   Delhi NCR). A footprint an OSM building in the tile covers the centre of
   (or that covers an OSM building's centre) is left out: Overture's OSM
   snapshot is older than the pack's. Everything else in the archive is
   copied byte for byte; the metadata gets `orbit_open_buildings` (release,
   sources and licences, counts) and Overture in `attribution`.

The style needs nothing new: old packs and new packs draw alike. A fetch
that fails, takes longer than `MAP_OPEN_BUILDINGS_TIMEOUT` (1800 s), or has
no pyarrow leaves the map with OSM's buildings only (logged); the tiles'
options then say `open_buildings=unavailable`, so the next `BUILD=auto`
tries again. The setting is part of the map options only when on, so
turning it on or off rebuilds the tiles and leaving it off changes nothing.

| Setting | Default | Meaning |
| --- | --- | --- |
| `MAP_OPEN_BUILDINGS` | `0` (`1` in the `delhi-ncr` profile) | `1`: add the footprints |
| `MAP_OPEN_BUILDINGS_TIMEOUT` | `1800` | Seconds for the fetch |
| `MAP_OPEN_BUILDINGS_MIN_AREA` | `50` | Footprints smaller than this many m² are left out (`merge --min-area`; part of the map options) |

`open_buildings.py merge` also takes `--no-group` and `--no-dedupe`;
`open_buildings.py count FILE.pmtiles --at LON,LAT` prints the buildings of
the z14 tile at a point.

Heights: Delhi NCR's footprints mostly have none in Overture's data (neither
`height` nor `num_floors`), so without estimation every one of them is drawn
at the style's one-storey default, the same as an OSM building without a
height (`BUILDING_DEFAULT_HEIGHT` in `apps/web/src/map/style.ts`). That is why
`MAP_ESTIMATE_BUILDING_HEIGHTS` (below) is on: it fills a varied,
type-and-area-driven `render_height` for those footprints instead.

**Measured** (2026-12-07, Overture release 2026-11-18.0, merged into the
published `delhi-ncr.pmtiles` of 2026-12-07; no pack was rebuilt or
published). MB = 10⁶ bytes; the map is published as is (no `.gz` copy), so
the growth is the download's.

| Box | Overture footprints | not from OSM (added) | Map before | Map after |
| --- | ---: | ---: | ---: | ---: |
| Noida test box `77.30,28.55,77.40,28.63` (only its footprints added to the region's map) | 119,655 | 68,805 | 20.94 MB | 21.59 MB (+0.65 MB, +3.1 %) |
| Delhi NCR `76.8,28.3,77.6,28.9` (whole region) | 2,998,070 | 2,430,875 | 20.94 MB | 43.86 MB (+22.93 MB, +110 %) |

Buildings in the z14 tile at each place. The published tiles hold OSM's
buildings as MultiPolygon features (61 features with 1,009 footprints at
Connaught Place); the counts are footprints:

| z14 tile | OSM (published) | + open buildings |
| --- | ---: | ---: |
| Connaught Place (77.2167, 28.6315; 11706/6831) | 1,009 (61 features) | 2,970 |
| Noida Sector 18 (77.3260, 28.5700; 11711/6834) | 1,976 (25 features) | 4,521 |
| Noida Sector 62 (77.3650, 28.6250; 11712/6831) | 146 (11 features) | 5,000 |
| Greater Noida West (77.4250, 28.6050; 11715/6832) | 304 (1 feature) | 4,775 |

All of Delhi NCR's added footprints are from Google Open Buildings and
Microsoft ML Buildings (ODbL in Overture's sources), none has a height in
Overture's data (so each gets an estimate; see "Estimated building heights"),
898 were left out for an OSM building in the same place, and they average
4.6 points. The biggest z14 tile grows from 91 to
160 KB (gzip), the mean from 10.7 to 29.6 KB. Half of them are small:
14 % under 20 m², 48 % under 50 m² (the houses of urban villages, and
sheds). Variants on the whole region:

| Variant | Map after | Growth |
| --- | ---: | ---: |
| one feature per footprint (`--no-group`) | 49.60 MB | +28.66 MB |
| **default** (grouped) | **43.86 MB** | **+22.93 MB** |
| `--min-area 30` | 38.68 MB | +17.74 MB |
| `--min-area 50` (**what Delhi NCR is built with**) | 34.77 MB | +13.84 MB |

So Delhi NCR's next map is about 34.8 MB instead of 20.9 MB, plus its flyover
decks ([below](#flyover-decks), +0.21 MB): about 35.0 MB, and the region's
whole download (map, search, road alerts and routing) about 81.7 MB instead
of 67.6 MB.

Fetch: 95 row groups of 3 files, 764.5 MB read and 98 s on a 4-CPU sandbox
(without the index; with it, the footers' ~460 MB are not read again);
merge: 37 s, 0.4 GB of memory.

**Licences and attribution.** Overture's buildings theme is under the ODbL
1.0 ([attribution page](https://docs.overturemaps.org/attribution/)): it
holds OSM data and Microsoft's footprints (ODbL), Google's Open Buildings
(listed as ODbL in Overture's sources; Google publishes them under CC BY 4.0
and ODbL) and others. The map file stays an ODbL database; the tiles'
`attribution` adds "© Overture Maps Foundation" and `orbit_open_buildings`
names the release and every source with its licence. The app's About screen
credits them ("Overture Maps buildings" in `DataCredits.kt`: the Overture
Maps Foundation, Microsoft ML Buildings and Google Open Buildings with their
licences), as do the [data sources](../docs/data-sources.md) and the
[NOTICE](../NOTICE). The on-map credit line names OpenStreetMap and
OpenMapTiles only.

Tests: `python3 -I infra/scripts/test_open_buildings.py` (the filters and
heights, the type/area estimate on fetched footprints and on the tiles' own
buildings, WKB, tile ids, clipping and orientation, the merge into a small
archive with run-length tiles and a missing tile, grouping, de-duplication,
the map options, `add-open-buildings.sh` with a stand-in fetch; the fetch
and convert tests need pyarrow and read from a local stand-in for
Overture's bucket).

### Estimated building heights

**On by default** (`MAP_ESTIMATE_BUILDING_HEIGHTS=1`), for every region. The
3D buildings read `render_height` from the tiles (style layer `building-3d`,
from zoom 15); where it is absent the style falls back to a flat one storey
(`BUILDING_DEFAULT_HEIGHT`). Most buildings carry no mapped height — OSM tags
`height`/`building:levels` on only a minority, and the open footprints
(above) almost never have one — so a city of 3- and 12-storey blocks extrudes
as one uniform slab. This fills a plausible, varied `render_height` where the
data is silent, so buildings differ even when their exact height is not
mapped. A building that carries a real height or levels is never touched; the
estimate only fills the gaps. Estimates are **approximate**.

The heuristic lives in `building_heights.py` (a pure, unit-tested function):
type/class first, footprint area second, with a mild deterministic variation
(a hash of the footprint's centroid, so neighbouring same-type buildings
differ by a storey or two and every rebuild is identical). Storey ranges are
conservative norms (OSM `building`/`building:levels` wiki, common urban
massing): a house 1–2, a terrace 2–3, apartments several, an office taller, a
warehouse one, and so on. A tiny footprint is never a tower; a very large
footprint with no type is a low-rise (a mall or shed). Storeys convert to
metres at 3 m (the same `FLOOR_M` the rest of the pipeline uses), clamped so
an estimate is never below one storey or absurdly tall.

Two populations, because a tile's building features keep no building type
(the styles read only `render_height`/`render_min_height`/`hide_3d`, so the
slimming drops everything else):

1. **The open footprints** (Overture, `MAP_OPEN_BUILDINGS` regions) are
   estimated at fetch time (`open_buildings.py fetch`, in `heights()`), where
   Overture's `subtype`/`class` is still available — so these get a
   **type-and-area-driven** height. `--no-estimate-heights` turns it off.
2. **The tiles' own OpenStreetMap buildings** are estimated by a post-build
   pass over the finished tiles (`open_buildings.py estimate`, wired into
   `build-pmtiles.sh` for every region). No type survives on a tile feature,
   so this estimate is **area-driven only** (plus the deterministic
   variation); it adds a `render_height` to each building polygon that has
   neither `render_height` nor `render_min_height` and is not hidden from 3D.
   Every other feature, tag and geometry is kept, other layers are copied byte
   for byte, and the metadata gets `orbit_estimated_heights` (how many were
   filled).

The pass adds only a small height tag per building (no new footprints), so
the map grows little. The setting is part of the map options (stamped as
`estimate_building_heights`), so turning it on or off rebuilds the tiles. To
see it in an already-published region the owner rebuilds that region's map.

| Setting | Default | Meaning |
| --- | --- | --- |
| `MAP_ESTIMATE_BUILDING_HEIGHTS` | `1` | `1`: fill a plausible height where none is mapped; `0`: leave it to the style's default |

Tests: `python3 -I infra/scripts/test_building_heights.py` (the type mapping,
area ranges and clamps, deterministic variation stable across runs, the metre
conversion and its bounds) and the estimate cases in
`test_open_buildings.py`.

### Flyover decks

**On by default** (`MAP_FLYOVER_DECKS=1`). MapLibre draws every line layer on
the ground, so a road on a flyover cannot itself be raised; only a
`fill-extrusion` layer stands up, and it needs polygons. After the slimming
(and the open buildings), `build-pmtiles.sh` runs `add-flyover-decks.sh`:

1. `osmium tags-filter` keeps the clip's ways tagged `bridge`, then those of
   the road classes a flyover carries (motorway, trunk, primary, secondary,
   tertiary and their links), and `osmium export` writes them as GeoJSONSeq.
2. `flyover_decks.py add` keeps the raised road bridges: `bridge` other than
   `no`, OSM `layer` above 0 (1 where a bridge has none, as the style's
   bridges assume; at most 5), on a bridge (the bridge ways that share
   nodes) at least 30 m long (`--min-length`; shorter ones are culverts over
   drains). Minor streets' bridges are left out for the same reason: they
   keep the flat bridge look. Each way's centreline is simplified (0.75 m)
   and offset to both sides by half its width: `width` when tagged, else
   `lanes` × 3.5 m + 1 m, else 2 or 4 lanes by class and one-way (links 1
   or 2). Near an end that lands on the ground or on a lower deck, the deck
   is cut into 10 m pieces that step down over 60 m (`ramp`, in tenths of
   the full height), so it meets the road it leads to instead of ending in
   a wall; an end on a deck of its own level or higher does not step.
3. The pieces go into a layer of their own, `flyover_deck`, in the z14
   tiles (clipped to the tile plus 4 px, as the buildings): attributes
   `class` (OpenMapTiles' class), `level` and `ramp`, one MultiPolygon per
   set of attributes and tile. Nothing else changes; the metadata gets the
   layer in `vector_layers` and `orbit_flyover_decks` (counts, settings).
4. Since version 2, pillars: under the decks of a bridge 100 m or longer, a
   4.5 m square post every 60 m where the deck is at full height (not on a
   ramp, not within 6 m of a piece's end), in a layer of their own,
   `flyover_pillar` (attributes `class` and `level` of the deck they
   carry), so an older app, whose style extrudes every `flyover_deck`
   feature as a deck, never draws a post as a floating slab.

The style (`flyover-deck` in `apps/web/src/map/style.ts`, native export only)
extrudes the decks from zoom 14: top 9 m up on a motorway, trunk or primary
road and 7 m on a smaller one, 5.5 m more per `level` above 1, times
`ramp`/10, a 2.5 m slab under it; one and a half times as tall at zoom 15
and true height from 17, so a deck reads as raised zoomed out; a step
lighter than the road by night and darker by day, 0.85 opaque, the light
shading the sides. Under it `flyover-deck-shadow` (a fill, offset on the
screen like the buildings' light) and `flyover-pillar` (from zoom 15, up to
the deck's underside). Heights are in the style, not the tiles: they can be
tuned without a rebuild (the app mirrors the formula in
`map/DeckHeight.kt`, tested against the exported style). A pack built before
the decks has no `flyover_deck` layer and draws exactly as before; one built
before version 2 has no pillars and draws the decks and their shadow. `MAP_FLYOVER_DECKS` and the rules' version are part of
the map options, so `BUILD=auto` rebuilds every map once.

**Measured** (2026-12-08; the published maps of 2026-12-07 with the decks of
the local OSM clips of 2026-11-28 added; MB = 10⁶ bytes):

| Region | Bridge ways (road classes) | Decks | Pieces | z14 tiles | Map before | Map after |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Delhi NCR | 3,436 | 2,094 (1,339 under 30 m left out) | 15,611 | 428 | 20.94 MB | 21.15 MB (+0.21 MB, +1.0 %) |
| Amsterdam | 1,446 | 810 (636 under 30 m left out) | 5,429 | 128 | 18.43 MB | 18.49 MB (+0.07 MB, +0.4 %) |

`add` takes 1.5 s on Delhi NCR. The other regions were not measured (no OSM
clip at hand); by these two, about +0.3 to +1 % of a map.

Pillars (version 2, 2026-12-12, the same clips): Delhi NCR 17,740 pillars,
+99.3 kB on the map, `add` 1.8 s in all; Amsterdam 741 pillars, +6.1 kB.

| Setting | Default | Meaning |
| --- | --- | --- |
| `MAP_FLYOVER_DECKS` | `1` | `0`: no `flyover_deck` layer |

`flyover_decks.py stats BRIDGES.geojsonseq` prints the decks per class and
level without writing tiles.

Tests: `python3 -I infra/scripts/test_flyover_decks.py` (which ways become
decks, widths, simplification, mitred offsets, the ramps, deck area and
width on a synthetic flyover, ways of one bridge and a ramp joining it
mid-way, the layer written into a small archive with other layers, tiles
and zooms untouched, a new tile, re-running on its own output, the map
options, `add-flyover-decks.sh` with a stand-in osmium).

## World catalog

Offline maps for the whole world, Organic Maps style: every country is a
downloadable region, big countries are split into states, provinces or
zones. Nothing is written per region by hand: `scripts/world_catalog.py`
generates the profiles from [Geofabrik's extract
index](https://download.geofabrik.de/technical.html) (`index-v1.json`, with
the boundary polygons) with a few small rule tables in the script.

| Rule | How |
| --- | --- |
| Regions | One per country. Countries in `SPLIT` are replaced by their Geofabrik sub-regions, again for listed sub-regions that have sub-regions: Germany (states; Bayern, Baden-Württemberg and Nordrhein-Westfalen by Regierungsbezirk), France, Italy, UK (England by county), Spain, Poland, Russia (federal districts), US (states; California as NorCal and SoCal), Canada, Brazil, Japan, India (zones), Indonesia, the Netherlands (provinces, since 2026-11-29: the whole country was a ~930 MB download); Australia once Geofabrik splits it. Other countries stay whole |
| Too big, no Geofabrik sub-regions | `OSMFR_SUBSPLITS`: a region still estimated over ~300 MB to download is published as openstreetmap.fr's smaller extracts instead, `<region id>-<osmfr name>` with the old region as `parent`: Mexico (32 states: `mexico-jalisco`, `mexico-mexico-city`, …), Brazil's Sudeste (4 states), Nordeste (9) and Sul (3), India's Southern (8 states and territories), Central (4), Northern (8), Eastern (4) and Western (4) Zones (`india-northern-zone-rajasthan`, …). All or nothing: only when `polys` downloaded every part's `.poly` (their boxes are the parts' `BBOX`); otherwise the region stays whole and `build` warns. The Brazilian and Indian paths were taken from openstreetmap.fr's directory listings (every polygon downloaded, 2026-11-29); list the directory before adding an entry. openstreetmap.fr has no prefecture extracts or polygons for Japan (only its 8 regions), so Japan's Kanto and Chubu are split along OpenStreetMap's own prefecture boundaries instead, and Canada's Nunavut (no smaller extract anywhere) along its three regions (`BORDER_SPLITS`, [Region splits along OSM borders](#region-splits-along-osm-borders)). `catalog:<Geofabrik path>` and the old id (`mexico`) select the parts; a split region whose parts are published is not built whole again (`plan`) |
| China | Geofabrik has China as one extract (~1.3 GB): split by province from openstreetmap.fr (31 provinces, the largest Guangdong at 187 MB) plus Hong Kong and Macao as their own countries (ISO HK, MO; left-hand traffic). Their boxes are in the script (from openstreetmap.fr's `.poly` files) |
| Groupings | Geofabrik's convenience extracts (DACH, Alps, Britain and Ireland, US census regions) are skipped: each of their codes is covered by an entry with fewer codes. Groupings without ISO codes in the index, which that rule cannot see, are listed in `GROUPINGS` by index or region id: South-East Asia (`asia/sea`, Myanmar to the Philippines and East Timor, all regions of their own; built whole in the 2026-12-05 rebuild it was a 2.08 GiB map and a 2.07 GiB routing download, over GitHub's asset limit). `build` warns about any other entry without codes whose area lies (95 % of points on a grid) in two or more smaller extracts; an entry inside a bigger one (the Azores in Portugal) is not one. Genuine multi-country extracts stay one region: GCC states, Malaysia-Singapore-Brunei, Senegal and Gambia, Israel and Palestine, Ireland and Northern Ireland, Haiti and the Dominican Republic |
| No roads | `NO_ROADS`: uninhabited territories without a road are left out, since a pack needs routing tiles and Valhalla builds none there (`valhalla_build_tiles` aborts without a routable way): Ashmore and Cartier Islands, Heard Island and McDonald Islands and Clipperton Island (no routable way at all) and the Coral Sea Islands (one short track and a footpath at the Willis Island weather station), measured in the 2026-12-05 rebuild. `catalog.json` lists them under `left_out`, and `plan` names them instead of calling them unknown. Only for places that truly have no road, never to hide a failing build |
| `id` | The extract's path without the continent, `/` as `-`: `europe/germany/bayern/oberbayern` → `germany-bayern-oberbayern`, `asia/india/northern-zone` → `india-northern-zone`, `north-america/us/georgia` → `us-georgia` (the country is `georgia`), `russia/ural-fed-district` → `russia-ural-fed-district`; China `china-<province>`. Geofabrik's paths do not change, so ids are stable; lowercase letters, digits and dashes only. An id that ends in the same segment group twice (`kenya-kenya`, `india-southern-zone-southern-zone`) is refused by `build` and `plan`, and the workflow checks the build matrix for one too |
| Download fallback | openstreetmap.fr, cut to the same borders: every Geofabrik region gets its boundary polygon (`polys/<id>.poly` next to `catalog.json`) and a list of openstreetmap.fr extracts that may contain it, smallest first, from `infra/regions/osmfr-catalog.json`: a same-named sub-region where one is known (`asia/japan/chugoku`; Brazil's `sudeste` is `brazil/southeast` there; a US state's census region, `north-america/us-west`), then the country extract(s), or the continent where openstreetmap.fr has no country extract (none for the European countries it lacks). Every path is one openstreetmap.fr lists (`infra/regions/osmfr-paths.txt`, 2026-12-06). The first whose own polygon contains the region's is downloaded and the region is cut out of it along the region's polygon. A verified parent extract already on disk is tried first (never downloaded; in CI never there). See [Sources and fallback](#sources-and-fallback) |
| `BBOX` | Bounding box of the extract's boundary polygon (index geometry, or the `.poly` file next to the extract when an entry has none), rounded outward to 0.01°. A boundary across the antimeridian (Fiji, Chukotka in the Far Eastern district, the western Aleutians) keeps its larger side, `"antimeridian": true` in `catalog.json`: those few islands are left out of the pack's map |
| `COUNTRY` | ISO code from the index (`iso3166-1:alpha2`), the nearest entry that has one (a US territory with its own code is its own country). Empty for multi-country extracts, whose codes go to `countries` |
| `DRIVING_SIDE` | `left` for the codes in `LEFT_HAND` (75 countries and territories), `right` otherwise; empty when an extract mixes both |
| `COUNTRY_NAME` | The name Valhalla's admin rules use (they decide the driving side by name: Fiji is `Viti`, Eswatini `Swatini`, Macao `Macao`, Brunei `Brunei Darussalam`; France must not be `France`, which Valhalla drops at admin level 2). Multi-country extracts with one driving side get `ADMIN_COUNTRY` = their first country with that side, for the routing rules only |
| `MAP_LANGUAGES` | `en` plus up to three local languages from `LANGUAGES` (e.g. `en,de,fr,it` for Switzerland), `en` alone for countries not listed |
| Release | `packs-<continent>` for whole countries, `packs-<continent>-<country>` for the regions of a split country (`packs-europe-germany`, `packs-asia-china`, `packs-north-america-us`) |

Every generated profile also sets `CLIP=0` (the extract is the region),
`OSMFR_CANDIDATES`, `OSM_CLIP_POLY`, `OSM_FALLBACK="parent osmfr"` and
`OSM_PARENT_EXTRACT_URL` (see *Download fallback*; China's provinces, whose
extracts are on openstreetmap.fr already, `OSMFR_PATHS` = their own path and
`OSM_FALLBACK="none"`), `PACK_RELEASE`, `REGION_CONTINENT`, `REGION_PARENT`,
`REGION_PATH` and `REGION_COUNTRIES`. `config.sh` finds a region's profile in `infra/regions/`
first and then in `$CATALOG_DIR/regions/` (default
`infra/data/catalog/regions/`), so every script takes catalog ids like city
ids, and a hand-written profile always wins (the catalog refuses an id that
clashes with one).

**Generated, not committed.** The profiles and polygons are built from the
current index in every workflow run (*plan*) and handed to the build jobs as
an artifact; `catalog.json` lists all regions with their source, fallback
candidates, parent, path and box.
Only a small fixture in the format of the index is committed
(`scripts/fixtures/geofabrik-index-v1.json`: ~60 entries written with
Geofabrik's ids, URL scheme and fields, rectangles as polygons; this sandbox
cannot reach geofabrik.de, so it is not a download), for the tests. Committing ~470 generated files would
go stale with every Geofabrik change; ids stay stable anyway. The one
exception is `infra/regions/borders/` (the prefecture and region borders of
`BORDER_SPLITS`, below): small text files derived from OpenStreetMap
(ODbL), rebuilt with the `borders` command when needed, not per run.

Locally (the index with polygons is a few tens of MB):

```bash
curl -fsSLO https://download.geofabrik.de/index-v1.json
python3 -I infra/scripts/world_catalog.py polys --index index-v1.json --out infra/data/catalog-src/polys
python3 -I infra/scripts/world_catalog.py build --index index-v1.json --polys infra/data/catalog-src/polys \
  --reserved infra/regions --out-dir infra/data/catalog
./infra/scripts/package-region.sh macau          # any catalog id
python3 -I infra/scripts/world_catalog.py plan --scope "catalog:asia/india" \
  --catalog infra/data/catalog/catalog.json --profiles infra/regions --out plan.json
```

Tests (fixture only, no network): `python3 -I infra/scripts/test_world_catalog.py`
(country vs. split, groupings (South-East Asia, and the warning for code-less aggregates), China, driving side and Valhalla names, ids
stable and URL-safe, boxes and the antimeridian, release limits, profiles
sourced through `config.sh`, scopes, rotation and batching, the ids of a
dispatch with several scopes, China's published ids, the repeated-segment
guard, an openstreetmap.fr fallback (or an explicit `absent`) for every country code,
every path of the fallback table in openstreetmap.fr's listing, the region
polygons and the containment check; the splits along OSM borders: rings
from member ways, snapping, relation-id checks (by ISO 3166-2 or wikidata code), the committed borders (Nunavut: every community in its own region), the
parts' profiles and plan, the rest rings; the territories left out for
having no roads), `python3 -I infra/scripts/test_packs_workflow.py` (the workflow
parses, its shell steps parse, the matrix settings and the `source` input; its *Plan* step and its
*Create missing releases* step run on the fixture with a stand-in `gh`),
`python3 -I infra/scripts/test_download_osm.py` (download retries and
backoff, the parent-extract and openstreetmap.fr fallbacks, with stand-ins
for `curl` and `osmium`: Geofabrik refused → the smallest openstreetmap.fr
extract that contains the region, cut along its polygon; `OSM_SOURCE=osmfr`
never asks Geofabrik; both failing → one clear error; the disk check) and
`python3 -I infra/scripts/test_gh_release_ensure.py` (release creation
retries).

Checked end to end on one catalog region in a 4-CPU sandbox: `macau` (the
openstreetmap.fr extract, 3.7 MB) → pack of 7.2 MB stored, 3.7 MB to
download, routing check on the left-hand side.

### Region splits along OSM borders

Japan's Kanto (522 MB) and Chubu (491 MB) were the two biggest published
regions and neither Geofabrik nor openstreetmap.fr has anything smaller
for them. `BORDER_SPLITS` in `world_catalog.py` publishes them by
prefecture, cut out of the region's own Geofabrik extract along the
prefecture's **OpenStreetMap boundary relation** (`boundary=administrative`,
`admin_level=4`):

| Region | Parts (`<region id>-<prefecture>`) |
| --- | --- |
| `japan-kanto` | `japan-kanto-chiba`, `-gunma`, `-ibaraki`, `-kanagawa`, `-saitama`, `-tochigi`, `-tokyo` (JP-08 … JP-14) |
| `japan-chubu` | `japan-chubu-aichi`, `-fukui`, `-gifu`, `-ishikawa`, `-nagano`, `-niigata`, `-shizuoka`, `-toyama`, `-yamanashi` (JP-15 … JP-23; Mie is in Geofabrik's Kansai) |
| `canada-nunavut` | `canada-nunavut-kitikmeot`, `-kivalliq`, `-qikiqtaaluk` (`admin_level=5`, matched by `wikidata`: Q1457954, Q1508363, Q1421013; rest rings to Qikiqtaaluk, which holds the islands of Hudson and James Bay) |

Nunavut is split for size, not for convenience: in the 2026-12-05 world
rebuild its map was 2.02 GiB (two million km² of lakes and coast at high
latitude; 5642 search entries and a 3 MB routing tar), over GitHub's 2 GiB
asset limit, and neither Geofabrik nor openstreetmap.fr has anything smaller.
A lower max zoom for such regions was considered and rejected: Planetiler had
written 1.6 of the 2.8 GB archive before the first z14 tile, so without z14
the map would still be ~1.2–1.4 GiB (z13 tiles get max-zoom detail then),
house numbers and z14-only POIs would go, and the build scripts and app
styles assume z14. Cut along the regions, openstreetmap.fr's 1.53 GB
Nunavut extract (2026-12-06) gives Kitikmeot 416 MB, Kivalliq 489 MB and
Qikiqtaaluk the rest, ~630 MB: the largest map should be ~0.85 GiB. Each
part's job still downloads all of Nunavut's 2.17 GB extract (one cache key).
Its regions carry no ISO 3166-2 code, so an entry may name another
`"admin_level"` and a `"code_tag"` (`wikidata`; recorded in `catalog.json`'s
`source` under that name instead of `iso3166_2`).

- **Borders are committed**, one `.poly` per part in `infra/regions/borders/`
  (19 files, ~2.9 MB, Qikiqtaaluk 1.5 MB; first line: part id, prefecture or region, its code
  (ISO 3166-2 or wikidata), OSM relation id, "(c) OpenStreetMap contributors, ODbL 1.0"). They are
  read by `build`; the Plan job needs no extra download, the tests no
  network, and a border change shows up in review.
- **Snapped to a 0.001° grid** (~110 m), repeated points dropped. Two
  prefectures that share a boundary way snap it to the same points, so
  neighbours meet without a gap; against a region that is not split the
  border moves by at most ~70 m, and roads crossing it are kept whole by the
  `smart` clip.
- **Each part's profile** builds the parent's extract
  (`OSM_EXTRACT_URL` = Kanto's or Chubu's Geofabrik URL) with `CLIP="1"` and
  `OSM_CLIP_POLY` = its border, so `clip-region.sh` cuts it out along the
  border (`"clip": "polygon"` in the manifest). `BBOX` (Planetiler's bounds)
  is the border's box. The openstreetmap.fr fallback is the parent's
  (`asia/japan/kanto`, then `asia/japan`), checked against the part's
  border. The parts' jobs share the download cache key (same extract) and
  upload under their own artifact name (`batch.artifact`); the plan summary
  counts the shared extract once.
- **Rest rings.** Rings of the region's Geofabrik polygon that no border
  reaches go to the entry's `"rest"` part (Tokyo: Kanto's polygon reaches
  Iwo To, Minami-Torishima and Okino-Torishima, its box 20.1° N and
  154.5° E, but 5 outer ways of Tokyo's relation are not in
  openstreetmap.fr's Japan extract and its border has no rings there;
  `build` prints which rings it added). Without a `"rest"` part such rings
  are a warning.
- **All or nothing**, like `OSMFR_SUBSPLITS`: with one border file missing
  the region stays whole and `build` warns; the old id
  (`japan-kanto`) and `catalog:asia/japan/kanto` select the parts, and
  `packs_manifest.py merge --catalog` marks the old region `superseded_by`
  once every part is published.

**Regenerating the borders** (any machine with osmium; the relation ids are
in the table, read from the extract's own relations, never looked up
elsewhere; `borders` refuses a relation whose `ISO3166-2` (or `code_tag`) code is not the
table's id):

```bash
curl -fsSLO https://download.openstreetmap.fr/extracts/asia/japan.osm.pbf
osmium getid -r japan.osm.pbf r2679957 r1851649 r2682940 r2689487 r1768185 r1800742 r1543125 \
  r3560336 r357112 r760746 r3794726 r3560284 r3559887 r3793581 r3793529 r3578391 -o pref.osm.pbf
osmium cat -f opl,add_metadata=false pref.osm.pbf -o pref.opl
python3 -I infra/scripts/world_catalog.py borders --opl pref.opl kanto chubu   # → infra/regions/borders/
```

Nunavut's (2026-12-06): Qikiqtaaluk's boundary runs along Quebec's northern
coast and the maritime boundary with Greenland, and 32 of its member ways
are outside openstreetmap.fr's `nunavut` extract (`borders` then says
"no complete outer ring"). 30 of them are in `canada/quebec/nord_du_quebec`;
the last 2, the maritime boundary in Davis Strait, are in neither that nor
the `canada` extract, only in `north-america` (21 GB: streamed through a box
cut, never stored; fetch it in byte ranges if the connection drops):

```bash
fr=https://download.openstreetmap.fr/extracts/north-america
curl -fsSLO $fr/canada/nunavut.osm.pbf
osmium getid -r nunavut.osm.pbf r9486614 r9489819 r9493166 -o a.osm.pbf
osmium cat -f opl a.osm.pbf -o a.opl     # member ways of r9493166 missing from a.opl: $missing
curl -fsSLO $fr/canada/quebec/nord_du_quebec.osm.pbf
osmium getid -r nord_du_quebec.osm.pbf $missing -o b.osm.pbf        # 30 found (exit 1: 2 missing)
curl -fsSL $fr.osm.pbf | osmium extract -s simple -b -72,63,-52,74 -F pbf - -o davis.osm.pbf
osmium getid -r davis.osm.pbf w30113906 w1052887284 -o c.osm.pbf
osmium merge a.osm.pbf b.osm.pbf c.osm.pbf -o nu.osm.pbf
osmium cat -f opl,add_metadata=false nu.osm.pbf -o nu.opl
python3 -I infra/scripts/world_catalog.py borders --opl nu.opl nunavut
```

Checked on 2026-12-06: no member way missing after the merge; every border
lies inside openstreetmap.fr's `nunavut.poly` (`contains`; Qikiqtaaluk with
2 % of its points out at sea beyond it, within the 12 % allowed), and each
of 19 communities (the three seats, Sanikiluaq in Hudson Bay, Grise Fiord
and Alert on Ellesmere Island…) lies in exactly its own region's border
(`test_committed_borders`).

To find the relations for a new entry:
`osmium tags-filter EXTRACT r/admin_level=4 -o a4.osm.pbf`, then
`osmium cat -f opl a4.osm.pbf | grep '^r'` lists their ids with
`ISO3166-2` and `name:en`. A relation whose member ways are partly outside
the extract keeps its closed rings and `borders` reports the rest (Tokyo:
5 outer ways); one with no closed outer ring is an error.

Checked on 2026-11-29 (borders from openstreetmap.fr's `asia/japan`
extract of that day): each border's area matches `osmium export`'s polygon
of the same relation within 0.02 % (Tokyo excepted: osmium drops it for its
missing ways); every part's border lies inside openstreetmap.fr's
`kanto.poly` / `chubu.poly` (`contains`, the fallback's check); and of the
distinct points of the published `japan-kanto` and `japan-chubu` search
indexes (402 114 and 235 081), every one is in at most one part, and the
points in no part of their own region lie in neighbouring prefectures
(the extracts reach past the region's border) except 10 and 13, within
~100 m of a border or out at sea; with Kanto's and Chubu's parts together,
only 2 and 3 points remain, next to a border with Tohoku or Kansai or at
sea. The
Kanto and Chubu polygons used for that check were openstreetmap.fr's, as
geofabrik.de could not be reached from the sandbox; the CI build uses
Geofabrik's.

### Sources and fallback

A catalog region is built from its own Geofabrik extract whenever that can
be downloaded: it is the region exactly, and the pack covers what the
extract covers. Geofabrik sometimes refuses the runners' connections for a
long stretch (run 46229704965: `japan-chugoku` and `brazil-nordeste` failed
with `curl: (7) Failed to connect to download.geofabrik.de port 443` after
all six tries, while other jobs of the same run downloaded fine), so each
region has a second source with the same coverage. `download-osm.sh`, with
`OSM_SOURCE=auto`:

1. **Geofabrik**, the region's own extract, 6 tries with backoff (~10 min).
2. **Its parent extract**, only if a verified copy is already on disk
   (nothing is downloaded; in CI it never is).
3. **openstreetmap.fr**, with the same backoff. The profile lists candidates
   smallest first (`OSMFR_CANDIDATES`, written by `world_catalog.py build`
   from `infra/regions/osmfr-catalog.json`):
   - a same-named sub-region where one is known: Japan's regions
     (`asia/japan/chugoku`), Brazil's (`sudeste` → `south-america/brazil/southeast`,
     `nordeste` → `.../northeast`), Canadian provinces, French regions, England's
     regions (openstreetmap.fr has England's nine regions, Greater London among
     them, but no counties, Scotland or Wales), Russia's federal districts
     (Crimea: openstreetmap.fr's `europe/ukraine/crimea` and `sevastopol`);
   - for a US state, its census region: openstreetmap.fr has no
     `north-america/us/`, its states are under `north-america/us-midwest`,
     `us-northeast`, `us-south` and `us-west` (2.0–4.6 GB each), and only ten
     of them have an extract of their own there (`north-america/us-west/california`,
     then `north-america/us-west`); Alaska and Hawaii are outside the census
     regions' polygons and go to `north-america` (21.4 GB);
   - then **the country extract** of every ISO code of the region (several
     merged for a multi-country extract such as the GCC states), always
     present when every code is in the table's `countries`. Some countries are
     several extracts there (Fiji and Kiribati east and west; Ukraine, whose
     country file cannot be downloaded, its 27 parts; the US its four census
     regions, 13.3 GB). Where openstreetmap.fr has no country extract the
     continent is used, if it is at most ~20 GB: `africa` (9 GB),
     `asia` (18.8 GB: Nepal, Thailand, Vietnam, Pakistan, Iran, Kazakhstan…),
     `central-america` (0.9 GB), `oceania` (1.8 GB: New Zealand),
     `south-america` (4.7 GB: Colombia, Peru, Bolivia, Ecuador, Uruguay),
     `north-america` (21.4 GB, Greenland). The 23 European countries it
     lacks (the Baltic states, most of the Balkans, Greece, Hungary, Romania,
     Iceland, Malta…) are listed under `absent`: Europe is 41 GB, too big to
     fall back to, so those regions have no openstreetmap.fr fallback, and
     `build` does not warn about them. `build` warns about a code in neither
     list.

   The table's paths were checked against openstreetmap.fr's directory
   listings on 2026-12-06 (`infra/regions/osmfr-paths.txt`, every
   `<path>-latest.osm.pbf` under `extracts/`; the tests check every path of the
   table against it). A prefix (`europe/great-britain/` → `europe/united_kingdom/`)
   generates names from the Geofabrik path; `build` keeps only those in the
   list. Refresh the list from the listings when openstreetmap.fr changes;
   never guess a name.

   For each candidate it downloads openstreetmap.fr's polygon
   (`download.openstreetmap.fr/polygons/<path>.poly`, a few KB) and checks
   with `world_catalog.py contains` that it contains the region's catalog
   polygon (the Geofabrik boundary from the index, `polys/<id>.poly`): every
   point along the region's boundary inside, or at most
   `OSMFR_CONTAIN_TOLERANCE_KM` (10 km) outside, since Geofabrik's polygons
   run a few km past the borders they follow; up to
   `OSMFR_CONTAIN_MAX_OUTSIDE_FRACTION` (12 %) of the boundary points may lie
   further out, because a region's polygon can run out over open water (India's
   Eastern Zone reaches 100 km into the Bay of Bengal, 8 % of its boundary), where
   no extract has data to miss. The country-level candidate (the last one,
   `OSMFR_COUNTRY_CANDIDATE`) gets a looser limit,
   `OSMFR_COUNTRY_MAX_OUTSIDE_FRACTION` (60 %): by Geofabrik's tree the region lies
   inside its country, and the Western Zone's polygon has 27 % of its boundary out in
   the Arabian Sea (up to 200 km); the check there only guards against a wrong
   country in `osmfr-catalog.json` (almost nothing of the region inside). A candidate that does not
   contain the region, or that openstreetmap.fr does not have (HTTP 404), is
   skipped for the next larger one; if openstreetmap.fr cannot be reached at
   all, the search stops. Only the chosen extract is downloaded (md5 and age
   checks as for Geofabrik's), after a disk check: it needs twice its size
   (HEAD `Content-Length`) plus `OSM_DISK_RESERVE_BYTES` (5 GB) free.
4. Otherwise the build **fails** with one message naming Geofabrik, the
   parent and the openstreetmap.fr candidates.

`clip-region.sh` then cuts the region out of the fallback extract **along
the region's polygon** (`osmium extract --polygon`, `smart` strategy, data
timestamp kept), not its box, so the pack covers the same area as from
Geofabrik: the same borders, and within them the same data, a day older or
newer. What a polygon check cannot see: where Geofabrik's polygon reaches
past a border (up to the tolerance) into land that openstreetmap.fr's
extract leaves out, that strip, normally a neighbour's land that the
neighbour's own pack has, is missing. The pack's manifest entry records the
source (`"source": {"provider": "openstreetmap.fr", "urls": [...], "clip":
"polygon", "fallback": true}`); its id, file names and URLs stay the same.

`OSM_SOURCE=osmfr` (the workflow's **source** input) goes to step 3 straight
away, for a rerun while Geofabrik refuses the runners; `OSM_SOURCE=geofabrik`
is step 1 only. In `auto` every job prefers Geofabrik: the preference is not
alternated between jobs to spread the load, because a Geofabrik extract is
exactly the region, while the fallback is often a whole country, downloaded
for one region and cut down.

**Size.** The country-level fallback downloads more than the region's own
extract, often much more: a Japanese region falls back to all of Japan,
an Indian zone to all of India (no same-named zones on openstreetmap.fr),
a German state to Germany, a US state to its census region, a country
without an extract there to its continent. From openstreetmap.fr's listing
(2026-12-06, rounded as it shows them): Brazil and India 2 GB, Japan 3 GB,
France 5 GB, Germany and Canada 6 GB, the US census regions 2.0–4.6 GB, the
continents above up to 21.4 GB. Runners have roughly 70 GB free after *Free
disk space*; the disk check needs twice the extract plus 5 GB, so the
largest fallback (north-america, 21.4 GB) fits and Europe (41.4 GB) would
not, which is why it is never a candidate. Extracts over
the 1.5 GB cache cap are not cached. On a machine that can reach
openstreetmap.fr, `world_catalog.py osmfr-check --catalog
infra/data/catalog/catalog.json [ids…]` lists, for each region, every
candidate's size and whether its extract and polygon exist (HEAD requests).
**Verified** (2026-12-06): every path in `osmfr-catalog.json` is in
openstreetmap.fr's directory listings (`osmfr-paths.txt`), and each one's
extract and polygon answered a HEAD request that day. Before that the table
was written from openstreetmap.fr's naming without being checked, and 68 of
its paths did not exist there (Estonia, Nepal and most of the Balkans among
them), so those regions had no working fallback.

### Size and time

Estimates for `catalog:all`; the plan summary of a real run reports the
region count and source size, the build summaries the pack sizes. *Estimate*
marks numbers not measured here.

| | Estimate | Basis |
| --- | --- | --- |
| Regions | **~530**: ~190 whole countries and multi-country extracts, ~340 sub-regions (US ~54, England's counties + Scotland + Wales ~50, China 33, Mexico 32, Germany ~29, France ~27, Spain ~19, Poland 16, Japan 22 (Kanto and Chubu by prefecture), India 13, Canada 13, the Netherlands 12, Russia ~9, Brazil 8, Indonesia 7, Italy 5); ~470 if the openstreetmap.fr splits (`OSMFR_SUBSPLITS`) do not apply | Geofabrik's index structure; *estimate* (±30) |
| Source extracts | **~85 GB** (about one planet file: the extracts tile the world with little overlap) | planet.osm.pbf ~85 GB in 2026; *estimate* |
| Packs, stored | **~80–230 GB** (0.9–2.7 × the extracts) | Amsterdam: 65.7 MB clip → 65.7 MB stored (routing 0.7 × the clip); Delhi NCR: 53 MB → 162 MB (routing 2.6 ×); then −7 to −17 % with the slimmed map (8 regions measured, [Pack size](#the-first-world-catalogue-packs-measured-2026-11-29)). Noord-Holland: 224 MB extract → 200 MB stored; *estimate* |
| Packs, download | **~40–95 GB** (gzip copies of routing and search) | Amsterdam 0.52 ×, Delhi NCR 1.28 × the clip before; −14 to −27 % per region with the slimmed map (measured on 8 published regions, z14 tolerance *estimated*); Noord-Holland 0.48 × (107 MB, measured); *estimate* |
| Pack size per region | **~100–300 MB** to download for most regions | the first builds: Mexico 1454 MB, Brazil's Sudeste 1331, India's Southern Zone 1122, the Netherlands 940, Kanto 602, Guangdong 408, Kenya 347 (measured, files of 2026-11-27). After slimming: Guangdong and Kenya ~297 (*estimate*), a Dutch province ~110 (Noord-Holland measured: 107); the split states and prefectures ~40–250 (*estimate*), except **São Paulo state, ~500** (about half of the Sudeste, *estimate*): openstreetmap.fr has no smaller extract to split it by |
| Release assets | **~140–360 GB** (plain files + `.gz` copies) | GitHub sets no total limit for release assets |
| CI time | **~170–230 runner hours** for the world, **~22–30 hours** wall time at 8 jobs in parallel | ~1.5–2 h per GB of extract on a 4-CPU runner (Planetiler ~15 min/GB, Valhalla ~45–60 min/GB, search index, `gzip -9` ~7 min per GB of tar) plus ~5 min setup per job; *estimate*. Public repositories have free minutes on standard runners (20 concurrent jobs) |
| Biggest jobs | Russia's Central district (~1 GB), Indonesia's Java, Ontario, Czechia (~0.7–0.9 GB each), São Paulo state: ~2–3 h (the Netherlands and the Sudeste are split now; Kanto and Chubu too, though each prefecture's job still downloads its whole region, ~520 MB) | must stay under 350 min, and each file under 2 GiB (routing tars of ~1–1.5 GB expected). Slimming the map adds ~1 min per GB of tiles |
| Daily rotation | ~1/7 of the published regions: ~70 regions, ~25–35 runner hours, ~4 h wall time (8 jobs at a time) | |

First batches to run, in this order (each one tests the next step up):

1. `catalog:asia/china`: 31 provinces plus Hong Kong and Macao from
   openstreetmap.fr (1.8 GB of extracts, the largest Guangdong at 187 MB): the
   owner is testing in Shenzhen, and Hong Kong and Macao test left-hand
   traffic next to right-hand China.
2. `catalog:asia/india`: India's zones, every zone but the North-Eastern by state (the Delhi NCR test region is in
   the Northern zone), left-hand, sparse data.
3. Europe's small countries, one job each:
   `andorra liechtenstein monaco luxembourg malta cyprus slovenia estonia latvia lithuania iceland montenegro albania macedonia kosovo bosnia-herzegovina moldova faroe-islands isle-of-man`
   (ids as the plan summary of `catalog:europe` lists them; a misspelt id
   fails the plan, not a build).
4. `netherlands` (the old id selects its 12 provinces), then `mexico`, `brazil-sudeste`,
   `brazil-nordeste`, `brazil-sul`, `india-southern-zone`, `india-central-zone`,
   `india-northern-zone`, `india-eastern-zone` and `india-western-zone` (their openstreetmap.fr parts, when
   the plan's `build` did not warn that a split was not made).
5. Then whole continents: `catalog:africa`, `catalog:south-america`,
   `catalog:central-america`, `catalog:australia-oceania`, `catalog:europe`,
   `catalog:north-america`, `catalog:asia` (China and India again are cheap
   to skip: list the other ids instead, or rebuild them, they are small).

**Known limits:** the stand-in country polygon is a rectangle around the
region and its states, so roads of a neighbouring country inside a region's
extract (extracts overlap their borders a little) get the region's country
rules; Valhalla's own tile hierarchy could later split a big country's routing
into smaller downloads; world-catalog regions have no transit timetables yet;
a region removed from Geofabrik's index stays in the manifest until it is
dropped (`packs_manifest.py merge --drop <id>`).

## World base

A small world inside the app, so the map is never blank: first start,
offline, Private mode, anywhere outside a downloaded region. Organic Maps
does the same with `World.mwm`, OsmAnd with its mini basemap
([docs/competitor-architecture.md](../docs/competitor-architecture.md)).
Built from Natural Earth (public domain) and OpenStreetMap's simplified
water polygons: no planet download, about a minute of Planetiler.

```bash
./infra/scripts/build-world-base.sh        # → infra/data/world-base/
```

| File | Contents | Measured (this sandbox, November 2026) |
| --- | --- | --- |
| `world.pmtiles` | Vector tiles z0–7, PMTiles v3, OpenMapTiles layers `water`, `water_name`, `waterway`, `landcover` (ice), `landuse` (built-up areas), `transportation` (motorway, trunk, primary), `boundary` (admin levels 2 and 4), `place` (country, state, city, town). The app overzooms the z7 tiles: land, sea and borders stay usable, only coarser | **12.4 MB**, 21,504 tiles, built in 27 s |
| `world-search.json` (`.gz`) | World place index, search-core's format: 241 countries, 4,606 states and provinces, 7,295 cities and towns, 26,643 names (English, local script, former and alternate names) | 1.93 MB, **0.42 MB** gzip |
| `world-borders.json` (`.gz`) | Simplified region outlines (~1 km): the world catalogue's regions, or without the catalogue Natural Earth's countries plus the states of the countries the catalogue splits | Natural Earth fallback: 1,112 regions, 1.81 MB, **1.26 MB** gzip. With the catalogue: measured by the first workflow run |
| `world-base.json` | `name`, `bytes`, `sha256` (and the `gzip` copy) of each file, `built_at`, `version`, `maxzoom`, `download_bytes` | |
| `build-notes.txt` | What the build changed to fit the budget | |

**Budget: 15 MB** to download for the three files (`WORLD_BASE_BUDGET_MB`):
measured 14.1 MB at z0–7. When a build comes out over, `build-world-base.sh`
lowers the max zoom one step at a time (down to `WORLD_MIN_MAXZOOM`, 5) and
says so in `build-notes.txt` and the workflow summary; z0–6 measured 7.9 MB
for the map. To get there at z7, the schema simplifies Natural Earth's
features at 0.2 pixels instead of Planetiler's 0.1 (its 1:10m data is
accurate to about a kilometre, a z7 pixel is 1.2 km) and the coastline at
0.3 pixels, dropping islands under 2 square pixels (−11 % on the map, from
13.9 MB).

How it is built:

- **Map**: a Planetiler custom-map schema, no Java profile:
  [`world-base/world-base.yml`](world-base/world-base.yml), with examples in
  `world-base.spec.yml` that `planetiler verify` runs before every build
  (and the workflow). Same layer and attribute names as the OpenMapTiles
  schema, so the apps' style draws it unchanged. Oceans: Natural Earth
  110m/50m/10m at z0–5, OpenStreetMap's
  [simplified water polygons](https://osmdata.openstreetmap.de/data/water-polygons.html)
  (24 MB, EPSG:3857 shapefile) from z6. Planetiler's custom maps read
  shapefiles, GeoPackage and GeoJSON but not GeoParquet, so the
  `water_polygons.parquet` the region packs cache (`planetiler-inputs-v1`)
  cannot be used here; the simplified polygons are made for these zooms
  anyway. Natural Earth comes from that cache when it is there (the repacked
  `natural_earth_shapefiles.zip`), else the full package is downloaded once.
- **Borders and places** are prepared in Python first
  (`world_base.py prepare` → `political.geojson`), where the rules are
  tested: only lines that **no** country disputes are written to the tiles.
  Natural Earth records how about 30 countries' official maps show each
  border line (`FCLASS_IN` for India, `FCLASS_CN` for China…); a line is kept
  only when it is a plain international (or first-level) boundary on all of
  them, so disputed lines, lines of control and claims are not in the data at
  all (84 of 515 country lines, docs/data-sources.md, "World base"). The
  lines India's map adds (`FCLASS_IN`, land and disputed-area lines: its
  claim lines) go to a separate layer, `boundary_view` with `view=IN`, which
  the app draws only in its India view (docs/data-sources.md, "India's
  borders"). No label for units Natural Earth calls disputed or
  indeterminate; they stay searchable as regions.
- **Search index**: `world_base.py index`, rank by kind and population
  (countries 104–110, states 94, cities 78–108 with a bonus for capitals).
  Each item adds two fields to the pack format: `detail` ("Haryana, India")
  and the ISO country code; search-core reads the first six as before.
- **Borders**: `world_base.py borders`, from the world catalogue
  (`catalog.json` + Geofabrik's `index-v1.json` polygons + `.poly` files) in
  CI; a region with no polygon gets its catalogue box (`"approx": true`).
  Encoded polylines at 10⁻⁴°.

Tests: `python3 -I infra/scripts/test_world_base.py` (a Natural Earth-like
fixture written by the test: the reader, the border rules, places, the index
and its other names, borders from Natural Earth and from the catalogue
fixture, manifest, lock and budget; the schema parses and uses the layers the
app style draws, when PyYAML is installed).

### Publishing and the lock file

[`.github/workflows/world-base.yml`](../.github/workflows/world-base.yml)
(manual, monthly, and on pushes that change its files) builds the files,
reports every size against the budget in the run summary, and publishes:

- `world-base-<version>` (version = build date): the files and
  `world-base.json`, never replaced afterwards;
- `world-base-latest`: the same files, `world-base.json` and
  `world-base.lock`.

The Android build bundles what **`infra/world-base/world-base.lock`** lists
(`url`, `bytes`, `sha256` per file, pointing at the versioned release, so an
old checkout still builds the same APK). It is committed empty until the
workflow has run once. **The one step that fills it**: run the workflow
(Actions → World base → Run workflow, or `gh workflow run world-base.yml`),
then

```bash
gh release download world-base-latest -p world-base.lock -D infra/world-base --clobber
git add infra/world-base/world-base.lock && git commit -m "World base: bundle <version>"
```

Do the same after a monthly build to bundle the new one.

In the Android build, `fetchWorldBase<Variant>` (apps/android/app/build.gradle.kts)
downloads the listed files once into `~/.gradle/caches/orbit-world-base/`
(by SHA-256), checks size and checksum, and adds them to the APK's assets as
`assets/world/` with a `world-base.json` naming them; the map is stored
uncompressed (`noCompress "pmtiles"`) so MapLibre reads it in place. It never
fails the build unless asked: with no lock or an empty one,
`-Porbit.worldBase=skip`, `--offline` before the files are cached, or a
failed download or checksum, the APK has no world base and the app detects
that at run time (`packs/WorldBase.kt`). `-Porbit.worldBase=require` makes
those cases errors (release builds that must bundle it).

**Known limits:** Natural Earth has no forests, parks or minor roads, so the
world base is plainer than a region pack (it fills the gaps, it does not
replace packs); place names are Natural Earth's English or romanised names
(local-script names are in the search index, not on the map); the border file
is not used for routing.

## Dev data: build everything for one region

```bash
REGION=amsterdam ./infra/scripts/build-all.sh
```

Steps (each script can be run on its own; settings are in `scripts/config.sh` and can be overridden with environment variables):

| Script | What it does | Output |
| --- | --- | --- |
| `download-osm.sh` | Downloads the profile's Geofabrik extract, retrying connection errors, timeouts and HTTP 408/429/5xx with exponential backoff and jitter (6 tries over ~10 minutes; other HTTP errors fail at once). If it still cannot be downloaded (`OSM_SOURCE=auto`, the default), a world-catalog profile (`OSM_FALLBACK="parent osmfr"`) uses its parent extract when a verified copy is on disk, else the smallest openstreetmap.fr extract whose polygon contains the region's ([Sources and fallback](#sources-and-fallback)); a hand-written profile falls back to the openstreetmap.fr extracts in `OSMFR_PATHS` and merges them, keeping the newest version of each object and the oldest data timestamp. `OSM_SOURCE=osmfr` skips Geofabrik. The source and the URLs used are recorded next to the link (`.txt`, `.urls`). A download is checked against the published md5 and stored under its host and path (`osm-<host>_<path>`, so `georgia-latest.osm.pbf` of the country and of the US state never mix); with `OSM_MAX_AGE_DAYS` set, an extract verified less than that many days ago is reused. | `data/sources/<id>-source.osm.pbf` (a link) |
| `clip-region.sh` | Clips to `BBOX` (or along `OSM_CLIP_POLY` when the profile has one) with osmium (`smart` strategy, so roads crossing the edge stay whole and boundary relations are completed), keeping the data timestamp. With `CLIP=0` (world-catalog regions) the extract is used as it is, unless `download-osm.sh` fell back to another source: then the region is cut out of it along its polygon (its box only for a parent extract of a profile without one). Records the source for the manifest in `data/osm/<id>.source`. | `data/osm/<id>.osm.pbf` |
| `prepare-admins.sh` | State polygons + a stand-in country polygon for Valhalla's country rules (see above). | `data/osm/<id>-admins.osm.pbf` (~0.1–1 MB) |
| `build-pmtiles.sh` | Planetiler (OpenMapTiles profile), z0–14, limited to the region, without the layers in `MAP_EXCLUDE_LAYERS` (those no app style draws; see [Pack size](#pack-size)). All inputs are downloaded on the host first; the container runs with `--network none`. | `data/tiles/<id>.pmtiles` |
| `download-fonts.sh` | Glyph PBFs (Noto Sans and others) for labels. | `data/fonts/` |
| `build-valhalla.sh` | Valhalla tools from the official image: admins, time zones, tiles, tar extract, then `check-routing.sh`. One tileset over all built regions (`VALHALLA_REGIONS` / `VALHALLA_DIR` narrow it; `package-region.sh` uses that). | `data/valhalla/` |
| `check-routing.sh` | Routing smoke test per region: a route at the centre and from the region's main places in its search index, inside its polygon (`routing_probes.py`), on the expected driving side. Every drive from a main place must route (`ROUTING_CHECK=any`: one is enough); a drive whose end has no road link to its start ("Impossible route between points", a car-free island across a narrow strait) tries its next end, up to three. | — |
| `build-search-index.sh` | Named places, POIs, housing societies (named residential areas, apartment complexes, gated communities: kind `residential`), stations and roads → a compact JSON index for instant search; plus the road-features index (speed cameras, tolls, services, exits, parking, fuel, EV charging, traffic signals, average-speed zones from `type=enforcement` relations). | `data/search/<id>.json`, `data/search/<id>-features.json` |
| `write-regions-manifest.sh` | Lists every built region for the web app's region picker. | `data/tiles/regions.json` |
| `package-region.sh` | Offline region pack + `packs.json` entry, transit timetables and `.gz` download copies included (see above). | `data/packs/` |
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

The ports are published on `127.0.0.1` only, so other machines on the network
cannot use the dev server, its transit relay, Valhalla or the tile server.
Cloud dev environments forward localhost ports, so nothing changes there. To
test from another device on the same network (e.g. a phone loading
`http://<your computer's address>:8080/packs/`), expose them deliberately:
`ORBIT_BIND=0.0.0.0 docker compose -f infra/docker-compose.yml up`.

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

- Planetiler is pinned to release 0.11.1 by tag and digest (`latest` is a moving development snapshot). Its inputs (water polygons, lake centerlines, Natural Earth) are not versioned upstream: the water polygons change about daily, so a build prints and records each file's sha256 (`<file>.sha256`) instead of checking it; set `WATER_POLYGONS_SHA256`, `NATURAL_EARTH_SHA256` or `LAKE_CENTERLINES_SHA256` to require a known copy. Valhalla is pinned to the digest of 3.9.3-abbd278e7, the version `infra/valhalla/graph.lua` was taken from (see [Two-wheeler access](#two-wheeler-access)). Planetiler recently switched its water and lake inputs to Parquet; the URLs in `config.sh` follow that.
- With the openstreetmap.fr fallback of a hand-written profile that merges several extracts, Planetiler logs a handful of "missing node location" warnings for ways that cross extract borders and were edited between the extracts' dates. The affected ways are dropped from the tiles (a few out of ~1 million). The Geofabrik path, and a world-catalog fallback cut from one country extract, don't have this.
- Valhalla logs `NOT NULL constraint failed: admin_access.admin_id … name change for <country>` for every country in its access table that is not in the admin database. That is expected for regional builds.
- Dev tilesets built before the country stand-ins had left-hand traffic in Amsterdam. Rebuild with `build-valhalla.sh` after `prepare-admins.sh`.
