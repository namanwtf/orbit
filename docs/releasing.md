# Releasing the Android app

How Orbit for Android is versioned, signed and published, what testers get from
CI today, and what is still missing before the first real release and an
F-Droid listing. Nothing here needs the owner's signing key: CI makes an
installable, minified test build without one.

## Builds and where they come from

| Build | Application id | Signed with | Made by | For |
| --- | --- | --- | --- | --- |
| **debug** | `org.orbitmaps.app.debug` | the public test key (`apps/android/app/orbit-test.keystore`) | workflow **Android**, job *unit tests, debug APK* → artifact **orbit-debug-apk** | development, the emulator test |
| **release test** (`-test-signed`) | `org.orbitmaps.app.beta` | the public test key (`apps/android/app/orbit-test.keystore`) | workflow **Android**, job *signed release test APK* → artifact **orbit-release-test-apk**, and on pushes to `main` or `milestone-1` the **android-test-latest** pre-release | testers: the minified build that ships, installable |
| **release test** (`-beta`) | `org.orbitmaps.app.beta` | the project's release key, from repository secrets | the same job, when the secrets exist (not on pull requests) | testers, with updates from run to run |
| **release** | `org.orbitmaps.app` | the project's release key | by hand from a release tag (below); later F-Droid | everyone |

The `.beta` application id is the safety catch: a CI build can never replace a
real release on a phone, nor be taken for one, and it installs next to the
debug build. Its versionName ends in `-test-signed` or `-beta`, which the
Settings screen shows (`Orbit 0.1.0-1a2b3c4-test-signed`), and the APK file
names carry it too (`orbit-0.1.0-1a2b3c4-test-signed-arm64-v8a.apk`). The
launcher label is "Orbit" for every build.

### Installing the release test build

1. Actions → workflow **Android** → the latest successful run → artifact
   **orbit-release-test-apk**. It holds one APK per ABI, `SHA256SUMS.txt` and a
   `README.txt` with the package, versionCode, commit and the SHA-256 of the
   signing certificate.
2. Install the `arm64-v8a` APK (almost every phone): open it on the phone, or
   `adb install orbit-<version>-arm64-v8a.apk`.
   Or, without the Actions page: open
   `https://github.com/namanwtf/orbit/releases/download/android-test-latest/orbit-arm64-v8a.apk`
   on the phone (the pre-release **android-test-latest**, refreshed by every
   push to `main` or `milestone-1`).
3. Every `-test-signed` build is signed with the same public test key, so a
   newer one installs over the older one and keeps the downloaded regions. A
   `-beta` build is signed with the project key; the two are different apps to
   Android only if their keys differ, so switching between them needs an
   uninstall (`adb uninstall org.orbitmaps.app.beta`).

### Updates

