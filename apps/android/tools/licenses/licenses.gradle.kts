/*
 * Open-source licence list of the app, generated at build time.
 *
 * For every variant, orbitLicenses<Variant> walks the variant's resolved runtime
 * classpath (plus the core-library desugaring runtime that D8/L8 packages into
 * the APK), reads the licence fields of each module's POM (following <parent>
 * POMs when a module inherits its licence) and writes
 *
 *     build/generated/orbit-licenses/<variant>/licenses/dependencies.json
 *
 * which AGP merges into the APK's assets as assets/licenses/dependencies.json.
 * The full licence texts live once in src/main/assets/licenses/<id>.txt; the
 * About screen (ui/about) shows the list and the texts. The unit test
 * DependencyLicensesTest fails the build when a module has no recognised
 * licence or a licence without a bundled text.
 *
 * Only Gradle's own API is used: the POMs come from Gradle's artifact
 * resolution, so the task works offline from the Gradle cache once the
 * dependencies have been resolved once. No third-party licence plugin.
 *
 * Applied from app/build.gradle.kts (see "Wiring" at the end).
 */

import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.component.ProjectComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedArtifactResult
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.UnresolvedArtifactResult
import org.gradle.api.artifacts.result.UnresolvedComponentResult
import org.gradle.maven.MavenModule
import org.gradle.maven.MavenPomArtifact
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/** Writes the JSON list; every input is a plain string, so the task is cacheable and up to date between builds. */
@CacheableTask
abstract class OrbitLicenseReport : DefaultTask() {
    /** One compact JSON object per module, already sorted (see [describe]). */
    @get:Input
    abstract val entries: ListProperty<String>

    /** Short git commit of the build, or empty when the source is not a git checkout. */
    @get:Input
    abstract val commit: Property<String>

    @get:Input
    abstract val variantName: Property<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun write() {
        val dir = outputDir.get().asFile.resolve("licenses")
        dir.mkdirs()
        val body = buildString {
            append("{\n  \"v\": 1,\n")
            append("  \"variant\": ").append(Json.str(variantName.get())).append(",\n")
            append("  \"commit\": ").append(Json.str(commit.get())).append(",\n")
            append("  \"dependencies\": [\n")
            entries.get().forEachIndexed { i, e ->
                append("    ").append(e)
                append(if (i < entries.get().size - 1) ",\n" else "\n")
            }
            append("  ]\n}\n")
        }
        dir.resolve("dependencies.json").writeText(body)
    }
}

/** JSON string literal (an object, so the task class above stays a static nested class). */
object Json {
    fun str(s: String?): String {
        if (s == null) return "null"
        val sb = StringBuilder("\"")
        for (c in s) {
            when {
                c == '"' -> sb.append("\\\"")
                c == '\\' -> sb.append("\\\\")
                c == '\n' -> sb.append("\\n")
                c == '\r' -> sb.append("\\r")
                c == '\t' -> sb.append("\\t")
                c < ' ' -> sb.append(String.format("\\u%04x", c.code))
                else -> sb.append(c)
            }
        }
        return sb.append('"').toString()
    }
}

fun jsonString(s: String?): String = Json.str(s)

// ---------------------------------------------------------------------------
// Licence names and URLs found in POMs -> SPDX ids with a bundled text.
// ---------------------------------------------------------------------------

/** SPDX-style ids whose full text is in src/main/assets/licenses/<id>.txt. Keep in sync with the assets. */
val bundledTexts = setOf(
    "Apache-2.0", "MIT", "BSD-2-Clause", "BSD-3-Clause", "ISC", "OFL-1.1", "GPL-2.0-with-classpath-exception",
)

/**
 * The SPDX id for a POM <license>, or null when it is not one we recognise.
 * Deliberately strict: an unknown or ambiguous licence ("BSD" with no URL)
 * stays unrecognised so that the unit test asks a person to look at it.
 */
fun spdxOf(name: String?, url: String?): String? {
    val n = name.orEmpty().trim().lowercase()
    val u = url.orEmpty().trim().lowercase().removeSuffix("/")
    fun nameHas(vararg parts: String) = parts.all { it in n }
    return when {
        ("gpl" in n || "general public license" in n) && "classpath" in n && ("2" in n) -> "GPL-2.0-with-classpath-exception"
        "lgpl" in n || "lesser general public" in n || "library general public" in n ||
            "gnu.org/licenses/lgpl" in u || "lgpl-2.1" in u -> "LGPL-2.1-or-later"
        n == "apache-2.0" || nameHas("apache", "2.0") || nameHas("apache", "version 2") ||
            "apache.org/licenses/license-2.0" in u || u.endsWith("opensource.org/licenses/apache-2.0") -> "Apache-2.0"
        n == "mit" || n == "mit license" || n == "the mit license" ||
            "opensource.org/licenses/mit" in u || "mit-license.org" in u -> "MIT"
        n == "bsd-2-clause" || nameHas("bsd", "2-clause") || nameHas("simplified bsd") ||
            "bsd-2-clause" in u -> "BSD-2-Clause"
        n == "bsd-3-clause" || nameHas("bsd", "3-clause") || nameHas("new bsd") || nameHas("revised bsd") ||
            "bsd-3-clause" in u -> "BSD-3-Clause"
        n == "isc" || n == "isc license" || "opensource.org/licenses/isc" in u -> "ISC"
        n == "ofl-1.1" || nameHas("open font license", "1.1") -> "OFL-1.1"
        else -> null
    }
}

