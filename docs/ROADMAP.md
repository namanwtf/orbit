# Orbit roadmap — how we win

## The vision
The world's best **private, offline-first** navigator: it works everywhere with no
account and no trackers, it sips battery, and it looks and feels as good as Amap
and Google Maps. Open data only (OpenStreetMap, Overture, open GTFS).

## The bet
We are competing directly with the OpenStreetMap apps — **Organic Maps, OsmAnd,
Waypoint**. The plan is simple: **do everything they do, and better.** They have
the data and the offline engine; none of them is beautiful or effortless. We win
on **top-class UI/UX borrowed from Amap and Google**, plus a few of their best
functions — delivered on an open, private, battery-light base the big apps can't
match.

## Three pillars — above every feature
Every change clears three bars, not just "it works":
1. **Design** — it looks first-class and feels like one product, not assembled parts.
2. **Battery** — it costs little or nothing: no needless layers, animations,
   wakelocks, GPS or CPU. "Lightest navigator" is a headline, and we prove it.
3. **Privacy** — it leaks nothing: open data, offline-first, no trackers/analytics/
   Play Services, one Private-mode gate, and we can show the user what left the phone.

## The big bets (workstreams, not bug lists)

1. **An unbreakable offline-first core** (the floor — must be perfect first).
   Never a blank map; seamless online↔offline; "you're here — get this area" in one
   tap; routing across regions; downloads that just work on a flaky network. A maps
   app that ever shows nothing has already lost.

2. **One Orbit design system.** Colour/type/spacing tokens, a day & night map style,
   a component kit (cards, sheets, buttons, the HUD), and consistent motion. So every
   screen is unmistakably Orbit and unmistakably premium — not polished one panel at a
   time. This is the UX edge made systematic.

3. **A drive screen at Amap/Google level.** The moment users judge a navigator:
   a clean route line, smart follow camera (zoom/pan that behave), lane-level and
   junction/exit views, 3D buildings and landmarks done tastefully, a glanceable HUD,
   natural voice, live-feeling ETA. This is where we must feel *better*, not equal.

4. **Battery leadership, measured.** A real budget: render-on-change, adaptive GPS,
   frame caps, and a CI gate that fails a regression. Make the claim provable.

5. **Privacy you can see.** Private mode, on-device everything, a plain "what, if
   anything, went online" view, a signed offline catalogue, zero accounts — presented
   as a feature, not a disclaimer.

6. **Search & places that work worldwide.** Great offline search, per-country address
   formats (China, India), home/work/favourites, recents, share & open-in.

7. **Enforced quality, because we can't feel the phone from CI.** Golden-image design
   checks, an expanded emulator journey, perf/battery gates. This closes the gap
   between "what we showed" and "what shipped" at the root — no more staged mockups.

8. **Trust & distribution.** Reliable in-app updates, F-Droid/Play, reproducible
   builds, the privacy charter, a first-run that sells the value in 10 seconds.

## Phases
- **Phase 0 — daily-usable floor (now).** Never-blank map + effortless region download,
  no freeze, sane grouped settings, follow camera that behaves. Seed the design system.
  Goal: the owner can actually drive with it instead of Organic Maps.
- **Phase 1 — feel premium.** Apply the design system everywhere; drive screen to
  Amap level; battery budget enforced in CI.
- **Phase 2 — parity, done better.** Favourites/home/work, sharing, lane/junction
  views, transit — each with top UX. Privacy-transparency view.
- **Phase 3 — launch quality.** Distribution, signature touches, reproducible builds,
  a first-run that converts.

## How the team runs it
A standing set of agents, each held to the three pillars:
- **Reviewer/hardener** — sharpens and verifies built work; checks battery + privacy,
  not only correctness; surfaces big findings.
- **Noob-user tester** — tries everything like a first-timer; finds dead ends, blank
  states, confusion; pushes to extend the automated journey.
- **Research** — mines Amap/Google/Organic/CoMaps/Waze/Petal for ideas (ideas only,
  licence-safe).
- **Feature-builder** — closes the gap to the OSM apps, each feature with Amap/Google
  UX and cheap battery; target confirmed with the owner first.
- **Fix agents** — spun up per workstream, disjoint files, merged behind green checks.

Device truth comes from the CI emulator and the owner's phone; CI frames are always
labelled as emulator, never presented as the real thing.

## An edge we already have in China
Orbit is WGS-84 end-to-end, so its position is correct and self-consistent. Chinese
maps (Amap included) are deliberately offset ~300–500 m by the mandated GCJ-02 datum —
when the owner compares, *Amap* is the shifted one, Orbit matches real GPS. Consequence:
never overlay a Chinese or commercial satellite/basemap without GCJ-02↔WGS-84 conversion,
or imagery would sit hundreds of metres off the roads. In China, offline packs + the
world-base-underneath fallback are the real default (OpenFreeMap is unreliable there).

## Research-backed moves (2026-11-29, see docs/competitor-ux-research.md)
Highest impact / lowest effort first — these turn the roadmap into agent tasks:
1. Never-blank map: world base always under online + region sources; degrade on tile
   *failure*, not only absence; key the "download this region?" prompt off border
   polygons (resolve everywhere) not the catalogue graph (misses hand-made regions).
2. Make the puck a MapLibre map layer, not a `following`-gated Compose overlay — kills
   the whole class of "car vanishes / turns to arrow" bugs, keeps map scale and tilt.
3. Route line: casing → fill (`line-gradient` fades the driven part) → static gloss,
   width ramp by zoom, rounded caps, desaturated premium palette; arrows on the
   carriageway with zoom-aware spacing. Cheap, battery-safe, pure style.
4. Follow camera: speed-based auto-zoom, puck bottom-weighted via camera padding,
   maneuver framing, a Recenter button; pinch-zoom/tilt keep follow, only a pan exits.
5. Settings: 7 grouped sections, one level deep, with a search field (don't copy
   OsmAnd's profile depth — that's the trap).
6. Demote the satellites panel to a small signal pill with the sky-plot behind a tap —
   a prominent sky-plot is what most makes a maps app look like a hobby project.
7. Signature polish, all one-shot/eased (no per-frame loops): smooth puck heading +
   soft contact shadow, auto day/dusk/night tint, an "arrived" moment, a reroute glow sweep.
