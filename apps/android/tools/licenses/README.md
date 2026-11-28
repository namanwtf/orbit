# tools/licenses — open-source licence list of the APK

`licenses.gradle.kts` adds one task per variant, `orbitLicenses<Variant>`,
that lists every module packaged into that variant's APK with its licence:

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
   ("A OR B", checked by hand), with the licence Orbit uses.

Output: `app/build/generated/orbit-licenses/<variant>/licenses/dependencies.json`,
added to the variant's assets (AGP `addGeneratedSourceDirectory`), read by the
About screen (`ui/AboutScreen.kt`, `ui/about/Licenses.kt`). Nothing generated
is committed. The full licence texts are committed once in
`app/src/main/assets/licenses/<id>.txt`; the ids the script accepts
(`bundledTexts`) must have a text there and an entry in `LicenseTexts`.

`DependencyLicensesTest` runs with each variant's unit tests (the script sets
the `orbit.licenses.json` and `orbit.licenses.texts` system properties) and
fails when a module is unrecognised or lacks a bundled text.

The script is applied from `app/build.gradle.kts`. Script plugins cannot see
the Android Gradle plugin's classes, so the script exports two functions
(`orbitLicenses`, `orbitLicensesDir`) and the app's `onVariants` block wires
them. No third-party Gradle plugin is involved.
