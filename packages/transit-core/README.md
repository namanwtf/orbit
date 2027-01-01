# transit-core

Offline public transport for Orbit: reads a **transit pack** (format "ORTP" v1,
built from open GTFS by [`infra/packs/transit`](../../infra/packs/transit/README.md))
and plans journeys **on the device** with RAPTOR — walking to and from
coordinates, walking transfers, the Pareto set over arrival time and number of
changes. No network, no Android dependency, nothing but the Kotlin standard
library; bytecode targets Java 17.

```kotlin
val pack = TransitPack.open(File(packsDir, "amsterdam-transit.bin"))   // decode once, off the main thread
val router = TransitRouter(pack)                                          // one per pack, reuse it

val options = router.plan(
    from = LatLon(52.3791, 4.9003),
    to = LatLon(52.3389, 4.8730),
    departEpochSec = Instant.now().epochSecond,
    options = RouterOptions(stepFree = false, maxTransfers = 4),
)
for (it in options) {
    println("${it.durationSec / 60} min, ${it.transfers} changes")
    for (leg in it.legs) when (leg) {
        is WalkLeg -> println("  walk ${leg.distanceMeters} m (${leg.kind})")
        is RideLeg -> println("  ${leg.mode} ${leg.lineName} to ${leg.headsign}: ${leg.from.name} -> ${leg.to.name}, ${leg.intermediateStops.size} stops between")
    }
}
router.departures(stop = pack.nearbyStops(lat, lon, 200.0).first().first, fromEpochSec = now)  // station board
pack.attribution                                                                              // must be shown
```

## How it plugs into the apps

- **Android** (milestone 2/3): `includeBuild("../../packages/transit-core")` in
  the app's `settings.gradle.kts` and `implementation("org.orbitmaps:transit-core")`;
  Gradle substitutes the included build. Decode the pack on `Dispatchers.IO`
  when the region is opened, keep the `TransitRouter`, run `plan()` on a
  background dispatcher. The result model is the same shape the web prototype
  shows from MOTIS (`apps/web/src/transit/motis.ts`): walk/ride legs with line
  name, colours, headsign, stops and times; the transit UI renders either.
- **Packs**: one `<region>-transit.bin` per region, next to the map, search,
  features and routing files. Proposed `packs.json` entry (the contract is
  owned by the packs CI): `"transit": {"name": "amsterdam-transit.bin",
  "bytes": N, "sha256": "..."}`, produced by `python -m orbit_transit region <id>`.
  A pack is self-describing (region, service window, feeds, licences), so the
  app can show "timetables valid until 31 Dec" and coverage honestly.
- **Walking geometry**: by default walking times are straight line ×
  `walkDetourFactor` at `walkSpeedMps`. Pass a `WalkGraph` to `TransitRouter`
  (the region pack's pedestrian/foot network, built by the app — transit-core
  fetches nothing) and access, egress and transfer walks are routed over it
  instead: real on-graph distances, and step-free paths when a query sets
  `stepFree` (a change or first/last mile that can only be made by steps is then
  treated as unreachable). A stop the graph does not cover keeps the
  straight-line estimate. `WalkLeg.stepFree` reports true when a leg was
  verified step-free on the graph. The app may still replace the geometry of
  any walk leg with a route from the on-device street router.
- **Live times are optional.** When the user turns live transit on, the app can
  ask a MOTIS server (self-hosted, or Transitous within its usage policy) for
  the same trip (`/api/v5/plan`) or for delays, and overlay them. Ids line up:
  pack ids are `<feed>:<gtfs id>` and, for packs built from a Transitous feed
  list, `<feed>` is the Transitous tag (`nl-OpenOV`), which MOTIS writes as
  `nl-OpenOV_<gtfs id>`; MOTIS trip ids are `<service date>_<HH:MM>_<tag>_<trip id>`.
  Offline routing never needs the network, and nothing is sent unless the user
  opts in.
- **iOS** (later): the format is small enough to read from Swift directly, or
  this module can move to Kotlin Multiplatform; nothing here is JVM-specific
  beyond `java.time` and `java.util.zip`.

## Algorithm

**RAPTOR** (Delling, Pajor, Werneck: *Round-Based Public Transit Routing*, 2012).

1. **Access/egress**: stops within `maxAccessWalkMeters` of the origin and
   destination (grid index, nearest `maxAccessStops`), walking time
   `ceil(metres × detour / speed)`.
2. **Round k** (k = 1..maxTransfers+1) scans each pattern that serves a stop
   improved in round k−1, from the earliest such stop. Along the pattern it
   keeps the earliest catchable trip: at each stop it alights (if drop-off is
   allowed) and records the arrival if it beats every earlier round at that
   stop (*local pruning*) and the best destination arrival so far (*target
   pruning*); then it checks whether an earlier trip can be caught there (if
   pick-up is allowed), by binary search over the FIFO-ordered trips plus a
   forward scan for a running service.
