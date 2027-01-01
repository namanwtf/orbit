/*
 * Open-source licence list of the app, generated at build time.
 *
 * For every variant, orbitLicenses<Variant> walks the variant's resolved runtime
 * classpath (plus the core-library desugaring runtime that D8/L8 packages into
 * the APK), reads the licence fields of each module's POM (following <parent>
 * POMs when a module inherits its licence), finds each module's copyright
 * notice and writes
 *
 *     build/generated/orbit-licenses/<variant>/licenses/dependencies.json
 *
 * which AGP merges into the APK's assets as assets/licenses/dependencies.json.
 * The full licence texts live once in src/main/assets/licenses/<id>.txt; the
 * About screen (ui/about) shows the list, each component's copyright notice
 * and the texts. The unit test DependencyLicensesTest fails the build when a
 * module has no recognised licence, a licence without a bundled text, or no
 * copyright notice.
 *
 * Copyright notices (MIT, BSD and ISC require the component's own notice next
 * to the licence text), first match wins:
 *   1. "Copyright ..." lines of the licence and notice files inside the
 *      resolved artifact (LICENSE*, NOTICE*, COPYING* in the jar or AAR, also
 *      in the AAR's classes.jar);
 *   2. the POM's <organization>, else its developers' organisations, else its
 *      developers' names (own POM first, then the parents);
 *   3. "Copyright (c) <project name> contributors, <project URL>".
 * plus the notices in extraNotices for modules whose metadata misses a holder.
 *
 * Cost: resolving ~150 POMs and opening the artifacts takes seconds, so the
 * result is cached in build/orbit-licenses/cache/<script hash>/: one entry per
 * module (shared by all variants) and one list per runtime classpath, keyed by
 * the hash of its sorted coordinates. An unchanged classpath reads one file;
 * a version bump resolves only the modules that changed. Editing this script
 * starts a new cache.
 *
 * Only Gradle's own API is used: the POMs and artifacts come from Gradle's
 * dependency resolution, so the task works offline from the Gradle cache once
 * the dependencies have been resolved once. No third-party licence plugin.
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
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipInputStream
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
    "Apache-2.0", "MIT", "BSD-2-Clause", "BSD-3-Clause", "ISC", "0BSD", "OFL-1.1", "GPL-2.0-with-classpath-exception",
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
        n == "0bsd" || nameHas("zero-clause bsd") || nameHas("bsd zero clause") ||
            u.endsWith("opensource.org/licenses/0bsd") || "spdx.org/licenses/0bsd" in u -> "0BSD"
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

/**
 * Copyright notices that apply in addition to what the artifact and POM name,
 * because the module contains code whose holders its metadata does not list.
 */
val extraNotices = mapOf(
    // The desugared java.* classes are OpenJDK's class library.
    "com.android.tools:desugar_jdk_libs" to listOf("Copyright (c) Oracle and/or its affiliates (OpenJDK class library)"),
    // MapLibre Native (the OpenGL ES build) and its gestures library are forks of Mapbox's BSD-2-Clause projects.
    "org.maplibre.gl:android-sdk-opengl" to listOf("Copyright (c) Mapbox"),
    "org.maplibre.gl:maplibre-android-gestures" to listOf("Copyright (c) Mapbox"),
    // sherpa-onnx (offline neural text-to-speech, Apache-2.0); its AAR may not carry a notice file.
    "com.k2fsa.sherpa.onnx:sherpa-onnx" to listOf("Copyright (c) 2022 Xiaomi Corporation (k2-fsa/sherpa-onnx)"),
)

// ---------------------------------------------------------------------------
// POM reading.
// ---------------------------------------------------------------------------

