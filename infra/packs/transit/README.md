# Transit pack builder

Turns open GTFS feeds into an Orbit **transit pack** (`<region>-transit.bin`,
format "ORTP" v1): stops, lines, trips grouped into patterns, service days and
walking transfers — everything the on-device router in
[`packages/transit-core`](../../../packages/transit-core/README.md) needs, and
nothing it does not. The format, the routing algorithm and the performance
targets are documented there.

Python 3.11+, standard library only. No network access unless a source is a URL.

```sh
cd infra/packs/transit

# one or more GTFS feeds: .zip files, unpacked directories or http(s) URLs
python -m orbit_transit build -o out/fixture-transit.bin fixtures/gtfs-mini

# a region: id, name and BBOX come from infra/regions/<id>.env; feeds from a
# Transitous region file (https://github.com/public-transport/transitous, feeds/<file>.json)
python -m orbit_transit build -o out/amsterdam-transit.bin \
    --region-env ../../regions/amsterdam.env --feed-list nl.json

# the same, driven by regions.json (the region's feeds and/or Transitous feed lists),
# limited to four weeks of service and a size budget, as region packs are built
python -m orbit_transit region amsterdam -o out/amsterdam-transit.bin -v \
    --start yesterday --days 28 --max-bytes 16000000

# a region from local GTFS instead of its configured feeds (offline tests);
# --gtfs-license is its licence (a published pack needs one)
python -m orbit_transit region nairobi -o out/nairobi-transit.bin --gtfs fixtures/gtfs-mini --gtfs-license CC0-1.0

python -m orbit_transit info out/amsterdam-transit.bin   # metadata and counts
python -m orbit_transit feeds nl.json                     # static GTFS URLs in a feed list
python -m unittest                                        # tests (no network)
```

What the builder does:

- **Feeds**: several feeds merge into one pack; ids are namespaced
  `<feed>:<gtfs id>`. From a Transitous feed list the feed tag is
  `<file>-<source name>` (for example `nl-OpenOV`), the tag MOTIS uses, so
  live data can be matched later. `http` sources are used as is,
  `mobility-database` ids resolve to the catalogue's `latest.zip` (or a local
  `--mdb-catalog` CSV), `transitland-atlas` ids need `--atlas-dir` (a checkout
  of transitland-atlas); realtime and disabled sources are skipped.
- **Region clip**: `--bbox` / `BBOX` keeps stops inside the box; trips keep
  their in-box stops (two-pass read, so national feeds fit in memory).
- **Service days**: `calendar.txt` + `calendar_dates.txt` compiled to one
  bitset per distinct calendar over the pack window (default: from yesterday,
  400 days; `--start YYYY-MM-DD|today|yesterday`, `--days`). Trips with no
  service day in the window are skipped before their stop times are read, so
  a short window keeps national feeds cheap to process.
- **Size budget**: with `--max-bytes`, a pack over budget is rebuilt (from the
  feeds already loaded) with half the window, down to 7 days, then without
  GTFS trip ids; if it still does not fit, no pack is written (exit 5).
- **Bad rows**: a trip with an unreadable `stop_times.txt` time is left out
  with a warning (`trips_with_bad_times`), as is a `frequencies.txt` row that
  cannot be read, has a headway under 60 s or an invalid `exact_times`; the
  rest of the feed is kept. One frequencies row expands to at most 1440 runs.
- **Trips**: `frequencies.txt` is expanded; non-timepoint times are
  interpolated by `shape_dist_traveled` or straight-line distance; trips with
  the same line, headsign, stops and pick-up/drop-off rules form a pattern,
  split so no trip overtakes another (RAPTOR needs FIFO patterns); trips share
  de-duplicated time profiles.
- **Transfers**: walking transfers between all stops within 300 m
  (`--transfer-radius`), all platforms of one station (up to 1 km), GTFS
  `transfers.txt` minimum times (types 0–2) and forbidden pairs (type 3). A
  stop's minimum change time is the largest same-stop rule it has, for every
  change there; a same-stop type 3 rule forbids changing vehicles at it.
- **Entrances**: station entrances and exits (`stops.txt` `location_type`
  2) of stations with a platform in the pack go into the optional `ENTR`
  section (position, name, station id), so the app can say which one to
  use; their `wheelchair_boarding` (step-free exits) goes into the optional
  `ENTA` section alongside it. Feeds without them add nothing; older apps
  ignore the sections.
- **Accessibility**: `wheelchair_boarding` per stop (platforms inherit their
  station's value), per trip `wheelchair_accessible` (optional `TACC` section)
  and per entrance (optional `ENTA` section); each left out when no row has the
  field. The router's step-free mode avoids stops and trips marked 2 (unknown
  counts as usable) and, given the foot graph, step-free walking paths.
- **Attribution**: publisher and licence per feed go into the pack's metadata;
  apps must show `attribution`.