Testers install from GitHub once; after that the app finds and installs
newer test builds itself (details and code:
[apps/android/README.md](../apps/android/README.md#updates-from-inside-the-app-test-builds)).

- **What CI publishes.** The *Publish to the android-test-latest
  pre-release* step of workflow **Android** writes `update.json` with
  `infra/scripts/update_manifest.py`: `versionCode` (the run number, as in
  the APKs), `versionName`, the short commit, the time, `notes` (one
  paragraph from the **Unreleased** section of `CHANGELOG.md`, the
  *In progress* lines left out) and, per ABI, the APK's URL, size and
  SHA-256. Order of the uploads: the old `update.json` is deleted, the APKs
  and `SHA256SUMS.txt` are uploaded (`--clobber`), and the new `update.json`
  goes up last, so a phone never reads a manifest whose APK is missing or
  still the previous one. `infra/scripts/test_android_workflow.py` runs that
  step with a stand-in `gh` and checks the file and the order.
- **What the official release publishes.** The **Release** workflow
  (`release.yml`) runs the same `update_manifest.py` (`--channel release`,
  `--name-template 'orbit-<versionName>-{abi}.apk'`,
  `--url-base .../releases/download/v<versionName>/`, `--signer` with the
  signing certificate's SHA-256) and uploads `update.json` alongside the signed
  official APKs and `SHA256SUMS.txt`. Each APK is linked under its own release
  tag, which never moves, so an offer a phone saved still downloads after the
  next release is out (a `releases/latest/download/` link to a versioned file
  name breaks as soon as `latest` moves on). The phone still reads
  `update.json` itself from `releases/latest/download/`. A copy of Orbit signed
  with another key is not offered APKs whose `signer` differs from its own.
- **What the app does.** At most once a day, at start or when it comes to
  the foreground, a release build GETs its channel's `update.json` — the
  official build (no `ORBIT_CHANNEL`)
  `https://github.com/namanwtf/orbit/releases/latest/download/update.json`
  (the latest non-prerelease release), a test build
  `https://github.com/namanwtf/orbit/releases/download/android-test-latest/update.json`
  (nothing else is sent: no query, no version, User-Agent
  `Orbit (+https://github.com/namanwtf/orbit)`), compares the `versionCode`
  with its own on the phone, and shows "Orbit update available · 39 MB"
  with **Update** and **Later**. Update downloads the APK for the phone's
  processor, checks size and SHA-256 and opens Android's installer. Never in
  Private mode; Settings › Updates turns the daily check off, has **Check
  now**. A test build also has the address under Advanced (empty: no checks);
  the official build always reads the official feed and has no such field.
  `settings/Settings.kt` picks the feed from `BuildConfig.ORBIT_CHANNEL`.
- **Which builds.** Every release build: `BuildConfig.UPDATER` is true and
  `app/src/updater/AndroidManifest.xml` adds `REQUEST_INSTALL_PACKAGES`, the
  install-result receiver and a non-exported FileProvider. The official build
  (no `ORBIT_CHANNEL`, `org.orbitmaps.app`) checks the official releases feed;
  a channel build (`org.orbitmaps.app.beta`) checks the android-test-latest
  pre-release. Only debug builds have no updater and no install permission.
- **Signatures.** An update installs over the old build only with the same
  key and application id. `-test-signed` builds all share the public test
  key; a `-beta` build (project key) and a `-test-signed` one do not, and
  neither can update a debug build (another application id). The app checks
  this before it hands the APK over and says so instead of failing; the fix
  is a one-time uninstall and install from the release page.
- **Not verified yet:** the install on a real phone (no emulator in the
  build environment). The check, the file format, the download and its
  checks are unit-tested on the JVM.

## Versioning

`app/build.gradle.kts` reads everything from environment variables; a local
build without them keeps the defaults.

| Variable | Effect | CI value (workflow **Android**) | Without it |
| --- | --- | --- | --- |
| `ORBIT_VERSION_CODE` | versionCode (1 … 2100000000) | `github.run_number` | `1` |
| `ORBIT_COMMIT` | versionName `0.1.0-<first 7 characters>` | the commit built (the pull request head on pull requests) | `0.1.0` |
| `ORBIT_CHANNEL` | `beta` or `test-signed`: release APKs get the id suffix `.beta` and the versionName suffix `-beta` / `-test-signed` | set by the release-test job only | no suffix |

Debug builds keep their own suffixes on top (`.debug`, `-debug`). The run
number only grows within one workflow, so `-beta` builds from the **Android**
workflow update one another; a different workflow would need its own scheme.

A real release sets its version in the source, not from CI: bump the literal
`versionCode` and `versionName` in `defaultConfig` (F-Droid reads those two
lines from the tagged commit), add
`fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`, and tag the
commit `v<versionName>`.

**ABI splits and version codes.** The app builds one APK per ABI, and today all
three share one versionCode. That is fine for side-loading and for F-Droid
building a single ABI, but a store that lists several APKs of one version
needs a different code per ABI (the usual scheme is `versionCode * 10 + n`).
Decide this before the first F-Droid submission, because F-Droid's metadata
(`VercodeOperation`) has to follow it.

## Signing

### The release key (owner only)

The key is never in the repository (`.gitignore` covers `*.jks` and
`*.keystore`). To let CI sign the release test build with it, add four
repository secrets (Settings → Secrets and variables → Actions):

| Secret | Value |
| --- | --- |
| `ORBIT_RELEASE_KEYSTORE` | the keystore file, base64 (`base64 -w0 orbit-release.jks`) |
| `ORBIT_RELEASE_KEYSTORE_PASSWORD` | the keystore password |
| `ORBIT_RELEASE_KEY_ALIAS` | the key alias |
| `ORBIT_RELEASE_KEY_PASSWORD` | the key password |

The job uses them only for pushes and manual runs, never for pull requests
(a pull request from a branch of this repository could otherwise change the
workflow and read them). They are passed to the one step that builds, written
to the runner's temp directory and deleted when the step ends. Without all
four, the job falls back to the public test key.

Keep an offline backup of the key: an Android app can only be updated with the
key it was first signed with.

### The public test key (debug and CI test builds)

`apps/android/app/orbit-test.keystore` is committed on purpose: PKCS12, RSA
3072, alias `orbit-test`, store and key password `android`, subject "Orbit test
builds - not a release key". Because its password is public it proves nothing
about who built an APK; it only keeps the signature the same from build to
build, so test builds update in place and keep their downloaded regions.
Debug builds always use it; the CI release-test job uses it when the release
secrets are missing (`-test-signed`, id `org.orbitmaps.app.beta`). Real
releases are never signed with it.

### Signing locally

The same variables sign a local release build:

```bash
cd apps/android
export ORBIT_RELEASE_KEYSTORE_FILE=/secure/orbit-release.jks
export ORBIT_RELEASE_KEYSTORE_PASSWORD=… ORBIT_RELEASE_KEY_ALIAS=… ORBIT_RELEASE_KEY_PASSWORD=…
./gradlew --no-daemon -Porbit.requireStrippedNativeLibs=true assembleRelease
"$ANDROID_HOME/build-tools/36.0.0/apksigner" verify --print-certs app/build/outputs/apk/release/app-arm64-v8a-release.apk
```

All four signing variables are needed (a partial set fails the build);
`ORBIT_CHANNEL=test-signed` without a key fails too. With none of them the
release APKs are unsigned (`app-<abi>-release-unsigned.apk`), as before.

To reproduce the CI test build on a laptop, with the public test key:

```bash
cd apps/android
ORBIT_CHANNEL=test-signed ORBIT_COMMIT="$(git rev-parse HEAD)" ORBIT_VERSION_CODE=2 \
ORBIT_RELEASE_KEYSTORE_FILE="$PWD/app/orbit-test.keystore" ORBIT_RELEASE_KEY_ALIAS=orbit-test \
ORBIT_RELEASE_KEYSTORE_PASSWORD=android ORBIT_RELEASE_KEY_PASSWORD=android \
  ./gradlew --no-daemon assembleRelease
```

AGP signs with APK Signature Scheme v2 only: minSdk 26 needs no v1 JAR
signature, and v3 is only needed to rotate the key later.

## Reproducible builds

F-Droid can publish the developer-signed APK when its own build from the same
tag is byte-for-byte identical apart from the signature ("reproducible
builds"). What the build does for that today:

- **No version-control info** in release APKs (`vcsInfo.include = false`): AGP
  would otherwise write `META-INF/version-control-info.textproto` with the git
  state of the checkout.
- **No dependency metadata block** (`dependenciesInfo { includeInApk = false;
  includeInBundle = false }`): AGP would otherwise add a blob encrypted with a
  Google public key to the APK signing block. Nobody else can read it, and
  F-Droid asks for it to be turned off.
- **No timestamps or build machine data** in `BuildConfig` or resources: the
  only build-time values are the version name and code above, which come from
  the source or explicit variables. AGP writes zip entries with fixed
  timestamps and in a fixed order.
- **Pinned world base**: the build downloads the bundled world map, world
  search index and region borders (`assets/world/`) from the GitHub release
  that `infra/world-base/world-base.lock` names (a versioned
  `world-base-<YYYYMMDD>` release, which the **World base** workflow never
  replaces) and checks each file against the SHA-256 in the lock, so two
  builds of one commit bundle the same bytes. Files are cached in the Gradle
  user home by SHA-256. While the lock lists no files (before the first
  World base workflow run is committed) nothing is bundled and the app runs
  without it. `-Porbit.worldBase=require` fails the build instead of leaving
  the world base out (CI's release test build uses it once the lock lists
  files); `-Porbit.worldBase=skip` builds without it.
- **Pinned toolchain**: Gradle wrapper, AGP 9.5.3, Kotlin 2.4.21, build-tools
  36.0.0, NDK 28.2.13676358 (it strips the prebuilt native libraries, so a
  different NDK gives different `.so` bytes), JDK 21. A reproduction has to use
  the same versions.

To check: build the same commit twice from clean checkouts, ideally in
different directories, and compare the unsigned APKs (`sha256sum`, or
`diffoscope` for the differences):

```bash
./gradlew --no-daemon --no-build-cache clean assembleRelease
sha256sum app/build/outputs/apk/release/*-unsigned.apk
```

Checked on 2026-11-28 (Linux, JDK 21, the toolchain above): two
`--no-build-cache` release builds of the same tree, one in the git worktree
and one in a plain copy at another path, gave byte-identical unsigned APKs for
all three ABIs. Not checked yet: a different machine, OS or JDK build, and
F-Droid's build server. Known places where AGP builds have been
non-deterministic in the past are the ART baseline profile
(`assets/dexopt/baseline.prof*`) and R8 output with different JDKs; if one
shows up, record it here with its fix.

## F-Droid

The metadata F-Droid reads is in [`fastlane/metadata/android/en-US/`](../fastlane/metadata/android/en-US)
(title, short and full description, `changelogs/<versionCode>.txt`). It
describes only what the app does today. Screenshots and an icon
(`images/icon.png`, `images/phoneScreenshots/`) are still to add, from a real
phone.

What inclusion in the main F-Droid repository still needs, honestly:

1. **Free dependencies, built from source where F-Droid asks for it.** All of
   Orbit's dependencies are open source (Apache-2.0, BSD, MIT; see
   [data-sources.md](data-sources.md)), there is no Google Play Services,
   Firebase or other proprietary library, and the tracker check in CI
   (`apps/android/tools/privacy/`) scans every APK for them. But three of them
   come from Maven Central as **prebuilt native libraries**:
   - **MapLibre Native** (`org.maplibre.gl:android-sdk`, C++),
   - **Ferrostar core** (`com.stadiamaps.ferrostar:core`, Rust through UniFFI),
   - **valhalla-mobile** (`io.github.rallista:valhalla-mobile`, Valhalla C++
     with its own dependencies).

   F-Droid's policy is to build everything from source. Its scanner accepts
   some binary libraries from Maven Central, but prebuilt `.so` files in
   AARs are exactly what reviewers may ask to have built from source
   (`srclibs` in the F-Droid recipe). We have not checked how F-Droid
   handles each of these three today; building Ferrostar (a Rust toolchain)
   and above all Valhalla with its C++ dependencies for Android from source
   is a large job. Expect this to be the main work of the submission, and
   settle it with the F-Droid maintainers in the merge request to
   `fdroiddata` before promising a date.
2. **No proprietary network services by default.** The default pack host is
   GitHub releases (listed as a known gap in the
   [privacy charter](privacy-charter.md)). F-Droid may mark that with the
   `NonFreeNet` anti-feature until the default moves to a host running open
   source software. The online routing default (FOSSGIS Valhalla) is open
   source and opt-in.
3. **A tagged release** with the version in the source (see
   [Versioning](#versioning)) and a changelog file for its versionCode.
4. **The build recipe** (`metadata/org.orbitmaps.app.yml` in fdroiddata):
   `subdir: apps/android/app`, `gradle: [yes]`, the NDK version above, and,
   for reproducible builds, `Binaries:` pointing at the signed APKs attached to
   the GitHub release plus `AllowedAPKSigningKeys` with the release
   certificate's SHA-256. With ABI splits, one build entry per ABI with
   matching version codes.
5. **Reproducibility verified** as described above, at least once by hand
   before the submission.
6. **The bundled world base.** A normal build downloads it from a GitHub
   release, pinned by SHA-256 in `infra/world-base/world-base.lock` (see
   [Reproducible builds](#reproducible-builds)). F-Droid builds from source
   and does not take prebuilt files fetched during the build, so its recipe
   would either build the world base from source
   (`infra/scripts/build-world-base.sh`, from Natural Earth and
   OpenStreetMap's simplified water polygons with Planetiler, no planet
   download; infra/README.md, "World base"), which first needs a small
   build change (the Gradle task `fetchWorldBase<Variant>` takes the files
   only from the lock's https URLs today, not from a local directory), or
   build with `-Porbit.worldBase=skip`, which leaves it out: the app then
   shows the online world map, or in Private mode only the downloaded
   regions, as before the world base. A reproducible build (`Binaries:`)
   needs the same choice as the published APK.

## Release checklist

For every release, in this order. Items 4 to 7 are the privacy charter's
["For every release"](privacy-charter.md#for-every-release); a release that
skips one is not published.

1. **Version and notes.** Bump `versionCode` and `versionName` in
   `apps/android/app/build.gradle.kts`, add
   `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt` (under 500
   characters) and update `full_description.txt` if features changed. Update
   the APK sizes in `README.md` and `apps/android/README.md`.
2. **CI green** on the release commit: workflow **Android** (unit tests, debug
   and release builds, tracker / permission / size check, signed release test
   APK) and **Android e2e** (emulator trip, 0 bytes sent while driving).
3. **Build and sign** the release APKs from the tag with the release key
   (`ORBIT_RELEASE_*`, no `ORBIT_CHANNEL`), check them with
   `apksigner verify --print-certs` and run
   `python3 -I apps/android/tools/privacy/privacy_check.py app/build/outputs/apk/release/*.apk`.
4. **Tracker scan.** Check the release APK locally with the Exodus standalone
   analyser, then upload it to Exodus Privacy; both must report 0 trackers.
   Check the merged manifest's permissions; anything beyond the
   [permission table](privacy-charter.md#android-app-v01) needs a reason in the
   release notes.
5. **Dependency check.** Review `./gradlew :app:dependencies
   --configuration releaseRuntimeClasspath` for anything that phones home;
   every new dependency needs a reason in its pull request.
6. **Traffic capture.** On a test phone with the release installed, through
   `mitmproxy` or PCAPdroid, from install to uninstall: first start → download
   one region → search → plan a route → 10 minutes of simulated navigation
   with the screen on → 5 minutes screen off → 10 minutes of navigation in
   airplane mode with GPS on → close. The capture may contain only the calls
   in the charter's [network table](privacy-charter.md#network-calls), and none
   during the airplane-mode and offline parts.
7. **Publish.** Create the GitHub release for the tag with the signed APKs,
   `SHA256SUMS.txt`, the signing certificate's SHA-256, the capture (`.pcap`
   plus a readable host/time summary), the Exodus report link and the
   permission list. Large files are release assets, never committed.
8. **Battery benchmark** against Organic Maps on the same phone
   ([battery-benchmark.md](battery-benchmark.md)), published with the release
   once it has been run for the first time.