data class Pom(
    val name: String?,
    val url: String?,
    val licenses: List<Pair<String?, String?>>,
    val parent: Triple<String, String, String>?,
    /** <organization><name>. */
    val organization: String?,
    /** <developers>: (name, organization) of each developer. */
    val developers: List<Pair<String?, String?>>,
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
    child(tag)?.textContent?.trim()?.replace(Regex("\\s+"), " ")?.takeIf { it.isNotEmpty() && "\${" !in it }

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
    val developers = root.child("developers")?.children("developer").orEmpty().map { it.text("name") to it.text("organization") }
    return Pom(root.text("name"), root.text("url"), licenses, parent, root.child("organization")?.text("name"), developers)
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

/** The module's POM and up to five parents, own POM first. */
fun pomChain(group: String, name: String, version: String): List<Pom> {
    val chain = ArrayList<Pom>()
    var pom = pomOf(group, name, version)
    while (pom != null && chain.size < 6) {
        chain.add(pom)
        val (pg, pa, pv) = pom.parent ?: break
        pom = pomOf(pg, pa, pv)
    }
    return chain
}

// ---------------------------------------------------------------------------
// Copyright notices.
// ---------------------------------------------------------------------------

/** Licence and notice files inside an archive: LICENSE, LICENSE.txt, META-INF/LICENSE.md, NOTICE, COPYING... */
val noticeFileName = Regex("(?i)^(licen[cs]e|notice|copying|copyright)([._-][a-z0-9._-]*)?$")

val copyrightStart = Regex("^(?:(?i:copyright)\\s*(?:\\((?i:c)\\)|©)?|©)\\s*[,:]?\\s*(.)")
/** Headings and licence terms that start like a notice: "COPYRIGHT AND PERMISSION NOTICE", "Copyright Notice". */
val termsWord = Regex("^(?i:notice|and\\b|licen[cs]e|holder|owner|statement|law|protection|information|disclaimer|policy)")

/**
 * Lines of a licence or notice file that are a copyright notice: "Copyright",
 * "Copyright (c)" or "©", then a year or a capitalised name. Lines of the
 * licence terms themselves ("copyright notice", "Copyright [yyyy] [name of
 * copyright owner]", the FSF's notice on the GPL text) do not match.
 */
fun copyrightLines(text: String): List<String> = text.lineSequence()
    .map { it.trim().trimStart('*', '#', '/', '!', ';', '-', ' ', '\t').trim() }
    .filter { line ->
        val m = copyrightStart.find(line) ?: return@filter false
        val rest = line.substring(m.range.last)
        val next = rest[0]
        (next.isDigit() || next.isUpperCase()) && !termsWord.containsMatchIn(rest) &&
            "Free Software Foundation" !in line && "yyyy" !in line.lowercase()
    }
    .map { it.take(200) }
    .distinct()
    .take(8)
    .toList()

/** Copyright lines of the licence and notice files in a jar or AAR (and in an AAR's classes.jar and libs/). */
fun archiveCopyright(input: InputStream, nested: Boolean = true): List<String> {
    val out = ArrayList<String>()
    val zip = ZipInputStream(input)
    while (true) {
        val entry = zip.nextEntry ?: break
        if (entry.isDirectory) continue
        val path = entry.name
        val base = path.substringAfterLast('/')
        when {
            noticeFileName.matches(base) && entry.size in -1L..512_000L -> {
                val bytes = zip.readNBytes(512_000)
                out += copyrightLines(String(bytes, Charsets.UTF_8))
            }
            // Packaged code of an AAR; lint.jar is a build tool and is not part of the APK.
            nested && base.endsWith(".jar") && (path == "classes.jar" || path.startsWith("libs/")) ->
                out += archiveCopyright(object : java.io.FilterInputStream(zip) { override fun close() {} }, nested = false)
        }
    }
    return out.distinct()
}

fun artifactCopyright(files: List<File>): List<String> = files
    .distinct()
    .filter { it.isFile && (it.name.endsWith(".jar") || it.name.endsWith(".aar")) }
    .flatMap { f ->
        runCatching { f.inputStream().buffered().use { archiveCopyright(it) } }
            .onFailure { e -> logger.warn("orbitLicenses: unreadable archive $f: $e") }
            .getOrDefault(emptyList())
    }
    .distinct()
    .take(8)

/** "Copyright (c) <holders>" from the POM chain: organisation, else developers' organisations, else developers. */
fun pomCopyright(chain: List<Pom>): String? {
    for (pom in chain) {
        val holders = listOfNotNull(pom.organization).ifEmpty { pom.developers.mapNotNull { it.second } }
            .ifEmpty { pom.developers.mapNotNull { it.first } }
            .map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (holders.isNotEmpty()) {
            val names = if (holders.size > 4) holders.take(4).joinToString(", ") + " and others" else holders.joinToString(", ")
            return "Copyright (c) $names"
        }
    }
    return null
}

// ---------------------------------------------------------------------------
// Entries.
// ---------------------------------------------------------------------------

/** A module as a compact JSON object (keys in a fixed order) and whether it can be cached (its POM was found). */
fun describe(group: String, name: String, version: String, artifacts: List<File>): Pair<String, Boolean> {
    val chain = pomChain(group, name, version)
    val pom = chain.firstOrNull()
    val raw = chain.firstOrNull { it.licenses.isNotEmpty() }?.licenses.orEmpty()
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

    val fromArtifact = artifactCopyright(artifacts)
    val fromPom = pomCopyright(chain)
    val (found, from) = when {
        fromArtifact.isNotEmpty() -> fromArtifact to "artifact"
        fromPom != null -> listOf(fromPom) to "pom"
        else -> {
            // The POM's name when it is a name ("Okio"), not a sentence ("Small subset of OpenJDK libraries").
            val project = pom?.name?.takeIf { it.isNotBlank() && it.split(' ').size <= 4 } ?: name
            listOf("Copyright (c) $project contributors" + (pom?.url?.let { ", $it" } ?: "")) to "project"
        }
    }
    val copyright = (found + extraNotices["$group:$name"].orEmpty()).distinct()
    val json = buildString {
        append("{\"group\":").append(jsonString(group))
        append(",\"name\":").append(jsonString(name))
        append(",\"version\":").append(jsonString(version))
        append(",\"title\":").append(jsonString(pom?.name))
        append(",\"url\":").append(jsonString(pom?.url))
        append(",\"spdx\":").append(jsonString(expression))
        append(",\"use\":[").append(use.joinToString(",") { jsonString(it) }).append("]")
        append(",\"recognised\":").append(recognised)
        append(",\"copyright\":[").append(copyright.joinToString(",") { jsonString(it) }).append("]")
        append(",\"copyrightFrom\":").append(jsonString(from))
        append(",\"pom\":[")
        append(raw.joinToString(",") { (n, u) -> "{\"name\":${jsonString(n)},\"url\":${jsonString(u)}}" })
        append("]}")
    }
    return json to (pom != null)
}

/** Orbit's own libraries from packages/ (composite build): part of this repository, Apache-2.0. */
fun describeOrbit(projectName: String): String = buildString {
    append("{\"group\":\"org.orbitmaps\",\"name\":").append(jsonString(projectName))
    append(",\"version\":null,\"title\":").append(jsonString("Orbit $projectName"))
    append(",\"url\":\"https://github.com/namanwtf/orbit\",\"spdx\":\"Apache-2.0\",\"use\":[\"Apache-2.0\"]")
    append(",\"recognised\":true,\"orbit\":true,\"copyright\":[\"Copyright (c) Orbit contributors\"]")
    append(",\"copyrightFrom\":\"project\",\"pom\":[]}")
}

fun isPlatform(c: ResolvedComponentResult): Boolean = c.variants.isNotEmpty() && c.variants.all { v ->
    v.attributes.keySet().any { it.name == "org.gradle.category" && v.attributes.getAttribute(it).toString() == "platform" }
}

/** Orbit libraries and group:name:version of every module the configurations resolve to, each sorted. */
fun components(configurations: List<Configuration>): Pair<List<String>, List<String>> {
    val modules = sortedSetOf<String>()
    val orbit = sortedSetOf<String>()
    for (conf in configurations) {
        val graph = conf.incoming.resolutionResult
        for (c in graph.allComponents) {
            if (c == graph.root || isPlatform(c)) continue
            when (val id = c.id) {
                is ModuleComponentIdentifier -> modules.add("${id.group}:${id.module}:${id.version}")
                is ProjectComponentIdentifier -> if (id.projectPath == ":" && id.build.buildPath != ":") {
                    orbit.add(id.build.buildPath.removePrefix(":"))
                }
            }
        }
    }
    return orbit.toList() to modules.toList()
}

/** The jars and AARs of the configurations' modules, by group:name:version. Only needed for cache misses. */
fun artifactsOf(configurations: List<Configuration>): Map<String, List<File>> {
    val out = HashMap<String, MutableList<File>>()
    for (conf in configurations) {
        val view = conf.incoming.artifactView {
            isLenient = true
            componentFilter { it is ModuleComponentIdentifier }
        }
        for (a in view.artifacts.artifacts) {
            val id = a.id.componentIdentifier as? ModuleComponentIdentifier ?: continue
            out.getOrPut("${id.group}:${id.module}:${id.version}") { ArrayList() }.add(a.file)
        }
    }
    return out
}

fun sha256(text: String): String =
    MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

fun writeAtomically(file: File, text: String) {
    file.parentFile.mkdirs()
    val tmp = File(file.parentFile, file.name + ".tmp")
    tmp.writeText(text)
    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
}

val scriptFile = rootDir.resolve("tools/licenses/licenses.gradle.kts")
val scriptHash: String by lazy { sha256(scriptFile.takeIf { it.isFile }?.readText() ?: "").take(12) }
val cacheRoot = layout.buildDirectory.dir("orbit-licenses/cache")
val cacheLock = Any()

/** Every module and Orbit library the configurations resolve to, as sorted JSON entries (cached, see the header). */
fun collect(configurations: List<Configuration>): List<String> = synchronized(cacheLock) {
    val root = cacheRoot.get().asFile
    val dir = root.resolve(scriptHash)
    if (!dir.isDirectory) {
        // A new version of this script: entries cached by an older one may differ.
        root.listFiles().orEmpty().filter { it.isDirectory && it.name != scriptHash }.forEach { it.deleteRecursively() }
    }
    val (orbit, modules) = components(configurations)
    val key = sha256((orbit.map { "orbit:$it" } + modules).joinToString("\n")).take(16)
    val listFile = dir.resolve("classpath-$key.jsonl")
    if (listFile.isFile) {
        logger.info("orbitLicenses: ${modules.size} modules, unchanged classpath $key read from the cache")
        return@synchronized listFile.readLines().filter { it.isNotBlank() }
    }
    var artifacts: Map<String, List<File>>? = null
    var resolved = 0
    var complete = true
    val entries = orbit.map { describeOrbit(it) } + modules.map { coord ->
        val (g, n, v) = coord.split(":")
        val file = dir.resolve("modules/$g/$n/$v.json")
        if (file.isFile) return@map file.readText().trim()
        val files = (artifacts ?: artifactsOf(configurations).also { artifacts = it })[coord].orEmpty()
        val (json, cacheable) = describe(g, n, v, files)
        resolved++
        // A module whose POM could not be resolved (offline, first build) is looked up again next time.
        if (cacheable) writeAtomically(file, json) else complete = false
        json
    }
    if (complete) writeAtomically(listFile, entries.joinToString("\n", postfix = "\n"))
    logger.info("orbitLicenses: ${modules.size} modules, $resolved resolved, ${modules.size - resolved} from the cache")
    entries
}

// The full commit id, cut to 7 characters here: "git rev-parse --short" makes the id longer
// when 7 characters are ambiguous among the objects of that clone, so a full clone and a
// shallow one (CI, F-Droid's build server) could write different text for the same commit
// and the APKs would no longer be byte-identical (docs/releasing.md, "Reproducible builds").
val gitExec = providers.exec {
    commandLine("git", "rev-parse", "--verify", "HEAD")
    isIgnoreExitValue = true
    workingDir = projectDir
}
/** Short commit of the checkout (always 7 characters); empty for a source archive or a machine without git. */
val gitCommit: Provider<String> = providers.provider {
    runCatching {
        val full = if (gitExec.result.get().exitValue == 0) gitExec.standardOutput.asText.get().trim() else ""
        if (full.matches(Regex("[0-9a-f]{40}|[0-9a-f]{64}"))) full.take(7) else ""
    }.getOrDefault("")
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
