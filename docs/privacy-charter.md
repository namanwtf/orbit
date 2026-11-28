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
   [pull request template](../.github/PULL_REQUEST_TEMPLATE.md)). The app shows
   the same list in its About screen (planned for v0.2).
6. **Online features are opt-in.** Features that need a server — live transit
   times, traffic contribution, online search — are off until you turn them on,
   each with a sentence saying what it sends and where. With them off, Orbit
   makes **no network calls while you navigate**.
7. **Location stays on the device.** Your position, routes and searches are not
   stored on any server and never leave the phone, except as the minimum input
   of an online feature you started (for example the start of a route request).
   No location history is recorded unless you ask for it, and then only on the
   device.
8. **Published traffic captures.** Every release comes with a capture of all
   network traffic during a scripted session (see [How we verify](#how-we-verify)),
   published next to the release.
9. **Self-hostable servers.** Every server address the app uses is a setting.
   Every service the app can talk to either runs open-source software (routing,
   transit) or is a plain static file host that any self-hosted web server can
   replace (region packs). Nobody depends on an Orbit-run or proprietary server
   to use Orbit. Where a default host is not open source, it is listed as a
   known gap below.
10. **No silent changes.** This charter can be strengthened at any time.
    Weakening any commitment needs a public issue open for at least 30 days and
    a major version bump; the change is listed at the top of the release notes.

## Network calls

### Android app (v0.1)

Routing runs **on the phone** by default: Valhalla over the routing tiles of
the downloaded region, for the first route and for every reroute. Sending
route requests to a server is an opt-in setting (Settings → Routing →
**Online server**), labelled as online, and never used as a silent fallback.

| What | When | Host (default; changeable in Settings) | What is sent |
| --- | --- | --- | --- |
| Region list | When you open **Offline regions** | `github.com` (release `packs-latest`), which redirects each download to GitHub's asset host on `githubusercontent.com` (at the time of writing `release-assets.githubusercontent.com`) | A request for `packs.json`; your IP address and user agent, as with any HTTPS request |
| Region pack download | When you download or update a region | Same two hosts as above | Requests for the pack files (map, search index, road features, routing tiles); nothing else |
| Timetable check | When you tap **Check for timetables** on the public transport sheet | The pack server above | A request for `packs.json`, to see whether the region has a timetable file; nothing else |
| Timetable download | When you then tap **Download timetables** | The pack server above | A request for the region's timetable file; nothing else |
| Route request — **only with Routing set to Online server** (off by default) | When you ask for a route, and on reroute after leaving the route | `valhalla1.openstreetmap.de` (FOSSGIS public Valhalla server) | Start and destination of that route; on reroute, your current position (with direction of travel, if known) and the destination |
| Map glyphs — **only if you set a glyph URL** (blank by default) | When the map needs label glyphs the app does not bundle | The glyph server you entered | Requests for font ranges (font name and character range); nothing else |

Not using the network: the map, place search, routing and rerouting (with the
default **On device** setting), road alerts, spoken guidance, speed-limit
inference, transit journey planning from a downloaded timetable, the
screen-off notification and simulation. The on-device router is given an
HTTP client that refuses every request, and the Valhalla config the app
writes next to the pack's routing tiles has no tile URL, no traffic file and
no elevation source, so it cannot fetch anything. There is no background
network activity, no polling and no update check.

Permissions (v0.1), as read from the built APK by the automated check below:

| Permission | Why |
| --- | --- |
| `INTERNET` | The calls in the table above, all started by you |
| `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION` | GPS position (`LocationManager` GPS provider only; the network location provider is never used) |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_LOCATION` | Guidance with the screen off |
| `FOREGROUND_SERVICE_DATA_SYNC` | A region download you started keeps going when you leave the app (one progress notification with Cancel) |
| `ACCESS_NETWORK_STATE` | The "Wi-Fi only" download setting: whether the current network is metered. Read on the phone only |
| `POST_NOTIFICATIONS` | The ongoing guidance notification and the download progress notification |
| `org.orbitmaps.app.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` | Declared by AndroidX core for app-private broadcast receivers on old Android versions; signature-protected, no other app can hold it |
| `ACCESS_WIFI_STATE` | **Not wanted** — see the known gap below |

**Known gap in v0.1 — one permission Orbit does not use.**
`ACCESS_WIFI_STATE` is not in Orbit's own manifest: Android's build merges it
in from MapLibre Native's library manifest. No Orbit code reads the Wi-Fi
state. It lets an app see which Wi-Fi it is on; it grants neither network
access nor location. The plan is to remove it with `tools:node="remove"` in
`apps/android/app/src/main/AndroidManifest.xml` once a run on a real device
confirms that MapLibre's connectivity listener works without it (Orbit reads
its map from local files, so it should). Until then the automated check
reports it as a warning, not an error.

**Known gap in v0.1 — offline navigation is not yet verified on a phone.**
On-device routing is the default and is built, unit-tested on the JVM and
checked against the pack's tiles with Valhalla on a desktop. On the CI
emulator the app has computed a route on the device while opening no
connection except to the test pack server, but the emulator run stops before
the simulated drive completes, so the "no data sent while driving" check has
no result yet, and nothing has run on a phone (see
[How we verify](#how-we-verify)). Routes across two regions, or in a region
installed before packs carried routing tiles, need the Online server setting
until the region is updated. Until a device run confirms it, the
"no network calls while you navigate" commitment is designed and tested in
code but not yet measured on a phone.

**Known gap in v0.1 — the default pack host is proprietary.** Region packs are
published as GitHub release assets, and GitHub is not open-source software.
Packs are plain static files with a public manifest, so this is a default, not
a dependency: anyone can mirror them (or build their own with the scripts in
`infra/`) on any web server, CDN or object store and set that address as the
pack source in Settings. The app sends the pack host nothing beyond the file
requests listed above. Until the default moves to a host running open-source
software, this gap stays listed here.

**Known gap in v0.1 — the online routing default is a shared public server.**
With **Online server** chosen, the default is the FOSSGIS Valhalla server
(open-source software, fit for light use only). Set your own Valhalla server
in Settings for anything more.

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
  step *Privacy and size check* of [`android.yml`](../.github/workflows/android.yml)
  (workflow `Android`), on the minified release APKs and the debug APKs. It
  fails on classes or hosts of 48 known tracker, analytics, advertising and
  crash-reporting SDKs, Google Play Services or Firebase (Exodus-style
  signatures in [`trackers.txt`](../apps/android/tools/privacy/trackers.txt)),
  on a permission outside the allowlist in
  [`permissions.txt`](../apps/android/tools/privacy/permissions.txt), and on
  an arm64 release APK over 40 MB (45 MB for the unminified debug APK).
  `ACCESS_WIFI_STATE` is reported as a warning until it is removed (known
  gap above). Run by hand on a release build
  of the development branch (arm64, 2026-11-28): no tracker found, 25.6 MB,
  those two warnings.
- **Emulator session** —
  [`android-e2e.yml`](../.github/workflows/android-e2e.yml) (workflow
  `Android e2e`), an API 34 AOSP emulator image without Play Services:
  first start → pack download from a test pack server on the runner →
  offline search → route → simulated drive → arrival. The app routes **on the
  device** over the test pack's routing tiles, as for users; no routing server
  runs. The app's TCP and UDP sockets are sampled every 0.5 s for the whole
  session and may reach only the test pack server and loopback; during the
  drive the app may open no connection and send no byte (`TrafficStats`).
  The route request body is kept in the report. It passes end to end since
  2026-11-28: 0 connections to any host other than the test pack server for
  the whole session, and 0 bytes sent during the offline drive.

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
   - the capture must contain only the calls in the table above, and **none**
     during the airplane-mode and offline parts.
4. **Publish.** The capture (`.pcap` plus a readable host/time summary), the
   Exodus report link and the permission list are attached to the GitHub
   release. Large files are release assets, never committed to the repository.

## Reporting a problem

If you find a network call, permission or behaviour that contradicts this
charter, it is a security-class bug: please report it as described in
[SECURITY.md](../SECURITY.md), or open an issue if it is not sensitive.
