# Amap (高德地图) UI/UX study

Amap is the reference for Orbit's navigation UX. This page catalogues what it
does (from press, release notes, SDK docs and reviews, 2018–2026), what Orbit
already has, and what open data allows us to build. It records behaviour and
patterns only — Orbit designs its own visuals and uses no Amap assets or data.

Legend: ✅ in Orbit · 🟡 partly / stub · ⬜ planned · 🔒 needs data Orbit doesn't have.
Most rows were written against the web prototype; rows that name Android
describe the Android app (built and unit-tested; some paths pass on the CI
emulator; not yet run on a phone).
Verification: claims marked *(weak)* come from a single blog or forum post.

## Pre-navigation

| Amap element | Behaviour | Orbit |
| --- | --- | --- |
| Search with suggestions; chat entry | Search bar + voice; since 2025 a conversational agent ("小高老师") | ✅ search with instant suggestions from our OSM index · chat: later (Atom integration) |
| Layer button | 3D buildings / 3D view on–off; satellite, night, transit, traffic layers | ⬜ layer sheet (satellite needs licensed imagery, see data-sources.md) |
| Multiple route plans | Shown together; default "recommended" = time-optimised | ✅ up to 3 Valhalla routes, tagged Recommended / Fastest / Shortest / Fewest lights / No tolls, with time, km, light count, toll flag |
| Route preferences | Recommended, avoid congestion, highways first, fewer tolls, main roads first, prefer small roads; avoid-strength and reroute sensitivity | 🟡 Android: avoid highways and avoid tolls (driving), avoid highways (two-wheeler), quiet streets (bike), shortest or quietest (walking), as Valhalla costing options · ⬜ avoid-strength, reroute sensitivity · 🔒 congestion |
| Custom route by "brushing" roads | Draw on roads to include/avoid | ⬜ (Valhalla `exclude_locations` / via points) |
| Night "wide, lit roads" plan | Prefers lit arterials at night | ⬜ (OSM `lit=*`; 304 unlit ways in NCR) |
| Departure-time ETA | Predicted ETA for a future time | 🔒 needs historical speeds (milestone 4 community data) |
| Service areas list on long trips | Each with distance/services; reminders; EV free chargers | ✅ Android: **Highway ahead** sheet lists the service areas on the road ahead with their amenities (parking, fuel, charging, toilets, food, shop, hotel), fuel brand and charging operator from OSM, and a per-trip **Remind me** (spoken 2 km before and before the exit) · 🔒 live charger status, free chargers |
| Parking radar | Car parks near destination with distance, free spaces, fee, underground | ✅ parking card on the final approach (OSM `amenity=parking`, `fee`, `parking=*`) · 🔒 free spaces |
| Vehicle profiles | Car, EV (range model, charging plan), motorcycle (restricted zones), truck (height/weight) | 🟡 Android: Drive, Two-wheeler (Valhalla `motor_scooter`: scooters and light motorbikes, never on motorways), Bike, Walk · ⬜ EV, truck costings |
| Family map | Shared live location, geofence alerts | ⬜ later (privacy design needed) |

## In navigation

