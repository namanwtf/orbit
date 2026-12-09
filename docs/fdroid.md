# Orbit on F-Droid

Two steps, in this order:

1. **Orbit's own F-Droid repository** (this page). The project publishes its
   official, signed release APKs as an F-Droid repository on GitHub Pages.
   Anyone can add it to the F-Droid app and get Orbit and its updates from
   there. The workflow is ready; it starts working once the owner has done the
   three steps under [Owner setup](#owner-setup).
2. **The main F-Droid store** (f-droid.org), later. F-Droid builds the app
   itself from source; what still blocks that is in
   [What the main F-Droid store still needs](#what-the-main-f-droid-store-still-needs)
   and in detail in [fdroid/README.md](fdroid/README.md).

## How the repository works

[`.github/workflows/fdroid-repo.yml`](../.github/workflows/fdroid-repo.yml)
runs after the **Release** workflow has published a release (it is called from
there), when a release is published another way, and by hand (Actions →
**F-Droid repository** → Run workflow). Each run:

1. picks the newest three official releases (`vX.Y.Z`, not pre-releases) and
   downloads their APKs, each checked against the SHA-256 in that release's
   `update.json`;
2. installs [fdroidserver](https://gitlab.com/fdroid/fdroidserver) from PyPI
   (pinned), runs `fdroid init` with the repository key, and adds the
   repository's name, address and description to its `config.yml`;
3. writes the app's listing from
   [`fastlane/metadata/android/en-US/`](../fastlane/metadata/android/en-US):
   title, short and full description, icon, feature graphic, screenshots, and
   the newest release's changelog as "What's new";
4. runs `fdroid update`, which writes the index and signs it with the
   repository key;
5. publishes the result with GitHub Pages under `/fdroid/repo`.

The repository is rebuilt from scratch on every run, so nothing depends on an
earlier run. The key is decoded into the runner's temp directory for the one
step that signs and is never part of the published site.

Without the three secrets below, the workflow stops after its first job with a
notice ("F-Droid repository skipped") and stays green, so the **Release**
workflow and CI are not affected before the owner sets it up.

The scripted parts are in
[`infra/scripts/fdroid_repo.py`](../infra/scripts/fdroid_repo.py) and tested
by [`infra/scripts/test_fdroid_repo.py`](../infra/scripts/test_fdroid_repo.py)
(run by the **Android** workflow).

### One versionCode per ABI

F-Droid lists each APK by its versionCode, so the three APKs of one release
(arm64-v8a, armeabi-v7a, x86_64) need three different codes. Since this change
each APK gets `base * 10 + digit`, where `base` is the release's versionCode in
`app/build.gradle.kts` and the digit is 1 for armeabi-v7a, 2 for arm64-v8a and
3 for x86_64. For example, a release with versionCode 59 installs as 591, 592
and 593.

- **Upgrades stay safe.** Every release until 1.1.47 used one code for all
  three APKs, at most 58. Every new code is above that (the lowest possible one
  for the next release is 591), so Android installs it over any older release,
  and each release's codes are above the previous release's.
- **A phone that runs 32- and 64-bit ARM gets arm64-v8a**: F-Droid offers the
  highest code the phone can run.
- **The in-app updater compares the release's base code**, not the per-ABI
  code: `update.json` keeps the base code in `versionCode` and the app compares
  it with its own base code (`BuildConfig.BASE_VERSION_CODE`). An installed
  1.1.47 (code 58) therefore still sees the next release (59) as newer, and
  installs its per-ABI APK. Each APK entry in `update.json` also carries its
  own `versionCode`; older apps ignore it.
- The release and test workflows check that every APK carries the right code
  for its ABI before they publish anything.

Releases from before the change (their APKs share one code) appear in the
repository with their arm64-v8a APK only.

## Owner setup

Do these once, in this order. Nobody else can: they need the owner's account
and a key only the owner holds.

### 1. Make the repository signing key

The F-Droid app trusts the repository by the fingerprint of this key. It is a
different key from the app's release signing key: it signs only the
repository's index, never an APK. Keep it (and its password) somewhere safe; if
it is lost, every user has to remove the repository and add it again.

On your own computer (any machine with a JDK, which has `keytool`):

```sh
keytool -genkeypair -v \
  -keystore orbit-fdroid-repo.p12 -storetype PKCS12 \
  -alias orbit-repo \
  -keyalg RSA -keysize 4096 -sigalg SHA256withRSA \
  -validity 10000 \
  -dname "CN=Orbit F-Droid repository"
```

It asks for a password twice. A PKCS12 keystore uses the same password for the
key, so there is only one.

The fingerprint people add in the F-Droid app (SHA-256 of the certificate,
without the colons):

```sh
keytool -list -v -keystore orbit-fdroid-repo.p12 -alias orbit-repo \
  | sed -n 's/^[[:space:]]*SHA256: //p' | tr -d ':'
```

The workflow prints the same fingerprint in its summary on every run.

### 2. Add the three secrets

Repository **Settings → Secrets and variables → Actions → New repository
secret**:

| Secret | Value |
| --- | --- |
| `FDROID_KEYSTORE` | the keystore file, base64: `base64 -w0 orbit-fdroid-repo.p12` (Linux) or `base64 -i orbit-fdroid-repo.p12` (macOS) |
| `FDROID_KEYSTORE_PASS` | the keystore password from step 1 |
| `FDROID_KEY_ALIAS` | `orbit-repo` (the `-alias` from step 1) |

Or with the GitHub CLI, from the folder with the keystore:

```sh
base64 -w0 orbit-fdroid-repo.p12 | gh secret set FDROID_KEYSTORE
gh secret set FDROID_KEYSTORE_PASS     # asks for the value
gh secret set FDROID_KEY_ALIAS --body orbit-repo
```

Never commit the keystore or its base64 file.

### 3. Turn on GitHub Pages

Repository **Settings → Pages → Build and deployment → Source: GitHub
Actions**. Nothing else is needed for runs started by the **Release** workflow
or by hand from `main`.

The GitHub Pages environment only accepts deployments from `main` by default.
A run started by a release published some other way (by hand on the web, which
runs on the release's tag) is refused by that rule. To allow it, add the tag
pattern `v*` under **Settings → Environments → github-pages → Deployment
branches and tags**; or start the workflow by hand from `main` after such a
release.

Pages publishes one site per repository: this workflow replaces the whole
site with the F-Droid repository. If the project later wants other pages on
the same site, they have to be built in the same workflow.

### 4. First run

Actions → **F-Droid repository** → Run workflow (on `main`). The summary shows
the repository address, the fingerprint and the APKs it lists. After that it
runs by itself after every release.

## Adding the repository in the F-Droid app

With GitHub Pages on its default address, the repository is at

```
https://namanwtf.github.io/orbit/fdroid/repo
```

(with a custom domain for Pages, the workflow summary shows the address to use
instead). Users add it in the F-Droid app under **Settings → Repositories →
+**, or by opening this link on the phone, which carries the fingerprint so
F-Droid can check the repository is the real one:

```
https://namanwtf.github.io/orbit/fdroid/repo?fingerprint=<FINGERPRINT>
```

`<FINGERPRINT>` is the 64 hex digits from step 1 (or the workflow summary).
Publish the full link, with the fingerprint, in the README once the first run
has worked. The page at the repository address also shows a QR code of it.

The repository lists the same signed APKs as the GitHub releases, so a phone
that installed Orbit from a GitHub release can update from the repository, and
the other way round.

## What the main F-Droid store still needs

The main store builds every app from source on F-Droid's own servers. The
details, with what CI already proves, are in [fdroid/README.md](fdroid/README.md)
and the draft recipe [fdroid/org.orbitmaps.app.yml](fdroid/org.orbitmaps.app.yml).
In short:

1. **The five prebuilt native libraries built from source.** These come as
   compiled `.so` files inside Maven packages today:

   | Library | Package | Source |
   | --- | --- | --- |
   | `libmaplibre.so` (map drawing) | `org.maplibre.gl:android-sdk-opengl` | maplibre/maplibre-native (C++) |
   | `libvalhalla-wrapper.so` (on-device routing) | `io.github.rallista:valhalla-mobile` | Rallista/valhalla-mobile around valhalla/valhalla (C++) |
   | `libferrostar.so` (guidance) | `com.stadiamaps.ferrostar:core` | stadiamaps/ferrostar (Rust, UniFFI) |
   | `libjnidispatch.so` (Ferrostar's bridge to Kotlin) | `net.java.dev.jna:jna` | java-native-access/jna |
   | `libandroidx.graphics.path.so` (Compose) | `androidx.graphics:graphics-path` | AndroidX |

   Each one would be built in the recipe from a pinned source release
   (`srclibs` plus a `prebuild` step with the NDK, and a Rust toolchain for
   Ferrostar) and used instead of the Maven package. Settle with the F-Droid
   maintainers which of them must be built from source before starting;
   Valhalla is the largest job.
2. **A metadata recipe** for fdroiddata (`metadata/org.orbitmaps.app.yml`): the
   draft in [fdroid/org.orbitmaps.app.yml](fdroid/org.orbitmaps.app.yml), with
   one build entry per ABI now that each ABI has its own versionCode (the
   commented entries there, with `VercodeOperation` for the codes `%c * 10 + 1`,
   `+ 2`, `+ 3`), the source builds of item 1, a release built without the
   in-app updater (`-Porbit.updater=false`; F-Droid delivers the updates) and
   without the downloaded world base (`-Porbit.worldBase=skip`), then a merge
   request to fdroiddata.
