# F-Droid

Where Orbit stands for the main [F-Droid](https://f-droid.org) repository: what
is ready, what CI proves on every build, and what still blocks inclusion. Not
submitted yet. The project's own F-Droid repository, which comes first, is in
[fdroid.md](../fdroid.md). The general release process, signing and versioning
are in [releasing.md](../releasing.md).

## Ready

| Item | Where | Checked by |
| --- | --- | --- |
| Store listing: title, short and full description, a changelog per versionCode | [`fastlane/metadata/android/en-US/`](../../fastlane/metadata/android/en-US) | `apps/android/tools/fdroid/check_metadata.py` in the **Android** workflow: length limits (title 50, short description 80, full description 4000, changelog 500 characters), a changelog for the versionCode in `app/build.gradle.kts` |
| Icon (512 × 512 PNG), feature graphic (1024 × 500), 12 phone screenshots | `fastlane/metadata/android/en-US/images/` | Same script: sizes and formats read from the files |
| No trackers | every APK the **Android** workflow builds | Tracker scan, below |
| Reproducible release build | every run of the **Android** workflow | Reproducible build check, below |
| A release build without the in-app updater | `-Porbit.updater=false` (`app/build.gradle.kts`) | The default build is unchanged; the store build drops the update check, its screens and `REQUEST_INSTALL_PACKAGES` |
| One versionCode per ABI | `app/build.gradle.kts` (`abiVersionDigits`): `versionCode * 10 + 1` (armeabi-v7a), `+ 2` (arm64-v8a), `+ 3` (x86_64) | The release workflows check each APK's code; `infra/scripts/test_android_workflow.py` |
| A draft build recipe | [`org.orbitmaps.app.yml`](org.orbitmaps.app.yml) | Not built by F-Droid yet |

The listing reuses what the repository already has: the icon is the brand mark
([`docs/brand/orbit-mark.svg`](../brand/orbit-mark.svg)) at 512 pixels, the
feature graphic is the repository's social image
([`docs/brand/social-preview.png`](../brand/social-preview.png)) scaled to
1024 × 500, and the screenshots are the README's, taken on the Android
emulator (360 × 800). Screenshots from a real phone, at a higher resolution,
would be better; F-Droid accepts these.

Two old changelogs are over F-Droid's 500-character limit (`11.txt`, 700;
`14.txt`, 525). They are released notes and stay as they are; the check warns
about them and fails only for the current versionCode's changelog.

## What CI proves on every build

**Tracker scan** (job *apps/android — tracker scan (release APKs)*). The three
release APKs of the build job are scanned by
[`privacy_check.py`](../../apps/android/tools/privacy/privacy_check.py):

