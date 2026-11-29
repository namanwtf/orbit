# Contributing to Orbit

Thanks for helping build a private, light maps and navigation app for the whole
world. This page covers how to set up, what we expect in a change, and how each
part of the repository is tested.

By taking part you agree to follow the [Code of Conduct](CODE_OF_CONDUCT.md).
Security problems go through [SECURITY.md](SECURITY.md), not public issues.

## Ways to help

- **Report a bug** or **suggest a feature** with the issue forms.
- **Report a data problem** (wrong turn restriction, missing speed limit, bad
  search result) or **request a transit feed** for your city. Many data fixes
  belong in OpenStreetMap itself; the data issue form explains when.
- **Add a region profile** for a city you know (`infra/regions/<id>.env`).
- **Code**: pick an issue labelled *good first issue* or *help wanted*, or open
  an issue first for anything large so we can agree on the approach.

## Priorities

Orbit is global, Android first, English first. Work is ordered as follows:

1. Core navigation, offline packs, UX, battery and privacy on Android.
2. Offline public transport and the shared guidance and search cores.
3. Later: iOS, many UI and voice languages, planet-scale packs.

Changes that pull one country's conventions into shared defaults will be asked
to make them per-country (driving side, units, sign styles, formats).

## Development environment

Develop in a cloud environment, not on your laptop. The repository has a
devcontainer that works with **GitHub Codespaces** (recommended), DevPod,
Gitpod Flex or VS Code Dev Containers on a remote machine:

1. **Code → Codespaces → Create codespace** (4-core machine, 8 GB RAM).
2. The container brings Node 22, Docker and osmium, and runs `npm ci` for the
   web prototype.
3. For Android or the Kotlin packages, install JDK 21 in the container
   (`sudo apt-get install -y openjdk-21-jdk-headless`); for the Android app,
   also an Android SDK command-line tools install with the platform, build
   tools and NDK listed in `apps/android/README.md` (the NDK strips the
   on-device router's native library; without it the APK is far larger).
   The app compiles `packages/search-core`, `guidance-core` and
   `transit-core` from source as composite builds, so a change there is
   built and tested with the app too.

You do not need a phone or emulator to contribute: every push builds a debug
APK in GitHub Actions (artifact **orbit-debug-apk**) and a minified release
APK signed for testing (artifact **orbit-release-test-apk**, see
[docs/releasing.md](docs/releasing.md)), the `Android e2e` workflow drives the
app on an emulator — a full drive plus the map-link, walking and reroute
scenarios (artifacts **orbit-e2e-screenshots** and **orbit-e2e-report**) —
and the app has a simulation mode.

## Tests per area

Run the checks for the area you changed before opening a pull request. CI runs
the same commands.

| Area | Commands | CI workflow |
| --- | --- | --- |
| `apps/android` | `cd apps/android && ./gradlew testDebugUnitTest assembleDebug assembleRelease` (the unit tests include the licence check of every runtime dependency), then `python3 -I tools/privacy/privacy_check.py app/build/outputs/apk/release/*.apk` with `ANDROID_HOME` set (trackers, permissions, size) | `android.yml`; the emulator test and scenarios in `android-e2e.yml` (see [apps/android/tools/README.md](apps/android/tools/README.md)) |
| `apps/web` | `cd apps/web && npm ci && npm run lint && npm run typecheck && npm test && npm run build` | `ci.yml` |
| `packages/search-core` | `cd packages/search-core && ./gradlew test`; for the index builder `python3 -I infra/scripts/test_build_search_index.py` | `search.yml` |
| `packages/transit-core` | `cd packages/transit-core && ./gradlew test` | `transit.yml` |
| `packages/guidance-core` | `cd packages/guidance-core && ./gradlew test` | `guidance.yml` |
| `infra/scripts` | `shellcheck -x -P infra/scripts infra/scripts/*.sh`, `python3 -I infra/scripts/test_packs_manifest.py` and `python3 -I infra/scripts/test_build_search_index.py` | `ci.yml` (shellcheck), `packs.yml` (manifest), `search.yml` (search index) |
| `infra/packs/transit` | `cd infra/packs/transit && python -m unittest` | `transit.yml`, `packs.yml` |
| `infra/docker-compose.yml` | `docker compose -f infra/docker-compose.yml config -q` | `ci.yml` |
| Docs | Check that relative links resolve and the page renders on GitHub | — |

Gradle builds are memory-hungry; in a shared container add `--no-daemon` and
`-Dorg.gradle.workers.max=2`.

Add or update tests with every behaviour change. Tests that need real data
(a built pack, a local Valhalla) must skip cleanly when it is absent, so CI and
fresh clones stay green.

## Rules for every change

### Keep data and build output out of git

Never commit downloaded or built data: no `.pmtiles`, `.mbtiles`, `.osm.pbf`,
Valhalla tiles or tars, GTFS zips, transit packs, search indexes of real
regions, APKs, AABs, `build/` or `dist/` directories, traces or captures. The
scripts in `infra/` rebuild all of it, and large results are published as
GitHub Release assets. Small test fixtures (a few KB) and small icons or vector
assets are fine. If you add a tool that writes files, add its output to the
nearest `.gitignore`.

### Privacy

- No analytics, crash reporting, advertising or tracking SDKs, and no Google
  Play Services or Firebase, in any build.
- A change that adds a network call must update the table in
  [docs/privacy-charter.md](docs/privacy-charter.md#network-calls) in the same
  pull request, and an online feature must be off until the user turns it on.
- Do not store location history, search history or routes anywhere but the
  device.

### Battery and size

- Render only when the picture changes; no timers or polling loops that run
  while nothing changes. See [docs/battery.md](docs/battery.md).
- Every new dependency needs a reason in the pull request: what it does, its
  size, its licence, and that it makes no network calls of its own. Its
  licence must be one the About screen's licence list recognises
  (`DependencyLicensesTest` fails otherwise; see the
  [Android README](apps/android/README.md#about-and-licences)).

### Open data and licences

- Only open data with a licence that allows redistribution (OSM, Overture,
  open GTFS, Copernicus, …). Add new sources with their licence and
  attribution duties to [docs/data-sources.md](docs/data-sources.md).
- Code contributions are accepted under the project's
  [Apache License 2.0](LICENSE). Only submit code you have the right to
  contribute.

### Global by default

Use the country rules and locale helpers instead of hard-coding one country's
conventions. Test with both a right-hand and a left-hand traffic region (for
example Amsterdam and Delhi NCR) when a change touches guidance, maneuvers or
units.

## Commits and pull requests

- **Update [CHANGELOG.md](CHANGELOG.md) with every change you push:** one short
  line under **Unreleased** saying what changed for users or contributors
  (Added / Changed / Fixed), with the date.
- One logical change per commit. Write plain, descriptive messages: a short
  subject in the imperative or a clear description (≤ 72 characters), an
  optional area prefix (`search-core: rank exact matches first`), and a body
  that explains *why* when it is not obvious.
- Keep pull requests focused; split refactors from behaviour changes.
- Fill in the pull request template: what changed, how you tested it,
  screenshots for UI changes, and the privacy, battery and data checks.
- Update the docs that describe what you changed (README of the area,
  [docs/roadmap.md](docs/roadmap.md) when a milestone item lands).
- CI must pass. A maintainer reviews every change; expect questions about
  battery, privacy and size — they are part of the product.
