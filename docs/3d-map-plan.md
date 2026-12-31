# A world-class 3D map: plan (rounded extrusions · Vulkan · smooth motion)

Status: plan for review. One small, battery-neutral code slice ships with it
(see [What ships now](#what-ships-now)); the look-and-feel choices below are
left for the owner to pick one at a time, with reference images where noted.

This is the rigorous write-up behind the deferred "world-class 3D map" task.
It was deferred on purpose: it is battery-risky, and **battery is the number
one product priority** (docs/battery.md). Nothing here is allowed to add
per-frame work during navigation or while the car is standing, and nothing may
be on by default unless it is measured battery-neutral on a real phone.

The guiding fact for all three sub-topics: Orbit's renderer **draws only when
the picture changes** (MapLibre Native renders on demand; the follow camera
eases once per GPS fix, the stationary deadband draws 0 frames at a stop). So
the cost of any 3D feature is *cost-per-frame while the camera is moving*
multiplied by *how many frames move*, and the second term is already as low as
the app can make it. A feature that changes only the per-frame cost (richer
geometry, a different backend) buys nothing while the map is idle, which is
most of a drive's standing time, and costs the most exactly when the driver is
moving and the phone is hot. That asymmetry shapes every recommendation.

Where this plan names other apps it does so only here, as design docs may
(not in the CHANGELOG or on-screen strings).

---

## 1. Rounded / sculpted extrusions

### Where Orbit is today

Orbit already extrudes buildings and already rounds their corners. The
exported native styles (`apps/android/app/src/main/assets/styles/orbit-{day,night}.json`,
built from `apps/web/src/map/style.ts` via `export-style.mjs`) have:

- `building-3d` — a `fill-extrusion` of OpenMapTiles `render_height` /
  `render_min_height`, rising from flat at zoom 15 to full height at 16, with
  **`fill-extrusion-rounded-corner-distance: 5`** (metres), `fill-extrusion-vertical-gradient: true`,
  opacity 0.9, a height-stepped colour ramp (low block → tall block), and **no
  outline** — edges read from shading alone;
- a viewport-anchored `light` (`anchor: viewport`, `intensity: 0.5`, from the
  upper-left) that shades walls a little darker than roofs, so a box reads as
  soft massing;
- the flat `building` footprints carry `fill-rounded-corner-distance: 1.5`
  (the 2D fill property) so the plan view is softened too;
- raised flyover decks (`flyover-deck`, `flyover-pillar`) extruded with their
  own rounding (1 / 1.5 m) and shadow.

So "rounded extrusions" is **partly shipped already** (`BUILDING_ROUND_M = 5`
in `style.ts`, with the documented rationale that it is "the single biggest
step away from the hard stack-of-cubes look toward a soft, modern city"). What
is *not* confirmed is whether it actually renders rounded **on the phone** —
see the MapLibre note below.

### How leading apps do it

- **OsmAnd** — extrudes OSM building heights as hard-cornered prisms, flat
  per-building colour, utilitarian. No corner rounding, no ambient occlusion;
  the 3D is "show the data" rather than a crafted skyline. Orbit already looks
  softer than this.
- **Organic Maps / CoMaps** — deliberately **no 3D buildings at all**: flat
  outlined footprints, for minimalism and battery. They are not the bar for
  "sculpted"; they are the bar for "cheap". Useful as the *battery-saver*
  reference (Orbit's flat-footprint fallback already matches their look).
- **Amap (Gaode)** — the owner's stated reference. Richly sculpted blocks with
  **baked soft shading / ambient-occlusion-like darkening at the base**, gentle
  roof highlights, rounded/!beveled massing, near-opaque fills, and separate
  hand-made 3D landmark models downtown. The "roundness" there is mostly
  *lighting and geometry*, not a literal fillet on every wall — the eye reads
  soft corners from the gradient and the occluded base, plus a modest real
  bevel. This is achievable in MapLibre only by faking it: vertical gradient +
  a strong-enough `light` + a modest `rounded-corner-distance`, because
  MapLibre has no per-building AO pass.

### What MapLibre Native actually supports

- **Rounding exists as a real style property.** `fill-extrusion-rounded-corner-distance`
  (and the 2D `fill-rounded-corner-distance`) are genuine MapLibre style-spec
  properties, and they are already in Orbit's exported styles and asserted by
  style tests (`MapWorldPaintTest`, `OrbitStyleTest`, `StyleLayersTest`).
- **But the renderer is the OpenGL build, and rounding is unverified on-device.**
  The app depends on `org.maplibre.gl:android-sdk-opengl` **13.8.0**
  (`gradle/libs.versions.toml`). The README is explicit that the building look
  was "checked in MapLibre GL JS renders of the exported styles; **not yet on a
  phone**." Rounded fill-extrusion corners are a relatively recent MapLibre
  feature; **we must confirm the 13.8.0 OpenGL renderer honours
  `fill-extrusion-rounded-corner-distance` rather than silently ignoring it**
  (an unknown layout property is dropped, so buildings would render hard-cornered
  on the phone while looking rounded in CI's GL-JS screenshots). This is the
  first verification to do — an emulator/phone screenshot of a dense block
  compared with the GL-JS render. *Open question, not a known failure.*
- **No ambient occlusion / no shadows.** MapLibre has one directional `light`
  and `fill-extrusion-vertical-gradient`; there is no contact shadow or AO
  between buildings. "Sculpted" depth must be faked with the gradient + light
  intensity, plus the existing ground shadows used for flyovers.
- **Depth occlusion is unreliable on the native renderer.** Orbit already notes
  (`map/CarUnderDeck`) that "true depth occlusion is unreliable on the native
  renderer (the car draws over everything)," which is why the route/labels are
  drawn *after* extrusions deliberately. Any "sculpted" idea that relies on
  buildings occluding each other correctly in depth is risky.

### Cost and low-end risk

- Corner rounding **multiplies the extrusion geometry** — the code comment is
  that it "makes the layer's geometry cost several times as much memory," which
  is why it is dropped in the flat/low-detail world mode (`MapWorldPaint`) and
  in battery saver. More vertices = more per-frame vertex work and more tile
  memory. On a tilted navigation camera (the most expensive layer type MapLibre
  has, drawn with depth testing up to the frame cap) this lands on exactly the
  moving-while-hot case above.
- Raising rounding distance, adding a real bevel, or adding landmark models all
  push vertex count and memory further, with the sharpest penalty on low-end /
  older GPUs — which skew heavily toward Orbit's privacy-and-battery audience.

### Gating proposal

- **Battery-neutral / keep ON by default:** the *current* look (rounding 5 m,
  vertical gradient, light 0.5, no outline). It is already default-on, already
  gated OFF in battery saver and when "3D buildings" is off, and adds no
  per-frame work beyond the extrusion pass the app already accepted. **No
  change recommended except verifying it renders on-device.**
- **OFF by default / opt-in or design-gated:** any *increase* in sculpting —
  larger rounding, a real bevel, stronger base-darkening to fake AO. These are
  look changes with a real vertex/memory cost; pick one visually, then measure.
- **Do NOT ship yet:** hand-made 3D landmark models, and anything depending on
  inter-building depth occlusion. Too costly and unreliable on the native
  renderer for the battery budget.

### Visual options for the owner (reference image helps on each)

1. **Leave as-is (recommended default).** Verify on-device first. If it already
   reads as soft massing on a phone, ship nothing and move the effort to motion.
   *Reference image: a phone screenshot of a dense block, day and night.*
2. **"Softer massing" — lighting only, zero extra geometry.** Nudge the `light`
   intensity and/or darken `building3dLow` at the base to fake ambient occlusion,
   keeping rounding at 5 m. Battery-neutral (same geometry, only colours/shading
   change). *Reference image: Amap vs Orbit on the same junction, to pick how
   dark the base should go.*
3. **"More sculpted" — modest real bevel (rounding 5 → ~8 m, capped per
   footprint).** Rounder corners, clearly a step toward Amap, at a measured
   vertex/memory cost; must be opt-in or at least measured before default.
   *Reference image: same block at rounding 5 / 8 / 12 so the owner can see
   where "soft" tips into "blobby".*

---

## 2. Vulkan rendering backend

### Where Orbit is today

The app links the **OpenGL ES** MapLibre build (`android-sdk-opengl` 13.8.0).
MapLibre Native also publishes a **Vulkan** build (`android-sdk-vulkan`) of the
same version; switching backends is a dependency swap, not a code rewrite. The
strategy doc aspirationally lists "MapLibre Native (Vulkan / Metal)" as the
long-term map engine, but nothing in the app uses Vulkan today.

### How leading apps approach it

- **OsmAnd** ships its own OpenGL engine; no Vulkan path in general use.
- **Organic Maps / CoMaps** use their own Drape engine on OpenGL ES (with a
  Metal path on iOS); Android stays OpenGL for the broadest old-device support.
- **Amap** uses a bespoke engine with vendor-tuned backends; not a MapLibre
  comparison and not reproducible from open data.

The pattern across the open-source peers that share Orbit's audience: **stay on
OpenGL ES on Android for compatibility**; Vulkan is not the thing that makes a
map feel world-class.

### What Vulkan would and would not buy Orbit

- Vulkan can lower **CPU driver overhead** and give more predictable frame
  pacing; in some scenes it lowers GPU cost too. But the win is **entirely
  device/driver dependent**, and on older or low-end Android GPUs the Vulkan
  driver can be *worse*, buggy, or produce blank/corrupt frames.
- Crucially for Orbit: the backend changes only **cost-per-frame**, never **how
  many frames are drawn**. Orbit's battery model already drives the frame count
  to zero when idle and caps it at 30/20 fps when moving. So Vulkan's upside
  applies only to the moving-camera minutes, and only if per-frame GPU/driver
  cost is actually the bottleneck there — which has **not been measured** (there
  are no real-phone power numbers yet; docs/battery.md "Not done yet").
- The downside is concentrated on exactly the phones the privacy/battery
  audience carries: older, cheaper, varied GPUs where a Vulkan regression or
  crash is most likely.

### Battery / risk

Unknown upside, concentrated downside, on the metric (idle-dominated battery)
Vulkan barely moves. A backend swap also touches every rendering code path and
every device-specific driver quirk at once — the opposite of a low-risk change.

### Verdict

**Do not attempt a Vulkan switch now, and never default-on.** Keep OpenGL ES
13.8.0. Revisit only if a real-phone benchmark (docs/battery-benchmark.md:
`dumpsys batterystats`, Perfetto GPU counters) shows per-frame GPU/driver cost
is the dominant navigation drain on representative devices. If it is ever
attempted, it must be:

1. behind an explicit **advanced/developer opt-in toggle**, never the default;
2. shipped only with a **measured before/after** on real low-, mid- and
   high-end phones (same corridor, same route, same thermal state);
3. backed out automatically to OpenGL on any device where it regresses or
   renders incorrectly.

This is the sub-topic most likely to be a trap: high effort, high risk, little
battery payoff for Orbit's render-on-change design.

---

## 3. Smooth motion

### Where Orbit is today

The follow camera is already sophisticated and battery-disciplined:

- `nav/FollowGlide` glides the camera and car **frame by frame between ~1 Hz
  fixes**, locked to the route arc (not the straight chord), with catch-up that
  never runs backwards on jitter, U-turn handling, and blends when joining /
  leaving the line or rebasing after a pan.
- `ui/FollowGlideLoop` + `FramePacing` draw those frames **no faster than the
  cap** (30 driving, 20 in battery saver) and **stop asking for frames the
  instant nothing moves** (standing still → 0 frames), waking only just before a
  frame is due rather than on every 60/90/120 Hz refresh.
- `nav/CameraModel` sets the per-fix target: speed-**bucketed** follow zoom (no
  churn inside a speed bucket), a maneuver lean-in, and quantised focal
  placement that only shifts when the HUD layout changes.
- Gates: `ui/GlideGate` turns the whole per-frame loop **off** when the system
  asks to "Remove animations" (`ReduceMotion`) — the camera then moves once per
  fix — and when the map is covered or backgrounded; `CameraModel.flat` lays the
  pose flat in **battery saver**; `map/FrameCap` sets the cap per mode + saver.

Against the peers: OsmAnd and Organic Maps interpolate between fixes far less,
so they read as steppier; Orbit already matches or beats them and is chasing
**Amap's** cinematic, eased feel (gentle junction close-ups, smooth heading
turns). The machinery to do that is in place and is actively owner-tuned (recent
"junction close-up leads the turn" work).

### What is battery-neutral vs. not

- **Neutral:** anything computed **once per fix** or baked into the static
  style. The per-frame glide loop already runs while the car moves; a smoother
  *target* does not add frames (the car is moving regardless) and does not run
  while standing (deadband) or with reduced motion (loop off).
- **Not neutral — do not do:** raising the frame cap, adding a second per-frame
  animator, or running any new per-frame computation inside `FollowGlideLoop`.
  Those add frames or per-frame cost in exactly the moving-while-hot window.

### Options for the owner (reference image / clip helps)

1. **Leave the feel as-is (safe default).** The motion is mature; spend the
   effort on verifying the 3D look on-device instead.
2. **Gentler junction close-up.** Tune the maneuver lean (now a single tested
   seam — see below): how far ahead the lean starts (`MANEUVER_ZONE_M`, 250 m),
   how far it tilts (`MANEUVER_PITCH`, 60°) and the zoom bump
   (`MANEUVER_ZOOM_BUMP`, 0.7). Pure per-fix math, battery-neutral. *A short
   screen-recording of an interchange approach helps pick the numbers.*
3. **Slightly longer easing time constants** in `FollowGlide` (e.g. the
   zoom/pitch ease `zoomS`) for a more floaty camera. Still per-frame-count
   neutral (same frames, different interpolation), but it is a *feel* choice and
   can make the camera lag the car if overdone — owner should see a clip.

None of these should change the gates: still OFF (once-per-fix) with reduced
motion, still flat in battery saver, still 0 frames standing still.

---

## What ships now

Alongside this plan, one **battery-neutral, design-neutral** code slice:

- **Extracted the maneuver-approach camera math in `nav/CameraModel` into a
  pure, documented, unit-tested seam** (`maneuverApproach(distanceToManeuver)`
  plus named constants `MANEUVER_ZONE_M`, `CRUISE_PITCH`, `MANEUVER_PITCH`,
  `MANEUVER_ZOOM_BUMP`). The output is **byte-for-byte identical** to the old
  inline code (verified by new tests pinning the envelope — cruise tilt far out,
  full tilt + zoom bump at the turn, half-and-half mid-zone, and flat with no
  maneuver ahead / NaN distance). It adds **no per-frame work** (still computed
  once per GPS fix), changes **no visuals**, and keeps every existing gate
  (battery saver flattens it, reduced motion moves once per fix).

Why this and nothing more: the motion machinery is mature and owner-tuned, the
building look is a design pick the owner reviews with reference images, and
Vulkan must not be touched. This slice is the lowest-risk thing that is
unambiguously safe without a design decision, and it gives the owner a single
tested place to tune the junction-approach feel (option 2 above) later.

## Decisions needed from the owner

1. **Rounded extrusions:** first, does the current rounding render on a phone?
   (verification, not a decision). Then pick option 1 / 2 / 3 above — reference
   images noted for each.
2. **Vulkan:** confirm the recommendation to **not** pursue it now (keep
   OpenGL). No design input needed unless the owner disagrees.
3. **Smooth motion:** pick option 1 / 2 / 3 — a short interchange clip helps for
   2 and 3. The tuning seam for option 2 is already in place.