- every class in every DEX file is read twice, by the script's own DEX reader
  and by the Android SDK's `dexdump` (`--require-dexdump`: the job fails if
  `dexdump` is missing, and the two class counts must agree), and matched
  against the code signatures of 87 tracker, analytics, advertising,
  attribution and crash-reporting SDKs in
  [`trackers.txt`](../../apps/android/tools/privacy/trackers.txt), modelled on
  the [Exodus Privacy](https://reports.exodus-privacy.eu.org/en/trackers/)
  tracker list (Firebase Analytics and Crashlytics, Google Analytics, AdMob,
  Play Services, AppsFlyer, Adjust, Branch, the Facebook SDKs, Mixpanel,
  Amplitude, Sentry, Bugsnag, OneSignal, Huawei Mobile Services and AppGallery
  Connect, the Play install referrer, the large ad networks, and more). One
  class is enough to fail. The list is written by hand from the SDKs' public
  package names; the Exodus API was not reachable from the build machine when
  it was written, so compare it with Exodus' list from time to time;
- their known hosts are searched for in the DEX strings and native libraries;
- permissions: anything outside
  [`permissions.txt`](../../apps/android/tools/privacy/permissions.txt) fails,
  and the advertising ID (`com.google.android.gms.permission.AD_ID`), Android's
  ad services permissions (`ACCESS_ADSERVICES_*`), the Play install referrer
  and Play push messaging are denied outright: they can not be allowed by
  adding them to the list.

The debug APKs (build job) and the signed test and release APKs (release-test
job, **Release** workflow) get the same check. Today: 0 trackers, 0 hosts,
13 permissions, all in the allowlist.

**Reproducible build check** (job *apps/android — reproducible release
build*). The release APKs are built again on another runner, from a fresh
checkout in another directory, without the Gradle build cache, and compared
with the build job's APKs by
[`compare_apks.py`](../../apps/android/tools/repro/compare_apks.py): the same
entries in the same order, the same bytes, the same zip metadata, with the
signature files and the APK Signing Block left out. A difference fails the job
and is listed in its summary (for a DEX file, whether the two define the same
classes). See [releasing.md, "Reproducible builds"](../releasing.md#reproducible-builds)
for what makes the build deterministic and how to check it by hand.

## The draft recipe

[`org.orbitmaps.app.yml`](org.orbitmaps.app.yml) follows fdroiddata's format:
`subdir: apps/android/app`, `gradle: [yes]`, the NDK the build strips native
libraries with (28.2.13676358), JDK 21, the arm64-v8a APK as `output`,
`AutoUpdateMode: Version` and `UpdateCheckMode: Tags` on the `v<versionName>`
tags the **Release** workflow creates. It removes the committed public test key
(`rm`), which only debug builds use.

It describes **option A**, an F-Droid-signed build: `-Porbit.updater=false`
and `-Porbit.worldBase=skip` (both below). **Option B**, publishing the
developer-signed APK when F-Droid's build matches it (`Binaries:` and
`AllowedAPKSigningKeys:`, commented out), needs the official release APK to be
built the same way, which it is not today.

Built locally with option A's properties (2026-12-09): the arm64-v8a APK is
25 MB (38 MB with the world base), has no `REQUEST_INSTALL_PACKAGES`, none of
the updater's classes, receiver or file provider, and passes the tracker scan.
Not built by F-Droid's tools (`fdroid build`) yet.

The version lines name v1.1.45, the release at the time of writing; that tag
predates `orbit.updater`, so the first tag the recipe can really build is the
first release after this change.

## What blocks inclusion, and what would fix it

### 1. Prebuilt native libraries (the main work)

Every runtime dependency is free software (Apache-2.0, BSD, MIT, LGPL/Apache
for JNA; `assets/licenses/dependencies.json` in each APK lists all 156 with
their licences). There is no Google Play Services, Firebase, Play Core or other
proprietary library. But five native libraries in the APK come prebuilt from
Maven repositories, not from source:

| Library in the APK | From | Licence | Source |
| --- | --- | --- | --- |
| `libmaplibre.so` (11 MB, map rendering) | `org.maplibre.gl:android-sdk-opengl` 13.8.0, Maven Central | BSD-2-Clause | [maplibre/maplibre-native](https://github.com/maplibre/maplibre-native), C++, CMake + NDK |
| `libvalhalla-wrapper.so` (7.6 MB stripped, on-device routing) | `io.github.rallista:valhalla-mobile` 0.6.6, Maven Central | MIT (Valhalla) | [Rallista/valhalla-mobile](https://github.com/Rallista/valhalla-mobile) around [valhalla/valhalla](https://github.com/valhalla/valhalla), C++ with Boost, Protobuf and more |
| `libferrostar.so` (1.5 MB, guidance core) | `com.stadiamaps.ferrostar:core` 0.59.0, Maven Central | BSD-3-Clause | [stadiamaps/ferrostar](https://github.com/stadiamaps/ferrostar), Rust through UniFFI |
| `libjnidispatch.so` (Ferrostar's bridge to Kotlin) | `net.java.dev.jna:jna` 5.18.1, Maven Central | LGPL-2.1-or-later or Apache-2.0 | [java-native-access/jna](https://github.com/java-native-access/jna) |
| `libandroidx.graphics.path.so` (Compose) | `androidx.graphics:graphics-path`, Google Maven | Apache-2.0 | AndroidX (AOSP) |

F-Droid's inclusion policy is that apps are built from source. Java and Kotlin
libraries from Maven Central and Google's Maven repository are fetched as
binaries by Gradle on F-Droid's build server as well, but prebuilt native code
inside an AAR is what reviewers can ask to have built from source. We have not
yet asked how F-Droid treats each of these; AndroidX is the least likely to be
an issue, JNA is common in F-Droid apps, and MapLibre Native, Ferrostar and
valhalla-mobile are the real questions.

What would fix it, per library: build it in the recipe from a pinned source
release (`srclibs`), with a `prebuild` step that builds the `.so` with the NDK
(and, for Ferrostar, a Rust toolchain installed in `sudo` plus `cargo-ndk` and
UniFFI's bindings generator) and puts it in place of the Maven artifact (a
local Maven repository, or Gradle dependency substitution). MapLibre Native
has an Android build in its own repository; Ferrostar's core is a Cargo
workspace; Valhalla with its C++ dependencies is the largest job and would take
the most build time. Settle the approach with the F-Droid maintainers in the
fdroiddata merge request before promising a date.

### 2. The in-app updater

An F-Droid build must not update itself from another source: F-Droid delivers
the updates. Every release build has Orbit's updater today (official releases
feed on GitHub). Fixed for option A by this change: `-Porbit.updater=false`
builds a release APK without it (no update check, no Settings › Updates, no
`REQUEST_INSTALL_PACKAGES`), and the recipe uses it.

For option B (reproducible builds), F-Droid publishes our signed APK, so that
APK itself would have to come without the updater, or with the updater turned
off when installed from F-Droid. That is an owner decision: the GitHub
release APK would then rely on F-Droid or the user for updates.

### 3. The bundled world base

A normal build downloads the world map, world search index and region borders
(`assets/world/`) from a GitHub release pinned by SHA-256 in
`infra/world-base/world-base.lock`. F-Droid does not take prebuilt files
fetched during the build. The recipe builds with `-Porbit.worldBase=skip`: the
app then shows the online world map until a region is downloaded (nothing in
Private mode), as before the world base. To bundle it, the recipe would build
it from source (`infra/scripts/build-world-base.sh`, Planetiler on Natural
Earth and OpenStreetMap's simplified water polygons) after a small build
change: `fetchWorldBase<Variant>` takes files only from the lock's https URLs
today, not from a local directory.

### 4. One versionCode per ABI (done)

The build makes one APK per ABI (arm64-v8a, armeabi-v7a, x86_64). Releases up
to 1.1.47 gave all three the same versionCode; since then each APK gets
`versionCode * 10 + n` (1 armeabi-v7a, 2 arm64-v8a, 3 x86_64), above every code
shipped before, and the in-app updater compares the base code
([fdroid.md, "One versionCode per ABI"](../fdroid.md#one-versioncode-per-abi)).
What is left for the main repository is the recipe: one build entry per ABI
with `VercodeOperation` (commented out in the draft recipe until the first
tagged release with the new codes).

### 5. Network services (anti-features, not blockers)

F-Droid may label the listing with anti-features:

- `NonFreeNet`: region packs and the update feed are downloaded from GitHub
  releases, which is not open-source software (a known gap in the
  [privacy charter](../privacy-charter.md)); a shared short map link from
  another app is resolved with the link service's own hosts when you say yes.
  The other online services (OpenFreeMap tiles, Photon search, FOSSGIS
  Valhalla routing, OpenStreetMap notes) run open-source software.
- Nothing for tracking: there is no tracking (see the tracker scan above).

### 6. Smaller items

- Binary files in the source tree that F-Droid's scanner may flag: the public
  test key (`apps/android/app/orbit-test.keystore`, removed by the recipe),
  the four Gradle wrapper JARs (F-Droid uses its own Gradle), the bundled map
  label glyphs (`apps/android/app/src/main/assets/glyphs/*/*.pbf`, Noto Sans
  under SIL OFL 1.1, from [openmaptiles/fonts](https://github.com/openmaptiles/fonts);
  data, not code) and two test fixtures (`*.bin` under `src/test/`, test only;
  `scandelete` them if flagged).
- Toolchain on the build server: JDK 21, Android Gradle Plugin 9.5.3, compile
  SDK 37.2 (newer than many images ship; AGP downloads it when the SDK
  licences are accepted), build-tools 36.0.0, NDK 28.2.13676358.
