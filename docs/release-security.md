# Release security

Who can sign an APK that installed copies of Orbit accept as an update, and how
the workflows keep that key away from code nobody reviewed. The signing setup
itself (secrets, the public test key, versioning) is in
[releasing.md](releasing.md).

## The keys

| Key | Signs | Where it lives | Who can sign with it |
| --- | --- | --- | --- |
| **release key** | the official build, `org.orbitmaps.app`; today also the `-beta` test build, `org.orbitmaps.app.beta` | the four `ORBIT_RELEASE_*` secrets | the owner, and the CI jobs below |
| **public test key** | debug builds and `-test-signed` builds | `apps/android/app/orbit-test.keystore`, password `android` | anyone |

An APK signed with the release key installs over every official Orbit on every
phone, with no question asked. Whoever holds that key can ship any code to
every user, so it must only ever be used by reviewed code from `main`.

## What the workflows do now

- **Android** (`android.yml`), job *signed release test APK*: the
  `ORBIT_RELEASE_*` secrets are read only for a push to `main` or a manual run
  from `main`. Every other build (a push to another branch, a pull request, a
  fork's pull request, a run on a tag) gets empty values and signs with the
  public test key (`-test-signed`). A branch that changes the build scripts,
  a Gradle plugin or a dependency therefore never runs next to the release
  key; only code that is already on `main` does. The android-test-latest
  pre-release is updated only from `main`, and only with a `-beta` build.
  The job's checkout keeps no write token in `.git/config`
  (`persist-credentials: false`, also in Release), so a branch's build scripts
  cannot push with it either.
- **Test-signed builds have no in-app updater** (`app/build.gradle.kts`:
  `updaterBuilt`). Anyone can sign an APK with the public test key, and
  Android accepts it as an update to an installed test-signed build. Without
  the updater, the app itself can never offer such an APK (through a custom
  update server, for example); sideloading one stays possible, as it is for
  any app signed with a public key, so test-signed builds are for developers,
  not for testers' everyday phones. The application id stays
  `org.orbitmaps.app.beta`: a new suffix would change nothing about who can
  sign, and would split every check, shortcut and document that names the
  `.beta` id.
- **Release** (`release.yml`): fails at its first step unless it runs on
  `refs/heads/main`, and refuses to publish unless the commit is in `main`'s
  history (the GitHub compare API, right before publishing). The job runs in
  the `release` environment, so protection rules set on that environment
  apply to it (below). GitHub creates an environment the first time a
  workflow names it, with no protection, so naming it changes nothing until
  the owner configures it.
- **Region packs** (`packs.yml`, `infra/scripts/check-publish-run.sh`):
  `publish_run` only accepts a run of this repository's `packs.yml` workflow
  (by id and path), from this repository (not a fork), on `main`, started by
  `workflow_dispatch` or `schedule`, completed, with every build job
  successful. Anything else fails the job before any of its artifacts is read;
  `publish-packs.sh` checks again itself.
- **F-Droid repository** (`fdroid-repo.yml`): the repository signing key
  (`FDROID_*`) is used only for a manual run from `main`, a call from the
  Release workflow, or a published release whose commit is in `main`'s
  history; anything else fails the check job. Its checkout keeps no token and
  its actions are pinned like the others.
- **Supply chain**: every action in every workflow is pinned to a full commit
  SHA (the tag it was is in a comment). Every `gradle-wrapper.properties` has
  `distributionSha256Sum`, the official checksum of the Gradle distribution,
  so a swapped download fails. `gradle/actions/wrapper-validation` checks the
  committed `gradle-wrapper.jar` files in the Android and Release workflows
  before Gradle runs. `infra/scripts/test_android_workflow.py` fails if an
  action is not pinned or a wrapper has no checksum.

### What a workflow condition cannot do

The `main`-only conditions above live in the workflow files, and a push to a
branch runs that branch's copy of the workflow files. A collaborator (or a
stolen token) that edits `android.yml` on a branch can drop the condition and
read every **repository** secret, the release key included. The conditions
stop the easy path (a change to `build.gradle.kts`, a Gradle plugin or a
dependency, with the workflow left alone) and mistakes, but only **environment
secrets with a deployment branch rule** stop a modified workflow: GitHub hands
them out after checking the environment's rules, which a branch cannot edit.
That is why owner step 2 below (move the release key into the `release`
environment, `main` only) is the change that actually closes finding 1, and
should be done first.

## The long-term design

What is still wrong after the changes above: repository secrets are readable
by any branch's copy of the workflows (above), a push to `main` still builds the
`-beta` APKs with the release key inside a Gradle build (a compromised Gradle
plugin or dependency on `main` could read it), and nobody has to approve an
official release. The fix has three parts. The first two need the owner; the
third is a workflow change that should land once the first is done.

### 1. A beta key of its own