- **Licences**: only feeds with an open licence go in, the list in
  `orbit_transit/feeds.py` (`OPEN_LICENSES`, SPDX id -> licence text URL:
  CC0, PDDL, CC BY / BY-SA, ODC-By, ODbL, MIT, OGL UK and Canada, DL-DE,
  Etalab, NLOD). The licence is read as an SPDX id or a licence URL;
  a feed whose licence is empty, unknown or NC/ND is left out with a log line
  (`feed <tag>: left out: ...`). Local GTFS (`--gtfs`) without `--license` /
  `--gtfs-license` is kept with a warning, for tests.
- **Time zones**: all times in the pack are in one zone, its `timezone`: the
  region's `TIMEZONE` (`--timezone` for `build`; without one, the first
  agency's). Every feed whose agencies are in another zone is converted per
  service day with `zoneinfo`, so daylight-saving changes and times past
  24:00 come out right; a trip that starts before the pack zone's midnight
  moves to the previous service day. Converted feeds are listed in the
  metadata (`feed.<i>.timezone`, their own zone), and `AGCY` carries the
  pack zone for every agency. A feed with an unknown agency zone is left out
  with a log line.

`regions.json` says where each region's GTFS comes from; each id also needs
its profile `infra/regions/<id>.env` (`REGION_NAME`, `BBOX`, `TIMEZONE`):

- `"feeds"`: direct downloads, `{"name", "tag", "urls": [mirror, …],
  "license", "license_url", "attribution"}`. Mirrors are tried in order; `tag`
  is the feed id prefix in the pack (use the Transitous/MOTIS tag, e.g.
  `nl-OpenOV`, so live data can be matched later).
- `"transitous"`: Transitous feed files (`feeds/<file>.json`), downloaded
  from GitHub (or `--feeds-dir`, a local checkout).
- `"feed_licenses"` (optional): licences checked by hand for feeds whose
  list gives none, `{"<feed tag>": {"license": "<SPDX id>", "license_url":
  "<where the publisher states it>"}}`. `license_url` is required; never add
  a licence without such a source.
- `"exclude_feeds"` (optional): `{"<feed tag>": "<why>"}`, feeds left out
  whatever licence their list gives them (Tokyo: `jp-tokyo-rail`, whose MIT
  label covers the generator software, not the ODPT timetables it carries).
  A `"feeds"` entry whose `tag` is that of a list feed replaces the list's
  entry (Tokyo's `jp-Toei-Train` and `jp-Toei-Bus`).

Amsterdam uses the Dutch national GTFS from OpenOV (`gtfs.ovapi.nl`, CC0-1.0,
every Dutch operator; the same feed Transitous lists in `nl.json`); Tokyo
uses Toei's own feeds from the ODPT catalogue (CC BY 4.0: Toei Subway, the
Arakawa tram, the Nippori-Toneri Liner and Toei Bus) next to the Transitous
`jp` file, of which no other feed has an open licence; the other regions use
their country's Transitous file. `region <id>` exits with status
2 when the id is not in `regions.json`, has no profile or its profile has no
valid `TIMEZONE`; `--require-all-feeds` makes any feed or feed list that
cannot be loaded fail the build (exit 4, no pack; `package-region.sh` sets it
for a region published with transit); `--gtfs PATH`
(repeatable) replaces the configured feeds with local GTFS and works for any
profiled region. `infra/scripts/package-region.sh` runs `region` for every
region pack (see `infra/README.md`).

Coverage is whatever the open feed lists hold: Amsterdam is dense; Delhi NCR
has no open Metro or DTC feed in the list yet (contributing them upstream is
roadmap work). When no feed with an open licence has scheduled service inside
a region's BBOX (or every feed was left out for its licence) the builder
writes **no pack** and exits with status 3, so the region simply has
no transit pack and the app says transit is not available offline there.

Exit status of `build` and `region`: 0 pack written (feeds that failed are
counted in the summary line), 2 usage or configuration error (an unknown
`--timezone` too), 3 no scheduled service in the region from feeds with an
open licence (all feeds loaded), 4 no pack because feeds or feed lists could
not be loaded (with `--require-all-feeds`: any one of them), 5 no pack because it is over `--max-bytes` even
for one week without trip ids.

`python -m orbit_transit.synth DIR` writes a synthetic city (1,600 stops,
~1.5 million stop times, a ~750 KiB pack) for benchmarks;
`.github/workflows/transit.yml` runs the tests and, on manual dispatch with a
region, builds that region's pack from the live feed lists and checks the
router on it. A region without service (status 3) ends that job green with a
notice and skips the router check; any other failure fails it.

The Kotlin tests read `packages/transit-core/src/test/resources/fixture-transit.bin`,
built from `fixtures/gtfs-mini`; `tests/test_builder.py` fails if it is stale.
Rebuild it with:

```sh
python -m orbit_transit build -o ../../../packages/transit-core/src/test/resources/fixture-transit.bin \
    --region fixture --name "Fixture City" --built-at 2026-01-01T00:00:00Z --strict fixtures/gtfs-mini
```
