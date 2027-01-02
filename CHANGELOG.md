# Changelog

What changed in Orbit, newest first. Every push to `main` or `milestone-1`
adds a line under **Unreleased**; a release moves those lines under its
version. Format: [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).
Dates are UTC.

## Unreleased

### Added
- A cruise layer for driving without a destination: tap the mode chip while free-driving to turn on an ambient, calm HUD that shows the junction or exit coming up on your current road — with its name or number and how far off it is — and the nearest essentials ahead (fuel, charging, a rest stop), all worked out on the device from the offline map, with no route. It builds on free drive without changing it: the speed, the posted limit and the over-limit cue stay exactly as they were. Battery comes first — the layer recomputes only now and then as you drive rather than every second, and in battery saver it looks less far ahead and keeps to the single nearest essential. Leave cruise at any time and plain free drive carries on, nothing lost. (2027-01-01)
- Arrival times now adapt to how you actually ride: the app quietly learns, on the phone, how much quicker or slower than the map's assumed speeds you tend to travel on each kind of road — kept separately for each travel mode — and uses it to sharpen the estimated time on the route preview and while navigating. It is built only from the speeds already measured as you drive, never leaves the device, adds no network call or permission, and costs almost nothing in battery; with no history it behaves exactly as before and converges as you go. (2027-01-01)
- A richer drive map that still puts battery first: at night parks and woods now show in a readable green, water in a readable blue, and built-up, institutional and cemetery land separate from the bare land, so the map reads as a real city after dark while the calm dark look and the legibility of the HUD panels are kept. 3D buildings carry more height-based character — low blocks settle toward the ground and tall ones lighten into a skyline, with walls shaded darker than roofs and a crisper footprint edge, by day and night. And while you navigate, instead of a near-empty map the map now keeps a curated, zoom-tiered set of landmarks you steer by — transit, rail and metro stations, hospitals, places of worship, schools and colleges, malls and supermarkets, and parks, alongside the fuel, charging and parking stops — the most prominent showing from further out and more appearing as you zoom in. It is all map-style and palette work (fills, symbol tiers and building shading), so it adds no per-frame work on the drive. (2027-01-01)
- An iPhone app skeleton (`apps/ios`): a native SwiftUI shell that mirrors the phone app's design over the same shared core — offline region packs read from the same download contract and map files, an on-device map, route following and a drive HUD. It is an early, unbuilt scaffold laid out so a developer on a Mac can open and build it; it does not run yet. (2027-01-01)
- Offline region packs can now be served from a self-hosted mirror or CDN: the pack manifest can list alternative download bases, so you can host the packs on your own server and have the apps fetch and verify them from there, falling back to the default source if a mirror is unavailable. Every pack file has a stable, content-addressed name, so a mirror is a plain static file tree that is safe to cache indefinitely; there is a guide for standing one up. (2027-01-01)
- An electric-vehicle travel mode: pick **EV** to route on car roads with its own route options (keep off motorways to hold range, avoid tolls and ferries), the car marker, camera and arrival distance, and charging stops ahead drawn from the offline map — each a tap away from becoming a stop; set your range and charge to see the estimated charge on arrival too. No charger data is fetched online. (2027-01-01)
- Navigation: an arrow on the route at the next turn shows which way to go, following the road through the turn, round a roundabout or back through a U-turn. It is a lit-up piece of the route: wider than the route so it covers it, with a near-white core tinted with the route's colour, a thin edge and a soft glow in the route's colour (stronger at night, subtle by day, off in battery saver) over a faint shadow, rounded everywhere, with a big rounded head like the turn card's and a tail that fades in from nothing. It starts before the corner even where the junction is mapped a little past it, and shows through a building in front of the turn. It sits on a flyover or under it as the route does, grows in once when a new turn comes up, a soft light runs along it once then and once more about 60 m before the turn, and otherwise it stays still (no motion with animations off or battery saver). The part you have driven over goes grey with the route. Also on the car screen, drawn still. (2026-12-12)

- Outdoors: the map now draws cycle routes and foot and hiking paths in their own colours, and can shade a trail by its difficulty (hiking grade or mountain-bike grade) where the map data records it, in day and night themes with a consistent look. The route preview can show a small elevation chart for the selected route — the climb and drop over the whole way and a height-against-distance profile — once a region's routing data carries elevation. Place cards can show a short offline description of a place, with a Wikipedia credit, carried inside the downloaded region so it works with no network. (2027-01-01)
- Offline transit journeys can now walk the real pedestrian network — the walk to your first stop, the changes between lines and the walk from your last stop — instead of a straight-line guess, so a nearby stop or a tight connection is judged the way you would actually walk there. A step-free journey keeps to step-free paths and skips a change that can only be made by steps. Journey legs show the platform, the walking time each change needs, and whether a stop, vehicle or station exit is step-free. (2027-01-01)

### Fixed
- The drawn route now reads as smooth curves instead of a chain of short straight segments joined at visible kinks: the route line, its coloured speed stretches, the see-through line, the alternatives and the turn arrow all round their corners where a road genuinely bends, while real corners and junctions stay crisp and the line keeps to the road. It is worked out once when a route is built, never per frame, so it costs no battery, caps how much it adds so a long route stays light, and needs no new map data. (2027-01-01)
- The speed meter now shows the coasting speed (dimmed) while the position is being estimated through a GPS dropout, instead of blanking to "—" as if the speed were unknown while you are plainly moving. (2026-12-31)
- When the GPS signal weakens or drops out on the road, the car on the map now stays a car, pointing along the route and dimmed, instead of collapsing to a plain dot. (2026-12-31)

### In progress
- Elevated roads now show fewer, sturdier support piers and a softer ground shadow, for a cleaner, more solid 3D look.
- A plan for a richer 3D map (sculpted buildings, smoother drive motion) that keeps battery first; the drive camera's turn lean-in was tidied into one tested place with no change to how it looks or what it costs.
- Removed the README's older "web prototype" screenshots so every picture shows the real Android app.
- Groundwork for an iPhone app: the turn-by-turn guidance logic is now a shared cross-platform module, so the phone app and a future iPhone app can give identical directions from one set of code. (2026-12-20)
- A roadmap (`docs/ROADMAP.md`) and UX research (`docs/competitor-ux-research.md`): compete with the leading offline-map apps and win on design, battery and privacy. (2026-11-29)
- Building and publishing the worldwide packs, continent by continent.
- Checking on a phone that the bundled world map draws from inside the APK.
- Tooling: emulator test screenshots can be pulled out of CI for review, so map and drive-screen changes can be checked as images before a release.
- Tooling: a battery-benchmark harness that runs the published battery-measurement method on a connected phone — it records how much charge a drive uses and the app's CPU, GPS and wake-up time — so the battery claim can be backed with reproducible numbers.

## 1.1.76 — 2026-12-28

### Added
- See live transit departures and delays when you tap to check, on top of the offline schedules: each ride on a planned journey shows whether it's on time, running late or early, or cancelled. It only goes online for the one trip you ask about, never in the background, and the offline timetable stays in place when you're offline.

### Changed
- Refreshed the project README: a more visual layout with the screenshots near the top, a short highlights section, the current feature set (3D map and car, smooth flyovers, power-saving mode, smaller region updates), and up-to-date worldwide coverage (571 regions across 186 countries and all seven continents).

### Fixed
- The 3D car on the drive screen no longer shows as a flat top-down shape on phones set to a language whose number digits aren't 0-9 (such as many South Asian locales): the car now draws in full 3D while navigating regardless of the phone's language and digit settings.
- Elevated expressways in the 3D map now read as a smooth, continuous raised deck instead of a stack of thin plates stepping along the carriageway. A raised road now stays level for most of its length and comes down to the ground over a short slope at each end, rather than stepping the whole way. Downloaded regions get this when their map is rebuilt.
- The junction close-up under the turn card now appears with real lead time before a turn instead of popping up right at it: how early it opens scales with the road's speed, so on a fast road or expressway you see the junction well ahead, while in slow town traffic it still opens at the usual distance.
- The car on the map now looks three-dimensional from any angle, not just from behind: when you turn the camera round to look at it from the side or head-on, you see a real car front — windscreen, bonnet, grille and headlights — instead of the car flattening into a top-down shape.
- Smoother, more natural camera motion while driving: the map no longer zooms in and out on its own ("hunting") when your speed hovers around a threshold, such as in stop-start town traffic or a steady cruise — the zoom now holds until your speed really changes.
- Parking suggestions near your destination now appear earlier and stay put on the final approach, instead of popping in late when you're almost there — the speed pill and hazard notes no longer crowd them out of their spot.
- The moving car now stays on the road you're actually on instead of hopping to a road running alongside it — a service road, or a surface road beneath a flyover — when the GPS signal is noisy in dense, built-up areas.
- 3D buildings now stand at varied, plausible heights instead of all appearing as uniform low blocks: where a building's height isn't recorded in the map data — most buildings — the map fills in an estimate from its footprint rather than drawing it at a flat one storey. Downloaded regions get this when their map is rebuilt.
- Curved elevated roads in the 3D map now follow their bends as a smooth ribbon instead of looking faceted — a "block, block, block" along the curve. The raised carriageway is traced more finely in the map data, with no extra detail on straight stretches. Downloaded regions get this when their map is rebuilt.
- While driving, the part of the route you have already passed now trails behind your car as a quiet, faded line instead of a heavy grey band, so the bright line ahead stands out and the driven tail no longer looks like a leftover slab.
- The compass ring around your car on the drive screen now hugs the car instead of reaching out well past it on both sides; the red north marker, the left/right side marks, the ticks and the letters are all kept, just resized to sit closer in.

## 1.1.75 — 2026-12-23

### Fixed
- Elevated flyover ramps no longer show a gap between the ground and the raised road on your installed maps: the app now reads each map's own ramp-height scale, so ramps render at the right height on both existing maps and newer ones.

### Changed
- Your car now dims as it passes beneath a flyover or overpass it isn't driving on, so the bridge clearly reads as overhead instead of the car appearing to sit on top of it.
- 3D buildings, flyover decks and their support pillars now have gently rounded corners instead of hard square edges, so the raised world reads as a soft, modern city rather than a stack of cubes. The rounding is dropped in the flat, battery-saving map mode, where nothing is raised, so it costs nothing there.
- Elevated flyover ramps now climb as smooth inclines in the map data itself, not just the styling: the on- and off-ramps are built from fine one-metre steps at a hundred height levels, so a raised road rises and falls gently into the ground instead of looking like a stack of chunky blocks. The map data is rebuilt to take advantage of this.

## 1.1.74 — 2026-12-21

### Changed
- Elevated flyovers look smoother and lighter — raised roads rather than heavy blocks: the decks sit a little lower, their sides are softly shaded instead of hard walls, and the supports beneath read as slim posts.
- The driving car now sits on the road with a soft shadow, and stays a clear 3D car instead of a flat cutout when you look around — after tapping the compass or turning the map so the car faces across or toward you.
- Battery saver now also lays the map flat in 2D and uses a flat car while navigating and free-driving, on top of the lower frame rate and flat buildings it already applied, so the phone does less work. Turn-by-turn guidance stays fully functional.
- Updating a downloaded region now fetches only the parts of the map that changed when it was rebuilt, so a routine refresh is much smaller; the full map is still downloaded whenever that is not possible. Rebuilt region packs now include the small map-update file this uses.

## 1.1.73 — 2026-12-20

### Changed
- 3D map: stronger lighting and more solid buildings give the map real depth — buildings now look sculpted, with lit and shaded sides, instead of flat.
- Raised flyovers now float higher above the road below, and their on- and off-ramps climb as a smooth incline instead of a staircase of blocks. (Rebuild a downloaded region to pick up the smoother ramps.)
- Raised flyovers now read as one continuous raised road across joins and short gaps, instead of a section breaking off in mid-air before an interchange. (Rebuild a downloaded region to pick up the change.)
- The driving car now stays a 3D vehicle from every angle as you rotate the map.

## 1.1.72 — 2026-12-20

### Changed
- Drive: when you look around a tilted map while driving, your car now stands up as a real 3D vehicle instead of a flat drawing, and lies flat again when you turn the map so it would face sideways or toward you.
- 3D map: buildings now rise to varied heights even where their exact height isn't mapped, estimated from the building's type and footprint, so streets of low houses and tall blocks look different instead of one flat level. (Rebuild a downloaded region to pick up the new heights.)

## 1.1.71 — 2026-12-19

### Changed
- Battery: the map checks your position less often while you're parked and not navigating, and goes back to the usual rate the moment you move. (2026-12-18)
- Arrival time: while you're moving slower than the road normally allows, the estimated arrival now eases toward what you're actually doing instead of staying optimistic. (2026-12-18)
- On-the-way: each suggestion in the full list now shows a small “+ Add” hint, making it clear a tap adds that place as a stop.

## 1.1.70 — 2026-12-16

### Added
- Drive: a red Emergency button on the drive screen opens the emergency card (call, share your location, nearest hospital, police and fuel) without ending the trip; "Go" there makes it the new destination straight away. (2026-12-16)

### Changed
- Drive: "+N" on the on-the-way card opens all suggestions in their own panel (tap one to add it as a stop) instead of a cramped list in the corner. (2026-12-16)

### Fixed
- Region downloads for places with a car-free island just off the coast (Xiamen, in Fujian) or with no roads between their towns (Kivalliq and Kitikmeot, in Nunavut) get their updates again: the pack checks no longer mistake these for missing roads or missing map data. (2026-12-16)

## 1.1.69 — 2026-12-15

### Added
- The No GPS bar's (i), or a tap on "Rough position", now shows what the GPS is doing, ready to screenshot: "GPS: searching 3 min · no GPS fix since Orbit opened · 9 satellites seen, 0 used · strongest 22 dB-Hz", or that location is switched off on the phone. (2026-12-15)

### Fixed
- The GPS keeps searching without starting over when the position turns old or a rough position from another app or the network comes in, so after a long journey (a flight, a train) it can get its first fix; Orbit also checks the location far less often. (2026-12-15)

## 1.1.68 — 2026-12-15

### Changed
- No GPS (indoors, on a train): instead of the big waiting-for-GPS message, a slim bar beside "Show my position" says "No GPS yet" with Once (one rough position from Wi-Fi and the mobile network) and Always (Orbit asks by itself, at most once a minute, only while the map is open and GPS has no fix); while a rough position is shown the bar says "Rough position ±150 m · network". The (i) on the bar says what it does, and Settings › Privacy has the switch for it. Never in Private mode. (2026-12-15)

## 1.1.67 — 2026-12-15

### Fixed
- A map link from another app that opens Orbit from cold now shows the region that holds the shared place at once, instead of keeping the last region until the next GPS fix. (2026-12-15)

## 1.1.66 — 2026-12-15

### Added
- Indoors, while the map waits for GPS, "Show my position" now offers "Use Wi-Fi & mobile network": one tap asks the phone's network location for a rough position, shown as the blue dot with a circle as wide as it may be off ("About here (±150 m) from the network"); GPS takes over as soon as it has a fix. It never happens on its own, and the note under the button says the phone's location service may look up Wi-Fi and cell towers online. (2026-12-15)

## 1.1.65 — 2026-12-14

