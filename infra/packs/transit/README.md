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

# the same, driven by regions.json (downloads the Transitous feed lists)
python -m orbit_transit region amsterdam -o out/amsterdam-transit.bin -v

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
  400 days; `--start`, `--days`).
- **Trips**: `frequencies.txt` is expanded; non-timepoint times are
  interpolated by `shape_dist_traveled` or straight-line distance; trips with
  the same line, headsign, stops and pick-up/drop-off rules form a pattern,
  split so no trip overtakes another (RAPTOR needs FIFO patterns); trips share
  de-duplicated time profiles.
- **Transfers**: walking transfers between all stops within 300 m
  (`--transfer-radius`), all platforms of one station (up to 1 km), GTFS
  `transfers.txt` minimum times (types 0–2) and forbidden pairs (type 3).
- **Accessibility**: `wheelchair_boarding` per stop (platforms inherit their
  station's value) and `wheelchair_accessible` per trip (optional `TACC`
  section, left out when no trip has the field). The router's step-free mode
  avoids both stops and trips marked 2; unknown counts as usable.
- **Attribution**: publisher and licence per feed go into the pack's metadata;
  apps must show `attribution`.

`regions.json` maps region ids to Transitous feed files; each id also needs
its profile `infra/regions/<id>.env` (`REGION_NAME`, `BBOX`). Amsterdam and
Delhi NCR have one here; the Tokyo, Nairobi, São Paulo and Mexico City
profiles come with the region pack pipeline, and until they are present
`region <id>` stops with exit status 2 ("missing region profile").

Coverage is whatever the open feed lists hold: Amsterdam is dense; Delhi NCR
has no open Metro or DTC feed in the list yet (contributing them upstream is
roadmap work). When no feed has scheduled service inside a region's BBOX the
builder writes **no pack** and exits with status 3, so the region simply has
no transit pack and the app says transit is not available offline there.

Exit status of `build` and `region`: 0 pack written (feeds that failed are
counted in the summary line), 2 usage or configuration error, 3 no scheduled
service in the region (all feeds loaded), 4 no pack because feeds or feed
lists could not be loaded.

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
