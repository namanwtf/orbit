# guidance-core

Guidance quality for Orbit, everywhere (roadmap milestone 4): the inference
engines that turn sparse open map data into Amap-grade prompts, as a small
Kotlin/JVM library that the apps share.

- **Speed limits** — explicit `maxspeed` when tagged, else per-country defaults
  by road class and urban/rural context (38 countries on every inhabited
  continent, plus regional rules), with a confidence and an
  explicit/tagged-rule/inferred flag.
- **Lane guidance** — the lane strip the HUD draws, from `turn:lanes` when it
  exists and from `lanes`, link roads and the maneuver direction when it does
  not (conservative rules, confidence score).
- **Junction schematics** — a simplified junction-enlargement view: normalized,
  heading-up vector paths with the route highlighted, ready for any canvas.
- **Maneuver phrasing** — English templates for turn/keep/exit/roundabout/arrive
  with metric and imperial distances, lane advice and landmark hooks ("after
  the fuel station") fed by the region's road-features pack.
- **Direction sign colours** — the background and text colours of motorway
  and other guide signs per country, for signboards drawn on the map.

No dependencies beyond the Kotlin stdlib, no Android APIs, no I/O and no network:
everything runs on data the app already has offline, so it costs nothing in
privacy and next to nothing in battery (pure functions, called once per
maneuver, not per frame).

## Build and test

```sh
cd packages/guidance-core
./gradlew test                                   # 50+ unit tests
./gradlew test -PschematicOut=/tmp/schematics    # also write the test junctions as SVGs
```

JDK 17+ (CI uses 21). Kotlin 2.4.21, Gradle 9.9.3 (wrapper included). CI:
`.github/workflows/guidance.yml` runs the tests on every change here and keeps
the test report and schematic SVGs as an artifact.

## Using it from the apps

The Android app includes the build directly (no publishing step):

```kotlin
// apps/android/settings.gradle.kts
includeBuild("../../packages/guidance-core")
// app/build.gradle.kts
dependencies { implementation("org.orbitmaps:guidance-core") }
```

Bytecode targets Java 17, which every supported Android toolchain accepts.
The iOS app (later) will need a port or Kotlin/Native; the API is kept to plain
data classes and enums so either is straightforward.

### Speed limits

```kotlin
val limit = inferSpeedLimit(
    countryCode = "NL",                // ISO 3166-1, or 3166-2 where rules are regional ("GB-WLS", "BE-WAL")
    roadClass = RoadClass.PRIMARY,     // RoadClass.fromHighway(tags["highway"])
    isUrban = true,                    // from the pack: inside a place / built-up landuse
    tags = wayTags,                    // optional OSM tags of the way
)
limit.value        // 50
limit.unit         // SpeedUnit.KMH (MPH in GB, US, …)
limit.origin       // EXPLICIT | TAGGED_RULE | INFERRED
limit.confidence   // 0..1 — the HUD draws inferred limits with a dashed ring below ~0.6
limit.unlimited    // German Autobahn / maxspeed=none (with advisory = 130)
limit.approximate  // US state-agnostic values, unknown countries
```

What it reads from `tags`: `maxspeed`, `maxspeed:forward|backward` (with the
`direction` argument), `maxspeed:advisory`, rule values such as `DE:rural`,
`RU:urban`, `DE:zone30`, `GB:nsl_single`, `walk`, `none`, `signals`, the rule
keys `maxspeed:type`, `source:maxspeed`, `zone:maxspeed`, `zone:traffic`, and
the context keys `motorroad`, `dual_carriageway`, `oneway`, `lanes`,
`lanes:forward|backward`, `highway=*_link`. A bare number is km/h (OSM
convention); mph must be written out.

**Confidence**: explicit numbers 0.95 (0.85 if a directional tag exists for the
other direction only); tagged rules ≥ 0.85; inferred = the country row's
confidence × a road-class factor (service roads 0.5, residential 0.85 because
many cities sign 30 zones, link roads × 0.7, regional rules without a
subdivision × 0.75). Unknown countries fall back to 50/80/100 km/h (converted
for mph countries) at ≤ 0.2 and are flagged approximate.

**Policy for the table**: the legal default where the law defines one (that is
what applies where no sign is posted); the most common posted value, at lower
confidence, where the law sets none (motorways that are always signed); and a
flagged approximation where there are no national rules (US).

#### Sources

Primary source for every row: the OSM wiki page
[Default speed limits](https://wiki.openstreetmap.org/wiki/Default_speed_limits),
cross-checked against the national rule named below. The same notes, with the
reasoning for each value, are comments in
[`CountryRules.kt`](src/main/kotlin/org/orbitmaps/guidance/speed/CountryRules.kt).
Legal references are given so a reviewer can check a row quickly; corrections
from people who know a country's rules are very welcome (and the
`confidence` column says how sure we are).

| Country | Unit | Urban | Rural | Motorway | Other defaults | Conf. | Rule |
| --- | --- | --- | --- | --- | --- | --- | --- |
| NL | km/h | 50 | 80 | 100 | autoweg 100, woonerf 15 | 0.85 | RVV 1990 art. 20-22; motorway 100 by day since 2020 |
| DE | km/h | 50 | 100 | none (advisory 130) | Kraftfahrstraße 100, verkehrsberuhigt walking pace | 0.9 | StVO §3(3); Autobahn-Richtgeschwindigkeits-VO |
| FR | km/h | 50 | 80 | 130 (110 urban) | ≥2 lanes one way 90, dual 110, zone de rencontre 20 | 0.85 | Code de la route R413-2, R110-2 |
| GB | mph | 30 | 60 | 70 | dual 70, Wales urban 20 | 0.85 | Road Traffic Regulation Act 1984 s.81-86 |
| IT | km/h | 50 | 90 | 130 | extraurbana principale (trunk) 110 | 0.85 | Codice della strada art. 142 |
| ES | km/h | 50 | 90 | 120 | urban 1 lane/direction 30, single platform 20 | 0.8 | Reglamento General de Circulación art. 48, 50 |
| PL | km/h | 50 | 90 | 140 | dual 100, expressway 100/120, strefa zamieszkania 20 | 0.85 | Prawo o ruchu drogowym art. 20 |
| SE | km/h | 50 | 70 | 110 (signed) | gångfartsområde walking pace | 0.75 | Trafikförordningen 3 kap. 17 § |
| CH | km/h | 50 | 80 | 120 | Autostrasse 100, Begegnungszone 20 | 0.9 | VRV art. 4a |
| AT | km/h | 50 | 100 | 130 | Wohnstraße walking pace | 0.9 | StVO 1960 §20(2) |
| BE | km/h | 50 | 70 / 90 | 120 | Flanders 70, Wallonia 90, Brussels 30, woonerf 20 | 0.6 | Wegcode art. 11, 22bis; regional decrees |
| DK | km/h | 50 | 80 | 110 | motortrafikvej 80, opholdsområde 15 | 0.85 | Færdselsloven §42 |
| NO | km/h | 50 | 80 | 100 (signed) | | 0.75 | Trafikkreglene §13 |
| FI | km/h | 50 | 80 | 100 (signed) | pihakatu 20 | 0.75 | Tieliikennelaki 729/2018 |
| PT | km/h | 50 | 90 | 120 | vias reservadas 100 | 0.85 | Código da Estrada art. 27 |
| IE | km/h | 50 | 80 | 120 | national roads 100, local roads 60 (2025) | 0.75 | Road Traffic Act 2004, 2024 |
| CZ | km/h | 50 | 90 | 130 | motorroad 110, obytná zóna 20 | 0.85 | Zákon 361/2000 Sb. §18 |
| RU | km/h | 60 | 90 | 110 | жилая зона 20 | 0.85 | ПДД п. 10.2-10.3 |
| TR | km/h | 50 | 90 | 120 | divided road 110 | 0.75 | Karayolları Trafik Yönetmeliği md. 100 |
| ZA | km/h | 60 | 100 | 120 | | 0.85 | National Road Traffic Regulations reg. 292 |
| NG | km/h | 50 | 80 | 100 | | 0.5 | FRSC Nigeria Highway Code |
| KE | km/h | 50 | 100 | 100 (signed) | | 0.45 | Traffic Act Cap. 403 s.42 |
| EG | km/h | 60 | 90 | 100 (signed) | | 0.35 | Traffic Law 66/1973 regulations |
| IN | km/h | 50 | 70 | 120 | divided 4-lane 100; residential 30 (common posted) | 0.4 | MoRTH S.O. 4951(E) 2018; state notifications |
| CN | km/h | 50 | 70 | 120 | no centre line 30 urban / 40 rural | 0.6 | 道路交通安全法实施条例 第45-46条 |
| JP | km/h | 60 | 60 | 100 | roads without centre line 30 (from 2026-09-01) | 0.8 | 道路交通法施行令 第11条 |
| KR | km/h | 50 | 60 | 100 | residential 30, multi-lane rural 80, motorroad 90 | 0.7 | 도로교통법 시행규칙 제19조 (5030) |
| ID | km/h | 50 | 80 | 100 | permukiman 30 | 0.7 | PM 111/2015 |
| TH | km/h | 80 | 90 | 120 | | 0.6 | Land Traffic Act; Ministerial Regulations 2008, 2021 |
| PH | km/h | 30 | 80 | 100 | through streets 40 | 0.5 | RA 4136 s.35 |
| AU | km/h | 50 | 100 (WA/NT 110) | 110 (signed) | shared zone 10 | 0.8 | Australian Road Rules r.24-25 |
| NZ | km/h | 50 | 100 | 100 | | 0.8 | Setting of Speed Limits Rule 2024 |
| US | mph | 25 | 55 | 65 | **approximate, state-agnostic** | 0.35 | state vehicle codes |
| CA | km/h | 50 | 80 (QC 90) | 100 | | 0.65 | provincial Highway Traffic Acts |
| MX | km/h | 50 | 80 | 110 (80 urban) | collector 40, local 30 | 0.4 | Ley General de Movilidad y Seguridad Vial art. 49 |
| BR | km/h | 60 | 100 | 110 (80 urban) | coletora 40, local 30, unpaved 60 | 0.7 | Código de Trânsito Brasileiro art. 61 |
| AR | km/h | 40 | 110 | 130 | avenidas 60, semiautopista 120 | 0.65 | Ley 24.449 art. 51 |
| CL | km/h | 50 | 100 | 120 | | 0.75 | Ley 18.290; Ley 21.103 |

Also in [`Countries.kt`](src/main/kotlin/org/orbitmaps/guidance/Countries.kt):
driving side (OSM wiki "Key:driving_side"), the speed unit and the distance
units (metric / US feet-and-miles / UK yards-and-miles) per country.

### Lane strip

```kotlin
val strip = LaneGuidance.infer(
    LaneQuery(
        approachTags = wayTags,                 // way before the maneuver
        maneuver = TurnDirection.SLIGHT_RIGHT,  // from the route step modifier
        drivingSide = Countries.drivingSide(cc),
        exitIsLink = true, exitLanes = 1,       // route leaves on a *_link with 1 lane
        next = nextTurnIfClose,                 // optional
    ),
) // null when there is no lane choice to show
strip.lanes   // left to right: arrows, RECOMMENDED / VALID / NOT_VALID, highlighted arrow, markingKnown
strip.source  // TAGGED or INFERRED
strip.confidence
```

When the router already returns lanes (Valhalla reads `turn:lanes`; Ferrostar
exposes them per visual instruction), `LaneStrip.fromRouter(...)` turns them
into the same model, so the HUD has one drawing path. Inference fills the gap
where `turn:lanes` is missing. Its rules are deliberately narrow (a wrong
"use the left lane" is worse than none): turns use only the edge lane; exits
use as many edge lanes as the link has (never all); forks split by branch
lane counts (shared lanes are valid, not recommended); U-turns use the lane by
the centre line; roundabouts follow the driving side. Inferred arrows are
marked `markingKnown = false` so the UI can draw them outlined, and inferred
strips below 0.6 confidence are drawn but not spoken.

### Junction schematic

```kotlin
val view = JunctionSchematics.build(
    JunctionInput(
        center = maneuverPoint,
        routeIn = routeBefore, routeOut = routeAfter,           // LngLat polylines (clipped to 150 m)
        others = otherEdges.map { JunctionEdge(it.geometry, it.lanes, it.isLink, it.name) },
        routeInLanes = 4, routeOutLanes = 1, routeOutIsLink = true,
    ),
)
view.paths  // branches first, then APPROACH and ROUTE_EXIT; points in a 0..1 box, y down, heading-up
view.toSvg() // preview / debug / web prototype
```

Paths are clipped to a radius, simplified (Douglas-Peucker) and scaled into a
unit box with the junction at (0.5, 0.58) and the approach entering from the
bottom edge. Branches that leave at nearly the same angle (typical motorway
exits) are spread to at least 28° apart around the road that goes straight on,
like a junction-enlargement view exaggerates the split. Each path carries a
stroke-width hint from its lane count and its true turn direction.

### Phrasing

```kotlin
val phrases = InstructionBuilder(Countries.unitSystem(cc))      // English
val m = Maneuver.fromOsrm("turn", "left", roadName = "MG Road")
    .copy(landmark = FeatureLandmarks(nearbyFeatureRows).landmarkFor(route, maneuverAlong, turnSide = -1),
          lanes = strip)
phrases.build(m, distanceMeters = 210.0)
// banner  "Turn left"
// detail  "onto MG Road"
// spoken  "In 200 metres, turn left onto MG Road after the fuel station"
phrases.displayDistance(1234.0) // "1.2 km"
```

Covers depart, continue, turn (slight/sharp), U-turn, keep/fork, merge, ramps,
numbered exits, roundabouts with exit numbers, end of road, ferry and arrival
(with side), "Then …" for close maneuvers and lane advice ("Use the two right
lanes"). Distances: metric, US (feet, quarter/half mile, miles) and UK (yards,
miles), coarser when spoken than on the turn card.

Structure for more languages later: every sentence is a template keyed by
`PhraseKey` in a `Phrasebook`; grammar that is not plain text (ordinals,
counts, distance words, how a fragment is embedded mid-sentence) is a function
of the phrasebook. A new language is one new `Phrasebook` object — no builder
changes. Only English exists today, on purpose.

Landmarks: `LandmarkPicker` chooses conservatively from nearby POIs — "at the
traffic lights" within 25 m, "after the fuel station" 20-150 m before the turn
within 35 m of the road and only if it is the sole one of its kind in the last
400 m, "before the bridge/toll plaza" just after it. `LandmarkProvider` is the
hook for apps to plug in other sources; `FeatureLandmarks` reads rows of the
region pack's `features.json` (`[kind, lon, lat, label, extra]`).

### Direction sign colours

```kotlin
GuideSigns.style("CN", SignRoad.MOTORWAY)  // GuideSignStyle.GREEN: white text on green
GuideSigns.style("DE", SignRoad.OTHER)     // GuideSignStyle.YELLOW: black on yellow
GuideSigns.style("KE", SignRoad.MOTORWAY)  // GuideSignStyle.NEUTRAL (known = false)
```

Rules for 23 countries and territories whose convention is well known (CN,
TW, JP: green expressways, blue elsewhere; US, CA, AU, NZ, IN: green; NL:
blue; DE: blue Autobahn, yellow main roads; FR, GB, IE: blue motorways,
green primary routes; IT, CH, GR, HR, SI: green motorways, blue elsewhere;
ES, PT: blue motorways), each row naming its sign manual in
[`GuideSigns.kt`](src/main/kotlin/org/orbitmaps/guidance/signs/GuideSigns.kt).
Every other country gets a neutral grey sign, so no colour is claimed that
is not known.

## Layout

```
src/main/kotlin/org/orbitmaps/guidance/
  Countries.kt, Geo.kt, TurnDirection.kt   shared basics
  speed/       RoadClass, CountryRules (the table), SpeedLimits (parsing + inference)
  lanes/       LaneStrip (HUD model), LaneInference
  junction/    JunctionSchematic, SchematicSvg
  phrasing/    Maneuver, Distances, Phrasebook, EnglishPhrasebook, Landmarks, Instructions
  signs/       GuideSigns (direction sign colours per country)
```