Generate a second key, used only for `-beta` builds:

```bash
keytool -genkeypair -keystore orbit-beta.jks -alias orbit-beta \
  -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=Orbit beta builds"
```

Store it as four repository secrets, `ORBIT_BETA_KEYSTORE`,
`ORBIT_BETA_KEYSTORE_PASSWORD`, `ORBIT_BETA_KEY_ALIAS` and
`ORBIT_BETA_KEY_PASSWORD`, and change the release-test job to read those
instead of `ORBIT_RELEASE_*` (keeping the `main`-only condition). If the beta
key ever leaks, only the testers' `.beta` app is at risk, never the official
one.

Phones that have a `-beta` build signed with the release key cannot update to
one signed with the beta key: testers uninstall it once and install the new
build from android-test-latest. (APK signature scheme v3 key rotation,
`apksigner rotate`, would avoid that, but it needs the release key on the
owner's machine and gains little for a test channel.)

### 2. The release key only in `release.yml`, behind a protected environment

Move the four `ORBIT_RELEASE_*` secrets from the repository into the `release`
environment. Environment secrets are only given to jobs that name the
environment, and only after its protection rules pass, so:

- `android.yml` can no longer read the release key at all (until the beta key
  exists, `main` builds are `-test-signed` and android-test-latest keeps its
  last `-beta` build);
- `release.yml` gets it only after a required reviewer approves the run, and
  only for `main`.

### 3. Sign after the build, with apksigner

Split `release.yml` into three jobs, so no build script ever runs with the key:

1. **build** (no environment, no secrets): build the unsigned release APKs
   (`assembleRelease` without `ORBIT_RELEASE_*`), run the privacy check, upload
   them as an artifact. This is the same build the reproducible job compares.
2. **sign** (`environment: release`, needs build): download the artifact,
   decode the keystore into `$RUNNER_TEMP`, sign each APK with
   `apksigner sign --ks … --ks-key-alias … --out orbit-<version>-<abi>.apk`
   from the pinned build-tools (36.0.0), verify with
   `apksigner verify --print-certs`, delete the keystore. No checkout of
   build code, no Gradle, no plugins: only the SDK's apksigner touches the key.
   AGP already zipaligns the unsigned APKs, and signing after the build keeps
   every entry byte for byte, which is what F-Droid's reproducible build
   compares.
3. **publish** (needs sign, `contents: write`): the main-only checks, notes,
   `update.json` and the GitHub Release, as today.

The `-beta` builds in `android.yml` can move to the same pattern with the beta
key.

### Later

- Sign `update.json` with an independent key (minisign / ed25519) and pin the
  public key in the app, so the release feed cannot be forged even by someone
  who can publish GitHub Releases.
- Gradle dependency verification (`gradle --write-verification-metadata
  sha256`, committed `gradle/verification-metadata.xml`).
- Dependabot for `github-actions`, to keep the pinned SHAs current.

## Owner steps

Only the owner can make these settings; nothing in the repository can.

1. **Protect the `release` environment** (Settings → Environments → `release`;
   it appears after the first Release run, or create it with **New
   environment**):
   - **Required reviewers**: the owner (and any co-maintainer); tick
     **Prevent self-review** if there is more than one maintainer.
   - **Deployment branches and tags**: **Selected branches and tags**, add the
     rule `main`.
   - Leave **Allow administrators to bypass** off.
2. **Move the release key into it**: add `ORBIT_RELEASE_KEYSTORE`,
   `ORBIT_RELEASE_KEYSTORE_PASSWORD`, `ORBIT_RELEASE_KEY_ALIAS` and
   `ORBIT_RELEASE_KEY_PASSWORD` as **environment secrets** of `release` (same
   values), then delete the four repository secrets (Settings → Secrets and
   variables → Actions). Run Release once and check it asks for approval and
   signs with the same certificate SHA-256 as the last release.
3. **Optional: a beta key** (part 1 above): create it, add the four
   `ORBIT_BETA_*` repository secrets, and ask for the workflow change that
   reads them.
4. **Protect `main`** (Settings → Rules → Rulesets, or Branches → Branch
   protection rules, for `main`): require a pull request before merging with
   at least one approval, require the status checks of the Android and CI
   workflows, block force pushes and deletion, and restrict who can push. Code
   that reaches `main` is what gets signed.
5. Review who has write access and which deploy keys and tokens can push:
   each of them can push a branch, and until step 2 is done, a branch's own
   copy of the workflows can read the release key.
6. **The F-Droid repository key** (`FDROID_*`, once it exists) is a repository
   secret too, with the same limit. The `github-pages` environment its publish
   job uses should allow only `main` (Settings → Environments →
   `github-pages` → Deployment branches and tags); moving the `FDROID_*`
   secrets into that environment also needs the check job to name it, a small
   workflow change to ask for when the key is set up.
