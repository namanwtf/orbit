package org.orbitmaps.app.ui.about

import org.json.JSONArray
import org.json.JSONObject

/**
 * A licence whose full text ships once in assets/licenses/<id>.txt.
 * [listsNotices]: its terms require each component's own copyright notice next
 * to the text (MIT, BSD, ISC, GPL), so the licence page lists them above it.
 */
data class LicenseText(val id: String, val title: String, val preamble: String = "", val listsNotices: Boolean = false) {
    val asset: String get() = "licenses/$id.txt"
}

/**
 * The licence texts bundled with the app. The generator in
 * tools/licenses/licenses.gradle.kts recognises the same ids (its
 * `bundledTexts`); DependencyLicensesTest checks that both lists and the asset
 * files agree.
 */
object LicenseTexts {
    const val ORBIT = "Apache-2.0"

    val all: List<LicenseText> = listOf(
        LicenseText("Apache-2.0", "Apache License 2.0"),
        LicenseText("MIT", "MIT License", listsNotices = true),
        LicenseText("BSD-2-Clause", "BSD 2-Clause License", listsNotices = true),
        LicenseText("BSD-3-Clause", "BSD 3-Clause License", listsNotices = true),
        LicenseText("ISC", "ISC License", listsNotices = true),
        LicenseText("0BSD", "Zero-Clause BSD License", listsNotices = true),
        LicenseText(
            "OFL-1.1",
            "SIL Open Font License 1.1",
            preamble = "Noto Sans (map labels): Copyright The Noto Project Authors " +
                "(github.com/notofonts/latin-greek-cyrillic). Converted to map glyph ranges by " +
                "openmaptiles/fonts. Licensed under the SIL Open Font License, Version 1.1:",
        ),
        LicenseText(
            "GPL-2.0-with-classpath-exception",
            "GNU GPL 2.0 with the Classpath Exception",
            preamble = "Used by desugar_jdk_libs, the small part of OpenJDK's java.* library that Android " +
                "builds add to apps for older Android versions. Its source code is at " +
                "github.com/google/desugar_jdk_libs.",
            listsNotices = true,
        ),
        LicenseText(
            "ODbL-1.0",
            "Open Database License 1.0",
            preamble = "OpenStreetMap data, and the region packs built from it, are available under the " +
                "Open Data Commons Open Database License 1.0:",
        ),
    )

    private val byId = all.associateBy { it.id }

    operator fun get(id: String): LicenseText? = byId[id]

    /** Short label for an SPDX expression as the generator writes it ("A OR B" for alternatives). */
    fun label(expression: String?): String = when {
        expression.isNullOrBlank() -> "Licence not recognised"
        else -> expression.split(" OR ", " AND ").joinToString(if (" OR " in expression) " or " else " and ") { id ->
            byId[id]?.title ?: id
        }
    }
}

/** One runtime dependency of the APK, as listed in assets/licenses/dependencies.json. */
data class Dependency(
    val group: String,
    val name: String,
    val version: String?,
    /** The project's own name from its POM, when it gives one. */
    val title: String?,
    val url: String?,
    /** SPDX expression: one id, "A AND B" (all apply) or "A OR B" (alternatives). Null when not recognised. */
    val spdx: String?,
    /** The licences Orbit uses it under (one of the alternatives for "A OR B"). */
    val use: List<String>,
    val recognised: Boolean,
    /** One of Orbit's own libraries (packages/), part of this repository. */
    val orbit: Boolean,
    /** Copyright notice lines ("Copyright (c) ..."), as the generator found them. */
    val copyright: List<String> = emptyList(),
    /**
     * Where [copyright] comes from: "artifact" (a licence or notice file inside the
     * jar or AAR), "pom" (the POM's organisation or developers) or "project" (the
     * project's contributors, when neither names a holder).
     */
    val copyrightFrom: String? = null,
) {
    val coordinates: String get() = if (version != null) "$group:$name:$version" else "$group:$name"
    val displayName: String get() = title?.takeIf { it.isNotBlank() } ?: name
}

/** The generated list of the APK's runtime dependencies and the commit it was built from. */
data class DependencyList(val variant: String, val commit: String, val dependencies: List<Dependency>) {

    /** Dependencies grouped by the licence they are used under, most used licence first. */
    fun byLicense(): List<Pair<String, List<Dependency>>> =
        dependencies
            .groupBy { it.use.firstOrNull() ?: UNRECOGNISED }
            .map { (id, deps) -> id to deps.sortedWith(compareBy({ !it.orbit }, { it.displayName.lowercase() }, { it.coordinates })) }
            .sortedWith(compareBy({ it.first == UNRECOGNISED }, { -it.second.size }, { it.first }))

    val unrecognised: List<Dependency> get() = dependencies.filter { !it.recognised }

    /** The components used under licence [id], for the copyright notices on its page; Orbit's own first, then by name. */
    fun underLicense(id: String): List<Dependency> =
        dependencies.filter { id in it.use }
            .sortedWith(compareBy({ !it.orbit }, { it.displayName.lowercase() }, { it.coordinates }))

    companion object {
        const val ASSET = "licenses/dependencies.json"
        const val UNRECOGNISED = "unrecognised"

        val EMPTY = DependencyList("", "", emptyList())

        fun parse(json: String): DependencyList {
            val root = JSONObject(json)
            require(root.optInt("v") == 1) { "Unknown dependencies.json version ${root.opt("v")}" }
            val arr = root.optJSONArray("dependencies") ?: JSONArray()
            val deps = (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val use = o.optJSONArray("use") ?: JSONArray()
                val copyright = o.optJSONArray("copyright") ?: JSONArray()
                Dependency(
                    group = o.getString("group"),
                    name = o.getString("name"),
                    version = o.optStringOrNull("version"),
                    title = o.optStringOrNull("title"),
                    url = o.optStringOrNull("url"),
                    spdx = o.optStringOrNull("spdx"),
                    use = (0 until use.length()).map { use.getString(it) },
                    recognised = o.optBoolean("recognised", false),
                    orbit = o.optBoolean("orbit", false),
                    copyright = (0 until copyright.length()).map { copyright.getString(it) }.filter { it.isNotBlank() },
                    copyrightFrom = o.optStringOrNull("copyrightFrom"),
                )
            }
            return DependencyList(root.optStringOrNull("variant").orEmpty(), root.optStringOrNull("commit").orEmpty(), deps)
        }

        private fun JSONObject.optStringOrNull(key: String): String? =
            if (!has(key) || isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }
    }
}

/** "0.1.0 (166093c)", or just the version name when the build had no git commit. */
fun versionLine(versionName: String, commit: String): String =
    if (commit.isBlank()) versionName else "$versionName ($commit)"
