# Orbit privacy charter

These are binding commitments for every Orbit build we publish: the Android app
now, the iOS app later, and any official server. They are written so that
anyone can check them. A release that breaks one is a bug of the highest
priority, and the release notes say so until it is fixed.

Why a charter: users of open map apps have been let down before — an app sold
and loaded with trackers, affiliate links added without consent, offline maps
moved behind a paywall. Promises only count when they are public, specific and
testable. The background is in [strategy.md](strategy.md#1-where-the-incumbents-stand).

## The commitments

1. **Zero trackers.** No analytics, crash-reporting, advertising or
   attribution SDKs, in any build. No Google Play Services or Firebase. Every
   release is scanned with [Exodus Privacy](https://reports.exodus-privacy.eu.org/)
   and the report is linked from the release notes.
2. **No accounts.** No feature needs an account, an email address or a phone
   number. If a future opt-in feature needs to recognise a device (for example
   to sync between your own devices), it uses keys you hold, not an Orbit
   account.
3. **No ads, no affiliate links, no sponsored results.** Search results and
   routes are never ranked for money. No referral links to hotels, taxis or
   shops.
4. **Offline is never paywalled.** Downloading packs, offline maps, offline
   search, offline routing and offline guidance are free, for every region,
   with no download caps. If Orbit ever offers something paid (for example
   hosting for organisations), it never takes an offline feature away.
5. **Every network call is listed.** The table below lists every host the app
   can contact, when, and what it sends. A pull request that adds a network
   call must update this table (see the
   [pull request template](../.github/PULL_REQUEST_TEMPLATE.md)). The app's
   About screen summarises it and links to this charter, and Settings ›
   Privacy › **Went online** lists what actually went online on your phone
   (see below; since 2026-12-07).
6. **Orbit stays offline unless you ask, and Private mode turns every online
   feature off in one switch.** Orbit shows the whole world from the first
   start with the small world map built into the app (countries, big cities,
   main roads, coastlines); where you zoom into an area with no downloaded
   region, a **Download** button offers that region with its size. Nothing
   goes online unless you tap something that says it goes online (**Search
   online**, **Get this route online**, **Check now**, **Download**, opening
   **Offline regions**, **Send**), or turn on one of these switches, each off
   by default and each naming the server and what it gets: Settings ›
   Privacy › **Online map outside downloaded regions**, **Also search online
   as you type** and **Use online routing automatically**, Settings › Updates ›
   **Check for updates automatically**, Settings › Offline maps › **Check for
   map updates**, Settings › Privacy › **Always open short links**, and
   Navigation › Routing › **Always online**. The online servers are open and
   self-hostable (listed below, each one a setting). **Private mode** (Settings,
   and the first-run screen) wins over all of them: only downloaded regions
   are used, and **no network call is made while you navigate**. Inside a
   downloaded region the map (at zoom 5 or closer), search and routing run on
   the phone whatever the settings. Every online result is labelled (*Online
   map*, *Online* search results, *Online route*). Features that send more
   than that — live transit times, traffic contribution — stay off until you
   turn them on, each with a sentence saying what it sends and where.
   *Changed on 2026-12-11* (a strengthening, the practice of offline-first map
   apps): from 2026-11-29 until this change the online map, search as you
   type and online routes outside the downloaded regions, and the daily
   update check, were on by default. They are now off until turned on, and
   every one of them stays one tap or one switch away. An install that had
   them on sees a one-time card on its first start after the update listing
   each with its switch, set to the new default (off), and **Keep them on as
   before** turns them all back on in one tap: nothing changes silently.
   *Changed on 2026-11-29* (before any stable release): the project owner
   decided that a maps app must show the world map from the first launch, as
   other offline map apps do, with privacy as one switch rather than a wall;
   that weakening was open for comment in
   [issue #3](https://github.com/namanwtf/orbit/issues/3). The built-in world
   map now covers the first launch without going online.
7. **Location stays on the device.** Your position, routes and searches are not
   stored on any server and never leave the phone, except as the minimum input
   of an online feature (outside Private mode): the start of a route no
   downloaded region covers, the map centre rounded to about 1 km as a search
   bias, the tiles of the area the map shows, the place of a map report or an
   answer to a map question you send.
   No location history is recorded unless you ask for it, and then only on the
   device. Saved places and the list of recent destinations (the last 20
   places you asked a route to) live in one file in the app's private
   storage, are never backed up to a cloud, and the recents can be cleared or
   switched off; in Private mode no destination is added to them. Everything Orbit keeps on the phone is listed under
   [Data kept on the phone](#data-kept-on-the-phone-android).
8. **Published traffic captures.** Every release comes with a capture of all
   network traffic during a scripted session (see [How we verify](#how-we-verify)),
   published next to the release.
9. **Self-hostable servers.** Every server address the app uses is a setting.
   Every service the app can talk to either runs open-source software (map
   tiles: OpenFreeMap; search: Photon; routing: Valhalla; transit) or is a
   plain static file host that any self-hosted web server can replace (region
   packs). Nobody depends on an Orbit-run or proprietary server
   to use Orbit. Where a default host is not open source, it is listed as a
   known gap below.
10. **No silent changes.** This charter can be strengthened at any time.
    Weakening any commitment needs a public issue open for at least 30 days and
    a major version bump; the change is listed at the top of the release notes.

## Network calls

### Android app (v0.1)

Offline first, with one switch over everything (Settings → Privacy →
**Private mode**, also on the first-run screen; while that screen is open the
map behind it uses no online tiles and no update check runs; since
2026-12-07). The rules live in one place in the code (`privacy/OnlinePolicy`,
unit-tested: with the default settings and no tap, no service may go online):

- **The default (since 2026-12-11).** Nothing goes online unless you tap
  something that says it goes online. Outside the downloaded regions the
  map shows the world map built into the app and a **Download <region> ·
  <size>** button; search answers from the downloaded regions and the
  built-in world place index, with **Search online for "…"** under the
  results (it says it sends the words you typed and the map's rough area to
  the search server); a route that no downloaded region can make offers
  **Download maps along the route** (the regions and their total size, worked
  out on the phone from the start, the destination and the straight line
  between them, and said to be an estimate) and, second, **Get this route
  online** (it says it sends the start and destination to the routing
  server; reroutes of that trip may then go online too). A place card for a
  place outside your regions offers its region's download.
- **Switches you can turn on** (each off by default, each a sentence naming
  the server and what it gets): **Online map outside downloaded regions**
  (OpenFreeMap tiles where you have no region), **Also search online as you
  type** (Photon, outside your regions), **Use online routing automatically**
  (Valhalla, when no offline route is possible, reroutes included), and in
  release builds **Check for updates automatically**. With all of them on,
  Orbit behaves as the earlier hybrid default did. What comes from a server
  is labelled: **Online map** (with **Loading online map…** while tiles
  arrive) under the map, **Online** on each online search result, **Online
  route** above the route options. Each server is a setting in Advanced and
  can be left empty to turn just that one off.
- **Inside a downloaded region** the map (at zoom 5 or closer), search,
  routing and rerouting run on the phone with no network, whatever the
  switches say; **Search online** still works on a tap, and Routing →
  **Always online** sends every route.
- **Private mode on.** None of the three servers is used, whatever the switches say: the map shows only
  downloaded regions, search only their offline index, and routes outside
  them fail with a message saying which region to download. The only calls
  left are the region list and downloads you start (and timetables, on
  request). Private mode also overrides Routing → **Always online**, and in
  builds that have the updater it turns the update check off, Check now included.

Routing runs **on the phone** whenever a downloaded region with routing
tiles holds the route, for the first route and for every reroute; the
online server is used only when none does (or when the closest region finds
no road at one end, or none within 3 km of it, because the trip leaves it)
and you tapped **Get this route online** for that trip or turned on **Use
online routing automatically**, or for every route with Routing set to
**Always online**.

| What | When | Host (default; changeable in Settings) | What is sent |
| --- | --- | --- | --- |
| Online map tiles — **only with Online map outside downloaded regions on (off by default), not in Private mode** | With Settings › Privacy › **Online map outside downloaded regions** on (off by default since 2026-12-11; before, on by default), while the map shows an area no downloaded region holds (the map centre outside every region's box, or zoomed out below zoom 5 so that a whole continent is in view), from the first start once the first-run screen is closed (none while it is open, so Private mode can be turned on first). The car screen's map follows the same rules and drops the online map the moment Private mode is turned on (since 2026-12-07; before, it could keep online tiles for up to 15 minutes, and used them before the first-run screen was closed). Never for an area inside a downloaded region at zoom 5 or more: those tiles are read from the pack file on the phone | `tiles.openfreemap.org` ([OpenFreeMap](https://openfreemap.org): open source, self-hostable, no key, no tracking) | A request for the TileJSON (`/planet`), then one request per vector tile in view (its zoom/x/y, so the server learns which area you look at), and label glyphs for scripts the app does not bundle (font name and character range; the bundled Latin, Greek and Cyrillic ranges are answered from the APK). User-Agent `Orbit (+https://github.com/namanwtf/orbit)`, without the version: MapLibre's own (`<application id>/<version> (<build>) MapLibre Android/<version> (<commit>) Android/<API level> (<processor>)`) is replaced on the phone (`map/MapHttp`, since 2026-12-06; before, it named the Android version and processor type). No cookies, no id. Tiles are kept in MapLibre's cache in the app's private storage |
| Online search — **only when you tap Search online, or with Also search online as you type on (off by default); not in Private mode** | When you tap **Search online for "…"** under the results (it says what it sends and to which host): one request for that query. With Settings › Privacy › **Also search online as you type** on (off by default since 2026-12-11; before, this was the default outside the downloaded regions), also while you type with the map outside every downloaded region (its centre, else your position, in no region's box): 0.4 s after the last keystroke, for queries of 3 or more letters, at most one request at a time (the request of an older query is cancelled). Offline results show first | `photon.komoot.io` ([Photon](https://github.com/komoot/photon): open source, OpenStreetMap data, self-hostable; public instance under a fair-use policy) | The query text, `lang=en`, a result limit, and the map centre rounded to 2 decimals (about 1 km) as a location bias (before the map has a centre, right after the start, your position rounded the same way), with Photon's bias settings `zoom=10` and `location_bias_scale=0.1` (the same for everyone); User-Agent `Orbit (+https://github.com/namanwtf/orbit)` (since 2026-12-07 without the version). Never a precise position, no cookies, not an id |
| Online route — **only when you tap Get this route online, or with Use online routing automatically on (off by default); not in Private mode** | When you tap **Get this route online** for a route that no downloaded region can make (it says it sends the start and destination and names the host), and on reroute during that trip (Ferrostar's off-route detection); with Settings › Privacy › **Use online routing automatically** on (off by default since 2026-12-11; before, the default), for every such route by itself; also when the downloaded roads come no nearer than 3 km to the start or the destination (since 2026-12-07; before, such a route was shown ending that far away). Also every route and reroute with Routing set to **Always online**; turning on Private mode (or Routing → On device first, or clearing the server) during such a trip moves its reroutes to the phone at once (since 2026-12-07; before, they went online until the trip ended) | `valhalla1.openstreetmap.de` (FOSSGIS public Valhalla server, open source) | Start and destination of that route and the travel mode's costing (`auto`, `motor_scooter`, `bicycle`, `pedestrian`) with its options; on reroute, your current position (with direction of travel, if known) and the destination, at full precision (a route needs them). User-Agent `Orbit (+https://github.com/namanwtf/orbit)` for every request, **Always online** included (since 2026-12-07; before, the fallback requests named the app's version and Ferrostar's carried the HTTP library's `okhttp/<version>`). No cookies, no id |
| Region list — **also in Private mode** | When you open **Offline regions** (also from the first-start card's **Choose a region**), tap its refresh button, change the pack server while it is open, or tap **Retry** on a failed region download (so the retry fetches the files listed now) | `github.com` (release `packs-latest`), which redirects each download to GitHub's asset host on `githubusercontent.com` (at the time of writing `release-assets.githubusercontent.com`) | A request for `packs.json`, with the User-Agent `Orbit (+https://github.com/namanwtf/orbit)` (nothing about the phone; since 2026-12-07, before the HTTP library's `okhttp/<version>`), no cookies; your IP address, as with any HTTPS request. The regions around you are picked out of that list on the phone: your position is not sent |
| Region list for the download helpers — **removed on 2026-12-11** | Never. Before 2026-12-11 the map's **Download this region?** banner and the route sheet's region row read `packs.json` once per app start by themselves (outside Private mode). They, and the place card's region row, now use the region list built into the app (names, boxes and sizes) until Offline regions has read the live one; a tapped **Download** reads the live list first, as listed above | — | Nothing |
| Region pack download — **also in Private mode** | When you tap **Download**, **Update**, **Retry** or **Continue** for a region (or **Use mobile data** for a download waiting for Wi-Fi), or **Download terrain** for one. It runs in a foreground service with a progress notification, so it keeps going when you leave the app, and retries network errors with backoff (2 s doubling to 5 min, 8 attempts) | Same two hosts as above | Requests for the pack files (map, search index, road features, routing tiles; the terrain and contour files only after **Download terrain**), as their xz copy (`<file>.xz`, the binary search index) or gzip copy (`<file>.gz`) where `packs.json` lists one, from the same release; an interrupted file resumes with a `Range` request. User-Agent `Orbit (+https://github.com/namanwtf/orbit)`, no cookies. Nothing else |
| Map update check — **only if you turn it on, not in Private mode** | With Settings › Offline maps › **Check for map updates** turned on (off until you turn it on): about once a week, on Wi-Fi or another unmetered network with the battery not low, scheduled by the system while Orbit is closed | The pack server above | A request for `packs.json`, the same file for everyone; the files it lists are compared with the regions on the phone, on the phone, and nothing is downloaded |
| Short map link — **only when you say yes, not in Private mode** | When you open a short map link (`maps.app.goo.gl`, `goo.gl/maps`, `g.co`) shared from another app and tap **Open** on the question, or always with Settings › **Always open short links** on (off by default) | Google's own link hosts only | The short link itself: one HTTPS `GET` per redirect, at most 5, following redirects only to Google's hosts; only the `Location` header of each answer is read, nothing is stored. A generic browser User-Agent (`Mozilla/5.0 (Linux; Android 14) …`, the same text on every phone, not this phone's), no cookies, no referrer. The long link it ends at is then read on the phone. The link service learns that someone opened that link, from your IP address |
| Report a problem — **only when you tap Send, not in Private mode** | When you tap **Send** on **Report a problem**, or **Send now** on Settings › **Reports waiting** for reports that could not be sent earlier (they wait on the phone; nothing is retried in the background). In Private mode neither sends: the reports stay on the phone (since 2026-12-06; before, **Send now** still sent them) | `api.openstreetmap.org` | An anonymous, public OpenStreetMap note: its position (6 decimals, the point you reported, which can be where you stand) and the text you wrote, shown to you before it is sent; no account, no cookies, User-Agent `Orbit (+https://github.com/namanwtf/orbit)` (no version, no device; since 2026-12-07, before just `Orbit`). The note is public on openstreetmap.org |
| Help improve the map — **only when you tap Send, not in Private mode** | When you tap **Send … to OpenStreetMap (goes online)** in Settings › Offline maps › **Help improve the map** for the answers waiting there (since 2026-12-09). Answering a question (on a place card or in that list) only saves the answer on the phone; the questions are worked out on the phone from your downloaded regions, when you open a place card or that page, never in the background. Nothing is retried by itself; in Private mode nothing is sent and the answers stay on the phone | `api.openstreetmap.org` | The same request as **Report a problem**, one per answer: an anonymous, public OpenStreetMap note at the place's position (6 decimals; the place, not where you stand) with a text shown to you before you save it: the place's name and kind, your answer, the tag a mapper could add and a link to that spot on openstreetmap.org. No account, no cookies, the same User-Agent. Listed under **Map report** in Went online. The note is public on openstreetmap.org |
| Timetable check — **also in Private mode** | When you tap **Check for timetables** on the public transport sheet | The pack server above | A request for `packs.json`, to see whether the region has a timetable file; User-Agent `Orbit (+https://github.com/namanwtf/orbit)`; nothing else |
| Timetable download — **also in Private mode** | When you then tap **Download timetables** | The pack server above | A request for the region's timetable file; nothing else |
| Update check — **release builds only; on a tap, or with Check for updates automatically on (off by default); not in Private mode** | At most once a day, when Orbit starts or comes back to the foreground, and only with Settings › Updates › **Check for updates automatically** on (off by default since 2026-12-11; before, on by default); not while navigating, and not before the first-run screen is closed. Also when you tap **Check now** (works with the daily check off, never in Private mode). Every release build has the updater: the official build (`org.orbitmaps.app`) checks the **official releases** feed, the test builds (`org.orbitmaps.app.beta`) the **android-test-latest** pre-release. Debug builds have no update check at all | `github.com` (official: `/namanwtf/orbit/releases/latest/download/update.json`, the latest non-prerelease release; test: `/namanwtf/orbit/releases/download/android-test-latest/update.json`), redirected to GitHub's asset host as above; on test builds the address is a setting (**Update server**), empty for none; the official build always uses the official feed (since 2026-12-07; before, a typed address was used until the next restart), and **Check for updates automatically** off (the default) is how to stop its daily checks | Nothing but a plain `GET` of `update.json`, the same file for everyone: no query parameters, no cookies, User-Agent `Orbit (+https://github.com/namanwtf/orbit)` without the version (your IP address, as with any HTTPS request). The installed version is not sent: the file's `versionCode` is compared with it on the phone |
| Update download — **release builds only, not in Private mode** | When you tap **Update** on the "Orbit update available" banner or Settings › Updates, then **Download and install** | The URL `update.json` gives for your phone's processor (today under `github.com/namanwtf/orbit/releases/…`, redirected as above) | A request for that one APK (an interrupted download resumes with a `Range` request), same User-Agent, nothing else. It is checked against the size and SHA-256 in `update.json` and handed to Android's installer, which asks you before it installs; it is deleted after the install or at the next start |
| Map glyphs — **only if you set a glyph URL** (blank by default) **and Online map outside downloaded regions is on** (since 2026-12-11), **not in Private mode** (since 2026-12-07; before, a glyph URL you set was still used in Private mode) | When the map needs label glyphs the app does not bundle (with a glyph URL set, also inside downloaded regions) | The glyph server you entered | Requests for font ranges (font name and character range); nothing else |

Every request above but the short link carries the same User-Agent, `Orbit (+https://github.com/namanwtf/orbit)`: the app and where its source is, never the app's version, the Android version, the phone's model or its processor. The app's HTTP client (`AppHttp`) and the map's (`map/MapHttp`) both put it on every request, whatever a library would have sent, and a unit test fails if code builds an HTTP client without it (since 2026-12-07). The short link lookup keeps its generic browser User-Agent, so Google's link service is not told the link was opened in Orbit.

**See it on your phone: Settings › Privacy › Went online** (since 2026-12-07).
Every request above that reaches the network is listed there, by day and by
reason (online map, map labels, region list, region download, online search,
online route, map report, timetables, update check, update download, short
link), with the server's host name, how many requests, the bytes received
and how many failed. It is recorded by the three ways the app has onto the
network: the app's HTTP client (`AppHttp`, and every copy of it), the map's
(`map/MapHttp`, which MapLibre uses for every tile, TileJSON and glyph) and
the short link lookup (`places/HttpUrlTransport`); a unit test fails if code
builds another client without it. A request answered on the phone (a bundled
glyph range) is not listed, because it did not go online. Only the host is
kept, never the path or query, so no search text, place or route is in it.
The list is kept in `files/went-online.jsonl` (see below); in Private mode it
is kept in memory only, until Orbit closes. What it cannot see: the DNS
lookups Android makes for these hosts, and anything outside Orbit's process,
such as the phone's network location service asked for a rough position
(below): Orbit makes no network request for it and cannot tell whether that
service went online, so it is not listed.

Not using the network, in either mode: the map (at zoom 5 or closer),
place search (unless you tap **Search online**) and routing (unless Routing
is **Always online**) inside downloaded regions, the map outside them
unless you turned the online map on, the world map, world place
search and region borders bundled in the app (read from the APK; once a
build bundles them), which region lies under the map or along a route,
category and along-route search, rerouting in
every travel mode inside a region, road alerts, spoken guidance,
speed-limit inference, positioning (GPS only; the phone's network location
only while the browse map has no GPS fix: one position when you tap **Once**
on the "No GPS yet" bar, or, after you tap **Always** or turn on Settings ›
Privacy › **Use Wi-Fi & mobile network when there is no GPS** (off by
default), by itself at most once a minute while Orbit is open on the map and
GPS has no fix, never while navigating, in the background or in Private
mode. Orbit sends nothing itself, but on many phones that location service
looks the Wi-Fi and cell towers up online, as the bar's (i) and the setting
say; since 2026-12-15), transit journey planning from a downloaded timetable, saved
places and recents, links and text shared from other apps (read on the
phone; only a short link is ever asked about, as listed above), the region
suggestion, the About screen and its licence list, the screen-off
notification and simulation. Ferrostar's own HTTP client in on-device mode
refuses every request, and the Valhalla config the app writes next to the
pack's routing tiles has no tile URL, no traffic file and no elevation
source, so it cannot fetch anything; the online fallback is a separate
client that the route provider calls only when no region covers the route,
Private mode is off, and you tapped **Get this route online** or turned on
**Use online routing automatically**. There is no background network
activity besides a region download you started and, only if you turned them
on, the update check above (at most once a day, when the app is opened) and
the weekly map update check; no polling. Debug builds
have no update check.

Not Orbit's network calls, but started from it: the About screen's links
(source code, this charter, the issue tracker), **Website** on a place card,
the link to a map report you sent, and **Share** on a place card hand a URL
or a plain `geo:` URI to an app you pick (a browser, a messenger); what that
app does is up to it. The texts Orbit prepares for you to send yourself
carry a position: **Share** on a place card (the place's name, coordinates
to 5 decimals and a `geo:` URI), **Share ETA** while navigating (the
destination's name, plus code and an openstreetmap.org link, and the road
you are on), **Send my location by SMS** (your position to 5 decimals), a
shared track (a GPX file with every point and its time; the file names the
creator `Orbit`, no version) and the trip diary and saved-places exports
(written to a file you pick). Nothing is sent until you pick the app or the
file; a place shared is only ever the one on the card, never your Home
unless that is the place you share.

Permissions (v0.1), as read from the built APK by the automated check below:

| Permission | Why |
| --- | --- |
| `INTERNET` | The calls in the table above: started by you, or (outside Private mode) by a switch you turned on, such as the online map outside your downloaded regions |
| `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION` | GPS position (`LocationManager` GPS provider; the network location provider only while the browse map has no GPS fix: one position when you tap **Once** on the "No GPS yet" bar, or at most once a minute with **Always** / Settings › Privacy › **Use Wi-Fi & mobile network when there is no GPS** on (off by default), only in the foreground on the map, never in Private mode) |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_LOCATION` | Guidance with the screen off, and a track you record with the screen off (one "Recording a track" notification with Stop, started from the screen when you start recording, so no background location permission is asked for) |
| `FOREGROUND_SERVICE_DATA_SYNC` | A region download you started keeps going when you leave the app (one progress notification with Cancel) |
| `ACCESS_NETWORK_STATE` | The "Wi-Fi only" download setting: whether the current network is metered, and a callback while a download waits for a network. Read on the phone only. Merged in from MapLibre Native's library manifest; Orbit's own code uses it only for downloads, MapLibre's connectivity listener asks whether any network is up before it loads online map tiles |
| `POST_NOTIFICATIONS` | The ongoing guidance notification, the track recording notification and the download progress notification (asked once, before the first download, on Android 13+; downloads run without it too) |
| `POST_PROMOTED_NOTIFICATIONS` | Android 16 and later: lets the ongoing turn card show as a "live update" (progress along the route, the distance in the status-bar chip). A normal permission, granted at install with no prompt; it reads nothing and sends nothing |
| `androidx.car.app.NAVIGATION_TEMPLATES`, `androidx.car.app.ACCESS_SURFACE` | Android Auto: the car app library's two normal permissions. The first lets Orbit show its turn card, route preview and places list on the car screen as navigation templates; the second lets it draw its map on the car's display surface. Granted at install with no prompt; they read nothing from the phone and send nothing. Declared in `apps/android/app/src/main/AndroidManifest.xml` (the library declares neither) |
| `REQUEST_INSTALL_PACKAGES` — **every release build** (the official `org.orbitmaps.app` and the `.beta` test build) | The in-app updater hands a newer build, downloaded from the project's GitHub releases and checked by SHA-256, to Android's installer, which asks you first (and, the first time, asks you to allow Orbit to install apps). Declared in the updater manifest (`apps/android/app/src/updater/AndroidManifest.xml`), merged into every release build; debug builds do not carry it |
| `<application id>.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` (`org.orbitmaps.app.…` for the official release, `org.orbitmaps.app.beta.…` for the release test build, `org.orbitmaps.app.debug.…` for the debug build) | Declared by AndroidX core for app-private broadcast receivers on old Android versions; signature-protected, no other app can hold it |
| `ACCESS_WIFI_STATE` | **Not requested; removed from the merged manifest.** MapLibre Native's library manifest asks for it; `apps/android/app/src/main/AndroidManifest.xml` drops it with `tools:node="remove"`, because no code in the APK (Orbit's, any library's, or MapLibre's native library) uses Android's Wi-Fi API (`android.net.wifi`). The automated check below fails an APK that declares it |

**Known gap in v0.1 — offline navigation is not yet verified on a phone.**
On-device routing is the default and is built, unit-tested on the JVM and
checked against the pack's tiles with Valhalla on a desktop. On the CI
emulator the app computes the route on the device, drives it to arrival in
simulation, and reroutes on the device after a wrong turn on fed GPS fixes,
with 0 bytes sent while driving or rerouting and no connection to anything
but the test pack server for the whole session (see
[How we verify](#how-we-verify)). The project owner has started trying test
builds on a real phone, but no phone run of these checks is published yet,
and the emulator cannot cover a real GPS chip, screen-off guidance or a phone's own
system services. A route that leaves the downloaded regions (for example
between two regions far apart), or in a region installed before packs
carried routing tiles, is asked of the online server outside Private mode
(labelled **Online route**); in Private mode the app says which region to
download. The emulator session runs in Private mode, so its "0 connections
but the test pack server" result covers Private mode; the online map,
search and routing fallback are unit-tested against a local test server but
have not been captured on a device. Until a phone run confirms it, the "no
network calls while you navigate" commitment is designed, tested in code and
measured on the emulator, but not on a phone.

**Known gap in v0.1 — the default pack host is proprietary.** Region packs are
published as GitHub release assets, and GitHub is not open-source software.
Packs are plain static files with a public manifest, so this is a default, not
a dependency: anyone can mirror them (or build their own with the scripts in
`infra/`) on any web server, CDN or object store and set that address as the
pack source in Settings. The app sends the pack host nothing beyond the file
requests listed above. Until the default moves to a host running open-source
software, this gap stays listed here.

**Known gap in v0.1 — the online defaults are shared public servers.**
Outside Private mode the defaults are OpenFreeMap for tiles (open source,
run by its maintainer on donations, no usage limits announced), Photon's
public instance at `photon.komoot.io` for search (open source, fair use:
Orbit debounces and sends one request at a time) and the FOSSGIS Valhalla
server for routing (open source, fit for light use only). They are not run
by the Orbit project and their operators see your IP address, as any server
does. Each address is a setting: point them at your own OpenFreeMap,
Photon and Valhalla servers, or leave one empty to turn that feature off.

### Data kept on the phone (Android)

Everything below is in the app's private storage (other apps cannot read
it; regions moved to an SD card are in the card's app folder, which apps
with storage access could read on Android 10 and older, and hold map data
only), is never sent, and is excluded from Android's cloud backup and
device-to-device transfer (`android:allowBackup="false"`,
`android:fullBackupContent="false"` and `res/xml/data_extraction_rules.xml`,
which excludes every domain). Uninstalling Orbit deletes all of it.

| What | Where | Recorded when | How to remove it |
| --- | --- | --- | --- |
| Saved places, Home, Work, lists, notes and the last 20 destinations | `files/places/places.json` (plus `.bak`, a copy for recovery from a damaged file) | When you save a place or ask for a route; recents only while **Remember recent destinations** is on, and never in Private mode (since 2026-12-07; before, a route asked for in Private mode was still added) | Remove a place or a recent, **Clear**, or switch recents off. Since 2026-12-06 the copy for recovery follows: a removal also removes it there, and an old damaged copy is deleted |
| Recorded and imported tracks | `files/tracks/tracks.json` (plus `.bak`) | Only while you record a track, or when you import one | Delete the track (the recovery copy follows, as above). A track you shared is written to `cache/tracks/` for the app you pick; the next share deletes the earlier copies |
| A track recording not saved yet: its points, times and heights | `files/tracks/recording.json` | Only while you record (since 2026-12-07): every 30 kept points, when Orbit leaves the screen, and on Stop, so a recording survives Orbit closing or the phone switching off. Never for a simulated drive | **Save** or **Discard** on the Tracks page deletes it (Save once the track is in `tracks.json`) |
| Trip diary: start ("Current location" or "Map centre"), destination name, times, distance, cost; the route line only with **Keep trip routes** | `files/trips/trips.jsonl` | **Off until you turn it on** (Settings › Vehicle and trips; since 2026-12-06, before it was on from the start). Never in Private mode or for a simulated drive | Delete one trip or all on the Trips page |
| Where you parked: one position and its time, overwritten by the next | Preferences file `orbit_parked` | At the end of a drive with **Remember where I parked when a drive ends** on (off by default; never in Private mode), or when you tap **Parked here** | **Clear** on the car chip; with the setting off, a spot saved at the end of a drive is forgotten when the app next starts |
| Map reports that could not be sent: their position and text | Preferences file `orbit_map_notes` | When **Send** found no connection | **Send now** or **Delete waiting reports** in Settings › Reports waiting (the delete button since 2026-12-06) |
| Answers to map questions not sent yet (place name, kind, position and your answer), and which questions you answered or dismissed (place, kind and position, at most 3,000, so they are not asked again) | Preferences file `orbit_map_questions` | When you tap **Save answer** or **Don't ask again** on a map question (since 2026-12-09) | **Send** sends and removes the answers; **Delete** or **Delete all** in Settings › Offline maps › Help improve the map removes them unsent. Android's **Clear storage** for Orbit removes both lists |
| Online map tiles you looked at (outside Private mode) | MapLibre's tile cache (`files/mbgl-offline.db`), the app's only HTTP cache | While the online map is shown | Settings › Privacy › **Clear map cache** (since 2026-12-07; it says how much space it freed, and leaves downloaded regions, saved places and tracks alone), or Android's **Clear storage** for Orbit (which also removes everything above) |
| Downloaded regions, timetables, terrain | `files/` or the SD card's app folder | When you download them | Offline regions › Delete |
| What went online: time, host name, reason, request count, bytes received, worked or failed (never a path, query, search text or place); requests to one host for one reason in the same minute share a line | `files/went-online.jsonl` (at most 500 lines and 30 days, whichever is fewer) | When a request goes online (since 2026-12-07); in Private mode in memory only, never written | **Clear** on Settings › Privacy › Went online |

Not written to a file: what you type in search (there is no search
history), your GPS track while navigating (only the diary's line, when you
asked for it, or a track you record), and the last map position.

Logs: release builds write no position, route or search text to the
system log. Debug builds log map changes for the emulator test.

On a locked phone, the guidance notification shows the next turn, the
distance and the arrival time. The destination's name (on the first card
and on arrival) follows your lock-screen setting: hidden when you chose to
hide sensitive notification content (since 2026-12-06; before, it was
always shown). The home-screen widget, if you add it, shows the names of
Home and Work. Screenshots are not blocked (they are how bugs are reported). In Private mode, Android 13 and later show a blank card for Orbit in the recent-apps screen instead of a picture of the map (since 2026-12-07; before, the preview was always shown; older Android versions have no such switch).

Copying a plus code puts it on the clipboard marked as sensitive, so Android 13 and later do not show it in the clipboard preview (since 2026-12-07). The clipboard is the system's: other apps you allow can still read it.

A GPX or KML file is opened only when another app hands it over as a shared file (`content://`). A file path (`file://`) is refused with a message, so another app cannot make Orbit read a file from Orbit's own private storage (since 2026-12-07).

### Planned online features (opt-in when they ship)

| Feature | Host | What it will send |
| --- | --- | --- |
| Live transit times | A MOTIS server (self-hostable; Transitous within its usage policy) | The stops or trips you are looking at, not your position |
| Traffic contribution | An Orbit-run or self-hosted aggregation server | Per-road-segment speeds only, map-matched on the device; trip start and end dropped; k-anonymity before anything is published |
| OSM contributions | `api.openstreetmap.org` | The edit you made, under your own OSM account |

### Web prototype

The web prototype (`apps/web`) is a development playground, not a product
build, and is not covered by the "zero network calls while navigating" claim.
It loads tiles, fonts and search indexes from the data server it is pointed at,
asks Valhalla for routes, and asks a MOTIS server (Transitous in development)
for transit itineraries. It has no trackers, analytics or third-party scripts.

## How we verify

### Automated on every change (Android)

Both checks run in GitHub Actions when `apps/android/` changes: the first on
every push and pull request, the emulator session on pull requests and pushes
to `main`. Details and limits:
[apps/android/tools/README.md](../apps/android/tools/README.md).

- **Tracker, permission and size check** —
  [`apps/android/tools/privacy/privacy_check.py`](../apps/android/tools/privacy/privacy_check.py),
  job *tracker scan (release APKs)* and the build job's debug APK step of
  [`android.yml`](../.github/workflows/android.yml) (workflow `Android`), on
  the minified release APKs and the debug APKs. It fails on classes or hosts
  of 87 known tracker, analytics, advertising, attribution and
  crash-reporting SDKs, Google Play Services or Firebase (Exodus-style
  signatures in [`trackers.txt`](../apps/android/tools/privacy/trackers.txt);
  classes read by the SDK's `dexdump` and by the script's own DEX reader), on
  a permission outside the allowlist in
  [`permissions.txt`](../apps/android/tools/privacy/permissions.txt) or one it
  denies outright (the advertising ID `AD_ID`, Android's ad services, the Play
  install referrer, Play push messaging), and on
  an arm64 release APK over 45 MB (60 MB for the unminified debug APK);
  `REQUEST_INSTALL_PACKAGES` is allowed in every release build now (the
  in-app updater needs it), the official build included; the
  bundled world map, search index and region borders take about 14 MB of it.
  `ACCESS_WIFI_STATE` is not in the list, so an APK that declares it fails
  (it is removed from the merged manifest, see the table above). Result in
  CI on the development branch (2026-11-29): no tracker found in any APK,
  arm64 release 26.0 MB (debug 42.0 MB), no warning. The same check runs again on the signed release test APKs.
- **Emulator session** —
  [`android-e2e.yml`](../.github/workflows/android-e2e.yml) (workflow
  `Android e2e`), an API 34 AOSP emulator image without Play Services:
  first start → pack download from a test pack server on the runner →
  offline search → route → simulated drive → arrival, then three scenarios
  in fresh app processes: a `geo:` link from another app to route options, a
  simulated walk, and a reroute after a wrong turn on GPS fixes fed through
  the platform's test location provider. The app routes and reroutes **on
  the device** over the test pack's routing tiles, as for users; no routing
  server runs. The test turns **Private mode** on before the app starts, so
  no online map, search or routing fallback is used (the switches that open
  them, all off by default, are covered by unit tests against a loopback
  server and of `privacy/OnlinePolicy`, not by this session). The app's TCP and UDP sockets are sampled every 0.5 s for the
  whole session and may reach only the test pack server and loopback; during
  the drive, the scenarios' routing and the reroute the app may open no
  connection and send no byte (`TrafficStats`). It passed end to end on the
  development branch (2026-11-29): 0 connections to any host other than the
  test pack server, and 0 bytes sent while driving, routing from the link and
  rerouting. Since then the tests were changed to turn Private mode on and
  blank the online addresses before the app starts; that version has not
  run on the emulator yet.

Still manual, per release: the Exodus scan of the signed release APK and the
traffic capture on a real phone below.

### For every release

1. **Tracker scan.** Upload the release APK to Exodus Privacy and, before
   that, check it locally with the Exodus standalone analyser; both must
   report 0 trackers. Check the merged manifest for permissions; anything
   beyond the [permission table](#android-app-v01) needs a reason in the release notes.
2. **Dependency check.** The release's dependency tree (`./gradlew
   :app:dependencies`) is reviewed for anything that phones home; new
   dependencies need a reason in the pull request.
3. **Traffic capture.** On a test phone with the release installed:
   - route the phone through a capture proxy (`mitmproxy` on a laptop or
     [PCAPdroid](https://github.com/emanuele-f/PCAPdroid) on the device) and
     record from install to uninstall;
   - scripted session: first start → download one region pack → search →
     plan a route → 10 minutes of simulated navigation with the screen on →
     5 minutes screen off → 10 minutes of navigation in airplane mode with GPS
     on → close;
   - the session runs twice: in the default mode, where calls to the online
     map, search and routing hosts may appear only while the map, a search or
     a route is outside the downloaded region (or right after a tap on
     **Search online**), and in Private mode, where
     only the region list and download may appear;
   - the capture must contain only the calls in the table above, and **none**
     during the airplane-mode and offline parts, nor any while navigating
     inside the downloaded region in Private mode.
4. **Publish.** The capture (`.pcap` plus a readable host/time summary), the
   Exodus report link and the permission list are attached to the GitHub
   release. Large files are release assets, never committed to the repository.

## Reporting a problem

If you find a network call, permission or behaviour that contradicts this
charter, it is a security-class bug: please report it as described in
[SECURITY.md](../SECURITY.md), or open an issue if it is not sensitive.
