# Roadmap

Orbit is the first app of a planned suite of open-source apps (working name
"Nucleus"). The goal: navigation UX on the level of the best commercial apps,
built only on open data and open-source software, starting with Delhi NCR.

## Milestone 1 — web navigation prototype (this PR)

- Data pipeline: OSM extract → Delhi NCR clip → Planetiler PMTiles + Valhalla tiles, served by Docker Compose.
- Web navigation screen (MapLibre GL JS): heading-up dark map, car puck with
  north-locked compass ring, turn card with OSM lane guidance, speed bubble,
  vertical trip bar, ETA bar, flyover/road-below toggle (stub), simulated drive
  on real Valhalla routes with a bundled fallback.
- Battery discipline: see [battery.md](battery.md).

## Milestone 2 — mobile app (Ferrostar + MapLibre Native)

- Android first (largest share in India), iOS right after. Kotlin/Compose and
  SwiftUI shells around **Ferrostar** (Rust core: route following, off-route
  detection, step advance) and **MapLibre Native**.
- Valhalla stays the router. Orbit already requests routes in the OSRM-compatible
  format with banner + voice instructions, which is what Ferrostar's Valhalla
  adapter consumes, so the web and mobile route models stay the same.
- Real GPS with map matching. The **upper/lower road toggle** becomes real: it
  re-matches to the parallel edge (flyover vs. service road), which GPS alone
  can't tell apart.
- Voice guidance from Valhalla's `voiceInstructions` through the platform TTS
  (English + Hindi). Later: Indic voices from open TTS models.
- Screen-off mode: an ongoing navigation notification plus voice, with no map rendering.
- Adaptive GPS rate, thermal-aware frame cap, offline region download (PMTiles + Valhalla tar).
- Search: milestone 1 ships instant suggestions from Orbit's own OSM-derived
  index (`infra/scripts/build-search-index.sh`). Next: **Photon** (OSM-based,
  Apache-2.0) for full geocoding and addresses, Overture Maps places to fill OSM
  gaps. No Google/proprietary search: its terms forbid use with non-Google maps.
- **Two-wheeler mode** (most trips in Indian cities): Valhalla's
  `motor_scooter` costing, a scooter puck, lane-splitting-aware ETAs.
- **3D vehicle puck** from a CC0 model (car for driving, scooter for two-wheelers);
  the arrow stays for walking. The web prototype has the MapLibre custom-layer
  plumbing (`apps/web/src/map/car3d.ts`) behind `?car=1`.
- Real satellite status from Android `GnssStatus` into the existing panel
  (NavIC first).
- Position and heading quality, the parts that make a moving map feel steady
  (techniques studied in the open-source Waypoint app — ideas only, its code is
  GPL and is not reused):
  - a heading arbiter: GPS course above ~2.5 m/s (with hysteresis down to
    1.5 m/s), else the route tangent, else the compass; show "—" when no source
    is reliable;
  - a stationary deadband (hold the puck within ~4–9 m while slower than
    ~0.8 m/s; leave it only after two consistent fixes);
  - snap to the route match, then to the rendered road centre-line (small,
    capped corrections); trim the route line exactly at the car;
  - interpolate the puck from its *rendered* position over the measured fix
    interval, never extrapolate; one camera owner, never camera animations per
    GPS fix;
  - turn-aware zoom framed from the camera geometry so the next maneuver sits
    just below the turn card.
- Offline place search over our own PMTiles POI layer (byte-range reads with the
  `pmtiles` library), alongside the JSON index.
- Measured battery numbers per release (see battery.md).

## Milestone 3 — transit: Delhi Metro and Noida Aqua Line

- **Delhi Metro** (DMRC) and DTC buses: GTFS static (and GTFS-realtime for
  buses) from Delhi's Open Transit Data platform. The license terms still need checking.
- **Noida Aqua Line** (NMRC): no official GTFS known yet. Build it from OSM
  `public_transport` relations plus published timetables, and publish the
  result as open data.
- Transit routing: evaluate MOTIS and OpenTripPlanner 2 against Valhalla's
  multimodal mode. Show walk + metro + last-mile auto or e-rickshaw options.
- Station-level UX: platform, exit gate numbers, interchange walking times.

## Milestone 4 — voice and community traffic

- Richer voice: lane-level prompts ("keep in the two right lanes"), Hindi and
  Hinglish phrasing, and audio ducking.
- **Anonymous speed data for traffic.** Opt-in, privacy by design:
  - map-match on the device and upload only per-edge speeds, never raw traces;
  - drop the first and last ~300 m of every trip; no persistent device IDs; rotating tokens;
  - aggregate server-side per edge and 15-minute bucket, and publish only when at least *k* drivers contributed;
  - feed Valhalla's live and predicted traffic (`traffic.tar`, `valhalla_add_predicted_traffic`);
  - publish the aggregated speeds as open data.
- Replace the placeholder route colors (road speed) with real congestion.
- Traffic-light countdowns stay out of scope until an open signal-timing source exists.
- Atom (external assistant) integration: later milestone.

## Milestone 5 — more cities

- Generalize the pipeline from one bounding box to a list of regions; nightly
  rebuilds in CI or the cloud; diff-based updates (OSM replication).
- **India-wide borders per Survey of India.** Before any view can show
  international boundaries, strip OSM `admin_level=2` lines from the tiles and
  use a dedicated boundary layer that matches the official depiction (see
  [data-sources.md](data-sources.md#indias-borders)).
- Next cities: Mumbai, Bengaluru, Hyderabad, Chennai, Kolkata, then outside India.
- Satellite (Sentinel-2) and terrain (Copernicus DEM) layers. Check the imagery
  licenses first (see data-sources.md).
- Indic script rendering on the map: MapLibre needs complex text shaping for
  Devanagari and other Indic scripts. Track upstream work, or render label
  glyphs server-side as an interim.
- Help improve OSM itself: Delhi NCR has `turn:lanes` on only a handful of ways
  (8 in the milestone-1 extract), so lane guidance is rare. Mapathons and
  imagery-assisted lane tagging help everyone.