| Amap element | Behaviour | Orbit |
| --- | --- | --- |
| Turn card + simplified card | Big distance/arrow/road; compact mode on familiar routes | ✅ turn card · ⬜ compact mode |
| Junction enlargement (路口放大图) | Auto pop-up 2D/3D junction view at complex interchanges | 🟡 Android: a **prominent enlargement panel** drops in on the final approach (≤ 350 m, down once passed) to forks, ramps, roundabouts and sharp turns — the road to take a thick green ribbon with a halo, chevrons and a bold arrow, the other roads thin and grey (fainter when inferred); for forks and exits guidance-core's schematic (the branch not taken placed by rule), else the route's own path. Static panel, no network · ⬜ full schematic from OSM geometry + `turn:lanes`, 3D |
| Immersive 3D "视界" | 3D lanes, markings, lights, buildings; camera follows road shape | 🟡 tilt/zoom camera; Android: flat lane view (below) · ⬜ 3D buildings (battery trade-off) · ⬜ 3D flyovers (design note in architecture.md) |
| Lane-level navigation | ~1.6 km before exits the route line splits per lane; current lane highlighted | ✅ lane strip (OSM `turn:lanes`, sparse) · 🟡 Android: lane ribbon, road arrows and signboard on the map near the maneuver (see [Lane-level view](#lane-level-view-android-v1)) · 🔒 current-lane needs lane-accurate GNSS |
| Lane-level "领航" | Recommends the faster lane | 🔒 needs live lane speeds |
| Long-tunnel navigation | Lane arrows, metre-accurate exit distance via sensor fusion | 🟡 Android: after 2.5 s without a fix, positions along the route at the decaying last speed for up to 45 s, shown dimmed with "GPS lost — estimating" (unit-tested, not yet driven) · ⬜ inertial sensors, exit distance |
| Main/side · bridge/ground switch | Buttons bottom-right; re-locate onto the parallel road and re-route | 🟡 UI stub · ⬜ real switch on mobile (parallel edges by `bridge`/`layer`/`*_link`) |
| Current speed + limit | Top-left | ✅ trip-stats pill · ✅ Android (2026-11-29): **over-speed warning** above the posted or estimated limit by more than a setting (at the limit / +5 % default / +10 %): red speed, a red glow running down the screen edges about once a second (steady with reduced motion or in battery saver), one short tone as it comes on (not when muted); hysteresis so it never flickers at the line. **New limit cue**: the sign shows a new limit larger for 4 s. **"80 \| 885 m" callout** by the bubble for the next camera or limit change within 1.5 km (the camera chip takes the camera over at 800 m). Left out: Amap's spoken "you are speeding" lines (a tone only; the voice stays for guidance), limit changes of estimated limits in the callout (only posted ones are known ahead) |
| Average-speed zone widget | Instant speed / zone average / remaining distance; blue legal, red over; spoken summary on exit | ✅ Android (2026-11-29): inside a zone the speed bubble grows into a panel with the speed, **Average** (measured on the phone: distance in the zone over time in it) in red when over the zone's limit, and **Left**; spoken on entry ("Average speed check for 5 kilometres") and with the average on exit. From OSM `type=enforcement` + `enforcement=average_speed` relations (`from`/`to` members, else the first and last `device`), one-directional; needs rebuilt region packs. Coverage unknown (not counted: no network in the build environment); **0 in NCR** when last counted, and likely sparse in mainland China, where Amap's 区间测速 data is its own. Left out: a "slow down to N to stay legal" hint (easy later), zones from lone `speed_camera` nodes tagged `enforcement=average_speed` (their other end is unknown) |
| Speed-camera alerts | Countdown; red tint near cameras when speeding | ✅ camera chip with countdown, spoken warning, red screen-edge tint when over the limit (OSM `highway=speed_camera`; 10 in NCR) · ✅ from 1.5 km in the callout pill, then the chip |
| Red-light countdown, green-wave speed | Seconds left, red cycles to wait, suggested speed band | 🔒 needs signal timing (Amap predicts it from probe data) · ✅ we show signal positions (web) · ✅ Android: traffic lights ahead counted in the route overview and on the route options (OSM `highway=traffic_signals` and signalled crossings, one per junction; rebuilt packs) |
| Traffic colours + traffic bar | Green/yellow/red/dark-red, blue = no data; vertical bar | 🟡 bar + route coloured by road speed (placeholder) · 🔒 live traffic (milestone 4) |
| Eagle-eye minimap / overview (全览) | Alternatives to the traffic bar | ✅ overview button · ✅ Android (2026-11-29): the rest of the route and the car fitted between the turn card, the sheet and the rail; driven part grey, the rest with direction chevrons, a destination pin; a sheet with time and distance left, arrival, **traffic lights** and **toll gates** ahead, **Stay in overview** and **Back to driving (15)** counting down (the number only with reduced motion); a thin straight **line to the destination** while navigating (setting, on by default). Left out: toll **prices** 🔒 (no open data; never estimated), traffic colours on the remaining route 🔒 (no live traffic; it keeps the expected-speed colours), the minimap ⬜ |
| Smart jam avoidance / faster route found | Re-plans around sudden jams | 🔒 live traffic |
| Highway mode | Remaining highway km, services and tolls ahead, reminders | ✅ Android (2026-11-29): bottom-left card on motorways with the next service area (amenity icons, name, distance) and the next toll gate; tap for **Highway ahead**: km left on this road, service area and toll gate counts, the list in route order with reminders. Amenities need rebuilt region packs (older packs show names and distances only). Left out: crowding ("human traffic") level 🔒 (no open data; not faked), service-area opening hours, fuel prices and live charger status 🔒, the exact service exit (the area's centre is matched to the route; the exit is taken as 300 m before it), exits on the card (the turn card has the next one). "This road" is inferred from expected speeds and the route's exits, since the route model has no OSM road class. Unit-tested; not yet driven on a phone |
| Safety warnings (鹰眼守护) | Hard braking ahead, slow car, curve conflict, night trucks… | 🔒 crowd probe data |
| Parking at destination, find my car | Walk from car park to door; remembers where you parked | ✅ parking suggestions · ⬜ walk hand-off, find my car |
| Search along the route (沿途搜) | Fuel, charging, toilets, food… ahead on the route, with the detour | 🟡 Android: category chips list places ahead within 1 km of the route (600 m by bike, 400 m on foot), ranked by detour, with **Go there instead** · ⬜ add as a stop (multi-stop routes) |
| View modes | 3D heading-up, 2D north-up | ✅ heading-up · ✅ Android: tap the compass (by the car, or the browse-map compass) to toggle north-up ↔ heading-up in one eased move, keeping follow |
| Voice modes | Detailed / concise (cameras + limits) / mute; music ducking | ✅ Android: Voice / Alerts only (cameras, speeding tone, average-speed checks; no turns) / Mute on the trip pill, car screen and notification, kept across trips; audio ducking only while something plays |
| Voice packs, voice cloning, conversational navigator | Celebrity packs; clone from 3 sentences; chat companion | ⬜ open TTS voices (English first, more languages later) · chat later |
| Satellite badge | BeiDou satellites in use (ID, az, el, band, signal) | ✅ satellite panel: on Android from `GnssStatus` (every constellation, ordered by satellites in view, sky plot); simulated on web |
| AR drive / walk, HUD mirror mode | Camera overlay; windshield-reflection layout | ⬜ HUD mirror mode is cheap (CSS flip) · AR later |
| Lock screen / Dynamic Island / PiP | Turn cards when locked | 🟡 Android: one ongoing notification with next maneuver, distance, ETA and End · ⬜ lock-screen card, iOS Live Activity (later) |
| Incident reporting | Accident, jam, roadworks, closure, flooding | ⬜ needs Orbit backend (milestone 4) |

## Lane-level view (Android, v1)

What Amap shows in its tilted camera at motorway exits and junctions, and
what Orbit's lane view (`apps/android` `lanes/`, unit-tested and previewed
on the JVM, not yet seen on a phone) does with open data:

| Amap | Orbit v1 | Why |
| --- | --- | --- |
| Lane dividers on the route's carriageway, recommended lanes in the route colour | ✅ one 3.5 m polygon per lane along the approach, preferred lanes in the route colour, other valid lanes lighter, dashed dividers, solid edges | lanes and their validity from OSM `turn:lanes` via Valhalla (banner and intersections); the lane count from OSM `lanes` via on-device `trace_attributes` |
| The same where the road has no turn arrows | 🟡 the carriageway's width and lanes under the route line, no lane advice | only a count is known; no lanes are guessed |
| Lane arrows painted on the road before the junction | ✅ Orbit's own arrows, map-aligned, 60/150 m before exits, 25/60 m before other junctions | only where `turn:lanes` has markings |
| Green overhead direction signs with route numbers and places | ✅ signboard at the gore: exit number, route numbers, up to three places, country colours (green CN/US/IN/JP, blue NL/DE motorways…); a second sign for a fork's other branch when the data lists it | Valhalla's sign elements (OSM `destination`, `destination:ref`, `junction:ref`); text only in scripts the map's glyphs cover (Chinese yes, offline too) |
| Red ✕ on closed lanes | ⬜ built and tested, nothing shown | lane access (`access:lanes`, `bus:lanes`) does not reach the app; live closures need traffic data (🔒) |
| Raised 3D flyovers | 🟡 flat: bridge shadow + wider, lighter bridge casing, stacked by OSM `layer` (not yet seen on a phone) · ⬜ 3D decks | 3D decks need bridge decks in the packs and extruded route lines; design note in [architecture.md](architecture.md#3d-flyovers-design-note) |
| Lane view ~1.6 km before an exit | 🟡 from 1.2 km before motorway-like maneuvers, 500 m before others, zoom 16+ | the ribbon itself covers at most the last 300 m, where the data says the lane count holds |
| Current lane highlighted | 🔒 | needs lane-accurate positioning |

Battery: the lane view is GeoJSON set at most twice per maneuver, from zoom
16, and only the sign in battery saver. The turn card's lane strip and the
voice stay the accessible source; the map repeats them.

## Walking and cycling

| Amap element | Orbit |
| --- | --- |
| Walking and cycling navigation | 🟡 Android: Bike and Walk modes with their own camera, puck and route options; a simulated walk passes on the CI emulator |
| kcal estimate and goal | ⬜ |
| Steps/footbridge marking | ⬜ (OSM `highway=steps`: 1,738 in NCR) |
| Street-light warnings | ⬜ (OSM `lit=no`) |
| AR walking, landmark-based instructions | ⬜ later |
| Wheelchair navigation | ⬜ (Valhalla pedestrian `type=wheelchair`) |

## Map style and settings

- Night/day palettes (Amap SDK has presets like 极夜蓝, 幻影黑) — ✅ Orbit night/day/auto.
- 3D buildings toggle for a lighter map — ⬜ (off by default in Orbit for battery).
- Large map text, elderly mode — 🟡 Android: the UI scales with the system font size (the HUD layout is checked at 200 %, its numbers capped) ([accessibility.md](accessibility.md)) · ⬜ map label size setting.
- Wheelchair/accessibility mode — 🟡 Android: TalkBack labels and reading order, 48 dp targets, AA contrast, reduce motion · ⬜ wheelchair routing.

## Sources

The research notes behind this page cite their sources per item (ithome.com,
autohome.com.cn, ifeng.com, sohu.com, lanjinger.com, donews.com, pingwest.com,
lbs.amap.com SDK docs, among others). Exact visuals were not verifiable from
text sources; Orbit's designs are its own.
