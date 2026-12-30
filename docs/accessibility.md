# Accessibility (Android)

Strategy bet #9: Orbit should be usable with a screen reader first, and
by everyone: large text, low vision, reduced motion, imprecise touch. This
page says what the Android app does today, how to check it with TalkBack,
and what is still missing. The rules live in code (`apps/android/app/src/main/java/org/orbitmaps/app/ui/Accessibility.kt`,
`ui/theme/Contrast.kt`, `ui/theme/Motion.kt`) and are unit-tested where they
can be (`app/src/test/.../ui/AccessibilityTest.kt`,
`ui/theme/OrbitContrastTest.kt`, `ui/HudLayoutTest.kt`).

## What is done

### TalkBack

- **Every control has a label.** Icon buttons say what they do ("Search
  places", "Show my position", "Offline regions", "Close place card", "Clear
  search", "Delete Amsterdam", "More for Rijksmuseum"…). Buttons, switches, radio
  choices and checkboxes carry their role and state, so TalkBack says "Voice
  guidance, switch, on" or "Day, selected, 2 of 3".
- **One item per idea.** A setting row with a switch is a single toggle (the
  switch only shows the state). The turn card, the speed bubble with its
  limit, the trip pill's numbers, each row of the highway and parking panels
  and each trip statistic are read as one item each.
- **Decorative drawings are silent.** Glyphs, maneuver arrows, the compass
  ring, the "P" parking sign and the countdown on the satellite panel's Close
  button are not exposed; the item they belong to says it in words.
- **Headings** mark page titles, section titles in Settings and Saved places,
  the place name on its card, the destination in the route sheet and the
  arrival title, so TalkBack's heading navigation jumps between them.
- **Navigation HUD reading order.** Whatever the layout (portrait,
  landscape, small screens), swiping goes: turn card, alert column (speed
  camera, GPS, junction view, highway and parking panels), speed and limit,
  trip pill (End, distance, time left and arrival, simulation speed, sound:
  "Sound: voice. Switch to alerts only", "Sound: alerts only. Mute",
  "Sound: muted. Turn voice on"),
  map buttons (Emergency, overview, re-center), trip bar ("40 percent of the trip
  driven"), map credit. Then the car ("Your position", or "Your estimated
  position" in a tunnel). Each part is a traversal group, so its contents stay
  together.
- **Announcements, not chatter.** The maneuver icon on the turn card is a
  *polite* live region fed by `HudAnnouncer`:
  - the next maneuver is said once when it changes, with its distance at that
    moment ("Turn left, Main Street, in 400 m"); the distance counting down is
    never announced (focus the turn card to hear the current one);
  - "Rerouting" once when a reroute starts, then the new maneuver;
  - "Speed camera ahead, in 400 m" once when a camera comes into range;
  - a maneuver and a camera in the same update become one announcement;
  - on a walk, each note about the way ahead ("Steps in 80 m", "Take the
    footbridge") once when it first shows, not again as its distance counts
    down; the voice does not say these, so they are announced with voice
    guidance on too;
  - with voice guidance on, the voice already says maneuvers and cameras, so
    the live region only announces reroutes. In Alerts only the voice says
    cameras but no maneuvers, so maneuvers are announced and cameras are not.
    Muting the voice turns all the announcements back on from the next maneuver.
- **Speed alerts** have their own polite live region in the speed part of the
  HUD (`SpeedAnnouncement` in `ui/SpeedAlerts.kt`), said once per event
  whatever the voice setting (the over-speed tone has no words): "Over the
  speed limit of 80 km/h" (or "… estimated speed limit …", only once clearly
  over an estimate, with the amber glow) each time the warning comes on, "Average speed check, limit 80 km/h, for 5.0 km" on
  entering a zone, "End of average speed check, average 76 km/h" on leaving
  it. The speed bubble adds ", over the limit" while red; in a zone it reads
  as one item ("Speed 78 km/h. Average speed check: average 76 km/h, 3.2 km
  left"). The callout pill reads "Ahead: speed camera, limit 80 km/h, in 900 m" or
  "Ahead: speed limit 80 km/h in 900 m" (not "Speed limit …" first, which is how the sign reads). The red edge glow and the speed-camera edge pulse are
  silent: they cover the whole screen, and a node there would hide the car
  ("Your position") under it; the camera chip and the announcement say it.
- **Route overview.** Its sheet is a pane titled "Route overview"; its summary
  ("25 min and 12 km to go, arriving at 14:32. 14 traffic lights and 2 toll
  gates ahead.") is said once when it opens, not again as the numbers move.
  "Stay in overview" is a switch (on while pinned). "Back to driving" says
  "Returns by itself after 15 seconds" and keeps those words while its number
  counts down, so the count is not read out every second.
- **Panes.** The arrival sheet is a pane titled "You have arrived" (TalkBack
  says it once when it appears); so is the "End navigation?" confirmation,
  whose dimmed background takes a tap to keep going without being an
  unlabeled button.
- **Turn card.** The maneuver is one item: "In 300 m, Turn left Main Street.
  After the HDFC Bank". The landmark or the walk note under the road is part
  of it (`TurnCardText`), since the item's description replaces the card's
  own text.
- **Route cards** say the label drawn on top of them first: "Best route,
  Fastest, 25 min, 12 km…", "Route 2, 4 min longer, 29 min…"
  (`RouteCardLabel.description`).
- **Stops**: the move-earlier and move-later buttons of the first and last
  stop are disabled buttons, said as such, not buttons that do nothing.
- **Update download** (test builds): its progress line counts every megabyte
  on screen, but its polite live region changes only at the start and each
  quarter ("Downloading the update, 25 percent"), then says "Downloaded and
  checked…" or the error; the progress bar reads the exact figure.
- "Finding routes…" and the route errors are polite live regions. Offline
  regions has one status line under its header, also a polite live region,
  that stays in place: "Loading the region list…", then "2 regions
  available" (or "· 1 on this phone", "Every region is on this phone", or why
  the list could not be loaded), so TalkBack says the outcome once
  (`RegionListStatus` in `ui/PacksScreen.kt`).
- **Pages are panes.** Offline regions, Settings, Saved places, About and the
  licence pages are drawn over the map screen, which stays composed under
  them. Each page's root is a pane (`Modifier.pageRoot`): TalkBack says its
  title when it opens, and nothing of the map screen under it can be reached
  (before, its search box and buttons showed through in the gaps between a
  page's controls).

### The accessibility tree stays current

Seen on the CI emulator, about one run in three: Offline regions showed the
loaded list with a Download button, but UiAutomator's dump (the accessibility
tree) still said "Loading the region list…" and had no Download node for
30 to 90 s, until a swipe changed something.

Cause: accessibility clients cache the node tree and drop a part of it only
when an accessibility event says it changed. Compose sends those events only
while a service the system *lists* as enabled runs (TalkBack, Switch Access,
Voice Access). UiAutomation clients, which is what UiAutomator, `uiautomator
dump` and the e2e test use, do not appear in that list, so Compose sends them
nothing at all (`AndroidComposeViewAccessibilityDelegateCompat.isEnabled`).
Their cache was only cleared by some unrelated window or view event (such as
a dialog, the keyboard or a classic Android view changing), so whether the
dump caught the loaded list depended on timing; which event cleared it in the
good runs was not traced. The frosted panels (`ui/Frost.kt`) were
not involved: their backdrop and blur only draw and do not touch semantics,
and Offline regions draws its rows without the map backdrop.

Fix: `ReportContentChange(key)` (`ui/Accessibility.kt`) asks the view system,
not Compose, for one `TYPE_WINDOW_CONTENT_CHANGED` event with
`CONTENT_CHANGE_TYPE_SUBTREE` for the window's Compose view, one frame after
`key` changed (so new lazy rows are laid out). The view system sends it
whenever accessibility is on at all, UiAutomation included, and batches
requests to at most one per 100 ms; with accessibility off nothing is sent.
Offline regions keys it on what the list holds (status, rows, the region on
the map, each download's state, the storage checks) but not on download
progress, so a running download does not send an event per percent; the
first-start card on the map keys it on which card it shows. With TalkBack on,
Compose sends its own events as before and this adds one per change.

### Touch targets

Every control is at least 48 × 48 dp to touch (`MinTouch`), which is
Android's guidance and above WCAG 2.5.8 (24 dp). Small chips (route options,
save choices, saved-place actions, Settings presets, transit chips) keep
their drawn size inside a 48 dp target; the 40 dp close buttons are drawn at
40 dp in a 48 dp target. Text buttons are at least 48 dp tall. The recording
pill on the map, and the About page's feed links and "Read" buttons, are 48 dp
targets.

### Large text (font size up to 200 %)

- Body text follows the system font size everywhere (all sizes are `sp`).
  Labels wrap instead of being cut: button labels are centred on several
  lines, row titles that matter (place names, destination, road names on the
  turn card) get two lines and an ellipsis.
- The HUD's biggest numbers are already large. To keep the road name and the
  rest of the card on the panel, they stop growing at 1.5 times their size
  (turn distance 34 sp → at most 51 sp, time left), words on the turn card and
  the pill at 1.6 times (`FontScaleCap`). On the turn card the verb wraps
  below the distance; on the pill the time left wraps below the distance.
- The speed bubble and the limit sign grow with their text up to 1.3 times,
  so the number never overflows the circle.
- `HudLayout` (the HUD's placement rules) is tested with 200 % measurements:
  a taller turn card, a 150 dp pill and a larger speed bubble still never
  overlap or leave the screen, the pill always gets its full height, and the
  alert column keeps the camera chip first when tall panels crowd it
  (`PriorityFit`). The average-speed zone panel (at most 190 dp wide, its
  numbers capped like the pill's) fits next to the map buttons on every phone
  from 360 dp wide, and the taller overview sheet in the pill's place still
  leaves nothing overlapping.
- When the turn card's room is short with large text (above 115 %), it
  leaves parts out instead of being cut at the bottom (`TurnCardFit`, in
  `ui/HudLayout.kt`), only when its estimated height clearly overflows:
  first the "Then" pill, then the service-area notice, then the lane strip,
  then the landmark line (still read by TalkBack); the distance, maneuver
  and road always stay. At up to 115 % nothing is left out. Whenever what
  is shown could still overflow, the card scrolls, so nothing is out of
  reach. Tested on 640 × 360 and 544 × 320 at 100 % (every part kept) and
  200 %.
- Route cards: the time and the distance take up to two lines and a number
  never wraps away from its unit. From 130 % font size on a screen too
  narrow for the times side by side (three cards on a 360 dp phone, two at
  200 %), the cards stand one above the other (`RouteCardRow`); at 100 %
  they stay side by side. The arrival sheet's three figures share the width
  equally and wrap onto two lines.
- The overview sheet's buttons are at least 48 dp
  tall and their labels wrap.

### Contrast (WCAG 2.2 AA)

`OrbitContrastTest` computes the contrast ratio of every text and icon colour
against its panel, from the theme tokens, for the night and day palettes and
their battery-saver variants. Frosted panels are translucent, so each one is
composited over **every area colour of the exported map style** for that
theme (background and fill layers: water, parks, buildings, land use), which
is what the 1/8-size, blurred map copy behind a panel is made of, and the
worst one counts. Required: 4.5:1 for text, 3:1 for icons and graphics.

To pass, the Android tokens differ from the web prototype's in a few places:

| Token | Use | Night | Day |
| --- | --- | --- | --- |
| `muted` | secondary text | `#94A3B8` (unchanged) | `#4B5869` (was `#64748B`) |
| `turn` | turn card | unchanged | `#166534` at 92 % (was `#15803D`) |
| `accentInk` | blue text, small blue icons | `#60A5FA` | `#1E40AF` |
| `dangerInk` | red text (errors, Remove, "N") | `#F87171` | `#B91C1C` |
| `goodInk` / `warningInk` | status icons and text | `#22C55E` / `#F59E0B` | `#15803D` / `#92400E` |
| `accentFill` → `accentFillDeep` | primary button, selected mode, strong tags | `#2563EB` → `#1D4ED8` | same |
| `dangerFill` | End, over the limit, speeding toward a camera | `#DC2626` | same |
| `goodFill` | arrival check | `#15803D` | same |

The plain `accent`, `danger`, `good`, `warning` stay for route lines, rings,
the edge pulse and other large marks; `TextInkTest` reads the sources and
fails if a `Text` is coloured with one of them. The tightest pairs today (from the
test's output): day muted text on a transit card over water 4.76:1, white on
`dangerFill` 4.83:1, day turn-card secondary text 4.88:1, night blue text on
a selected chip 5.02:1.

### Reduce motion

With the system **Remove animations** setting on (Accessibility → Color and
motion, or the developer options' transition / animator duration scale at
0; read from `Settings.Global` and followed live through a content observer):

- the speed-camera edge pulse becomes a steady tint (as in battery saver);
- the over-speed glow does not sweep: a steady red edge (as in battery
  saver); a new speed limit gets a ring around the sign instead of growing;
- the route overview's "Back to driving (15)" shows the number only, without
  the shrinking bar;
- frosted panels switch between their plain and blurred fill without a fade;
- map camera moves (fly to a place or your position, route fits, the route
  overview, north-up and the follow camera while navigating) land in one
  step instead of animating.

Progress spinners (finding routes, loading the region list) are left as
they are: they show that work is going on.

## How to test with TalkBack

On a phone or emulator with Android 8+:

1. **Turn TalkBack on**: Settings → Accessibility → TalkBack (or hold both
   volume keys for 3 s once the shortcut is set). On an emulator, use a
   system image that ships TalkBack (Android Accessibility Suite), such as a
   Google APIs or Google Play image; plain AOSP images do not have it.
2. **Browse**: swipe right from the top. You should hear "Search places, edit
   box", the map buttons, the place or route sheet. Double-tap the search box,
   type "Vondelp", swipe to the result, double-tap. The place card: heading
   with the name, kind and distance, "Coordinates …", Directions, Save place,
   Share place, Close place card.
3. **Route sheet**: Drive, Two-wheeler, Bike, Walk are tabs with "selected";
   option chips are checkboxes (the walking Shortest / Quietest pair is a
   radio group: one or the other); route cards are radio buttons that read their label, tags,
   time, distance and counts. Directions, then Simulate.
4. **Navigation** (simulated): swipe through the HUD and check the order in
   "Navigation HUD reading order" above. Leave the focus anywhere: at each new
   maneuver TalkBack says it once (with the pill's sound button on Alerts only
   or Mute; with the voice on, only reroutes are announced). On arrival
   it says "You have arrived".
5. **Back during a trip**: TalkBack says "End navigation?"; the two buttons
   are "Keep going" and "End".
6. **Settings**: each switch row is one item ("Landmarks in directions, switch, on");
   Voice guidance (Voice, Alerts only, Mute), Theme and Units are radio groups.

Other checks:

- **Large text**: Settings → Display → Font size at the maximum (or
  `adb shell settings put system font_scale 2.0`). Check the turn card
  (distance, verb, road), the trip pill (time left, arrival) and the route
  sheet in portrait and landscape. Reset with `font_scale 1.0`.
- **Reduce motion**: Settings → Accessibility → Remove animations, or
  `adb shell settings put global animator_duration_scale 0` and
  `adb shell settings put global transition_animation_scale 0`. Tap
  "Show my position": the map should jump, not fly. Restore with `1`.
- **Touch targets and contrast**: Google's Accessibility Scanner (a test
  tool on the tester's phone, nothing is added to Orbit) flags targets under
  48 dp and low-contrast text on the live screen.
- **Unit tests**: `cd apps/android && ./gradlew testDebugUnitTest` runs the
  contrast, announcer, font-scale, reduce-motion, region-list status and
  200 % layout tests.
- **Tree freshness**: open Offline regions, wait for the list, then
  `adb shell uiautomator dump /sdcard/ui.xml && adb shell cat /sdcard/ui.xml`
  should show the status line ("N regions available") and the Download
  buttons, not "Loading the region list…".

## Known gaps

- **Other screens still rely on Compose's own events.** Only Offline regions
  and the first-start card report their changes to UiAutomation clients
  (above). TalkBack users are not affected elsewhere (Compose sends them
  events), but a UiAutomator test that waits for text on another screen can
  still read a stale tree after a change that opens no window; give that
  screen a `ReportContentChange` keyed on what it shows.

- **The sheet's grab handle is a 22 dp tall strip**, under the 48 dp
  target: a taller strip would push the sheet's content down, and one
  overlapping the content would take taps from its first row (the Close
  button). TalkBack users have its "Full height" and "Small" actions, and
  the sheet also moves by dragging its body.
- **Not yet checked with TalkBack on a device or emulator.** Everything above
  is built and unit-tested where it is plain logic; the screen-reader
  behaviour itself (reading order, the live region inside the merged turn
  card, pane titles) still needs a session with TalkBack. The emulator tests
  in CI do not run TalkBack.
- **The map itself is not accessible.** MapLibre draws into a GL surface
  with no accessibility nodes: roads, places and labels on the map are not
  read, and dropping a pin needs a long-press on the map. Search, the place
  card, saved places and the route sheet are the accessible ways in. A list of
  nearby places (from the offline index) for TalkBack users is a candidate.
- **No "where am I" summary** (current road, direction, next junction) on
  demand while walking; the turn card has the next maneuver only. Step-free
  walking routes (also bet #9) need routing work and are not done.
- **Voice guidance and TalkBack share the speaker.** With voice guidance on,
  live announcements stay quiet except for reroutes, but TalkBack reading a
  focused item can still overlap a voice prompt; Android has no shared queue
  between the two.
- **Transit line colours** come from the GTFS feed (route_color /
  route_text_color) and are drawn as given; they are not checked for contrast.
- **Contrast is checked against map area colours**, not against labels or the
  route line under a translucent panel (the blur averages them away), and not
  for the speed-limit sign's printed look (black on white by design).
- **Keyboard and switch access** follow from Compose's focus handling but
  have not been tested; there are no custom keyboard shortcuts.
- **Languages**: English only for now; content descriptions are written in
  code, not string resources, until the app is translated.
- The web prototype (`apps/web`) has its own tokens; the darker day muted,
  turn and ink colours above are Android-only for now.
