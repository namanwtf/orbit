# Competitor UX research — premium ideas for Orbit

What Amap, Google Maps, Organic Maps/CoMaps, OsmAnd, Waze and Petal do well, and how
Orbit can match or beat it on a MapLibre + Compose base. **Ideas and techniques only** —
no GPL code (OsmAnd/Waypoint), no proprietary code or artwork (Amap/Google), all Orbit
visuals original. Pairs with `ROADMAP.md`; complements `competitor-architecture.md`
(engine/offline) and `amap-ux-study.md` (Amap specifics).

## Route line on a vector map
Google/Amap use a stacked line: **casing (dark, widest, bottom) → fill (route hue) →
gloss (thin white highlight)**, width driven by a zoom ramp, rounded caps/joins, and the
driven portion de-emphasised. Mapbox's nav SDK confirms the 3-layer construction (read for
technique, copy nothing).
- MapLibre plan (`map/OrbitStyle.kt`, `map/RouteExtras.kt`, `nav/RouteInfo.kt`): one GeoJSON
  source with `lineMetrics=true`; `route-casing` (dark desaturated navy, ~1.5× fill), then
  `route-fill` using `line-gradient` over `line-progress` so the driven part is grey and the
  road ahead is the route colour in a single layer, then a **static** `route-gloss` (white
  ~18–25%, ~0.4× width) — static for battery.
- Width ramp e.g. `interpolate(exponential 1.5, zoom, 10→3, 14→6, 17→10, 20→16)`.
- Palette: desaturated, not neon — a calm cobalt fill, alternatives ~55% opacity and thinner
  with `line-offset` so they don't z-fight. Traffic ramp muted (free→slow→jam→severe), and
  stay honest that today's colouring is *expected* speed, not live traffic.
- Arrows: a `symbol` layer, `symbol-placement:line`, map-aligned, SDF arrow tinted to read on
  the fill, **`symbol-spacing` scaled by zoom** so it never crowds; arrows sit on the carriageway.

## Follow camera & gestures
Premium feel = tilted view, **zoom by speed** (fast → out, slow/urban → in), the puck **low in
the frame** (bottom third) so you see ahead, and the camera **frames the next maneuver**.
Pinch-zoom and tilt keep follow; only a deliberate pan exits, and a **Recenter** button appears.
- Classify the gesture by camera-centre delta (barely moved = zoom/tilt, keep follow; moved past
  a threshold = pan, exit). Add a user zoom offset that rides on top of the speed zoom so the
  user's zoom sticks. Use camera `padding` (HUD/sheet insets) to bottom-weight the puck. Ease a
  short zoom-in as a maneuver approaches. Add the Recenter FAB (missing today).

## The driving puck / car
Three things make a puck look cheap: jitter, no shadow, and resizing/disappearing. Orbit hits
all three today (the car is a `following`-gated Compose overlay, small and plain).
- Best durable fix: render the puck as a **MapLibre map layer** (map-aligned icon) so it tilts
  with the camera, keeps map scale, and is immune to the gesture/overlay race — this removes the
  blue-arrow fallback and the "car turns to arrow on zoom" bug class entirely.
- Look: larger, single light direction matching the map, a **soft contact-shadow ellipse**, a
  stylised iso-3D sedan sprite (not a real 3D mesh — same look, far cheaper/portable). Smooth
  heading with easing + a dead-zone so it doesn't twitch at rest or on noisy GPS.

## Offline-first resilience & "download this region?"
OsmAnd/Organic Maps/Guru never show a blank map: a world base ships in the APK, packs draw on
top, and an uncovered area shows **"Download <region> — NN MB"** with free-space check, a
remembered mobile-data choice, resumable download + cancel, and "Update all".
- Keep `world.pmtiles` as the **bottom source under both online and region sources**, so a failed
  OpenFreeMap never yields white — detail drops, the map never vanishes.
- Degrade on tile **failure/slowness**, not only on "no pack".
- Key the download prompt off a **border-polygon lookup** (resolves *everywhere*), not the
  catalogue graph (which misses hand-made regions like Delhi NCR — why no prompt appeared in Noida).
- Prompt affordances: region name + exact MB + "needed for routing here", free-space margin,
  per-network mobile-data memory, resumable; an ambient non-modal "You're here — no offline map"
  chip rather than a blocking dialog.

## Settings information architecture
Sweet spot: **grouped sections, one level deep, searchable** (Organic Maps stays flat and human;
OsmAnd's profile depth is the cautionary trap). Groups: Map · Navigation · Voice & sound ·
Offline maps · Privacy · Updates · About. Add a search field and "Reset to defaults"; keep each
section short with captions on controls. No profiles yet.

## GPS / satellites UI — demote it
A prominent sky-plot reads as a dev tool and is the single thing that most makes a maps app look
like a hobby project. Downgrade to a small signal pill (bars + fix/no-fix); keep the full
sky-plot/constellation table behind a "GPS details" tap and for the "estimating" state. In China a
small "BeiDou • N sats" line is a nice, honest trust cue.

## Signature touches (low cost, battery-safe, one-shot/eased only)
Smooth puck heading + contact shadow (highest polish-per-byte); auto day/dusk/night map tint;
a tasteful "arrived" moment (line eases to a pin, one soft chime); a one-shot glow sweep on
reroute so the change is visible; one shared easing/duration token for all motion (respect
reduced-motion). Never loop an animation per frame — keeps the 0-idle-frame battery stance.

## China / India specifics
- **GCJ-02 offset** (big one): Chinese law mandates the GCJ-02 datum (~300–500 m shift). Orbit is
  WGS-84 end-to-end, so it is correct and self-consistent — an advantage. Never overlay a Chinese
  or commercial satellite/basemap without conversion, or imagery sits hundreds of metres off.
- **Tiles**: OpenFreeMap is the known weak point on the owner's networks; offline packs are the real
  default, with the world-base fallback as the safety net. Any online CN fallback must be a
  WGS-84 OSM-schema source reachable from inside China (self-hosted PMTiles is clean and
  licence-safe; MapTiler's China dataset is commercial — avoid).
- **CJK labels**: MapLibre Native rasterises CJK locally from the device font
  (`localIdeographFontFamily`), so Chinese labels render offline without huge glyph packs —
  almost certainly already fine; just confirm the bundled glyph set covers Latin (for mixed
  labels) and Devanagari + regional scripts for India. Verify on a device; don't rebuild.
- **Search depth**: OSM POI density in China is thin (private surveying is restricted) — be honest
  in the UX, lean on coordinates/landmarks, don't promise Amap-level depth. India: support
  bilingual/transliterated names in the index.

## Licence traps
Mapbox nav docs: technique only, don't copy colour constants. OsmAnd/Waypoint: GPL, ideas only.
Organic Maps/CoMaps: Apache code + ODbL border polygons (reusable with credit — the one asset
worth borrowing for the border-keyed download prompt). MapTiler China: commercial, avoid. Never
trace Amap/Google artwork.

## To verify with network/device (not confirmable from this CI box)
Exact current MapLibre Native `localIdeographFontFamily` default and font-faces API (maplibre.org
is not reachable from CI — allow-list it if the team needs upstream docs); whether OpenFreeMap is
specifically blocked in China (treat as "unreliable on the owner's networks", observed, not confirmed).