### Fixed
- With Delhi NCR and a state such as Haryana both downloaded, in Noida and East Delhi (inside the state's box but outside the state) the category chips, the first offline search results, speed limits and cameras, free drive and public transport used the state's map, which has nothing there; Delhi NCR's is now used wherever it covers you, and the state's again once you leave it. (2026-12-14)

## 1.1.64 — 2026-12-14

### Fixed
- Map: with Delhi NCR and a state or country region both downloaded, parts of Delhi NCR outside that state (such as Noida) could lose their buildings, street names and places and show only roads; Delhi NCR is now drawn in full wherever it covers the map. (2026-12-14)
- Tests: two emulator checks that failed now and then are steady again. The grey "old position" dot check now reads the screen once the map has drawn the change (a slow test phone took seconds per frame, so it read the frame before), with the same colour limits. The parking "+2" check taps "+2" again only when the box had moved off that spot at the moment of the tap (the box makes way for the speed sign and its notes), and still fails if the list does not open on a tap that landed. (2026-12-14)
- Indoors, where GPS can't see the sky, the blue dot no longer pretends an old position is current: it greys out, says how old it is when you tap "Show my position", and moves as soon as the phone knows a newer position. (2026-12-14)

## 1.1.63 — 2026-12-13

### Fixed
- Route options: the time label on the other routes ("+3 min") is a clean rounded pill again instead of a squashed, blurry oval, by day and by night. (2026-12-13)

## 1.1.62 — 2026-12-13

### Fixed
- Navigation: the small blue "P" parking sign in the suggestion box, its list and the arrival sheet no longer shows its letter pushed down and cut off at the bottom (it looked like a small "p"): the "P" now sits in the middle of the sign at every size and every font size setting. A stop's number in the trip's stop list also stays inside its circle with large font sizes, and grows a little with them like the other signs. (2026-12-13)

## 1.1.61 — 2026-12-13

### Fixed
- Navigation: tapping "+2" on the suggestion box bottom-left could open an empty list when the screen was crowded near the destination (the junction picture and the full speed panel showing): the list now opens as a sheet over the map whenever the box has no room for at least two places, with the same places, the same tap to add a stop or show it on the map, and Close or Back to close it. Nothing else on screen is shrunk or hidden for it. (2026-12-13)

## 1.1.60 — 2026-12-13

### Changed
- Navigation: parking near your destination is now one of the suggestions on the way, in the same small box bottom-left above the trip bar as fuel and service areas, instead of a large card under the turn instruction. Near the destination the nearest car park takes that box, with its distance to your destination and "+2" when there are more; tap the car park to see the detour and add it as a stop or show it on the map, or tap "+2" to see every car park, with the highway places that were showing there before. Elsewhere on a motorway the box can also show "+N" now, opening the other places ahead right there. (2026-12-13)
- Navigation: the suggestion box bottom-left (parking, fuel, service areas, tolls) is easier to read when it is squeezed beside your car: the name gets its own line (two if needed), the distance always stays on one line with its unit, and "+2" sits next to the sign instead of cutting the name short. A car park's tags (paid, underground…) are now in the list that "+2" opens, and that list's heading has its own line under the sign and Close, shortened to "Parking" when the list is narrow (TalkBack still says "Parking near destination"). The Back button closes that list too. (2026-12-13)

### Fixed
- Navigation and free drive: street, place and shop names on the map no longer run across your car and the compass ring around it, or under the buttons, speed sign and panels on the drive screen. A name that would be covered is shown further along its road, or left out while it would be covered. (2026-12-13)
- Trips with stops: the destination pin no longer hides a stop's number. When the pin marks the next stop it now shows that stop's number in its head, stop markers are drawn above the destination dot, and a stop right at the destination sits just beside it. The route overview now fits the route into the map you can actually see between the turn card and the trip sheet, however tall they are, and refits when they change size. (2026-12-13)
- The app's own drive test now checks that map names stay off your car only once the map has actually placed the clear zone around it, so the check runs on every test drive instead of passing or failing by timing. (2026-12-13)
- The app's own drive test checks that map names stay off your car early in the test drive, while the car is still on its way: run near the end, the car could reach the destination mid-check, when the app rightly stops keeping names off it, and the check failed for that. (2026-12-13)

## 1.1.59 — 2026-12-12

### Added
- Navigation: tap a service area, petrol, CNG or charging station in "Details of the highway ahead", or on the card bottom-left, to see how far ahead it is, which side of the road it is on and what the detour costs ("+3 min, +1.2 km", worked out on your phone), then add it as a stop without leaving guidance, with Undo for a few seconds (longer if you set a longer "Time to take action" in Accessibility settings); the sheet is now solid, so the turn card and map no longer show through it. (2026-12-12)

### Changed
- 3D map: flyovers now stand up at a believable height (about three floors on a main road) with a soft shadow below, and pillars once your map is updated. While you drive over one, the route and the car ride up on the deck. A route under a bridge or through an underpass stays one continuous, dimmed line instead of zebra-like stripes, with the deck drawn over it. Buildings look calmer: those without a known height are lower, all are slightly see-through, and taller ones are lighter in colour. All of it stays off with 3D buildings off and in battery saver. (2026-12-12)

### Fixed
- Map packs: when Geofabrik's region index cannot be reached, a pack rebuild now plans with the region list an earlier build kept (at most a week old) instead of stopping, and the index download retries on refused connections too. When no list is at hand, it says that the region list is missing instead of calling the regions unknown. (2026-12-12)
- Tests: the automated drive check that street names are drawn on the day map no longer judges a moment when the names are still appearing. It now waits until nearly all names on screen were already there a moment before, and looks at the screen once they have faded in; the names must still be placed and drawn as before. (2026-12-12)

## 1.1.58 — 2026-12-12

### Changed
- Driving: the speed, limit sign and speed notes now sit top-left, just under the turn card and anything below it, and slide along when a junction picture or panel comes or goes. The bottom-left above the trip bar now holds what is coming up along the road (services, fuel, tolls), which narrows or moves up so it never covers your car or its compass ring. Free drive is laid out the same way. (2026-12-12)
- Navigation by day: the turn card at the top is now light frosted glass with dark text, like the trip bar and the buttons, instead of a dark block over the bright map. The lanes, the junction picture, the satellite panel and the status bar icons follow it. At night it looks as before. (2026-12-12)
- Navigation: the turn card at the top is less see-through at night. The route and roads behind it had been running right behind the arrow and the road name; now they show only faintly. The junction picture sits on nearly solid glass, so map roads no longer look like part of the drawing. By day and in battery saver the card is unchanged apart from the junction picture's backing. (2026-12-12)
- Navigation: the car sits lower on the screen while you drive heading-up, just above the road name over the trip bar, so more of the road ahead shows and less of the road behind you. The compass ring around it still stays clear of the road name and the trip bar. (2026-12-12)
- Navigation: the direction signboard on the map at a junction now looks like a real road sign: crisp at every screen size, softly rounded corners, a thin border line set in from the edge as on highway signs, a soft shadow, and the place names fully inside with even margins. Before, its border was thick and blurry and long names ran into it. (2026-12-12)

### Fixed
- Map packs: Nauru's pack builds again. A data check measured the island against its whole sea area and turned away its complete map data; a country's own download now only has to hold data inside the country, and data cut out of a bigger download is still checked for how much of the area it covers. (2026-12-12)
- Navigation and free drive: after you look around the map and tap Re-center (or the overview closes), only one car shows. The car stays at your real position while the map glides back to it, and the car with the compass ring takes over once the map is there, instead of a second car appearing behind you on the road. (2026-12-12)
- After tapping the compass while driving, the car now lies flat on the road with the compass ring around it. Before, it stood up to the screen, so on a tilted, turned map it looked parked on a slope. (2026-12-12)
- Tests: the automated drive check that street names are shown on the day map no longer fails now and then on a slow test phone. It checks the same thing as before: the names must be placed, drawn and still there from one frame of the map to the next. (2026-12-12)
- The automated test drive's walking check no longer fails when a slow test phone drops the tap on the Walk tab: it taps again until Walk is chosen, and still fails if walking routes never come. (2026-12-12)

## 1.1.57 — 2026-12-12

### Changed
- Navigation: the turn card at the top is see-through frosted glass instead of solid dark, so the roads under it show through: clearly at night, a little less by day so its text stays readable over the bright map. It stays full width and dark, and the junction picture sits in a slightly lighter part of the same glass. Battery saver keeps it nearly solid. (2026-12-12)
- Navigation: the speed pill bottom-left stands upright: your speed on top, the speed limit sign under it, then the small text (the next limit change, the average-speed check or the trip's average). Over the limit the average speed and distance left grow at the bottom. Nothing is removed; the corner is narrower, so more of the map beside it shows. (2026-12-12)

## 1.1.56 — 2026-12-12

### Changed
- Navigation: the N on the compass ring around the car is red again, and the rim of the speed disc fills in green again, as thick as the old speed ring, so both look as they did before 1.1.55. Over the limit the disc still turns red with a white rim. (2026-12-12)

### Fixed
- Region maps: Taiwan and Dadra and Nagar Haveli and Daman and Diu can get map updates again. The checks a map passes before it is published no longer fail on a small island without a road to the rest, or on a region made of separate pieces, and they still stop a map that is missing part of its region. (2026-12-12)
- Tests: two checks that failed now and then are steady again. One of them found a real fault, now fixed: a change made just as the one before it was being saved (such as discarding a recording, or removing a place you had just added) could be left unsaved, so a discarded recording could be offered again the next time Orbit opened. (2026-12-12)

## 1.1.55 — 2026-12-12

### Added
- Navigation: when driving with a route, a small sign and a spoken "Railway crossing ahead" warn you about 400 m before a railway level crossing on your route, once per crossing. It is a safety warning, so Alerts only still says it and Mute stays silent. Only crossings marked on the map are shown, so an unmarked one gets no warning; it works with the region maps you already have. (2026-12-11)
- Navigation: when driving with a route, a small sign and a spoken "Speed breaker ahead" warn you about 200 m before a speed breaker on your route; bumps close together are one warning ("Speed breakers ahead"). It is said once, only when you are moving faster than 15 km/h, in Voice and Alerts only (Mute stays silent), and Settings › Voice & sound › Speed breaker warnings turns it off. It needs an updated region map, and only speed breakers marked on the map are covered, so an unmarked one gets no warning. (2026-12-11)
- Routes outside your downloaded regions: the route sheet offers "Download maps along the route" with the regions needed and their total size (an estimate from the start, the destination and the straight line between them until a route is known), and "Get this route online", which says it sends your start and destination to the routing server. A trip you chose to route online also reroutes online. (2026-12-11)
- A place outside your downloaded regions now offers its region's download on the place card. (2026-12-11)
- Settings › Privacy has three new switches, all off by default: "Online map outside downloaded regions", "Also search online as you type" and "Use online routing automatically"; each names the server and what it receives. If you had these on, a one-time card lists them and "Keep them on as before" turns them all back on in one tap. (2026-12-11)

### Changed
- Orbit now stays offline unless you tap something that says it goes online: the online map, online search, online routes and the automatic update check are off by default and can be turned on in Settings. Outside your downloaded regions you see the built-in world map with a download button, and search shows your offline results with a "Search online" button. (2026-12-11)
- The daily update check is now off until you turn on Settings › Updates › "Check for updates automatically"; "Check now" works with one tap either way. The region list is fetched only when you open Offline regions or start a download, no longer in the background for the download suggestions. (2026-12-11)
- Navigation: a calmer, more consistent drive screen, with nothing taken away. Your speed, the speed limit sign and the next limit change ("50 in 500 m") sit together in one pill at the bottom left, and the speed turns red only when you are over a signposted limit. Inside an average-speed check the pill shows your average so far and the distance left; otherwise its small text shows the trip's average speed, and the rim of the speed disc fills with your speed up to the limit. Over a signposted limit it grows two quiet rows with the trip's average speed and the distance left. (2026-12-11)
- Navigation: speed cameras, railway crossings, speed breakers, the start of an average-speed check and a limit change inside one show together as small notes stacked above the speed pill, the nearest at the bottom, instead of cards under the turn card. (2026-12-11)
- Navigation: the trip bar leads with the minutes left, then the arrival time and the distance, and a thin line along its top shows how much of the trip is done. End is a plain button and still asks before it ends the trip. (2026-12-11)
- Navigation: the compass ring with the left and right marks around the car and the route progress strip down the right edge (destination pin, the road ahead by expected speed, your position) are drawn in a lighter style. The current road name sits in a small pill centred just above the trip bar; in free drive it is in the same place, above Stop. (2026-12-11)
- Navigation: route overview, the speaker, search along the route and the compass stay on the map while you drive, and re-center joins them once you move the map; the speaker button moved there from the trip bar. Pointing a moved map north with the compass and then re-centering keeps the map north-up until you tap the compass again. (2026-12-11)
- Navigation: the junction picture now shows the roads that really meet at a junction, at their real angles (the flyover going straight on beside the service road you take, the side road to the right), instead of a guessed branch. A turn where the downloaded map shows no other road you could take no longer gets a picture that only repeated the shape of your own turn. Motorway exits, forks and roundabouts keep theirs. Works on routes planned on your phone with a downloaded map; other routes show the picture as before. (2026-12-11)
- Navigation: while you drive, the route is one indigo line with a white edge (a lighter indigo with a dark edge on dark maps; Blueprint and the two neon styles get their own colour that none of their roads uses), so it never looks like a main road. The estimated speed colours (not traffic) stay as a thinner stripe down its middle, and the part you have already driven turns grey. The map steps back while you drive without losing anything: grey roads, softer 3D buildings, and fainter water, peak and district names and house numbers. The straight line to the destination is now a thin dashed line, so it no longer looks like a second route, and it also shows in the route preview. Walking and cycling routes keep their own colour. (2026-12-11)
- Route preview: each other route option on the map now carries a small badge with its time against the chosen route ("+3 min"); tap the line or its badge to pick it. (2026-12-11)
- Navigation: a new turn card. It now sits at the top edge of the screen, full width, and stays dark by day and at night. The turn arrow is bigger and drawn in the shape of the junction: a fork shows both ways with the one to take bold, a motorway exit leaves the road it is on, a roundabout shows its exit number and the exit at its real angle, and a U-turn turns the way the route does. The distance is the biggest text, the road to take comes next and the instruction ("Turn left", "Keep right") is smaller above it. Lanes are shown at the bottom of the card, followed by the next turn ("Then turn left onto ..."), and the junction picture hangs right under the card instead of in a separate card. The satellite count stays at the top right of the card, smaller, and a tap still opens the satellite panel. When the GPS signal is weak, lost or switched off, the card now says so in a line at its bottom, and tapping that line opens the panel too. The panel can also be opened from Satellites in the route overview. (2026-12-11)
- Tests: the emulator drive's check for street names on the day map now holds the map still (as a driver does by dragging it, then re-centers) and waits for a map frame in which the street names have finished appearing, instead of judging whatever frame is on screen after a fixed time, so a slow emulator no longer fails it at random. (2026-12-11)

### Fixed
- Region maps: the nightly update of Delhi NCR no longer fails on its bus and metro timetables. Every update now keeps the published timetables as they are until an openly licensed feed is available. (2026-12-11)
- Navigation: fixed a crash that could happen when a trip ended, or a new route or the next leg replaced it, at the moment a new position arrived. (2026-12-12)
- Navigation: the app could stop responding when a trip ended while a position was being processed. Ending a trip, starting a new one or taking a new route no longer waits for that position; the trip ends right after it instead. This was seen once in an emulator test run, and its exact cause has not been proven. (2026-12-12)
- Tests: the emulator drive's check for street names on the day map now tells the day map by the map style's own background, plus a screen that is no longer the dark night map, rather than by the screen's average brightness alone, which a day map over a lot of water (canals) fell just under. (2026-12-12)

## 1.1.54 — 2026-12-11

### Changed
- Region pack builds can now update a region's map, place search, road features and routing while keeping its published public transport timetables exactly as they are, so a region whose timetables cannot be rebuilt right now still gets its other updates. (2026-12-11)
- Navigation: the speaker button on the trip bar now has three settings instead of two: Voice, Alerts only and Mute. Alerts only says no turns but still warns you of speed cameras, average-speed checks and speeding, so a quiet drive keeps its safety warnings. Your choice is kept for the next trip, and the car screen, the notification and Settings › Voice guidance use the same setting. If you had voice guidance turned off, it is now Mute. (2026-12-11)
- Navigation: when the next road has no name, the turn card, voice, notification and car screen now say which road to take: "Keep left onto the service road", "Bear left onto the slip road", "Bear right up the flyover", "Keep left into the underpass", "Keep right to stay on the expressway". Roads with a name are announced as before. Works on routes planned on your phone with a downloaded map. (2026-12-11)
- Battery: during navigation, satellite details are only tracked while the satellite panel is open; with it closed, the satellite chip on the turn card is updated only when its count changes. (2026-12-11)
- Offline directions and road-info (speed cameras, tolls, services) downloads are a quarter to a third smaller once your region is rebuilt: Amsterdam's directions are 10.4 MB instead of 15.4 MB. The files on your phone and routing are unchanged. (2026-12-11)

### Fixed
- The Nearby list in Offline regions now suggests the regions closest to you by their real borders: around Noida it lists Uttar Pradesh, then Delhi and Haryana, instead of Rajasthan and Uttarakhand, which only looked close on a rough outline. (2026-12-11)
- Navigation: while a new route is being found, the turn card now just says "Rerouting…" instead of still showing the old turn and its distance (like "0 m Turn left"). The voice stops giving the old turns, the junction picture goes away, and the notification, the car screen and the mini-map window say "Rerouting…" too. The next turn shows again as soon as the new route is ready; if none is found, the card says so. (2026-12-11)
- Navigation: when you drive on a road right beside your route (the expressway next to the service road you were routed along, or the flyover above it), the speed limit sign now shows the limit of the road you are actually on, once the app is sure you are on it, instead of the route's lower limit. (2026-12-11)
- Speed warning: being a little over an estimated speed limit (one guessed from the type of road, shown with a dashed ring) no longer turns the speed circle red or opens the over-limit panel. Only a signposted limit does that and sounds the tone; well over an estimate you still get the softer amber edge. (2026-12-11)

## 1.1.53 — 2026-12-11

### Changed
- Navigation: the satellite panel opens by itself once when you start a trip on your phone's GPS, under the turn card, and closes itself after 10 seconds (a touch starts the count again; with TalkBack on it waits for you). It does not open again on a reroute, when you come back to the app or after you close it, nor on a simulated drive; the satellite chip still opens and closes it. (2026-12-11)
- Navigation: while driving heading-up, the car now sits low on the map, just above the trip bar, so you see much more of the road ahead than behind. It stays clear of the bar, and opening the satellite panel or a junction picture does not move it. North-up and the route overview are unchanged; on the car screen the car also sits lower. (2026-12-11)
- The app no longer saves where you parked by itself at the end of a drive, because it can't tell your car from a taxi. A spot it saved that way is forgotten; one you saved with Parked here stays. To have it back, turn on Remember where I parked when a drive ends in Settings, or tap Parked here. (2026-12-11)

### Fixed
- Navigation: a trip started while the car is standing still now follows the car at street level at once, instead of staying zoomed out on the whole route until the car moves. The same after the route overview returns to the car at a stop. (2026-12-11)
- The thin line to your destination is no longer hidden behind 3D buildings and flyovers while driving on the tilted map. (2026-12-11)

## 1.1.52 — 2026-12-11

### Changed
- Offline search downloads are smaller again once your region is updated: Amsterdam's is 8.5 MB instead of 10.4 MB, Tokyo's 9.7 MB instead of 12.9 MB. The search file on your phone and searching are unchanged. (2026-12-11)

### Fixed
- Region pack builds count every file a region now publishes (the search index and its compressed copies) when checking GitHub's limit of 1000 files per release, so an over-full release is reported before it fails. (2026-12-11)

## 1.1.51 — 2026-12-11

### Fixed
- Directions now tell you to follow the road around a sharp bend before the next turn ("Follow the road right, then turn left"), on the turn card, the junction picture, the voice, the notification and the car screen, instead of showing only the turn that comes after it. (2026-12-11)
- Region pack builds: the search index writer is built and the published pack list is read once per run, instead of in every region job, so large runs no longer fail on download limits ("too many requests") or plan against a missing pack list. (2026-12-10)
- Region pack builds keep the search index writer's build downloads between runs, so a busy download server no longer stops a run before it starts. (2026-12-10)

## 1.1.50 — 2026-12-10

### Changed
- Offline place search now keeps one compact file per region, once its region is rebuilt: Amsterdam's takes 20 MB on the phone instead of 54 MB, with a smaller download and the same results. (2026-12-10)
- Category buttons such as ATM and Pharmacy now show those places as pins on the map for the area you are looking at, instead of opening a list; tap a pin for its details, tap the button again to hide them. The list of the nearest ones appears when you search for them, for example "atm" or "pharmacy near me". (2026-12-10)

## 1.1.49 — 2026-12-10

### Added
- Testing: the simulated drive in the automatic emulator test now shows and checks street names and route arrows. (2026-12-09)
- Testing: the automatic emulator test now waits for a map frame still being drawn before it checks that the map stands still, so the map worlds are held to the same limit as the default map (2 frames in 10 s). The extra frames it had counted for them were the last frames of the zoom, which take seconds each on the test emulator, not drawing at rest. When the map does draw while it should stand still, the test now lists what the map engine was doing (each frame, tiles, images, fonts, camera moves). (2026-12-10)
- Testing: the automatic emulator test now also opens a map link after a key press, and checks that the place card shows with no keyboard and no search panel. (2026-12-10)

### Changed
- Search: offline search opens almost instantly and uses much less memory and battery; needs the region to be updated. Regions get a ready-made search file, so their download grows a little. (2026-12-10)
- Transit credits: timetables under the German "Data licence Germany – Attribution 2.0" now also say "Adapted: trimmed to the region and dates", as that licence asks. (2026-12-10)
- Updates: the in-app update offer for an official release now shows the same short release notes as the store listing, so the fixes you will notice come first instead of being cut off. (2026-12-09)

### Fixed
- Testing: the automatic emulator test counts a region as installed without the new ready-made search file, which a region offers only once it is rebuilt; it notes whether the phone has it. A region served without that file had made every test wait 5 min and fail. (2026-12-10)
- A map link opened from another app on a phone used with a hardware keyboard or a D-pad now shows the place card, instead of putting the cursor in the search box and opening the keyboard and the search panel over the card. The search box still opens with a tap or the search key. (2026-12-10)
- Testing: the automatic emulator test now waits until the region's places are read before it times a search, and checks that read with its own limit, so a slow emulator no longer fails the search now and then. A "not responding" message from another app on the emulator (its home screen, just after start-up) is closed instead of blocking every test after it; Orbit's own still fails the test. (2026-12-10)
- Testing: the automatic emulator test of a new route after a wrong turn no longer fails now and then because the test car kept driving away from the new route while the slow emulator was still drawing it. (2026-12-10)
- Testing: the Region packs workflow tests now also run on pull requests, and a test that still described the publish step from before the main-only check is updated, so pushes to main no longer fail it. (2026-12-09)

## 1.1.48 — 2026-12-09

### Added
- Each phone type (ARM 64-bit, ARM 32-bit, x86 64-bit) now gets its own version number, which prepares for Orbit's own F-Droid repository; installed versions still update as before. (2026-12-09)
- Testing: the automatic emulator test now checks that street names, place names and icons are drawn on the map (it runs the map in a second emulator graphics mode, because the first one draws no names at all). (2026-12-09)

### Changed
- Battery: while you navigate or free drive, and in battery saver, phones with a 90, 120 or 144 Hz screen now run it at 60 Hz, which is still twice the rate the moving map draws at, so the map looks the same and the screen uses less power. (2026-12-09)
- Security: official releases can only be built from the main branch, and build tools are verified before use. (2026-12-09)
- Transit credits: timetables published under a Creative Commons Attribution licence now say "Adapted: trimmed to the region and dates" next to their credit, in About and on the transit screen. (2026-12-09)
- Tokyo public transport now uses Toei's openly licensed timetables (Toei Subway, Toei Bus, Arakawa tram, Nippori-Toneri Liner); Tokyo Metro and JR lines are no longer included because their data cannot be shared. (2026-12-09)

### Fixed
- Speed cameras: a camera's limit in miles per hour now shows as the right limit (for example 30 mph, not 18 mph), with no false "speeding" warning. (2026-12-09)
- Electric car: charging stations stay visible when the charge is low. Below the 10% safety margin the route says so and lists the nearest stations, and the highway card keeps naming the next one. (2026-12-09)
- Places: the "Open now" filter no longer judges places in another time zone by your phone's clock. Their hours are marked as not checked instead of the places being hidden as closed. (2026-12-09)
- Offline regions: a download stops if a region file is larger than expected, so a faulty server cannot fill your storage, and a damaged download no longer fails the same way on every retry. (2026-12-09)
- Settings: the "Local dev" server shortcuts and plain-HTTP access to local addresses are left out of release builds (they were for development only). (2026-12-09)
- Navigation: tapping the satellite chip on the turn card opens the satellite panel again once the trip has started. Where the screen has less room than the panel needs, it now opens anyway and its details scroll, instead of not appearing at all. (2026-12-09)

## 1.1.47 — 2026-12-09

### Added
- Map styles: six new worlds at the top of Settings → Map → Map style that change the whole feel of the map, not only its colours: Quest Map (parchment, ink-hatched woods, rippled water, spaced capital names), Neon Grid (glowing roads over a dark grid), Tactical (green on black with a grid), Cartoon (bright flat colours with bold outlines), Pixel Land (chunky pixel tiles in sixteen colours) and Rally (dark asphalt, painted lane lines and red and white kerbs). Their textures are drawn on the phone, nothing is downloaded, and the route, your position and warnings keep their own colours. (2026-12-09)

### Fixed
- Map: the map's drawing surface is now opaque, so places past the edge of the map data, and the see-through panels over them, no longer show up black or grey on some screens. (2026-12-09)

## 1.1.46 — 2026-12-09

### Added
- Public transport: the walks of a journey now follow the streets with their real distance and time where the region has offline routing (otherwise an estimate, marked as one), each walk has a "Walk" button for walking directions to the stop, the journey says which station entrance to use and which exit to leave by when the data names them, shows the minimum change time the timetable sets, and lists every leg compactly with its line, times and stops. (2026-12-09)
- Places: help improve the map by answering small questions about nearby shops and restaurants whose map data is missing a detail (opening hours, wheelchair access, the food they serve, the address), from a line on the place card or Settings → Offline maps → Help improve the map. Answers stay on your phone until you tap Send, then each goes to OpenStreetMap as a public, anonymous note for local mappers; nothing is sent in Private mode, and a question you answered or dismissed is not asked again. (2026-12-09)
- Electric car (Settings, Vehicle and trips, off until you turn it on): type your range on a full charge and the charge now, and car routes show the charge on arrival; when a route is longer than that, they list the charging stations along it you can reach while keeping 10% spare, with their operator, plugs and number of points where the map has them, one tap to add one as a stop. While driving on a motorway, the highway card says which charger is the last one in range. (2026-12-09)
- Privacy: every build of the app is now scanned for the code of 87 known tracking, analytics and advertising kits and for advertising-ID permissions, and built a second time to check it comes out byte for byte the same; the store listing now has an icon, a banner and screenshots, ready for F-Droid. (2026-12-09)
- Testing: the automatic emulator test now also opens the map style gallery and the Borders setting, shows the map in Ink, Paper, Blueprint and High Contrast and India's borders zoomed out over South Asia, and fails if a style does not draw in its colours or India view's lines are missing. (2026-12-09)

## 1.1.45 — 2026-12-09

### Added
- Map: the world map built into the app now carries India's borders for India view, so the full outline shows from the first start, offline too. (2026-12-09)
- Map: country borders, with a choice in Settings → Map → Borders: India view (India's borders as official maps in India show them, including Jammu & Kashmir, Ladakh with Aksai Chin, and Arunachal Pradesh), Local view (borders as mapped on the ground, disputed stretches dashed) or Neutral (only borders no country disputes). India view is the default when the phone's network, SIM or region is India, Local view elsewhere. India view and Neutral draw coarser lines that can sit up to about a kilometre off at street zoom; India's claimed lines appear once the app's built-in world map is updated. (2026-12-08)
- Car screen: the turn card now shows lane guidance when there are two or more lanes, with the lanes to take highlighted, as on the phone. Estimated lanes appear there too, with the same dashed outlines and ≈ mark so they never look certain. (2026-12-08)

## 1.1.44 — 2026-12-08

### Added
- Map: in the 3D map, raised flyovers now stand up off the ground as a deck at their own height, stepping down where they meet the road, by day and by night. It shows from street zoom, with the 3D buildings, once your city's map has been updated. (2026-12-08) In the map styles, the decks take the style's own road edge colours.
- Navigation: at forks and exits where the map has lane counts but no lane arrows (most of India), the turn card and the junction card now show estimated lanes, for example the left lane for a left exit off a three-lane expressway. They appear only where the lane counts add up, are drawn with dashed outlines and a small ≈ mark, are read out by TalkBack as estimated, and are never spoken by the voice. Routes planned on the device only. (2026-12-08)
- Map styles: pick from 12 looks in Settings → Map → Map style, each shown as a small preview in a scrolling gallery, from Ink (true-black land, easy on OLED batteries) and Paper to Blueprint, Atlas, Monsoon, Desert Road, Neon Night, Mint and High Contrast. Auto stays the default and switches day and night as before; any other style stays the same day and night, also while navigating. The route, your position and warnings keep their own colours, and the car screen keeps the usual day and night map. Built into the app, nothing is downloaded. (2026-12-08)

### Changed
- Downloaded regions take much less space on your phone: their search index, road details and routing data now stay compressed, so Amsterdam needs about 41 MB instead of 117 MB, and Delhi NCR about 70 MB instead of 168 MB. Routes and search results stay the same. Regions already on your phone shrink at their next update. The sizes shown before a download, also for the regions on a route, count the smaller size. (2026-12-08)
- Map: the 3D map of Delhi NCR shows many more buildings, including ones that were missing from OpenStreetMap; very small sheds are left out. It comes with the next update of the Delhi NCR map. (2026-12-08)
- Map: the credit line on the offline map now also names Overture Maps, whose building outlines some city maps use. (2026-12-08)
- The emulator test's drive and reroute pictures now run with animations on, as on a phone, so they show the car gliding between positions instead of jumping (2026-12-08)

### Fixed
- Navigation: where a service road runs beside the main road, or a flyover over another road, Orbit now works out which one you are on from your heading, speed and how you got there. It reroutes and says so as soon as you really leave the route, and no longer says "Rerouting" while you are still on it. In free drive the car and the road name follow the road you are on. (2026-12-08)
- Search: everyday Noida and Delhi NCR searches find the right place more often offline: a town typed first ("gurugram sector 29", "noida 201301"), short forms like "gn" and "jln", words run together like "mallofindia", house numbers in a block, and Noida sectors that had no place on the map (after the Delhi NCR pack is next updated). (2026-12-08)

## 1.1.43 — 2026-12-08

### Fixed
- Navigation: the U-turn arrow now turns the way the route does. Where a turning loop or slip road takes you back to the left in a country that drives on the left (or the other way round), the turn card, the notification and the car screen no longer show the opposite U-turn. (2026-12-08)

## 1.1.42 — 2026-12-08

### Fixed
- Navigation: no more short stretch of route behind the car that is not grey, which could show at higher simulation speeds or just after the map switched between day and night. (2026-12-08)

## 1.1.41 — 2026-12-08

### Changed
- Navigation: the L and R marks on the compass ring around the car are now drawn like the ring itself, a short bright arc at each side of the car with a plain letter, instead of blue badges (2026-12-08)

## 1.1.40 — 2026-12-08

### Fixed
- Navigation: in a tunnel, the route ahead of the car no longer turns grey as if already driven; the grey ends under the car there too. (2026-12-08)

## 1.1.39 — 2026-12-08

### Changed
- Navigation uses a little less battery while driving: on 120 Hz and faster screens the moving map wakes the phone only for the frames it draws, and each frame does less work. (2026-12-08)

## 1.1.38 — 2026-12-08

### Fixed
- Navigation notification: the turn arrow now sits as a white arrow on a dark tile, so it is easy to see on any lock screen or notification colour and is no longer cut off at the edges. (2026-12-08)

## 1.1.37 — 2026-12-08

### Fixed
- Speed sign: in India a residential street or small local road with no limit in the map data is no longer estimated at the open-road 70 km/h; small roads are estimated at 30–50 km/h. When navigating in a downloaded region, an estimated limit now uses the kind of road you are actually on and whether it runs through a built-up area, instead of guessing them from the typical speed (2026-12-08)

## 1.1.36 — 2026-12-08

### Fixed
- Lock screen and notification: the marker on the trip bar showing how far you have come is now a small car heading towards the destination, instead of an arrow pointing up (2026-12-08)
- Navigation: the driven part of the route now ends right under the car and moves smoothly with it, instead of trailing behind in 25 m steps; the faint see-through route ahead starts at the car too (2026-12-08)

## 1.1.35 — 2026-12-07

### Fixed
- Navigation: on a service road beside your route the car no longer hops between the road and the route line every second; it stays on one (and still leaves the line within a second or two when you really take an exit), the turn card only says "Rerouting…" when a new route is actually on its way, and after a new route that starts on the nearest road (from a car park, say) a dotted line links the car to it until you reach it (2026-12-07)

## 1.1.34 — 2026-12-07

### Fixed
- Route options: the whole route now stays in view above the route sheet when the sheet grows after the options appear (cameras and tolls loading) or is dragged, until you move the map yourself (2026-12-07)
- Navigation: queuing slowly for a U-turn through a median gap no longer skips the "Make a U-turn" instruction, and a GPS position that drifts across the median no longer throws the car onto the other side of the road and back; on a route that turns back along the same road the car swings round the way traffic turns (to the right in India); and walking back along your route, your position now follows you instead of staying up to 25 m ahead and then jumping back (2026-12-07)

## 1.1.33 — 2026-12-07

### Fixed
- Navigation: the car now follows the road smoothly through turns and curves instead of sliding and swinging at each GPS update, with the map turning together with it; guidance no longer shows "Rerouting…" or gets stuck on "Turn … 0 m" while you are on the route (beside a parallel or service road, after a reroute while moving, or after a turn with weak GPS), and a reroute is only asked for once you have clearly left the route (2026-12-07)
- Navigation: the trip progress bar beside the map no longer starts again from the bottom after a reroute or a stop; it keeps what you have already driven on the trip, and TalkBack reads the share of the whole trip (2026-12-07)
- Speed warnings: where the map has no speed limit, expressways and national highways in India no longer show a city-street 50 (expressways now show about 100, or 80 inside a city), free drive reads the limit from the road you are actually on, and driving well over an estimated limit now lights the screen edges in a softer amber, without a tone, while a posted limit keeps the red glow and tone (2026-12-07)
- Widget, quick-settings tile and notifications: the home-screen widget can no longer make saving Home or Work fail, a region download that Android stops in the background now says it is paused and how to continue, each finished region keeps its own notification, "Map updates available" goes away once you open Offline regions, the tile no longer shows a free drive as running when it could not start, and with sensitive content hidden the lock screen no longer shows road names (2026-12-07)
- Map: buildings with no recorded height now stand about three floors tall in 3D instead of looking like flat 5 m slabs (2026-12-07)
- Navigation: tapping the compass while driving turns the map north-up (or back) smoothly at once instead of a second later in one jump, and the car keeps pointing the right way on it, also while stopped; walking directions keep the map north-up again instead of turning it with every step (2026-12-07)
- Navigation: on a route that turns back the way it came (a U-turn), the car and the map now swing round instead of flipping in a single jump, and the trip progress bar no longer drops to the bottom for a moment after a stop, a skipped stop or a new destination (2026-12-07)
- Battery: the moving map no longer keeps drawing while Settings or Offline regions covers it during a trip, and between frames it wakes the phone far less often on fast 90-144 Hz screens (2026-12-07)
- Navigation: the car now stays on the route line through bends and points along the road it is on, instead of pointing across a coming bend and seeming to sit beside the line, also with animations turned off; a small sideways kink in the drawn line no longer leaves it sitting crooked on a straight road; a skipped moment of drawing at speed no longer leaves it turned off the road, and at a sharp bend it no longer jumps ahead into the bend and back (2026-12-07)

### Added
- Region builds can add open building footprints from Overture Maps where OpenStreetMap has few buildings mapped, so more of the 3D map shows buildings (off until enabled for a region) (2026-12-07)
- Drive screen: the compass ring around the car now also marks your left (L) and right (R), so north, south, east and west read against your own sides (2026-12-07)
- Driving map: on a downloaded region the route now goes under the flyovers it passes beneath (the flyover is drawn over it), rides on top of the flyovers it takes with a soft shadow underneath, and shows as a dashed see-through line through tunnels and underpasses; where a flyover or a building would cover the route ahead, a faint see-through line of it still shows on top, so you can always see where to go and tell at a glance whether you go over, under or through; the route stays one smooth line, with no dark rings where its colour changes (2026-12-07)

## 1.1.32 — 2026-12-07

### Fixed
- Routes: a start or destination far from any road in your downloaded regions now gets a clear message saying how far (or the online route, where online routing is allowed) instead of a route that ends kilometres away; turning on Private mode during a trip with Routing set to Always online stops online rerouting at once; changing travel mode or stops quickly no longer keeps you waiting for older route requests; trips with several stops across regions are no longer refused as having no road between the regions; and there are clearer messages when the phone runs out of memory for a route or no online routing server is set, a Shortest walking choice that is only shown when it applies, and distances and times that include the short links between regions (2026-12-07)

## 1.1.31 — 2026-12-07

### Fixed
- Trips with stops: guidance carries on to the next stop after each one, also with Orbit closed, a last stop near the destination no longer ends the trip early, and when no route on can be found the trip ends and says so instead of freezing; the emergency card finds the nearest help once your location arrives and as you move; arrival times after midnight show "+1"; the car screen's arrival time matches its minutes; the trip list always matches what is saved and a trip saved after a crash is kept; "Walk back" no longer leaves Orbit in Walk mode after a restart (2026-12-07)
- Offline transit: times after midnight show "+1", times are labelled with the region's time zone when your phone is set to another one, a start or destination with no stop within walking distance now says so, long train and coach trips and the last night of a timetable are found, journeys via a metro entrance show the right walking time, and a timetable that is too large, damaged or needs a newer app shows a clear message instead of crashing or asking you to download the same file again (2026-12-07)

## 1.1.30 — 2026-12-07

### Fixed
- Pack builds: the Overture places step no longer dies at exit after writing its output, which made a build fall back to OSM-only places now and then (2026-12-07)
- Web preview: search keeps Hindi, Japanese and Thai words intact, error text is readable in the day theme, and the development transit relay no longer forwards browser cookies or addresses (2026-12-07)
- Offline search: Japanese, Thai and South Indian place names no longer get mixed up with different words that look alike without their accents (2026-12-07)
- Links and imports: a disguised short link can no longer send Orbit's lookup to another website, a place name opened from a link or shared text is searched offline with online search only offered, GPX files keep their point times in every common time format, plus-code map links and links with a stray "%" open at the right spot, opening the same track file twice no longer duplicates it, and saved-places exports stay readable when a name contains unusual characters (2026-12-07)

## 1.1.29 — 2026-12-07

### Fixed
- Offline regions: downloading or updating a region no longer fails its check or breaks while new region files are being published, and a region can no longer go back to older map data or disappear from the list after an update to the region files. (2026-12-07)
- Offline regions: a region download that found a file already replaced on the server now fetches the new region list and continues instead of failing (2026-12-07)
- Offline transit: bus and train times in regions whose timetables use another time zone (such as Delhi NCR and São Paulo) were hours off; they now show in the region's local time once the region is updated, and timetables without an open licence are no longer included. (2026-12-07)
- Region updates now stop, keeping the current download, when a new build is missing part of the map, has much smaller files, or loses its transit timetables. (2026-12-07)

## 1.1.28 — 2026-12-07

### Fixed
- Updates: an update offered before a newer version came out no longer fails to download, an update that finished downloading is still there after Orbit restarts, the installer screen no longer leaves the update stuck at "Opening the installer", the official app always checks the official update server and no longer turns update checks back on after you chose none, and a copy of Orbit signed differently is no longer offered updates it cannot install. (2026-12-07)
- Private mode now also stops the map fetching label fonts from a custom glyph server you set (the setting is hidden while it is on), and the emergency card and SMS give location accuracy in your chosen units, such as feet or yards. (2026-12-07)

## 1.1.27 — 2026-12-07

### Fixed
- Turn-by-turn: guidance no longer gets stuck on a turn you already took (for example at a tunnel exit); it finds a new route from where you are. A trip started after a simulated drive no longer says a later turn at the start. When no new route can be found, the turn card says so instead of "Rerouting…" forever. (2026-12-07)
- Voice: no more "onto Take the exit on the right" on unnamed exits and roundabouts, no "Then exit the roundabout" after "take the third exit", and the first prompt of a trip is no longer lost when the voice is still starting up. (2026-12-07)

## 1.1.26 — 2026-12-07

### Fixed
- Battery: the app could freeze when a break reminder came due during a long stop; a free drive now ends by itself after 15 minutes parked or without GPS; and track recording and the car screen's map use less battery (a recording's notification also goes away when Orbit is swiped away, and follows battery saver in the background) (2026-12-07)

## 1.1.25 — 2026-12-07

### Fixed
- Track recording: a recording now keeps going with the screen off (with a "Recording a track" notification you can stop it from) and is kept if Orbit closes or the phone switches off, so you can continue or save it next time; a break in the recording is no longer joined by a straight line or counted in the distance (exported files keep the parts apart); a simulated drive is no longer recorded; and recorded tracks now include elevation (2026-12-07)
- Emergency card: "Where you are" and the SMS now use only a real GPS position, never a simulated drive's; an old one is marked "Last known, 12 min ago, ±40 m" and the SMS says "as of" that time. Trips started from the car, or whose phone screen was closed before the end, are now kept in the trip diary and remember where you parked; turning on Private mode at any point keeps that trip out of the diary; "Show on map" for a trip no longer saves a copy in Tracks (2026-12-07)
- Trip cost: CNG consumption in miles per kg was counted about 2.6 times too high; a blank currency symbol now follows your phone's region, not the country you are driving in; monthly totals add up each currency on its own; Settings search finds "currency"; Reset to defaults now also resets the vehicle, the trip diary switches, Terrain and Check for map updates (2026-12-07)

## 1.1.24 — 2026-12-07

### Fixed
- Accessibility: with TalkBack, the turn card now reads landmarks and walking notes such as "Steps ahead" (each walking note is announced once), the speed-camera glow no longer hides your position, route cards say "Best route" or "Route 2, 4 min longer", and stop buttons that cannot move say they are disabled; with large text, route times, arrival figures and place names wrap instead of being cut, and the turn card in landscape leaves out the "Then" hint and then the lanes rather than cutting off the road; small links and the recording pill are easier to tap; and some blue, orange and red text on light panels is darker and easier to read (2026-12-07)

## 1.1.23 — 2026-12-07

### Fixed
- Day and night: the map on the car screen stops using the online map as soon as Private mode is turned on (and not before the first-run screen is closed), follows theme changes from the phone at once, turns dark at sunset instead of up to 15 minutes late, and stays dark when the car is in night mode; the phone's map no longer starts light at night before your position is known (2026-12-07)

## 1.1.22 — 2026-12-07

### Fixed
- Trips on the car screen: guidance no longer stops at junctions with lane information, starting a trip during a free drive now ends the free drive instead of leaving the car screen stuck, a trip started in the car now ends at the destination with "You have arrived" even while another app fills the car's screen, a trip stopped from the phone's notification is fully ended, closing the picture-in-picture map no longer ends a trip, location allowed from the car takes effect at once, and muted guidance no longer lowers the music (2026-12-07)
- Saved places: a shop or pin right next to a saved place no longer shows as that place or overwrites its name and position when you save or import it, and Private mode no longer keeps your recent destinations (2026-12-07)
- "Open now" on a place card is shown only for places in your time zone, changes by itself at opening and closing time, and is no longer wrong for hours missing a ";". Imported tracks not saved as UTF-8 keep their letters, track and place files built to overload the phone are refused, and a large unrelated file in a Google Takeout zip no longer stops the import (2026-12-07)

## 1.1.21 — 2026-12-07

### Fixed
- Region downloads: a large one waiting for Wi-Fi no longer holds up the others, terrain updates are now downloaded with the rest of an update, the download notification shows the region that is downloading, and an update stopped by closing the app no longer leaves the old map taking up space (2026-12-07)
- First start: a failed download of your area now says why and offers Retry or another area instead of "Starting…" forever, a download stopped when the app was closed can be continued, and Private mode can be turned on before anything goes online (2026-12-07)
- Offline, regions on your phone no longer show a false "Update available", and "Update all" says it needs a connection instead of starting downloads that fail (2026-12-07)

## 1.1.20 — 2026-12-07

### Fixed
- The first search in a big region is faster and uses much less memory, says "Reading places in …" while it gets ready, and shows the results by itself once they are found (2026-12-07)

## 1.1.19 — 2026-12-07

### Added
- Settings › Privacy › Went online shows what, if anything, went online: by day and reason, with each server's name and how many requests, never what was sent. Kept only on this phone for 30 days, not saved in Private mode, and you can clear it (2026-12-07)

### Fixed
- On foot and by bicycle, your position and the distance to the next turn no longer stay frozen for a while after you stop and walk or ride on, and the blue dot on the map follows a walker too (2026-12-07)
- On foot, the arrow now shows the way you face, and walking back along the route is shown, so you can see when you are going the wrong way (2026-12-07)
- On foot and by bicycle, "Then …" only names a turn that follows closely, not one 300 m away, and the junction close-up no longer appears (2026-12-07)
- The break reminder ("You've been driving…") is no longer given on walks and bicycle rides (2026-12-07)
- On foot and by bicycle, a wrong turn is noticed sooner and a new route found, and a walk now ends at the destination rather than 25 m before it (2026-12-07)
- Public transport planning no longer closes the app when the timetable has something it cannot use; it shows a message instead (2026-12-07)
- On a walk with stops to a metro station, a new route after a wrong turn still leads to the chosen station entrance (2026-12-07)

## 1.1.18 — 2026-12-07

### Added
- If your phone limits Orbit's battery use, the route screen says once that some phones stop navigation in the background and links to the setting that lets Orbit keep running (2026-12-07)

### Fixed
- Two-wheeler routes no longer assume a top speed of 45 km/h, so arrival times on faster roads are no longer too long (2026-12-07)
- Speed cameras on the other side of a divided road, or tagged for the other direction, are no longer announced (2026-12-07)
- With Always online routing, the travel mode's settings and your route options (such as avoiding tolls, the easy route and two-wheeler speeds) now apply too, as they do with on-device routing (2026-12-07)
- Two-wheeler routes keep off roads closed to motorcycles, such as many expressways, once your region is updated (2026-12-07)

### Changed
- A change to how regions are built is now tested on the emulator with a test region it built itself, not with the region already published (2026-12-07)

## 1.1.17 — 2026-12-07

### Added
- Skip next stop: on a trip with stops, the route overview has a button that drops the next stop and finds the route on through the stops after it. If no route is found, the trip stays as it was (2026-12-07)
- The guidance notification has a Mute button (Unmute while muted), the same as the one on the map and the car screen (2026-12-07)
- While guiding, losing the GPS signal shows "GPS signal lost": the speed reads "—", the car is greyed and no speeding warning is given until the signal is back. If the phone's location is switched off, Orbit says "Location is off. Turn it on to keep guiding.", also when it is already off as the trip starts (2026-12-07)

### Changed
- Orbit finds a new route only when you stay off the route for a few seconds, not on one jumpy GPS position, and no longer when you leave the route's lane but stay on the road. New routes after a wrong turn come faster because only one route is asked for (2026-12-07)
- With Always online routing, a new route after a wrong turn now keeps the stops still ahead, as on-device routing does (2026-12-07)

### Fixed
- Adding a stop, skipping a stop, Go there instead and carrying on after a stop no longer end the trip without a word. Before, the trip diary saved half the trip, the break reminder was cancelled and the parking prompt came up (2026-12-07)
- Driving, Orbit no longer says you have arrived while a turn is still ahead near the destination. It now says "You have arrived" when you get there, also with the screen off (2026-12-07)
- Ending a trip from the notification now ends it fully: the old route leaves the car screen, the voice is released and regions can be deleted again (2026-12-07)
- A new trip no longer starts with a wrong reroute from where the last trip ended, which could replace the route you picked (2026-12-07)
- The same speed camera is no longer announced again after a new route (2026-12-07)
- At a roundabout the turn card, the notification, the car screen and the voice now say which exit to take ("Take the 3rd exit"). Before, the exit number was lost (2026-12-07)
- The last spoken direction before a turn says it without a distance ("In 200 metres, turn left", then "Turn left"), so you know it is now. Before, it said "In 100 metres" right at the turn (2026-12-07)
- The last directions before you arrive no longer end with a muddled "Then your destination is ahead" or "Then You will arrive" (2026-12-07)
- Speed camera, stop, average speed, reminder and free drive messages now lower your music while they are spoken, as the turn directions do, and no spoken message talks over a phone call. A turn direction is no longer held up behind a longer message (2026-12-07)
- The "GPS lost — estimating" chip shows only while Orbit is estimating your position, not after it has stopped (2026-12-07)

## 1.1.16 — 2026-12-07

### Changed
- On Settings and Offline regions, Orbit stops using the GPS once it knows where you are, and starts it again when you go back to the map. It keeps going while a track is recording (2026-12-07)

### Fixed
- Speed camera warnings in a free drive, and spoken directions on a trip started from the car screen, now keep speaking when Orbit on the phone goes to the background or the screen goes off. Before, the first time that happened switched the voice off for the rest of the drive (2026-12-07)
- With Orbit in the background or the screen off, the voice engine is switched off 30 seconds after you arrive or a trip or free drive ends. Before, it stayed loaded until Orbit was next opened and closed (2026-12-07)

## 1.1.15 — 2026-12-07

### Added
- Settings › Privacy › Clear map cache removes the online map areas and label fonts kept on the phone and says how much space that freed. Downloaded regions, saved places and tracks stay (2026-12-07)

### Changed
- In Private mode, the recent-apps screen shows a blank card for Orbit instead of the map, on Android 13 and later. Screenshots still work (2026-12-07)
- A copied plus code is marked as private, so Android 13 and later do not show it in the clipboard preview (2026-12-07)
- Online search and routes, the region list and downloads, timetables and map reports now carry the same plain "Orbit" User-Agent as the map and the update check, with no version; before, they named the app's version or the HTTP library (2026-12-07)

### Fixed
- Orbit opens a GPX or KML track only when another app shares the file itself, not a path to it, so no app can make Orbit read its own private files. A path gets a message saying to share the file instead (2026-12-07)
- The Trips page says when the trip diary is off, with a button to turn it on, also when it still lists older trips. Before, new trips stopped being kept without a word after the update. The diary stays off until you turn it on (2026-12-07)
- "Drive" or "Navigate home" from a shortcut, the widget or the tile, when Orbit was closed and location was not allowed yet, now starts once you tap Allow, instead of saying that location is off. It also waits through a font size or language change while the question is open (2026-12-07)
- Offline regions no longer shows a red "Could not load the region list" when you are offline and a list is already loaded; a quiet note says which list is shown (2026-12-07)
- Retry and Update all on Offline regions show that they are checking the region list, and Update all waits for it a few seconds at most, then goes on with the list it has (2026-12-07)
- The directions sheet no longer shows an empty grey line under the destination's name when there is no place kind and no distance yet (2026-12-07)
- After the update, the "Map updates available" notification is not shown again for updates it already announced (2026-12-07)
- Offline search puts the place you mean first in more Delhi NCR searches: "aiims delhi" finds the institute before the metro station at its gate ("aiims metro" still finds the station), "amrapali" the Amrapali societies around you instead of a shop of that name 20 km away, "fortis gurgaon" the Fortis Memorial Research Institute in Gurugram instead of the Fortis hospital in Delhi, and "reliance smart" the stores now called Smart Bazaar. One place listed under its name and its name with the town ("Ambience Mall" and "Ambience Mall, Gurugram"), or under its full name and its initials ("JIIT"), is one result; branches of one name further apart stay separate. On the 378 Delhi NCR test searches, the right place comes first in 99.2 % instead of 97.1 %, and no kind of search got worse (2026-12-07)
- Offline search finds Noida and Gurgaon sectors that the map has no place for but addresses name, such as "sector 63 noida", and a mall or hospital whose business listing was put kilometres away (Pacific Mall in Ghaziabad, Metro Hospital in Noida) now shows once, at the right spot. Both need the region's search pack to be updated (2026-12-07)

## 1.1.14 — 2026-12-06

### Added
- A Coworking chip under the search box lists the nearest coworking spaces in the downloaded region. It finds places tagged as coworking in OpenStreetMap and, from the added business listings, places filed as coworking or whose name says so: Delhi NCR has 134, 12 of them tagged in OpenStreetMap. A region downloaded before this update says that updating it adds the chip instead of showing an empty list (2026-12-06)
- Offline search finds housing societies and apartment complexes by name (for example Galaxy Vega, Aditya Celebrity Homes) once the region's pack is updated, also when the society is mapped as a single building; results call them "Residential". Typing "society" or "apartments" after the name works too, and a society can say where to look ("apollo pharmacy galaxy vega"). A region's search download grows by about 2 % (2026-12-06)
- Offline search finds more everyday places in Greater Noida West, Noida, Delhi and Gurgaon once the region's pack is updated: named chowks and roundabouts ("Ek Murti Chowk", "IFFCO Chowk"), markets, gyms, campus grounds (AIIMS), bird sanctuaries and wetlands, hostels and PGs, named service roads and flyovers, and PIN codes ("201318" finds Greater Noida West). New search words: market, salon, PG, bakery, sweet shop, dentist, "medicine" and "dawai ki dukan", Hinglish "kahan hai", bank short names ("sbi atm", "hdfc atm") and "gnw", "kp 3", "igi t3" (2026-12-06)

### Changed
- Region packs: each region in packs.json carries `built_at`, the UTC time its files were built, next to `version` (the date of its OpenStreetMap data), so a rebuild from the same data can be told apart. Optional: regions without it, and older apps, work as before (2026-12-06)
- Online search: matches more than 150 km from the map are no longer listed straight away. With nothing nearby the list says "No matches nearby online" and offers "Show results farther away (3)"; with matches nearby the far ones wait behind the same row instead of being listed under them (2026-12-06)
- Free drive draws the map at most 30 times a second while the car moves (20 in battery saver), as a car trip does, instead of up to 60 (30): half the map frames on a 60 Hz or faster screen, since the follow camera glides without a pause while moving (reasoned from the frame cap; not measured on a phone) (2026-12-06)
- The countdown bar on the drive screen's turn card glides at most about 30 times a second and redraws only itself: about 13 screen updates per GPS fix instead of 25 on a 60 Hz screen and 50 on a 120 Hz one, and nothing is recomposed per frame (counted on a simulated clock in a unit test; not measured on a phone) (2026-12-06)
- The trip diary is off until you turn it on (Settings, Vehicle and trips), so no list of where you went is kept unless you ask for it; trips already in the diary stay (2026-12-06)
- The privacy charter now lists every request the app can make with exactly what each one sends, the User-Agent included, and everything Orbit keeps on the phone and how to remove it (2026-12-06)

### Fixed
- The weekly map update notification also announces a region rebuilt from the same map data, for example Delhi NCR republished with new search places under the same 1 Dec 2026 date: it went by the region's version (the date of its OpenStreetMap data), so once that date had been announced a republish was never announced. It now goes by the files that would be downloaded, and each change is still announced once (2026-12-06)
- Offline regions no longer offers such an update as "Newer data (1 Dec 2026)", the date already installed: it says what changed and, when the region list says, when it was built, for example "Updated place search (built 6 Dec 2026)" (2026-12-06)
- Retry on a failed region download reads the region list again and fetches the files listed now, instead of the ones listed when the download was first requested, which fail their checks once the region was republished; offline it goes on with the list it has (2026-12-06)
- Offline search finds the places a region gained since you downloaded it once you update it, also when the app had been open for a long time: Offline regions read the region list once per app start and kept it, sometimes for days, so a region republished under the same date (Delhi NCR gaining coworking offices such as WeWork) showed no update, or an update fetched the older files. The list is read again when Offline regions opens and before an update starts if it is more than ten minutes old, and a search on screen is asked again when a region's search file changes (2026-12-06)
- Offline search understands short forms and category words in the published app too ("cp" for Connaught Place, "coworking", "petrol pump"): the release build could not find its word list, so only test builds had them (2026-12-06)
- Search: a famous temple, mosque, monument, park or hospital now comes before the metro station or bus stop named after it: "Akshardham" and "Jama Masjid" find the temple and the mosque first, while "Akshardham metro" still finds the station. Places with their own encyclopedia entry rank higher (550 in Delhi NCR). On the 154 Delhi NCR test searches, the right place comes first in 99.4 % instead of 97.4 % (exact names 88 % → 100 %, misspellings 93 % → 100 %; searches written before looking at the data 92.9 % → 96.4 %), and no kind of search got worse (2026-12-06)
- Search: one business listed twice under slightly different names is now one result: a plural or singular, spacing, punctuation, "Pvt Ltd", "Coworking Space" or the town at the end no longer make two entries for places within 100 m of each other, and one listing put at two spots with the same street address is kept once. The other spelling still finds the place, and the entry kept takes the phone, website and address the other had. Delhi NCR without a size limit has 1,096 fewer business entries (2,400 instead of 1,741 business listings merged, and 3,378 instead of 2,941 matched to OpenStreetMap) (2026-12-06)
- Search: when a region has more business listings than a phone should hold (30,000 per region), the ones left out are now spread evenly instead of cutting by name order: in Delhi NCR 413 instead of 619 of 2,695 city blocks end up with none, the busiest block keeps 161 instead of 305, and the test searches find the right place first in 98.7 % instead of 97.4 % (95.5 % before this update's other search fixes). Measured with 30,000, 45,000, 60,000 and unlimited listings, 30,000 stays the limit: more listings made the test searches worse (96.8 % at 60,000, 90.9 % without a limit) and cost about 5 MB of phone memory and 0.4 MB of download per 10,000 (2026-12-06)
- After you arrive, the screen no longer stays on until you tap Done: the arrival card stays, and the phone's own screen timeout applies again, so a phone left in its mount goes dark after its usual timeout instead of keeping the display, its largest power draw, lit until someone comes back (reasoned; not measured on a phone) (2026-12-06)
- The online map no longer tells the map server your Android version and your phone's processor type: its requests carry the same plain "Orbit" User-Agent as the update check (2026-12-06)
- In Private mode, "Send now" for map reports waiting on the phone sends nothing; the reports wait until Private mode is off. Settings → Reports waiting also has "Delete waiting reports", so the places in them can be removed without sending them (2026-12-06)
- A removed saved place, a cleared recent destination or a deleted track is also removed from the copy Orbit keeps for recovering a damaged file, so it cannot come back later (2026-12-06)
- On a locked phone set to hide sensitive notification content, the navigation notification shows the next turn and the arrival time but no longer the destination's name (2026-12-06)
- Sharing a track deletes the copies of tracks shared earlier from the app's cache (2026-12-06)
- Search no longer says "No matches" while a region's places are still loading for the first search of a session: the list waits for the answer, also for a search opened from a link (2026-12-06)
- Picking a search result, a place on the map or a stop ends the search still running, so online results that arrive late no longer cover the place card or the routes with a result list (2026-12-06)
- Online search gives up after 12 seconds when the server does not answer and says "Online search could not be reached", instead of showing "Searching online…" for minutes (2026-12-06)
- A place tapped on the map shows its phone number, opening hours, website and address when the downloaded region has them, as it does when the same place is found by search (2026-12-06)
- When the first GPS fix comes late (indoors, or after the phone was off for a while), the map no longer jumps to your position after you moved it, asked for directions or started a free drive (2026-12-06)
- Free drive's spoken speed camera warnings follow the Voice guidance setting: with it off they stay silent, and a trip ended with the sound muted no longer silences the next free drive (2026-12-06)
- "Drive" without location allowed asks for location, and the drive starts once it is allowed, instead of asking only about notifications and then saying "Allow location to drive." (2026-12-06)
- The welcome screen shows the app's messages, so "Allow location" when the phone no longer asks, or "Download" without a connection, say why nothing happened (2026-12-06)
- The card for a failed region download no longer shows two full stops after the reason, for example after "Not enough storage" (2026-12-06)
- Transit timetable errors say what went wrong in plain words ("Could not reach the pack server. Check your connection and try again.") instead of showing a technical error with the server's address (2026-12-06)
- A screen reader reads a route card's "1 toll", "1 traffic light" and "1 speed camera" instead of "1 tolls" (2026-12-06)
- Tapping the "map updates available" notification opens Offline regions, where the Update button is, instead of only the map (2026-12-06)
- Directions: every travel mode is named under its icon (Car, 2-wheeler, Bicycle, Walk), not only the chosen one, so a scooter and a bicycle are no longer told apart by a small icon alone, and cycling is called "Bicycle" everywhere instead of "Bike", which many read as a motorbike. A screen reader says "Two-wheeler: scooter or motorbike" for that tab. A saved choice is kept (2026-12-06)
- Search: "jiit" and "gbu" find their universities, "yatharth hospital" the nearest Yatharth Hospital even when it is mapped with its district after a comma, "ambience mall gurgaon" the Ambience Mall instead of another mall in Gurgaon, and "sbi atm" the nearest State Bank of India ATM; a place mapped as an area is listed once instead of twice, and so is a business listed both as "Sector 63" and as "Sec63" (2026-12-06)
- Free drive says "GPS signal lost" when fixes stop (a tunnel, indoors, GPS off): the speed shows "—", the car is greyed and no speed warning is judged on old numbers, after the same 2.5 seconds without a fix that guidance treats as an outage; it is live again with the next fix (2026-12-06)
- The place card, the route sheet, saved places and the parked car show "how far away" only from a recent GPS fix, not from the map centre or a cached position from hours ago, so a distance always means a distance from you (2026-12-06)
- With only the approximate location allowed, Orbit says "Precise location is off" and what it needs it for (turn-by-turn navigation, Drive, your position on the map) instead of "Allow location" or "Location is off for Orbit" (2026-12-06)
- "Start" on a route without location allowed asks for location, and guidance starts once it is allowed, as "Drive" does, instead of only saying "Allow location to navigate." (2026-12-06)
- The fuel cost on the route cards follows the travel mode of the routes shown: 2-wheeler, Bicycle and Walk routes no longer show the car's fuel cost (2026-12-06)
## 1.1.13 — 2026-12-06

### Added
- Offline search finds businesses that OpenStreetMap does not have yet, such as coworking offices, bank branches and clinics: each region's search now also holds places from Overture Maps (open data), with their phone, website and address where known. Delhi NCR gains 30,000 places. A place OpenStreetMap already has keeps its own entry and only gets the details it was missing, and the credits list the new sources (2026-12-06)
- Search: better offline matches for how people type in India: short forms (CP, NSP, IGI, AIIMS and more), joined or split words ("cyberhub", "dlf mall"), common misspellings and category words ("petrol pump", "coworking") are understood, nearby places rank above far ones while famous places still show for their exact name, and bus stops named after a place no longer crowd out the place itself. Checked against 154 real searches typed from Noida, Gurgaon and Connaught Place (2026-12-06)
- Search: a place can be named first or last to say where to look ("cyber hub starbucks", "hanuman mandir cp"): around it, the nearest match comes first, and "artis zoo" still finds the zoo instead of a shop with "zoo" in its name. Search on big city packs is faster again: Amsterdam answers a keystroke in about 16 ms at the 95th percentile, from about 60 ms, because places that cannot make the list are skipped early (2026-12-06)

### Fixed
- Online search prefers places near the map much more strongly, and matches more than 150 km from the map no longer show as if they were nearby: they come last, at most three, under "Far away" (or "No matches near you · far away" when nothing closer was found), and every online result shows its distance before the town and country. The line under "Search online" now says the map's rough area is sent along with what you typed (2026-12-06)
- With several routes shown, tapping a route's line on the map picks that route, the same as tapping its card; a tap where routes share a road keeps the chosen one (2026-12-06)
- While navigating, the satellite panel opens right under the turn card, with the junction picture below it, and its table uses the whole width: even spacing between System, ID, Az, Elev, MHz and Fix, and the signal bars stretch to the right edge (2026-12-06)
- Free drive shows the car (or the arrow with "3D car while navigating" off), as navigation does, also when standing still: it keeps facing the way you last drove, or north before you have moved, instead of a plain location dot (2026-12-06)
- Search: the first offline search in a big city answers much sooner. Loading Amsterdam's place index (793k entries) takes about 1.4 s instead of 2.9 s on a desktop computer (0.7 s instead of 2.4 s once warmed up, and 3.5 times faster where the code runs without heavy optimization, as it often does on a phone), and it creates about a quarter of the temporary data it used to (0.6 GB instead of 2.2 GB in all). Search results are exactly the same (2026-12-06)
- Search: offline place search uses far less memory, so big city packs load on phones again: Amsterdam's index (793k entries, nearly all addresses) took about 230 MB of heap and ran the app out of memory; it now takes about 50 MB and loads within a 96 MB heap (Delhi NCR: 21 MB → 9 MB). Names, kinds, coordinates and word lists are stored in compact arrays, and the street and town an address shares with its neighbours are stored and indexed once. Results are unchanged (2026-12-06)
- Nunavut can be downloaded: its map was too big to publish, so it now comes as its three regions, Kitikmeot, Kivalliq and Qikiqtaaluk. "South-East Asia" is no longer built: it was one huge download of countries that are already offered one by one, and it was too big to publish (2026-12-06)
- A whole-world map update can be published again: the maps are now uploaded one batch at a time instead of all at once, which overflowed the build machine's disk (2026-12-06)
- Region builds fall back to openstreetmap.fr files that exist: the fallback table named 68 extracts the site does not have (Estonia, Nepal, Thailand, Colombia and more), so those builds failed whenever Geofabrik refused the build machine. Countries missing there now use their continent, US states their census region, and the 23 European countries without an extract are marked as having no fallback (2026-12-06)

## 1.1.12 — 2026-12-05

### Added
- A "3D map" switch in the map's More menu and in Settings → Map: buildings stand up and the map tilts gently as you zoom in close, and lies flat again as you zoom out; a two-finger tilt still works. On by default; turn it off for a flat map, and battery saver always keeps the map flat (2026-12-05)

### Fixed
- Quebec's offline map updates again: its latest data had been held back by a routing check that tried to drive from Toronto, outside the region, instead of from a Quebec city (2026-12-05)
- The map draws with OpenGL ES instead of Vulkan. On the test phone the Vulkan renderer sometimes stalled right after the map switched between day and night: the map went black and the app stopped answering for a while (2026-12-05)
- The download test waits until a failed region is marked failed before checking it, in the same order the app reports a failure; it could fail by chance before (2026-12-05)

### Changed
- Four uninhabited islands with no roads (Ashmore and Cartier, the Coral Sea Islands, Heard and McDonald, Clipperton) are left out of the downloadable regions: there is nothing to drive on there (2026-12-05)
- README screenshots are one even grid: twelve emulator screenshots of the same size, three to a row, with a place card and walking routes added; the design previews and the car drawings moved to their own page with a plain explanation (2026-12-05)
- Short links: the question before opening one now says Orbit asks the link service (maps.app.goo.gl) where it points, in one online request that sends only the link; the saved-places import is now "Import from a Takeout export", and an imported list with no name is called "Imported places"; on-screen text no longer names other companies (2026-12-05)
- The first-start welcome screen keeps its text and buttons at the bottom, within thumb reach, with a picture of the world above them instead of an empty space; on short screens or with large text it scrolls (2026-12-05)
- The "3D buildings" setting is now "3D buildings while driving" and changes the buildings while navigating or driving; on the map itself the 3D map switch decides (2026-12-05)
- On the drive screen the turn banner is now a floating dark glass card in day and night: the turn arrow large on the left, the distance big and bold with a small unit, the instruction and the road on their own lines, and a "Then" pill below; lanes, landmarks, the countdown bar, rerouting and service-area notices stay on it. A satellite chip at its top right shows how many satellites are in use and opens the satellite panel, in place of the small GPS pill (2026-12-05)
- The satellite panel is now a dark blue glass panel titled "Satellite positioning", with the systems in view, a sky plot coloured by system, a table of the strongest satellites (system, ID, direction, elevation, frequency, in the fix, signal) and "Using 32 of 38 satellites · 6 NavIC" with the count per system. It still opens only when you tap the satellite chip, and closes by itself after 10 seconds untouched (each touch starts the count again; not while TalkBack is on) (2026-12-05)

## 1.1.11 — 2026-12-05

### Added
- Android Auto: Orbit shows on the car screen (Android Auto on your phone, no Play Services) with the same offline map, the next turn with distance, road and lanes, trip time and arrival, Home, Work, saved and recent places, offline search, route choice with Start, free drive, Stop, mute and recenter. A trip already running on the phone shows on the car when it connects, and spoken directions go through the car's navigation audio. Builds installed from outside an app store need Android Auto's "Unknown sources" developer setting (2026-12-05)
- Terrain: an optional per-region download ("Download terrain, +40 MB" on Offline regions) adds hillshade, contour lines and their heights (metres or feet per Units); the pipeline builds it from Copernicus GLO-30 with `TERRAIN=1` and the map credits "Contains modified Copernicus DEM data"; a Terrain switch in Settings turns it on or off (2026-12-05)
- Mountain peaks with their height and house numbers (zoom 17 and up) now appear on the map, from regions downloaded after the next pack rebuild (2026-12-05)
- Settings → Offline maps → Storage location: keep the downloaded maps on the phone or an SD card, with the free space of each; moving copies, checks, then removes the old copy with progress, and a failed or cancelled move leaves the maps where they were; a missing card shows "Maps on SD card unavailable" and Orbit uses the phone meanwhile (2026-12-05)
- Report a problem on a place card or dropped pin: a missing place, wrong name or location, or a closed road goes as one public, anonymous OpenStreetMap note that you read first and send yourself; off in Private mode, and offline it waits on the phone until you tap Send now (2026-12-05)
- Check for map updates (Settings, off until you turn it on, never in Private mode): about weekly, on an unmetered network with the battery not low, Orbit fetches only the regions list and shows a quiet "Map updates available for Delhi NCR (12 MB)" notification; nothing downloads by itself. Each region on Offline regions now says "Map data from 2 Dec 2026" (2026-12-05)
- Directions now name a landmark near the turn, like "Turn left after the HDFC Bank", "at the temple" or "before the metro station", with a small "After the HDFC Bank" line under the turn banner; banks, ATMs, temples and other places of worship, stations, hospitals, schools, malls, police, post offices and well-known restaurants and petrol pumps are used, never at motorway exits. Switch it off in Settings under "Landmarks in directions". Needs a region pack rebuilt with landmarks (2026-12-05)
- Metro stations list their gates on the place card, journeys that start or end at a metro station say which gate to take ("Take Gate 3", "Leave by Gate 2") and walking to a metro station goes to the gate nearest you (2026-12-05)
- Walking routes mark steps, footbridges, underpasses and level crossings on the map and say "Steps ahead" or "Take the footbridge" on the turn card (2026-12-05)
- A walking option "Avoid steps" for wheelchairs and strollers: steps cost much more, so a ramp or a longer way round wins (2026-12-05)
- Drive without a destination: a new Drive button on the map opens a driving view with the car, a following camera, the road you are on, your speed and the speed limit with an over-speed warning, and speed cameras, average-speed zones, tolls and the nearest fuel or charging stop ahead along the road. It keeps working with the screen off and ends with a clear Stop button (2026-12-05)
- The navigation notification is now a turn card: the next maneuver's arrow, the distance, the road and your arrival time, and on Android 16 it shows as a live update with route progress and the distance in the status bar; in a free drive it shows the road and the speed limit (2026-12-05)
- A home-screen widget with Home, Work and Drive buttons: tap Home or Work to start navigating there (2026-12-05)
- An "Orbit Drive" quick-settings tile that opens the app straight into a free drive (2026-12-05)
- App shortcuts on the launcher icon: Drive, Navigate home, Navigate to work and Search (2026-12-05)
- Offline search now finds street addresses such as "H-34 Sector 29", "34 sector 29 gurgaon" or "221B Baker Street", for regions downloaded after this update (2026-12-05)
- Search looks in every downloaded region at once, nearest first, instead of only the region you have open (2026-12-05)
- A place's card now fills in Call, Website, opening hours, cuisine, wheelchair access and address when the map has them, for regions downloaded after this update (2026-12-05)
- An "Open now" chip on the Food, Pharmacy, ATM and other category lists: open places first, places with no listed hours after them, closed ones hidden (2026-12-05)
- Every place card and dropped pin shows its plus code; tap it to copy (2026-12-05)
- Routes can have stops: in the route sheet, "Add stop" takes the next place you pick from search, Saved places or the map; up to seven stops before the destination, each movable up or down or removable, with the arrival time at every stop. The route runs offline through all of them in order (2026-12-05)
- "Optimise order" in the route sheet puts three or more stops in the shortest order from your start, keeping the destination last (2026-12-05)
- Arriving at a stop shows "Arrived at stop 1 of 3" with Continue (it goes by itself a few seconds after you drive off) and says "You have reached your stop"; the final arrival is unchanged. A reroute keeps the stops still ahead and never goes back to one you passed (2026-12-05)
- The map numbers the stops, the trip card shows the next stop's arrival time next to the final one, and the route overview lists every stop with its arrival time (2026-12-05)
- Search along the route (fuel, food, cash machines and more) now offers "Add as stop": while driving the place becomes your next stop and the trip goes on to the same destination; "Replace destination" is still there as the quieter option (2026-12-05)
- Short map links (`maps.app.goo.gl` links from a map app's Share button, also inside shared text) now open in Orbit: Orbit asks first, then makes one request to see where the link points; "Always open short links" in Settings skips the question, and Private mode never asks (2026-12-05)
- Map API links (`?api=1&query=…`, `destination=`, `center=`) and links that only name the place open too (2026-12-05)
- Import saved places from a Takeout export zip, `Saved Places.json` or the list `.csv` files, read on the phone; each list file becomes a list, places without a position are looked up in your downloaded regions, and any that cannot be placed are listed (2026-12-05)
- Lists for saved places with a name and colour each, a note on every saved place, Save → choose a list on the place card, and a switch per list to show its markers on the map (2026-12-05)
- Back up all saved places, with lists, colours and notes, to a GeoJSON or GPX file and import them again (2026-12-05)
- Where I parked: at the end of a drive Orbit remembers the car's last position on the phone only, shows a "Your car" marker and a card "Parked 12 min ago" with Walk back and Clear; "Parked here" on a dropped pin sets it by hand, and Settings can turn the automatic saving off (never saved in Private mode) (2026-12-05)
- Share ETA in the route overview: one plain text with where you are heading, the arrival time, a plus code and a map link, sent through the share sheet only when you pick an app (2026-12-05)
- Emergency card from the map's Emergency button: your coordinates and plus code, Call 112 (911, 999 or 000 where they apply), Send my location by SMS, and the nearest hospital, police station and fuel from your offline map with Go; works with no signal (2026-12-05)
- Break reminder: after about 2 hours of driving without a 15 minute stop, a gentle one-time voice and on-screen prompt names the next fuel or rest stop ahead; choose Off, 2 h or 3 h in Settings (2026-12-05)
- Police stations in the category chips, from regions downloaded after the next pack rebuild (2026-12-05)
- Offline routes between two downloaded regions (for example Delhi NCR to Jaipur with both on the phone, up to three regions in a row): the route runs on the phone through each region's own data and joins into one route with no arrival in between; reroutes keep working as you cross, and a missing region in between is offered for download. Needs regions rebuilt after the next pack rebuild; until then Orbit says which ones to update (2026-12-05)
- Trip cost: set your fuel type, consumption and price in Settings, Vehicle and trips, and every car route option shows the estimated fuel cost ("≈ ₹420 fuel · 2 tolls"); the currency symbol follows the country (2026-12-05)
- Trip diary: every finished drive, ride or walk is added to Trips (on the Tracks page) with places, distance, time and fuel cost, grouped by month with totals; delete one or all, export CSV for expense claims or GPX; it never records simulated drives or Private mode, and route lines are kept only if you turn on Keep trip routes (2026-12-05)
- Route preferences: Avoid ferries, Avoid unpaved roads, Easy route (fewer turns on bigger roads) and, on foot and by bike, Well-lit streets (2026-12-05)

### Fixed
- The on-device test follows both ways "Skip for now" can go on first start: to the map, or to Offline regions when your area was not found in time (2026-12-05)
- The on-device day and night check reports the last brightness it measured when the theme is late, instead of an empty value (2026-12-05)
- The on-device test reads the screen as it is at each look, so it no longer waits on an outdated copy of the screen after the route sheet changes (2026-12-05)

- The glass panels keep showing the blurred map after the map moves into a downloaded region (for example when Orbit opens from a map link); before, they fell back to a plain fill for the rest of the session (2026-12-05)
- Night panels are dark again: the search bar, chips and map buttons no longer turn grey at night, because the blurred map behind them is now taken from the night map once it has loaded instead of from the day map still on screen; while driving, the panels wait up to 4 s for the map so a slow phone does not show day panels over a night map (2026-12-05)
- Day and night now switch as one: the panels, the status bar icons and the map change together once the new map style has loaded, the map is never covered by a still picture during the switch, so night panels no longer sit grey over a light map; standard controls use Orbit's own dark or light surface with readable text; and on the route sheet the note on what the routes are for sits right under the route cards (2026-12-05)
- Region maps publish again: the final check before publishing now accepts the newer offline search format, which had stopped every region update, Delhi NCR included (2026-12-05)
- Directions no longer give a 0 m route that "arrives" at once when your position is unknown: with location off Orbit says to turn it on or move the map to your starting point, and asking for directions to where you already are says "You are already here." (2026-12-05)
- The search box now understands coordinates (also "52,3731 4,8922" with comma decimals), plus codes, `geo:` links and pasted map links, the same as sharing to Orbit; the empty list no longer points at categories that are hidden (2026-12-05)
- Opening a `geo:` link with a place name while Orbit starts now waits for the offline search to be ready instead of showing nothing (2026-12-05)
- "Show my position" says why when there is no position yet: searching for GPS, GPS off, or location blocked in system settings (2026-12-05)
- Navigate home or to work from the launcher waits for your first GPS position instead of routing from the map and showing "Rerouting…" with a wrong arrival time (2026-12-05)
- Routing errors are plain sentences, without server names or error codes (2026-12-05)
- Links with out-of-range coordinates say so; a broken `%` escape is no longer taken as a place name, `maps?q=0,0` behaves like `geo:0,0`, and "Meet me at 52.3731, 4.8922 tonight" keeps the text as a note instead of a garbled name (2026-12-05)
- A region shows the same download size on the welcome card and on Offline regions, with its size on your phone next to it (2026-12-05)
- Distances just under 1 km now read "1.0 km" instead of "1000 m", and just under 10 km "10 km" instead of "10.0 km" (2026-12-05)
- The red End button during navigation asks before ending the trip, like Back does (2026-12-05)
- "Parked here" stays on a dropped pin after its title changes to the nearby street (2026-12-05)
- Walking back to your car no longer leaves the next route on Walk (2026-12-05)
- The light and dark map switch no longer wakes the app in the background when no trip is running (2026-12-05)
- After a downloaded region is updated, its map (and terrain) shows the new data at once instead of going blank until the app is restarted (2026-12-05)
- The Delhi NCR map is built again with Noida, Ghaziabad and Greater Noida: the last build used a source without Uttar Pradesh, which left the east of the region without roads, places or routes (2026-12-05)
- Offline regions no longer says "You are here" on several neighbouring states at once: it follows the real state borders, and where a border is not known it marks only the most likely region (2026-12-05)
- Region map builds no longer stop at the footbridge step, so new maps can be built again (2026-12-05)
- Getting directions now closes the keyboard, so it no longer covers Start and Simulate on the route sheet (2026-12-05)
- Dragging the map while driving lets go of the follow camera at once: the car stays on its spot on the road instead of moving with your finger, and stays the car (never the blue arrow) however far you pan, rotate, tilt or zoom, also in a drive without a destination. Re-center brings the follow camera back (2026-12-05)
- Back while searching no longer leaves the app: the first Back clears what you typed, the next closes the search box, and only then does Back leave Orbit (2026-12-05)
- Offline regions no longer lists a region twice when it is both "Near you" and under "All regions" (2026-12-05)
- Privacy: the new weekly check for map updates runs only if you turn it on in Settings (2026-12-05)
- Privacy: other apps can no longer start a drive or navigation to Home or Work by sending Orbit a command; only Orbit's own launcher shortcuts, home-screen widget and quick-settings tile can (2026-12-05)
- Opening a GPX or KML file with extremely deep nesting no longer crashes the app; the file is refused like any other unreadable file (2026-12-05)
- Emoji in the place name of a shared map link (for example "Pizza 🍕") no longer turn into "??" (2026-12-05)
- A price in shared text, such as "₹ 12.50, 13.25", "12.50, 13.25 EUR" or "₹ 1,250.50, 13.25", is no longer read as a map position (2026-12-05)
- The app no longer crashes on a phone without GPS, or when location permission is taken away just as positioning starts (2026-12-05)
- A trip or the map no longer starts from an old cached position: a cached GPS fix is used only when it is under 30 seconds old (2026-12-05)
- Spoken directions no longer stay silent for the rest of the session after Orbit's main screen is closed and opened again (2026-12-05)
- Saved places and tracks that cannot be written (for example when the phone's storage is full) are no longer lost without a word: Orbit says so and keeps trying until they are saved (2026-12-05)
- Deleting a downloaded region that the trip in progress runs through is refused with a message to end the trip first, instead of leaving the trip without a map or rerouting there (2026-12-05)
- Disconnecting from Android Auto now ends a trip or free drive that was started on the car screen, instead of leaving GPS and guidance running on the phone (2026-12-05)
- Opening a shared GPX or KML file during a trip imports it and keeps the trip going, instead of ending it (2026-12-05)

### Changed
- README describes the app as it is today: what it does, offline regions, privacy and how to install (2026-12-05)
- README screenshots retaken from the latest emulator run: day and night now match across the map, search bar and drive screen, a night map is added, and captions describe what each picture shows (2026-12-05)
- Privacy charter lists the two opt-in calls added recently: asking the link service (`maps.app.goo.gl`) where a short map link points (only when you say yes) and sending an anonymous Report a problem note to OpenStreetMap (only when you tap Send) (2026-12-05)
- Smoother map panels: a place or route now opens in one sheet you can drag between small, half and full, with a light tick when it settles and a back swipe that shrinks it as you go; route options sit behind one Options chip so the route stays visible above the sheet; Start and Simulate stay on screen at any text size; search results while adding a stop get the whole panel; switching between day and night changes the map and the panels together; and motion follows the system's Remove animations setting (2026-12-05)
- Four map buttons instead of seven: Drive, Offline regions, a More menu (Tracks, Public transport, Emergency, Settings) and Locate (2026-12-05)
- Settings groups now open and close with an animation, each with an icon and a one-line summary; long explanations are shortened, with the full text one tap away; switches use Orbit's own colours in day and night (2026-12-05)
- Search: "Search online" now says which server gets what you typed, and the no-results hint suggests another spelling or a nearby street; a saved place is called "Saved" everywhere instead of "Star" (2026-12-05)
- Offline region maps are no longer replaced automatically when the map-building scripts change; a new map reaches phones only from a planned or scheduled build (2026-12-05)
- A long-pressed pin now reads "Near <landmark>, <suburb>, <city>", worked out on the phone from the downloaded map, instead of just "Dropped pin" (2026-12-05)
- The satellite panel no longer opens by itself when a drive starts, so it never covers the map in the first seconds; the small GPS pill shows the signal and opens the panel on a tap (2026-12-05)
- Larger numbers on the drive screen: the speed, the speed-limit sign and the camera and limit-change pill are bigger and bolder, and their digits keep the same width so they no longer jitter as they change (2026-12-05)
- Every dialog (End navigation, Reset settings, Delete region, Download on mobile data and the rest) now uses the same Orbit card in the day or night colours, and the short messages over the map follow the theme instead of always being dark (2026-12-05)
- Offline regions is tidier: the download server's web address is no longer shown (a short note appears only when you use your own server) and the long note at the bottom is now two short sentences (2026-12-05)

## 1.1.10 — 2026-12-04

### Fixed
- The turn banner no longer says "Continue" next to a U-turn or turn arrow: a continue step that carries a U-turn, left, right or sharp turn is now named for it ("Make a U-turn", "Turn left", "Sharp right"), on the phone and in the web app (2026-12-04)
- On the drive screen a U-turn or roundabout arrow now keeps its left-hand-traffic shape when the router leaves the driving side out of a step, using the route's country (2026-12-04)

## 1.1.9 — 2026-12-04

### Changed
- On the drive screen the over-limit speed meter now matches the rest of the app: the same dark frosted panel, with only the speed number and ring turning red, and the average speed and distance left in quiet text instead of a solid blue block (2026-12-04)
- The junction view is now a dark frosted card with a small "Junction" label instead of a second green card under the turn banner, and no longer repeats the turn and distance the banner already shows (2026-12-04)

## 1.1.8 — 2026-12-02

### Added
- On a motorway the highway panel now also lists the petrol stations and EV charging stations ahead on your road, in route order with their names and distances; with no service area ahead, the card shows the next one (2026-12-02)

### Changed
- The highway card now shows the toll gate's name next to its distance, and the panel is titled "Details of the highway ahead" (2026-12-02)

## 1.1.7 — 2026-12-02

### Changed
- On the drive screen the "Exit ahead" card for a motorway exit you are not taking is gone; the turn banner still shows what comes next (2026-12-02)
- While driving, looking around the map now keeps a car at your position instead of the blue arrow (walking, cycling and the browse map keep the arrow) (2026-12-02)

### Fixed
- Dragging the map during navigation no longer slides the car with your finger and snaps it back: the drag lets go of follow right away and the car stays on the road. Rotating or tilting in place still keeps the 3D car (2026-12-02)

## 1.1.6 — 2026-12-02

### Changed
- On the drive screen the alert panels (satellites, junction, camera, signal) now sit under the turn banner and the speed circle follows right below them, so a panel that opens is seen first (2026-12-02)
- The speed limit pill at the bottom is smaller: a compact limit sign, a smaller road name and less padding (2026-12-02)

### Fixed
- The signal bar of each system in the satellite panel now reads the satellites actually used for your position, so a system with many used satellites shows a healthy bar instead of a weak red one. A system with none in use shows a short dim bar (2026-12-02)

## 1.1.5 — 2026-12-02

### Changed
- The junction view is now a small card instead of a full-width panel: it no longer covers the screen, and the progress rail stays visible beside it. The lane arrows for the junction sit next to the picture, the lane to take lit up and the others dimmed. While it is open the turn banner leaves its own lane row out, so lanes show in one place (2026-12-02)

## 1.1.4 — 2026-12-02

### Changed
- The drive screen's speed is now a clean circle at the top left, under the turn banner. Over the limit the circle turns red and a blue panel grows below it with your average speed and the distance left, and the screen edges glow red (2026-12-02)
- The speed limit sign moved to a pill at the bottom, just above the trip bar, together with the name of the road you are on. The old bottom-left speed block with driven distance and elapsed time is gone (2026-12-02)

## 1.1.3 — 2026-12-02

### Changed
- The satellite panel is cleaner and easier to read: a plain signal word ("Strong signal", "Fair signal"…) instead of a system name, a one-line explanation, the named systems in view, and one tidy row per system with its used and in-view counts and a signal bar (2026-12-02)
- The drive screen no longer shows the on-screen zoom buttons; pinch and double-tap zoom still work, leaving more of the map clear (2026-12-02)
- The ride-progress bar on the right now slides out of the way while a full-width panel is open, and slides back when it closes (2026-12-02)

### Fixed
- The brief emphasis when the speed limit changes no longer grows the limit sign into the speed ring beside it (2026-12-02)

## 1.1.2 — 2026-12-02

### Changed
- The satellite view is richer: a 3D globe with the satellites overhead orbiting it, the leading system named at the top, the full per-satellite table, and a clear count of the satellites fixing your position (2026-12-01)
- The turn banner and the junction enlargement now span the full width of the drive screen for a cleaner, more immersive look (2026-12-02)

### Fixed
- The official build now always checks for updates on the project's own release feed and can no longer be left pointing at the test-build feed by a stale setting (2026-12-02)

## 1.1.1 — 2026-12-01

### Fixed
- The official build's updater now only ever offers official updates — it ignores a mismatched saved update source and never offers a build with a different app id, so an update can't dead-end at an uninstallable package (2026-12-01)

## 1.1.0 — 2026-12-01

### Added
- **The official build updates itself:** the official build can now check for and install a new version from within the app, the way the test builds already could. When a newer release is out, Orbit offers it and, once you agree, installs it in place; the check and the download go only to the project's GitHub releases — no trackers, nothing about your phone sent — and never run in Private mode. (2026-12-01)
- **"Open now" on the place card:** the place card now shows at a glance whether a place is open right now, read from its OpenStreetMap hours — "Open now", or "Closed" with the next opening when it can be worked out — and stays quiet when the hours can't be read for certain, so a wrong status is never shown. The reading is done entirely on the phone; nothing is fetched and no new permission is needed. (2026-11-30)
- **Navigation in a floating window:** leave Orbit mid-trip — press Home or switch apps — and guidance shrinks into a small floating mini-map over whatever you are doing, following the car with the next-turn arrow and the distance to it. Tap the window to jump straight back into Orbit; the window closes on its own when you arrive or end the trip. It only ever appears while you are navigating, needs no new permission, and the map keeps drawing at a gentler frame rate to spare the battery. (2026-11-30)
- **Tap a place on the map to open its card:** a single tap on a point of interest, a labelled place or a named building on the browse map now opens that place's card — its name, category, straight-line distance and the Directions, Save and Share actions — the same card a search result opens. Orbit reads the named feature under your finger from the map and matches it to a category from its OpenStreetMap tags; a tap on empty map changes nothing, and long-press still drops a pin. Not active while navigating. (2026-11-30)
- **Share your current location:** long-press the find-me control to open your current position as a place card, then share it through the system share sheet — its name and a plain `geo:` link any map app opens, with nothing sent over the network — or save it. No new permission. (2026-11-30)
- **First-run onboarding:** a fresh install opens on a short welcome — Orbit works worldwide, offline, with the overview map already built in — then detects the region you are in and offers it for a one-tap download of full streets, search and directions, with Skip and "Choose an area" always at hand. Shown once. (2026-11-30)

### Changed
- Free the speech engine when you leave the app outside a trip instead of holding it for the whole session, so it no longer sits resident in the background after your first drive; it is ready again the moment the next trip starts (2026-12-01)
- **A cleaner, more premium map:** the vector map itself got a styling pass in day and night. Roads now follow a clearer size ramp — motorways and trunk roads read as the biggest, main roads a step down, residential and service streets kept quiet — with tidier casings so the network reads at a glance. Place, street, area and point-of-interest labels share a calmer type scale with softer halos, so names stay legible without crowding, and towns and cities carry more weight. Water, parks and woodland, land and building fills were recoloured to a calmer, more cohesive palette; the night map stays dark and low-glare. The 3D buildings and the bundled worldwide overview map are unchanged. Everything stays fully offline — no new map data, labels or network. (2026-11-30)
- **Saved sits with the category chips:** on the browse map the Saved (and Home/Work) quick chip now leads the same scrolling row as the Fuel/Food/Parking category chips instead of dropping onto its own line, so the chip strip reads as one tidy row. (2026-11-30)
- **Polished place cards and lists:** the place card, the directions, arrival and route-overview sheets, and every list and menu screen — saved places, tracks, offline regions and About — now wear the same frosted-glass design language as the driving screen. Place and route cards and list rows front their content with a tinted category disc and a bolder name over a muted detail line; section headings across the app share one accent label style; cards, chips and buttons round on one shared corner scale; and the OSM-tag chips (cuisine, opening hours and the like) match. No behaviour, offline downloads, search, privacy or accessibility changed. (2026-11-30)
- **A more polished home and search:** the browse map and the search results now share one frosted-glass design language with the driving screen. The find-my-location control is a bold accent tile that stands out among the map buttons; search results, nearby places and the home chips front each row with a tinted category disc and a stronger name; and the "Download this region" and "Download this area" prompts get the same treatment, in day and night. A new shared set of building blocks (a corner-radius scale and the tinted-disc icon) keeps every surface matched. No behaviour, offline search or map rendering changed. (2026-11-30)
- **Calmer Settings:** the screen now opens as a short, scannable list of collapsible sections instead of one long scroll — tap a heading to open or close it, with a chevron that turns, and the open/closed state is remembered between visits. Every server URL and developer endpoint moved into a new Advanced group at the foot, collapsed by default, so the everyday toggles come first; the long explanations are trimmed to a line each. Search still reaches every setting and opens the sections that match. No settings were removed. (2026-11-30)

### Fixed
- The 3D car no longer disappears when you rotate or tilt the map while navigating — rotating, tilting and pinch-zooming in place now keep the camera following instead of being mistaken for panning away, and only a deliberate one-finger drag away still drops to browse (2026-12-01)
- **First-run "Finding your area" no longer hangs:** onboarding now seeds the
  region from a cached last-known position the instant location is allowed, so
  your area usually appears within a second, and if no fix arrives within a few
  seconds it falls back to "Couldn't pinpoint your location — choose your area"
  (with a Try again) instead of spinning forever. The live GPS keeps refining
  the guess. Nothing is sent off the phone. (2026-11-30)
- **Car stays put when you turn the map:** the position marker no longer
  vanishes when you rotate the map by hand or tilt the view over the 3D
  buildings. The map puck now stands upright to the screen instead of lying
  flat on the ground, so a steep pitch can't foreshorten it to nothing or bury
  it behind a building, and it still turns with the map to point along the
  road. The hand-off between the driving car and the puck is one rule now, so
  the moment you look around the puck takes over the exact spot with no gap —
  in navigation and while browsing. (2026-11-30)
- **Richer offline place search:** a downloaded region now finds businesses,
  offices, business/tech/industrial parks, named buildings and more landmarks
  without turning on online search — these were mapped as areas or buildings
  that the search index used to skip, so a query like a named office park came
  up empty offline. A multi-word query also matches any run of a place's words,
  not just its opening ones, so a partial business name is enough. (2026-11-30)

## 1.0.0 — 2026-11-30

### Changed
- **Smoother drive camera and puck:** the map now glides between GPS fixes
  instead of hopping once a second, and the heading eases round a corner along
  the short way rather than snapping — a small dead-zone keeps the car from
  twitching on heading noise and a gentle rate limit lets a sharp turn sweep
  round. The follow ease runs a touch past each fix so a late one no longer
  leaves the map standing still. Still eased, not a running animation, so a
  parked car redraws nothing; "Remove animations" still snaps (2026-11-30)
- **Rich satellite positioning panel:** the GPS detail is a proper, full-featured
  card again — "Satellite positioning" over a muted line of the systems overhead
  (NavIC · GPS · Galileo · BeiDou · GLONASS), the polar sky plot on the left and
  a per-satellite table on the right with System, ID, azimuth, elevation, carrier
  MHz, in-fix and a C/N0 signal bar, and a "Using X of Y satellites · N NavIC"
  summary with a coloured dot and used count per system at the foot. It drops in
  on its own at the start of a ride and auto-closes after a few seconds (with a
  "Close (6 s)" countdown), and still opens any time from the GPS chip. All from
  the GnssStatus the phone already gives us — no network, no new permission
  (2026-11-30)
- **Compact speed cluster:** speed, limit and trip now read as one horizontal
  cluster — the current speed sits in a green arc ring that fills toward the
  limit (red when you are over it), next to the speed-limit sign, then the
  distance driven and the time elapsed this trip. Static per fix, the clock
  ticks at most once a second — no battery-sapping animation (2026-11-30)
- **Clearer search results:** each result reads as a clean list row now — a
  category mark in its own disc leads the row, the place name sits above a muted
  line of kind · where it is · (straight-line) distance, and a Home, Work or Star
  glyph shows on the right when you have already saved the place. Faint dividers
  between rows, comfortable touch heights, day and night. All from data we
  already hold; a tap still opens the place card, offline (2026-11-30)
- **Clearer category browse:** the Fuel / Food / ATM / Parking / … chips under
  the search box were redesigned — the icon now sits in its own tinted
  disc beside the label so each category reads at a glance, and the nearby list a
  chip opens matches the search rows. Same categories, same offline wiring
  (2026-11-30)
- **Honest empty search state:** when nothing matches it now says "No matches
  offline" with a search mark and points you to a category or a nearby landmark,
  instead of a bare line — and still offers one-tap online search where that is
  allowed, unchanged (2026-11-30)
- **Cleaner place card:** the card that opens over a search result, a dropped
  pin or a shared place reads as a clean, modern card now — a category mark sits beside the
  name with its category label and the (straight-line) distance, and Directions,
  Save and Share are a clean action row. Everything comes from data we already
  hold — the OSM category, the saved Home/Work/Star state, the coordinates —
  offline, in one static panel, nothing looping (2026-11-30)
- **Junction enlargement, made prominent:** approaching a complex fork, ramp or
  roundabout the junction view is now a big, clear panel instead
  of a small card tucked among the alerts — the road to take is a thick green
  ribbon with a soft halo, direction chevrons and a bold arrow, the junction's
  other roads drawn thin and grey (fainter still when inferred) so the way out is
  unmistakable. It drops in on the final approach and comes down once you pass,
  from the schematic geometry we already compute — no new data, no network, one
  static panel (2026-11-30)
- **Prominent lane guidance:** the turn card's lane strip reads
  clearly now — bigger, comfortable lane cells on a clearer board, the lane(s)
  to take lifted onto a bright chip with the arrow in the route's own green
  while the rest dim back, so the eye goes straight to the right lane; a lane a
  car may not use keeps its red ✕. From OSM `turn:lanes` as before — no new data
  (2026-11-30)
- **Richer trip rail:** the progress rail on the right got its presence back —
  a destination pin crowns it, the road ahead is coloured by expected speed at
  full strength, and the driven part is clearly dimmed behind a visible position
  marker with a thin seam at the split, so how far is left reads at a glance.
  Still a single static canvas, drawn once per fix — nothing loops (2026-11-30)
- **Compass ring restored around the car:** the N/E/S/W ring that turns with the
  map is back on the drive screen (it should not have been dropped); it sits with
  the car at the follow focal point, over the contact shadow (2026-11-30)
- **Bigger driving car:** the car on the road rested too small; it now sits at
  a larger, readable puck size and is capped so a zoom-in still can't make it
  dwarf the buildings (2026-11-30)

### Added
- **Call, Website and Opening hours on the place card:** when a place's
  OpenStreetMap data carries them, the card shows a Call button (it opens the
  dialer, so it needs no new permission), a Website button and the opening-hours
  text, with any descriptive tags (cuisine, amenity) as small chips. Each shows
  only when the map actually has that tag — nothing is ever made up (2026-11-30)
- **Tap the compass to reset north:** the compass by the car (and the small
  compass on the browse map) now taps to swing the map north-up, and taps again
  to go back to heading-up, in one eased move that keeps you following — a
  one-tap orientation toggle. The needle tracks the bearing so it shows at a glance
  how far off north the map is; full 48 dp target, labelled for TalkBack, one
  camera move per tap (2026-11-30)
- **Countdown bar on the turn card:** under the distance a bright bar now
  empties as you close on the maneuver, a clear cue for "how much of this
  stretch is left", computed from the distance still to run against the step's
  length. It recomputes on each fix and eases in one short move, settling
  between fixes so nothing animates while you sit still; it snaps flat with
  "Remove animations" on (unit-tested; the on-screen feel still to be judged on
  a phone) (2026-11-30)
- **On-screen zoom buttons:** a ＋ / − pair sits with the map buttons on the
  drive and browse screens, so you can step the map in and out without pinching.
  While navigating a press behaves like a pinch — it rides on the follow
  camera's user-zoom bias, so the follow glides from it instead of snapping back;
  while browsing it keeps the map's bearing and tilt. Full 48 dp targets, one
  camera move per press, nothing drawn while idle (2026-11-30)
- **Exit ahead on the motorway:** the next exit the route reaches shows its
  number and destination with the distance to it, from the
  exits already matched onto the route — no new data and no network (2026-11-30)
- **A nicer arrival, and a visible reroute:** reaching the destination now
  plays one soft chime (silent when the voice is muted or off) while the
  arrival card eases up and the check settles, and when the route is
  recalculated a brief "New route" chip eases in and fades away once the new
  route is ready. All of it is one-shot, battery-safe motion sharing a single
  easing/duration token so the whole app moves as one, with "Remove animations"
  honoured and nothing drawing while idle (unit-tested; the on-screen feel and
  the chime still to be judged on a phone) (2026-11-30)
- **GPX tracks — record, export, import:** record a drive as a track (Start →
  Stop → Save, or Discard), export any track as a standard GPX 1.1 file through
  the share sheet, and open or import a shared GPX or KML track (`.gpx`/`.kml`,
  or a `LineString`/`Placemark` from KML) to see it drawn on the map as a calm
  violet line, clear of the route blue and the destination rose. Recording
  thins the stream to a point at most every ~5 m and ~1 s, so it stays
  battery-light and never wakes the GPS more than the map already does; a new
  Tracks screen lists each track with its length and date. Everything stays on
  the phone in Orbit's private files — open formats, no network, no new
  permission (pure serializer, parser, store, recorder and map GeoJSON are
  unit-tested; recording on a real drive, the share sheet and the file
  intent-filters still to be confirmed on a phone) (2026-11-30)
- **Saved places on the map:** Home, Work and starred places now show as
  labelled pins on the map (a teal house, an indigo briefcase and an amber
  star), drawn only when some are saved and hidden while navigating so they
  never clutter the route; no extra battery when nothing is saved (unit-tested
  only, not yet seen on a phone) (2026-11-29)

### Fixed
- **"Download this area" while driving, and no more silent black map:** driving
  into Noida — past the eastern edge of the narrower Delhi pack I'd downloaded —
  the map went black with no streets and no buildings, and nothing offered to
  fix it, because the "Download this region?" card only ever showed on the
  browse map and was hidden the moment navigation started. Now a clear,
  dismissible "Download this area" card appears whenever the spot I'm actually
  at isn't inside a downloaded region — while navigating too — naming the region
  and its size ("Delhi NCR · 49 MB") with a one-tap download, and the empty map
  now says "No offline map here" instead of looking broken. Coverage is judged
  by the real extent of the packs I've downloaded (so driving out of a narrower
  pack is caught, not just "is a region defined here"), the region to offer is
  resolved on the phone against the bundled index (nothing sent, works in
  Private mode), and it only recomputes when I move about a kilometre
  (2026-11-30)
- **Correct turn instructions:** the turn card no longer reads nonsense like "Keep right onto Bear left." — when a router leaves a road unnamed and drops the maneuver phrase itself into the road slot, it is recognised as a phrase (not a street) and dropped, so the step simply reads "Keep right" with no bogus "onto …"; real roads that happen to contain a direction word, like "Bear Left Road" or "West Street", are kept (2026-11-29)
- **Car proportional to the map:** the driving car is no longer a fixed screen size that dwarfed the buildings when zoomed in and looked lost when zoomed out — it is now sized from its real ~4.5 m footprint and the map's ground resolution (Web-Mercator metres per dp), so it sits on the road in proportion to the buildings at every zoom, growing and shrinking with the map; clamped so it can neither vanish nor explode, recomputed only when the zoom step changes (no per-frame work), and the heading rotation, pitch sprite, estimated-dim, direction dot and walk/cycle arrow are all unchanged (sizing unit-tested; the exact on-screen proportion still to be confirmed on the emulator frames and a phone) (2026-11-29)

### Changed
- **Settings regrouped and searchable:** the long Settings list is now sorted
  into clear one-level sections — Map, Navigation, Voice & sound, Offline maps,
  Privacy, (Updates on test builds) and About — with a search box at the top
  that filters the rows as you type and a "Reset to defaults" (behind a confirm)
  that restores every setting while keeping your downloaded regions and saved
  places. Every setting does exactly what it did before, keeps its value, and
  goes online in exactly the same cases; only the layout changed (not yet seen
  on a phone) (2026-11-29)
- **Steadier follow camera:** the drive camera's speed zoom now holds steady through small speed wobbles and only steps when you genuinely speed up or slow down, so a steady cruise asks for no zoom change from fix to fix; it eases a touch further out at highway speed for more road ahead; and the car is bottom-weighted into the map band the turn card and trip sheet leave free — the same focal point drives the map's camera padding and the on-screen car, so the two stay locked and the car moves clear as those panels grow (quantised, no per-frame work; the exact feel still to be judged on a phone) (2026-11-29)
- **Cleaner, more premium drive screen:** the compass ring that circled your car is gone, and a soft shadow now sits under the car so it rests on the road instead of floating; the trip bar down the right edge is thinner and calmer with a small destination dot instead of the bulky flag; and the speed-limit sign no longer shows an empty circle with a dash when the limit isn't known — it simply shows nothing (2026-11-29)
- **GPS status demoted to a quiet pill:** the resting GPS indicator in the drive HUD is now a small signal-bars pill (fix / no fix / ±N m) tucked out of the way, matching the app's other chips; the full sky plot and per-constellation table (with a quiet "BeiDou · N" trust line) open only on a "GPS details" tap and for the estimating/tunnel state, and never expand over the map on their own (2026-11-29)
- **Calmer route colours:** the expected-speed palette is deeper and less neon
  (the bright lime becomes a calm pear-green; green, amber and orange are muted
  to match), so the drive road reads as premium while the four speed steps stay
  distinct and keep their meaning; walking and cycling stay plain blue (web and
  Android in step) (2026-11-29)
- **Glossier route ribbon:** a deeper, crisper dark casing and a soft highlight
  down the centre give the line depth instead of flat colour; the direction
  chevrons are smaller, thinner and spaced further apart so the ribbon is less
  busy (style only, not yet seen on a phone) (2026-11-29)
- **Trip progress rail:** the right-edge bar is now a deliberate component —
  rounded ends, a faint recessed track, a cleaner destination flag and a
  position marker, and the driven part a soft grey (2026-11-29)
- **Satellites panel:** redesigned as a polished card — a proper sky plot (rings,
  N/E/S/W ticks, each satellite sized and shaded by signal strength and coloured
  by constellation), aligned per-system counts, and a clear icon Close button
  with the auto-dismiss shown as a quiet ring instead of "Close 5s" wording
  (2026-11-29)

### Added
- **Offline region catalogue:** the app now bundles a tiny built-in index of every downloadable region (id, name, area and download size, ~33 KB, generated from the published catalogue and kept in step with it), so the Offline regions list, search, "Near you" and the "Download this region?" prompt all work with zero network — no more offline catch-22 where you needed a connection just to find out what to download. When a connection is available the live manifest takes over for the actual download; offline the catalogue shows a quiet "offline, list may be out of date" note with Retry, and the "Download a region to start" nudge now follows whether the map is really drawing rather than whether online is merely configured (2026-11-29)
- **Japan split by prefecture, 2026-11-29:** Kantō (7 prefectures, 41–115 MB each)
  and Chubu (9, 24–115 MB) are published in parts and the whole regions are
  marked as replaced. 154 regions to choose from, median 73 MB; only the São
  Paulo and Minas Gerais states are still over 400 MB. (2026-11-29)
- **Flyovers:** bridges and elevated roads now sit visibly on top of the road they cross in the tilted driving view: a soft shadow under each bridge and a wider, lighter bridge casing, stacked bridges in their OSM order; the shadow is off in battery saver (style only, not yet checked on a phone) (2026-11-29)
- **Japan's Kanto and Chubu by prefecture:** the world catalogue now splits regions along OpenStreetMap's own prefecture boundaries when no smaller extract exists (`BORDER_SPLITS`, borders committed in `infra/regions/borders/`, ODbL); Kanto becomes 7 packs (`japan-kanto-tokyo`, …) and Chubu 9 (`japan-chubu-aichi`, …), each cut out of its region's extract. Takes effect with the next rebuild of those regions (2026-11-29)
- **More split regions, 2026-11-29:** Brazil's Nordeste (9 states) and Sul (3), and
  India's Central, Northern, Eastern and Western zones (20 states and territories)
  are published as states, and the whole regions are marked as replaced. 140
  regions to choose from, median 76 MB; four regions are still over 400 MB (Kantō,
  Chubu, São Paulo state, Minas Gerais). (2026-11-29)
- **Smaller packs for Brazil and India:** Brazil's Nordeste and Sul and India's
  Central, Northern, Eastern and Western Zones are split into their states from
  openstreetmap.fr's extracts (the old regions are replaced once every state is
  published); Japan's Kanto stays whole, as openstreetmap.fr has no prefecture
  extracts, so its broken split is removed (2026-11-29)
- **Closed lanes:** in the lane view and the turn card's lane strip, a lane a
  car may not use (bus, PSV or car-pool lanes, `access:lanes=no` in OSM) gets
  a red ✕ and is never the recommended lane; needs packs built from now on
  (new `lane_closed` road-features rows). (2026-11-29)
- **World packs, 2026-11-29:** the Netherlands (12 provinces), Mexico (31 states and
  the capital), Brazil's Sudeste (4 states) and India's Southern Zone (8 states
  and territories) are published in parts, and the whole regions are marked as
  replaced. 114 regions to choose from, median 79 MB; the README coverage table
  has the new sizes. Kantō stays whole (openstreetmap.fr has no prefecture
  borders). (2026-11-29)
- **Split regions:** a region replaced by smaller ones (the Netherlands by its
  provinces, Mexico by its states) is no longer offered; an installed copy
  keeps working and shows **Switch** to download the parts you need, then to
  remove it. (2026-11-29)
- **Route overview:** the rest of the route with the driven part in grey,
  direction arrows and a destination pin, and a sheet with time, distance,
  arrival, traffic lights and toll gates ahead (no toll prices: there is no
  open data). **Stay in overview**, or **Back to driving** after 15 s.
  (2026-11-29)
- **Line to the destination:** a thin straight line from you to the
  destination while navigating (Settings › Navigation). (2026-11-29)
- **Speed warning:** over the limit, the speed turns red; over a posted limit
  the screen edges also glow red and one short tone plays (not over an
  estimated one, which may be wrong); at the limit, +5 % (default) or +10 %
  (Settings › Navigation). A new limit shows large for a few seconds, and the
  next speed camera or limit change within 1.5 km shows by the speed.
  (2026-11-29)
- **Average speed checks:** inside a zone the speed shows your average and
  the distance left, red when the average is too high. Zones and
  traffic-light counts appear once region packs are rebuilt. (2026-11-29)
- **Highway mode:** the next service area and toll gate on a motorway; tap
  for every one ahead and a spoken **Remind me**. Service-area amenities
  appear once region packs are rebuilt. (2026-11-29)
- Test builds check for a newer test build once a day and install it from
  inside the app (Settings › Updates); off in Private mode. (2026-11-29)
- **Lane view while navigating:** near a junction with lane data, the
  tilted map draws the road lane by lane, with the lanes to take in the
  route colour and arrows painted on them, from open data only (Android;
  not yet tried on a phone). (2026-11-29)
- **Direction signs on the map:** at motorway exits and forks, a signboard
  with the exit number, route numbers and places, in the country's sign
  colours (green in China, the US, India and Japan, blue on Dutch and
  German motorways). Chinese place names are drawn offline. (2026-11-29)
- **Built-in world map**, so the map is never blank offline or in Private
  mode: drawn under everything else, and as the whole map in Private mode
  outside downloaded regions. 14 MB, built from Natural Earth and OSM water
  polygons; disputed borders are left out. (2026-11-29)
- **World search with nothing downloaded:** countries, states and provinces,
  cities and towns from the bundled world index, under the region's own
  results, on the phone (also in Private mode). (2026-11-29)
- **Stacked map sources:** downloaded regions, the online map and the world
  base are drawn together for the view, so the strip past a region's edge
  is no longer blank, and a source change happens in place with no flash.
  The **Online map** mark and OpenFreeMap's credit follow what the map
  really draws. (2026-11-29)
- **"Download this region?"**: a small banner when the map rests over a
  region that is not on the phone, with its size, Download and close.
  (2026-11-29)
- **"Download N regions on this route"** in the route sheet, with the total
  size and one storage check. (2026-11-29)
- **Town search in Offline regions:** typing a town lists the region that
  holds it ("Zwolle is in Overijssel"). (2026-11-29)
- **World map from the first launch.** Outside downloaded regions the map
  comes from OpenFreeMap, place search from Photon (results marked
  "Online") and directions from an online Valhalla server ("Online route").
  Inside a downloaded region the map, search and routing stay on the phone;
  there a search goes online only when you tap **Search online**. Each
  server is a setting. (2026-11-29)
- **Private mode** (Settings > Privacy and the welcome card) turns every
  online feature off in one switch. The privacy charter lists the new network
  calls and records the change to commitment 6. (2026-11-29)
- **Pack pipeline for every country:** a world catalogue
  built from Geofabrik's extract index, big countries split into states or
  provinces, published per continent. Not built and published yet; see
  In progress. (2026-11-29)
- **Offline regions screen for the whole world:** search (accents ignored),
  "Near you" first, regions grouped by continent and country, and
  **Update all**. Downloads can come from any release a region names, still
  checked by SHA-256. (2026-11-29)
- `docs/competitor-architecture.md`: how the leading offline-map apps
  work, read from their source, and the plan Orbit takes from it (a world map
  inside the app, regions cut by fixed borders, a signed catalogue). (2026-11-29)
- This changelog; every push adds a line here (CONTRIBUTING.md). (2026-11-29)

### Changed
- **Bigger navigation car:** the car on the map is drawn at 88 dp instead of 64 dp, so the tyres, glass and tail lamps
  read better at the driving tilt (the compass ring around it is unchanged). Checked on emulator frames, not on a phone. (2026-11-29)
- **Settings grouped into cards:** the settings list is organised into titled sections (Map, Navigation, Battery, Privacy, Routing, Region packs, Updates, About), each set in its own rounded card with a consistent header, so related controls read as a group instead of one long scroll. Every setting, its text and its behaviour are unchanged (2026-11-29)
- **Navigation car refined:** the tyres now show beside the body (dark, with a lighter rim edge, under small arch flares), the rear glass is a deep blue-grey with a soft reflection instead of near-black, with painted pillars and roof between the panes, the paint is brighter on top and darker low down with a thin dark edge so the car holds on the white day map as well as the night map, and the tail has two distinct lamp clusters joined by the glowing bar over a thin contact shadow. Same 13 sprites, size and footprint (168 KB in all); checked on contact sheets only, not yet on a phone (2026-11-29)
- **One permission fewer:** the app no longer declares `ACCESS_WIFI_STATE`. MapLibre Native's library manifest asked for it, but no code in the APK (Orbit's, any library's, MapLibre's native library) uses Android's Wi-Fi API, so the app's manifest removes it; the privacy check now fails any APK that declares it instead of warning, and the charter's known gap is closed (checked in the compiled code; online-map behaviour without it is left to the CI emulator run) (2026-11-29)
- README rewritten with the logo, current screenshots (each labelled phone,
  emulator or desktop preview) and worldwide coverage; brand page and social
  image in `docs/brand`. (2026-11-29)
- The navigation car is a sleeker pearl-white sedan with a glowing tail-light
  bar. (2026-11-29)
- README driving screenshots show the new navigation car. (2026-11-29)
- Privacy charter: the change to commitment 6 (online map on by default,
  Private mode as one switch) is open for comment in issue #3 for 30 days, as
  commitment 10 requires. (2026-11-29)
- **Smaller region downloads:** maps keep only what the app draws (20–40 %
  smaller), and the largest regions come in parts (the Netherlands by
  province; Mexico, Brazil's Sudeste, southern India, Kanto by state or
  prefecture) once rebuilt. (2026-11-29)
- **Cleaner 3D buildings** on the Android map: pale, softly lit blocks from
  zoom 15 that rise smoothly to their mapped height, instead of flat
  footprints; streets hide behind them in the tilted navigation view, while
  the route and names stay on top. Settings → Map → **3D buildings** (on by
  default); battery saver draws flat footprints instead, switched in place.
  (2026-11-29)
- China's 31 provinces, Hong Kong and Macau are published as offline
  regions (the first world-catalogue build: 33 regions, 5.3 GB, 31 minutes).
  India, Japan, the Netherlands, Kenya, Brazil and Mexico are building.
  (2026-11-29)
- Test builds bundle the world base (`world-base-20261129`: world map to zoom 7,
  12,000 places, region borders; 14 MB). APK size budget 45 MB release,
  60 MB debug. (2026-11-29)
- CI publishes the test APK (`android-test-latest`) and region packs from
  `main` as well as `milestone-1`. (2026-11-29)
- Region packs: Tokyo, Nairobi, São Paulo, Mexico City and Shenzhen are
  published next to Amsterdam and Delhi NCR. (2026-11-29)

### Fixed
- The estimated speed-limit sign no longer shows a "~" before the number (it looked like a minus); the dashed ring already marks it as estimated. (2026-11-29)
- The update-notes check accepts any changelog category (Added/Changed/Fixed …) as the lead, not only "Added", so a release that leads with a change no longer fails CI. (2026-11-29)
- **Zoom no longer turns the car into an arrow:** while navigating, a pinch-zoom or two-finger tilt now
  keeps following, so the 3D car stays and the map keeps tracking your position; only a one-finger drag
  that moves the map (a pan) leaves follow for browsing. A pan is told from a zoom/tilt by how far the
  map centre moved on screen. The zoom you set with a pinch now sticks: the follow keeps it as an offset
  on the speed-based zoom instead of snapping back, and the offset is cleared when you leave follow or
  the trip changes (not yet checked on a phone) (2026-11-29)
- Android: online, outside every downloaded pack, the map no longer goes blank when the online
  tiles are slow or unreachable: the bundled world base now keeps its place labels drawn under the
  online map at every zoom (labels collide away where the online map labels the place too, so they
  add nothing where it renders), so a city whose tiles will not load still shows its own and nearby
  names rather than an empty screen; a failing tile source never blocks the rest of the map from
  drawing. The coarse world-base land and water stay capped as before (their z7 geometry would bleed
  past the detailed data); the full degraded map — its roads and coastline — waits on a
  render-failure signal, which is not wired yet. (2026-11-29)
- Android: the "Download this region?" prompt now appears for any area you browse at zoom 8 or
  closer that has no installed pack — including hand-made city regions such as Delhi NCR and places a
  region's box covers but its drawn border does not (Noida sits in Delhi NCR's pack but outside the
  Delhi border): when no border or box holds the map centre, the nearest downloadable region within
  reach is offered, the smallest where several are equally close. (2026-11-29)
- Android: every call into the speech engine (spoken prompts, stop, mute, shutdown) now runs on the
  voice thread, so a prompt while the voice is loading no longer blocks the caller; route features,
  closed lanes and guidance from an older route (or a trip that ended) can no longer overwrite the
  current route's, and a reroute clears them at once; offline routing tries the other installed
  regions holding the whole trip (a replaced old region last), then the online server outside Private
  mode, when the chosen region finds no road or path; the updater re-reads update.json once when the
  file at the rolling URL is a newer build than offered (and never resumes from another build's
  bytes); turning Private mode on stops an update check or download in progress. (2026-11-29)
- Region packs: the openstreetmap.fr fallback no longer refuses a region whose polygon runs
  out over the sea (India's Eastern and Western Zones): up to 12 % of its boundary may lie
  outside a sub-region extract and up to 60 % outside the country extract. (2026-11-29)
- Android: the app could freeze ("Orbit isn't responding") after Directions
  to a far place: the speech engine loaded its voice, and a long route
  (thousands of points) was turned into route cards and the map line, on the
  main thread. Both now run in the background, and an online routing server
  that does not answer shows an error after 45 s. (2026-11-29)
- CI: installing osmium retries when Ubuntu's package mirrors are briefly
  unavailable, instead of failing the region build. (2026-11-29)
- Android: fewer map updates after a style load (empty runtime sources are no
  longer re-sent, the overview's sprites go in with the style, the same
  route's colours are set once). The emulator's idle check now starts when
  MapLibre reports the map at rest, since one emulator frame can take longer
  than its 2 s quiet wait, and lists every map change behind a frame it
  counts. (2026-11-29)
- Region packs: the pack check accepts the new traffic-light and average-speed
  rows of the road features file; city packs failed to build without it.
  (2026-11-29)
- Region packs fall back to openstreetmap.fr when Geofabrik refuses the
  build machines; the region is cut to the same borders. (2026-11-29)
- World base workflow: publishing a new versioned release failed with
  HTTP 403; the release is created first, then its files are uploaded.
  (2026-11-29)
- Region packs: a world-catalogue build could hand the build jobs doubled
  region ids (`kenya-kenya`, `india-southern-zone-southern-zone`; none was
  published). The catalogue and the plan now refuse any id that ends in a
  repeated part and check each id against its generated profile; tests cover
  the six-country dispatch and keep China's published ids as they are.
  (2026-11-29)
- Region packs: downloads from Geofabrik retry for about ten minutes with
  growing, jittered waits (connection errors, HTTP 429 and 5xx), at most 8
  build jobs run at once, and a world-catalogue region whose extract cannot
  be downloaded fails with a clear message (or uses its parent extract when
  that is already on disk) instead of an openstreetmap.fr fallback it does
  not have. (2026-11-29)
- Publishing: every missing release is created before anything is uploaded,
  with retries on HTTP 403 and 5xx and a last try without `--target`; the
  packs, world base and Android test-build workflows share the helper.
  (2026-11-29)

## 2026-11-29 — merged into `main` (#1)

The first full merge: the web prototype, the Android app, region packs and
the shared libraries.

### Android app (`apps/android`)
- **Map and packs:** MapLibre Native map with Orbit's day and night styles;
  offline region packs (map with points of interest and Orbit's own icons,
  search, road features, Valhalla routing tiles, transit timetables), checked
  against `packs.json` (size + SHA-256), downloaded compressed, resumable, in a
  background service with Cancel, a storage check and a Wi-Fi-only option.
- **Routing:** on the phone (valhalla-mobile) for routes and reroutes; Drive,
  Two-wheeler, Bike and Walk; online server as an opt-in.
- **Navigation:** turn card with lanes and junction view, posted or estimated
  speed limit (sign style by country), trip rail, frosted panels, compass,
  satellite panel, highway panel, camera alerts, overview, arrival sheet,
  voice; points of interest hidden while driving except fuel, charging and
  parking.
- **Positioning:** held still at a stop, heading from course / route / compass
  (or none), snapped to the route, estimated through short GPS gaps.
- **Search and places:** offline search with typo tolerance; category chips
  and search along the route; saved places and recents (on the phone only);
  opens `geo:` and map links from other apps without a network lookup.
- **Polish:** first-start welcome with a region suggested from GPS,
  accessibility pass (TalkBack, 48 dp targets, contrast, reduce motion),
  About and licences screen, redesigned route option cards.
- **Builds:** signed test APK for phones, `org.orbitmaps.app.beta`, at
  [android-test-latest](https://github.com/namanwtf/orbit/releases/download/android-test-latest/orbit-arm64-v8a.apk);
  newer test builds install over older ones. Release APK 26.0 MB (arm64),
  0 trackers.

### Fixed (found by the emulator test)
- A crash when navigation started (a text pattern Android rejects).
- The US speed-limit sign shown in Amsterdam (country from the phone's SIM
  instead of the position).
- Walking turn card read "onto Turn left onto the walkway.".
- The regions screen's accessibility tree went stale (TalkBack and test tools).

### Region packs (`infra/`)
- Pipeline from OpenStreetMap extracts to packs, published by the Region packs
  workflow to the `packs-latest` release; country codes; compressed downloads;
  transit timetables from open GTFS.

### Libraries (`packages/`)
- **search-core:** 95.3 % top-3 on the public query set, keystroke p95 under
  4 ms.
- **guidance-core:** default speed limits for 30+ countries, lane inference,
  junction schematics, phrasing.
- **transit-core:** RAPTOR journey planner over offline timetable packs.

### Web prototype (`apps/web`)
- Navigation screen with simulated drives on real routes, worldwide transit
  through MOTIS, themes, and battery-disciplined rendering.

### Project
- Apache-2.0 licence; privacy charter; battery benchmark method; CI for every
  part, including an emulator end-to-end test (download, search, route on the
  phone, drive, map link, walk, reroute) with privacy and battery checks.
