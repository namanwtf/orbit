# tools/licenses — open-source licence list of the APK

`licenses.gradle.kts` adds one task per variant, `orbitLicenses<Variant>`,
that lists every module packaged into that variant's APK with its licence and
copyright notice:

1. the components of the variant's resolved runtime classpath (Maven modules
   and Orbit's own `packages/` libraries from the composite build; platforms
   such as the Compose BOM are skipped), plus the core-library desugaring
   runtime that D8/L8 adds to the APK;
2. each module's POM, resolved with Gradle's own artifact resolution (so it
   works offline once the Gradle cache holds the dependencies), following up to
   five `<parent>` POMs when a module inherits its licence;
3. the POM's `<license>` names and URLs mapped to SPDX ids by `spdxOf()`.
   The mapping is strict on purpose: an unknown or ambiguous licence stays
   unrecognised. `alternatives` lists the modules whose POM gives a choice
   ("A OR B", checked by hand), with the licence Orbit uses;
4. the copyright notice (MIT, BSD and ISC require it next to the licence
   text), first match wins:
   - `Copyright ...` lines of the licence and notice files (`LICENSE*`,
     `NOTICE*`, `COPYING*`) inside the resolved jar or AAR, including the
     AAR's `classes.jar` and `libs/*.jar` (`copyrightFrom: "artifact"`);
     lines of licence terms ("copyright notice", `Copyright [yyyy]`) are not
     taken;
   - the POM's `<organization>`, else its developers' organisations, else
     their names, own POM first, then the parents (`"pom"`);
   - `Copyright (c) <project name> contributors, <project URL>` (`"project"`).

   `extraNotices` adds holders that the metadata misses (for example Mapbox
   for MapLibre, a fork of Mapbox's BSD-licensed code).

Output: `app/build/generated/orbit-licenses/<variant>/licenses/dependencies.json`,
added to the variant's assets (AGP `addGeneratedSourceDirectory`), read by the
About screen (`ui/AboutScreen.kt`, `ui/about/Licenses.kt`): each component
shows its notice, and the page of an MIT, BSD, ISC or GPL licence lists the
notices of its components above the licence terms. Nothing generated is
committed. The full licence texts are committed once in
`app/src/main/assets/licenses/<id>.txt` (the terms only, no placeholder
holder); the ids the script accepts (`bundledTexts`) must have a text there
and an entry in `LicenseTexts`.

## Cache

Resolving ~150 POMs and opening the archives takes several seconds, so it
runs once. The results live in `app/build/orbit-licenses/cache/<script hash>/`:

- `modules/<group>/<name>/<version>.json`: one entry per module, shared by
  all variants (immutable for a given version);
- `classpath-<hash>.jsonl`: the whole list of one runtime classpath, keyed by
  the SHA-256 of its sorted coordinates.

An unchanged classpath reads one file on each build; a dependency bump
resolves only the modules that changed; editing the script changes its hash
and starts a new cache (older ones are deleted). A module whose POM could not
be resolved (offline before the Gradle cache had it) is not cached, so it is
looked up again on the next build. `./gradlew clean` removes the cache.

## Check

`DependencyLicensesTest` runs with each variant's unit tests (the script sets
the `orbit.licenses.json` and `orbit.licenses.texts` system properties) and
fails when a module is unrecognised, lacks a bundled text or has no copyright
notice.

The script is applied from `app/build.gradle.kts`. Script plugins cannot see
the Android Gradle plugin's classes, so the script exports two functions
(`orbitLicenses`, `orbitLicensesDir`) and the app's `onVariants` block wires
them. No third-party Gradle plugin is involved.