3. **Footpaths** after each round, from stops reached by a vehicle: same-stop
   change (`max(GTFS min change, transferSlackSec)`) and walking transfers
   (`max(GTFS min_transfer_time, walk) + transferSlackSec`).
4. **Pareto set**: labels are kept per round, so round k yields the best
   journey with k rides; it is kept only if it arrives strictly earlier than
   every journey with fewer rides. Journeys are reconstructed from the labels.
5. **Leave later**: each ride but the last moves to the latest trip of its
   pattern that still makes the next connection, so waiting happens at home,
   not on a platform.
6. **More departures**: the search is repeated from just after the previous
   option's departure (`itineraries`, default 3) — a simple range query.
   Options that leave earlier, arrive later and change at least as often as
   another are dropped; a walk-only option is added when the trip is short
   (`maxDirectWalkMeters`), and transit options slower than walking are dropped.
7. **Service days**: query times are seconds from the start of service day D
   (local noon − 12 h, as GTFS defines it, so DST days are right). Trips of
   D−1 (e.g. `25:10:00`) and D+1 are seen through per-day shifts.
8. **Filters**: `modes` (e.g. no ferries), `stepFree` (never board or alight
   where the stop's `wheelchair_boarding` is 2, and never ride a trip whose
   `wheelchair_accessible` is 2; unknown counts as usable),
   `maxTripDurationSec`. `RideLeg` and `Departure` carry the trip's
   `wheelchairAccessible` value for the UI.

Correctness check: `RaptorReferenceTest` compares RAPTOR with a plain
Connection Scan over the same model on every stop pair of the fixture
(~53,000 queries: weekdays, weekends, a holiday, a calendar-date-only day,
across midnight) and replays every returned journey against the timetable. It
also runs on any real pack with `-PcheckPack=`; it agreed on 7,152 random
queries on the Cairns (Australia) and New York subway sample feeds.

## Pack format: ORTP v1

All integers little-endian. Container:

| offset | type | field |
| --- | --- | --- |
| 0 | 4 bytes | magic `ORTP` |
| 4 | u16 | major version = 1 (readers reject others) |
| 6 | u16 | minor version = 3 (additive changes; 1 added `TACC`, 2 added `ENTR`, 3 added `ENTA`) |
| 8 | u32 | section count N |
| 12 | N × 24 bytes | directory: tag (4 ASCII), u32 offset, u32 stored length, u32 raw length, u32 CRC-32 of raw bytes, u8 codec (0 stored, 1 zlib/RFC 1950), 3 reserved |

Readers skip unknown sections. Section payloads are streams of **varints**:
`u` = unsigned LEB128, `z` = zigzag LEB128 (signed), `s` = `u` index into the
string table (0 is always the empty string). Times are seconds; coordinates
are integer microdegrees.