/**
 * Modules whose POM lists alternatives (licensed under one OR the other) rather
 * than several licences that all apply, with the one Orbit uses. Checked by hand.
 */
val alternatives = mapOf(
    // JNA: "dual-licensed under 2 alternative Open Source/Free licenses: LGPL 2.1 or later and Apache License 2.0".
    "net.java.dev.jna" to "Apache-2.0",
)

// ---------------------------------------------------------------------------
// POM reading.
// ---------------------------------------------------------------------------

data class Pom(
    val name: String?,
    val url: String?,
    val licenses: List<Pair<String?, String?>>,
    val parent: Triple<String, String, String>?,
)

fun Element.child(tag: String): Element? {
    val nodes = childNodes
    for (i in 0 until nodes.length) {
        val node = nodes.item(i)
        if (node is Element && (node.localName ?: node.tagName) == tag) return node
    }
    return null
}

fun Element.children(tag: String): List<Element> {
    val out = ArrayList<Element>()
    val nodes = childNodes
    for (i in 0 until nodes.length) {
        val node = nodes.item(i)
        if (node is Element && (node.localName ?: node.tagName) == tag) out.add(node)
    }
    return out
}

fun Element.text(tag: String): String? =
    child(tag)?.textContent?.trim()?.takeIf { it.isNotEmpty() && "\${" !in it }

fun readPom(file: File): Pom {
    val factory = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        // POMs are plain data: no DTDs, no external entities.
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        isExpandEntityReferences = false
    }
    val root = factory.newDocumentBuilder().parse(file).documentElement
    val licenses = root.child("licenses")?.children("license").orEmpty().map { it.text("name") to it.text("url") }
    val parent = root.child("parent")?.let { p ->
        val g = p.text("groupId")
        val a = p.text("artifactId")
        val v = p.text("version")
        if (g != null && a != null && v != null) Triple(g, a, v) else null
    }
    return Pom(root.text("name"), root.text("url"), licenses, parent)
}

val pomCache = HashMap<String, Pom?>()

/** The POM of group:name:version through Gradle's resolution (the Gradle cache when offline). */
fun pomOf(group: String, name: String, version: String): Pom? = pomCache.getOrPut("$group:$name:$version") {
    val result = dependencies.createArtifactResolutionQuery()
        .forModule(group, name, version)
        .withArtifacts(MavenModule::class.java, MavenPomArtifact::class.java)
        .execute()
    val poms = result.resolvedComponents.flatMap { it.getArtifacts(MavenPomArtifact::class.java) }
    val file = poms.filterIsInstance<ResolvedArtifactResult>().firstOrNull()?.file
    if (file == null) {
        val why = poms.filterIsInstance<UnresolvedArtifactResult>().map { it.failure.message } +
            result.components.filterIsInstance<UnresolvedComponentResult>().map { it.failure.message }
        logger.warn("orbitLicenses: no POM for $group:$name:$version ${why.joinToString("; ")}")
    }
    file?.let {
        runCatching { readPom(it) }.onFailure { e -> logger.warn("orbitLicenses: unreadable POM $it: $e") }.getOrNull()
    }
}

/** Licences of a module, inherited from up to five parent POMs when the module's own POM has none. */
fun licensesOf(group: String, name: String, version: String): Pair<Pom?, List<Pair<String?, String?>>> {
    val own = pomOf(group, name, version)
    var pom = own
    var depth = 0
    while (pom != null && pom.licenses.isEmpty() && pom.parent != null && depth < 5) {
        val (pg, pa, pv) = pom.parent!!
        pom = pomOf(pg, pa, pv)
        depth++
    }
    return own to pom?.licenses.orEmpty()
}

/** One module as a compact JSON object (keys in a fixed order). */
fun describe(group: String, name: String, version: String): String {
    val (pom, raw) = licensesOf(group, name, version)
    val ids = raw.map { (n, u) -> spdxOf(n, u) }
    val known = ids.filterNotNull().distinct()
    val choice = alternatives[group]?.takeIf { it in known }
    val expression = when {
        raw.isEmpty() || ids.any { it == null } && choice == null -> null
        choice != null -> known.joinToString(" OR ")
        else -> known.joinToString(" AND ")
    }
    val use = if (choice != null) listOf(choice) else known
    val recognised = expression != null && use.isNotEmpty() && use.all { it in bundledTexts }
    return buildString {
        append("{\"group\":").append(jsonString(group))
        append(",\"name\":").append(jsonString(name))
        append(",\"version\":").append(jsonString(version))
        append(",\"title\":").append(jsonString(pom?.name))
        append(",\"url\":").append(jsonString(pom?.url))
        append(",\"spdx\":").append(jsonString(expression))
        append(",\"use\":[").append(use.joinToString(",") { jsonString(it) }).append("]")
        append(",\"recognised\":").append(recognised)
        append(",\"pom\":[")
        append(raw.joinToString(",") { (n, u) -> "{\"name\":${jsonString(n)},\"url\":${jsonString(u)}}" })
        append("]}")
    }
}