| tag | content |
| --- | --- |
| `META` | `u` count, then (key, value) pairs of UTF-8 strings (`u` length + bytes): `format`=`orbit-transit`, `region`, `name`, `built` (ISO 8601 UTC), `timezone` (IANA, the region's; every time in the pack is in it, and service days start at its local noon minus 12 h; required: readers refuse a pack without a valid one), `start_date`, `end_date`, `bbox` (`w,s,e,n`), `feeds`, per feed `feed.<i>.id/publisher/license/attribution/version[/url][/timezone]` (`timezone`: the feed's own zone, only when its times were converted), `attribution` (to display) |
| `STRS` | `u` count, then strings (`u` byte length + UTF-8), most used first |
| `CAL ` | `u` base day (days since 1970-01-01), `u` day count D, `u` service count S, then S bitsets of ⌈D/8⌉ bytes; bit `d & 7` of byte `d >> 3` set = runs on base + d. Identical calendars are merged |
| `AGCY` | `u` count; per agency `s` name, `s` url, `s` timezone (the pack's `timezone`, since the builder converts every feed to it), `s` id |
| `STOP` | `u` count; per stop `z` Δlat, `z` Δlon (from the previous stop), `s` name, `s` id, `s` platform code, `s` station name, `s` station id, `u` wheelchair (0 unknown, 1 yes, 2 no), `u` minimum change time at this stop (the largest same-stop `transfers.txt` rule, for every change there; 259200 or more: no changing vehicles here, GTFS type 3). Stops are in Z-order, so neighbours are close in the file |
| `ROUT` | `u` count; per line `s` short name, `s` long name, `u` GTFS route_type (basic or extended), `u` colour + 1 (0 = none), `u` text colour + 1, `u` agency index, `s` id |
| `PATT` | `u` count; per pattern: `u` route, `s` headsign, `u` stop count K, `u` first stop then K−1 × `z` Δstop, `u8` has-flags then K `u8` flags if 1 (bit 0 no pick-up, bit 1 no drop-off); `u` profile count P, per profile `u` dwell₀ then K−1 × (`u` travelᵢ, `u` dwellᵢ); `u` trip count T, per trip (ordered by first arrival, FIFO at every stop) `u` Δstart (first arrival, from the previous trip), `u` profile, `u` service, `s` GTFS trip id (0 if omitted) |
| `XFER` | for each stop in order: `u` count, then per footpath (targets ascending) target as `z` (target − stop) for the first and `u` (target − previous target) after, `u` metres (straight line), `u` minimum seconds (0 = walking time only) |
| `TACC` | optional (minor 1): `u` trip count T (must equal the PATT total), then T `u8` GTFS `wheelchair_accessible` values (0 unknown, 1 yes, 2 no) in PATT trip order. Written only when some trip has the field; readers treat a missing section as all unknown |
| `ENTR` | optional (minor 2): `u` count; per station entrance or exit (GTFS `stops.txt` `location_type` 2) of a station that has a platform in the pack: `z` Δlat, `z` Δlon (from the previous entrance), `s` name, `s` station id (the `STOP` station id of its platforms). Written only when the feeds have some; readers treat a missing section as no entrances |
| `ENTA` | optional (minor 3): `u` count (must equal the ENTR total), then count `u8` GTFS `wheelchair_boarding` values (0 unknown, 1 yes, 2 no) for the entrances in ENTR order. Written only when some entrance has the field; readers treat a missing section as all unknown |

A trip's arrival at position i is `start + Σ(dwell₀..dwellᵢ₋₁) + Σ(travel₁..travelᵢ)`,
its departure that plus `dwellᵢ`; the reader expands profiles once into absolute
offsets, so lookups are O(1). Patterns never let one trip overtake another
(the builder splits them), which RAPTOR's trip search relies on.

## Performance

Targets (from [docs/strategy.md](../../docs/strategy.md): city pack ≤ 50 MB,
battery budget, no network while offline):

| | target | measured |
| --- | --- | --- |
| Pack size, large city (~5 M stop times) | ≤ 5 MB | 1.9 MB synthetic (4.7 M stop times, 30 % of trips with jittered times); real feeds vary more |
| Load (decode) | ≤ 300 ms on a mid-range phone | 3–4 ms (small real feeds), 35–80 ms (1.5 M stop times), 90 ms (4.7 M) on the JVM |
| `plan()` (3 departures) p95 | ≤ 100 ms on a mid-range phone | 1 ms (Cairns, NYC subway samples), 7–10 ms (1.5 M stop times), 41 ms (4.7 M) on the JVM |
| Heap | ≤ 30 MB for a large city | 8 MB (1.5 M stop times), 19 MB (4.7 M) |
| Network, background work | none | none: one-shot CPU work per query, no threads, no timers |

Measured on a shared 2.1 GHz Xeon (JDK 21) with `BenchmarkTest`, random
stop-to-stop queries at weekday daytimes; expect a mid-range phone to be
3–5× slower. Reproduce with:

```sh
python -m orbit_transit.synth /tmp/synth && python -m orbit_transit build -o /tmp/synth.bin /tmp/synth
./gradlew test --tests '*BenchmarkTest*' -PbenchPack=/tmp/synth.bin
```

Most heap is the expanded time profiles; storing them as 16-bit deltas is the
next step if real packs need it. Queries reuse their working arrays.

## Not in v1 (yet)

- Arrive-by queries (reverse RAPTOR) and a full range-RAPTOR profile.
- Footpaths are not transitively closed (a 300 m radius makes this rare).
  Without a `WalkGraph` they are straight lines; the app refines walking with
  the street router either way.
- Trip shapes (legs are drawn stop to stop until a `SHAP` section exists),
  fares, block-based stay-seated transfers, trip-specific transfer rules.
- `frequencies.txt` with `exact_times=0` is expanded like exact times (the
  pack has no "every N min" trips).
- One time zone per pack (the region's; the builder converts feeds in
  other zones); regions crossing the antimeridian.

## Development

```sh
./gradlew test                      # unit tests against src/test/resources/fixture-transit.bin
./gradlew test -PcheckPack=x.bin    # RAPTOR vs connection scan on a real pack
./gradlew test -PbenchPack=x.bin    # timings
```

The fixture pack (3 KB) is built from `infra/packs/transit/fixtures/gtfs-mini`;
the Python tests fail if it is stale. CI: `.github/workflows/transit.yml`.