/** Orbit's own libraries from packages/ (composite build): part of this repository, Apache-2.0. */
fun describeOrbit(projectName: String): String = buildString {
    append("{\"group\":\"org.orbitmaps\",\"name\":").append(jsonString(projectName))
    append(",\"version\":null,\"title\":").append(jsonString("Orbit $projectName"))
    append(",\"url\":\"https://github.com/namanwtf/orbit\",\"spdx\":\"Apache-2.0\",\"use\":[\"Apache-2.0\"]")
    append(",\"recognised\":true,\"orbit\":true,\"pom\":[]}")
}

fun isPlatform(c: ResolvedComponentResult): Boolean = c.variants.isNotEmpty() && c.variants.all { v ->
    v.attributes.keySet().any { it.name == "org.gradle.category" && v.attributes.getAttribute(it).toString() == "platform" }
}

/** Every module and Orbit library a configuration resolves to, as sorted JSON entries. */
fun collect(configurations: List<Configuration>): List<String> {
    val modules = sortedSetOf<String>()
    val orbit = sortedSetOf<String>()
    for (conf in configurations) {
        for (c in conf.incoming.resolutionResult.allComponents) {
            if (c == conf.incoming.resolutionResult.root || isPlatform(c)) continue
            when (val id = c.id) {
                is ModuleComponentIdentifier -> modules.add("${id.group}:${id.module}:${id.version}")
                is ProjectComponentIdentifier -> if (id.projectPath == ":" && id.build.buildPath != ":") {
                    orbit.add(id.build.buildPath.removePrefix(":"))
                }
            }
        }
    }
    return orbit.map { describeOrbit(it) } + modules.map { coord ->
        val (g, n, v) = coord.split(":")
        describe(g, n, v)
    }
}

val gitExec = providers.exec {
    commandLine("git", "rev-parse", "--short=7", "HEAD")
    isIgnoreExitValue = true
    workingDir = projectDir
}
/** Short commit of the checkout; empty for a source archive or a machine without git. */
val gitCommit: Provider<String> = providers.provider {
    runCatching { if (gitExec.result.get().exitValue == 0) gitExec.standardOutput.asText.get().trim() else "" }.getOrDefault("")
}

// ---------------------------------------------------------------------------
// Wiring. Script plugins do not see the Android Gradle plugin's classes, so
// app/build.gradle.kts calls these two functions from its onVariants block:
//
//     val report = orbitLicenses(variant.name, variant.runtimeConfiguration)
//     variant.sources.assets?.addGeneratedSourceDirectory(report, orbitLicensesDir)
// ---------------------------------------------------------------------------

/** Registers orbitLicenses<Variant> and points the variant's unit tests at its output. */
fun registerReport(variant: String, runtime: Configuration): TaskProvider<OrbitLicenseReport> {
    val cap = variant.replaceFirstChar { it.uppercase() }
    val report = tasks.register("orbitLicenses$cap", OrbitLicenseReport::class.java) {
        description = "Writes the open-source licences of the $variant APK's runtime dependencies."
        group = "orbit"
        variantName.set(variant)
        commit.set(gitCommit)
        outputDir.set(layout.buildDirectory.dir("generated/orbit-licenses/$variant"))
        entries.set(providers.provider {
            // The desugared java.* runtime (L8) is packaged into the APK from this configuration.
            val desugar = configurations.findByName("coreLibraryDesugaring")?.let { bucket ->
                configurations.detachedConfiguration(*bucket.dependencies.toTypedArray())
            }
            collect(listOfNotNull(runtime, desugar))
        })
    }
    val json = report.flatMap { it.outputDir.file("licenses/dependencies.json") }
    val texts = file("src/main/assets/licenses")
    tasks.matching { it.name == "test${cap}UnitTest" }.configureEach {
        val test = this as Test
        test.inputs.files(report).withPropertyName("orbitLicenses").withPathSensitivity(PathSensitivity.RELATIVE)
        test.systemProperty("orbit.licenses.json", json.get().asFile.absolutePath)
        test.systemProperty("orbit.licenses.texts", texts.absolutePath)
    }
    return report
}

extra["orbitLicenses"] = { variant: String, runtime: Configuration -> registerReport(variant, runtime) }
extra["orbitLicensesDir"] = { task: Task -> (task as OrbitLicenseReport).outputDir }
