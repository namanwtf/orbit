import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.FilterConfiguration
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Versioning and signing for CI and release builds (docs/releasing.md). Everything
// comes from environment variables; with none set, a local build keeps the defaults
// below (versionCode 10, versionName 1.0.0, unsigned release APKs).
//
//   ORBIT_VERSION_CODE   base versionCode (CI: the workflow run number); each ABI's APK
//                        gets base * 10 + its digit (abiVersionDigits below)
//   ORBIT_COMMIT        git commit; versionName becomes "0.1.0-<first 7 characters>"
//   ORBIT_CHANNEL        "beta" or "test-signed": release APKs get the application id
//                        suffix ".beta" (they install next to debug and real release
//                        builds) and the versionName suffix "-beta" / "-test-signed";
//                        "test-signed" (the public test key) also leaves out the updater
//   ORBIT_RELEASE_KEYSTORE_FILE, ORBIT_RELEASE_KEYSTORE_PASSWORD,
//   ORBIT_RELEASE_KEY_ALIAS, ORBIT_RELEASE_KEY_PASSWORD
//                        sign release APKs with this key (all four, or none)
fun orbitEnv(name: String): String? = providers.environmentVariable(name).orNull?.trim()?.ifEmpty { null }

// The largest base versionCode: base * 10 + 9 stays within Android's 2100000000.
val maxBaseVersionCode = 209_999_999
val ciVersionCode: Int? = orbitEnv("ORBIT_VERSION_CODE")?.let { raw ->
    raw.toIntOrNull()?.takeIf { it in 1..maxBaseVersionCode }
        ?: throw GradleException("ORBIT_VERSION_CODE must be a whole number from 1 to $maxBaseVersionCode, got '$raw'")
}

// One versionCode per ABI (docs/fdroid.md): the APK of each split gets
// base * 10 + digit, where base is defaultConfig's versionCode below (58 gives 581,
// 582, 583). A store that lists all three APKs of one version (F-Droid) needs a
// different code for each, and the order makes a phone that runs both 32- and 64-bit
// ARM take arm64-v8a. Every such code is above every code shipped before this scheme
// (one shared code per release, up to 58), so those installs update to it. The in-app
// updater compares the base code (BuildConfig.BASE_VERSION_CODE against update.json's
// "versionCode"), never these. The same digits are in update/VersionCodes.kt,
// infra/scripts/update_manifest.py and the "Verify and name the signed APKs" steps of
// .github/workflows/release.yml and android.yml; infra/scripts/test_android_workflow.py
// checks that they agree.
val abiVersionDigits = mapOf("armeabi-v7a" to 1, "arm64-v8a" to 2, "x86_64" to 3)
val ciCommit: String? = orbitEnv("ORBIT_COMMIT")?.let { raw ->
    raw.lowercase().takeIf { it.matches(Regex("[0-9a-f]{7,40}")) }?.take(7)
        ?: throw GradleException("ORBIT_COMMIT must be a git commit id (7 to 40 hex characters), got '$raw'")
}
val releaseChannel: String? = orbitEnv("ORBIT_CHANNEL")?.also {
    if (it !in setOf("beta", "test-signed")) {
        throw GradleException("ORBIT_CHANNEL must be 'beta' or 'test-signed', got '$it'")
    }
}
val signingEnv = listOf(
    "ORBIT_RELEASE_KEYSTORE_FILE",
    "ORBIT_RELEASE_KEYSTORE_PASSWORD",
    "ORBIT_RELEASE_KEY_ALIAS",
    "ORBIT_RELEASE_KEY_PASSWORD",
).associateWith { orbitEnv(it) }
val releaseSigning: Map<String, String>? = when {
    signingEnv.values.all { it == null } -> null
    signingEnv.values.any { it == null } -> throw GradleException(
        "Release signing needs all of ${signingEnv.keys.joinToString()}; missing: " +
            signingEnv.filterValues { it == null }.keys.joinToString(),
    )
    else -> signingEnv.mapValues { it.value!! }
}
if (releaseChannel == "test-signed" && releaseSigning == null) {
    throw GradleException("ORBIT_CHANNEL=test-signed needs a signing key (ORBIT_RELEASE_KEYSTORE_FILE and the rest)")
}
// -Porbit.updater=false: a release build without the in-app updater (no update checks, no
// REQUEST_INSTALL_PACKAGES), for a store that delivers updates itself, such as F-Droid
// (docs/fdroid/). Default true: every release build has it, as before.
val updaterInRelease: Boolean = providers.gradleProperty("orbit.updater").orNull?.trim()?.let { raw ->
    raw.toBooleanStrictOrNull() ?: throw GradleException("orbit.updater must be true or false, got '$raw'")
} ?: true
if (!updaterInRelease && releaseChannel != null) {
    throw GradleException("orbit.updater=false is for store builds; the $releaseChannel channel needs the updater")
}
// A test-signed build is signed with the public test key, which anyone can sign with:
// it gets no in-app updater, so it can never be offered (through a custom update
// server, say) an APK someone else signed with that key. Only the beta channel and
// the official build, signed with keys only CI holds, update themselves.
val updaterBuilt: Boolean = updaterInRelease && releaseChannel != "test-signed"

android {
    namespace = "org.orbitmaps.app"
    // Current AndroidX (Compose BOM 2026.11, core 1.19) needs API 37.x headers.
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "org.orbitmaps.app"
        minSdk = 26
        targetSdk = 36
        // Release defaults (F-Droid reads these literals); CI builds override them below.
        versionCode = 87
        versionName = "1.1.76"
        ciVersionCode?.let { versionCode = it }
        ciCommit?.let { versionName = "$versionName-$it" }
        // The release's own number, the same in every ABI's APK: what the updater compares.
        // (BuildConfig.VERSION_CODE holds the first split's per-ABI code in every APK; unused.)
        buildConfigField("int", "BASE_VERSION_CODE", versionCode.toString())
        // The build channel, for code: settings/Settings.kt picks the official update feed
        // (no channel) or the test pre-release feed (beta / test-signed) from it. Empty for
        // the official release and for debug builds.
        buildConfigField("String", "ORBIT_CHANNEL", "\"${releaseChannel ?: ""}\"")
        // Emulator end-to-end test (src/androidTest, .github/workflows/android-e2e.yml).
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // The on-device router (valhalla-mobile) ships libvalhalla-wrapper.so with full debug
    // info: 133 MB for arm64-v8a, 7.6 MB once stripped. AGP strips native libraries only
    // when this NDK is installed (sdkmanager "ndk;28.2.13676358"); it is AGP 9.5's default,
    // pinned here so the dependency is visible. checkNativeLibs<Variant> below reports an
    // APK that was packaged without stripping.
    ndkVersion = "28.2.13676358"

    signingConfigs {
        // One fixed key for test builds (debug and CI "test-signed"), committed on
        // purpose: its password is public, so it proves nothing about who built an
        // APK. It only keeps the signature the same from build to build, so a newer
        // test build installs over the last one and keeps the downloaded regions.
        // Real releases are signed with the owner's key (docs/releasing.md).
        create("orbitTest") {
            storeFile = file("orbit-test.keystore")
            storePassword = "android"
            keyAlias = "orbit-test"
            keyPassword = "android"
        }
        if (releaseSigning != null) {
            create("orbitRelease") {
                storeFile = file(releaseSigning.getValue("ORBIT_RELEASE_KEYSTORE_FILE"))
                storePassword = releaseSigning.getValue("ORBIT_RELEASE_KEYSTORE_PASSWORD")
                keyAlias = releaseSigning.getValue("ORBIT_RELEASE_KEY_ALIAS")
                keyPassword = releaseSigning.getValue("ORBIT_RELEASE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (releaseSigning != null) signingConfig = signingConfigs.getByName("orbitRelease")
            if (releaseChannel != null) {
                // A CI tester build: its own application id, so it never replaces (or is
                // mistaken for) a real release, and installs next to the debug build.
                applicationIdSuffix = ".beta"
                versionNameSuffix = "-$releaseChannel"
            }
            // The in-app updater (org.orbitmaps.app.update): on for the official build and the
            // beta channel build, with REQUEST_INSTALL_PACKAGES from src/updater/AndroidManifest.xml
            // (androidComponents below). The official build checks the official releases feed, the
            // beta build the rolling test pre-release (settings/Settings.kt). Off for test-signed
            // builds (public key, updaterBuilt above) and debug builds (another application id, so
            // a published APK could not update them). -Porbit.updater=false (a store build) leaves
            // it out of the release build too.
            buildConfigField("boolean", "UPDATER", updaterBuilt.toString())
            // Reproducible builds: no git state in the APK (F-Droid builds from a clean
            // checkout of the same commit and compares the result with ours).
            vcsInfo.include = false
            // The launcher shortcuts (res/xml/shortcuts.xml) name this package; it is the application id above.
            resValue("string", "orbit_application_id", "org.orbitmaps.app" + (if (releaseChannel != null) ".beta" else ""))
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            signingConfig = signingConfigs.getByName("orbitTest")
            // Not the test channel: a debug build has another application id, so the
            // published test APK could not update it (docs/releasing.md, "Updates").
            buildConfigField("boolean", "UPDATER", "false")
            resValue("string", "orbit_application_id", "org.orbitmaps.app.debug")
        }
    }

    // One APK per CPU family keeps each download small (native map + routing
    // libraries dominate the size). arm64-v8a is what almost every phone needs;
    // x86_64 is for the emulator.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // Ferrostar uses java.time on API < 26 paths.
        isCoreLibraryDesugaringEnabled = true
    }

    buildFeatures {
        compose = true
        buildConfig = true
        // resValue(): the application id for the launcher shortcuts.
        resValues = true
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/*.kotlin_module",
                "DebugProbesKt.bin",
            )
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    lint {
        abortOnError = false
    }

    // The bundled world map (assets/world/world.pmtiles) is read in place with byte-range
    // reads, which only work on an uncompressed APK entry (fetchWorldBase below).
    androidResources {
        noCompress += "pmtiles"
    }

    // No dependency metadata block in the APK or bundle: it is a blob encrypted with a
    // Google key that nobody else can read; F-Droid asks for it to be off (docs/releasing.md).
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

// search/PlaceIndexLoadTest times a real region's index: -Porbit.placeIndex=/path/to/<region>-search.json
(findProperty("orbit.placeIndex") as String?)?.let { path ->
    tasks.withType<Test>().configureEach { systemProperty("orbit.placeIndex", path) }
}
// search/RegionUpdateSearchTest also searches the published Delhi NCR index: -Porbit.ncrSearch=/path/to/delhi-ncr-search.json
(findProperty("orbit.ncrSearch") as String?)?.let { path ->
    tasks.withType<Test>().configureEach { systemProperty("orbit.ncrSearch", path) }
}
// packs/ValhallaTilesTest also splits a published routing tar: -Porbit.routingTar=/path/to/<region>-valhalla.tar
(findProperty("orbit.routingTar") as String?)?.let { path ->
    tasks.withType<Test>().configureEach { systemProperty("orbit.routingTar", path) }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.maplibre.android)
    implementation(libs.ferrostar.core)
    // Same OkHttp Ferrostar and MapLibre already ship; used for pack downloads.
    implementation(libs.okhttp)
    // Pure-Java decoder for the xz copies of pack files (PackStore), 0BSD. Download time only.
    implementation(libs.xz)
    // On-device Valhalla (routing/): the engine runs against the region pack's tile tar.
    implementation(libs.valhalla.mobile)

    // Offline neural text-to-speech for the natural voice (Apache-2.0, k2-fsa/sherpa-onnx). Its
    // licence is picked up automatically by the generated About › Licences list (tools/licenses).
    // No voice-model weights are bundled; they download on demand (nav/NeuralVoiceStore).
    implementation(libs.sherpa.onnx)
    // Android Auto (car/): the phone-projected navigation app. The templates library only; the host
    // (Android Auto on the phone) draws the screens. No Play Services.
    implementation(libs.androidx.car.app)
    implementation(libs.androidx.car.app.projected)

    // Shared Orbit libraries, built from packages/ by the composite build in
    // settings.gradle.kts. Plain Kotlin, no dependencies of their own.
    implementation("org.orbitmaps:search-core")
    implementation("org.orbitmaps:guidance-core")
    implementation("org.orbitmaps:transit-core")

    coreLibraryDesugaring(libs.desugar.jdk.libs)

    testImplementation(libs.junit)
    testImplementation(libs.org.json)

    // Offline routing on an emulator or phone (androidTest/; needs the Amsterdam routing tar).
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    // UiAutomator drives the app as a user would in the end-to-end test.
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
    // Compose UI tests on the device (e2e/SignBadgeTest): a composable drawn on its own and its pixels read.
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    // The empty activity those tests draw in, in the debug app only (never in a release APK).
    debugImplementation(libs.compose.ui.test.manifest)
}

/**
 * Fails (with -Porbit.requireStrippedNativeLibs=true) or warns when an APK carries a native
 * library above [maxBytes]: the sign that AGP found no NDK and packaged the 133 MB
 * unstripped routing library instead of the 7.6 MB stripped one.
 */
abstract class CheckNativeLibs : DefaultTask() {
    @get:InputFiles
    abstract val apkDir: DirectoryProperty

    @get:Input
    abstract val maxBytes: Property<Long>

    @get:Input
    abstract val strict: Property<Boolean>

    @TaskAction
    fun check() {
        val apks = apkDir.get().asFile.walkTopDown().filter { it.extension == "apk" }.toList()
        val oversized = apks.flatMap { apk ->
            ZipFile(apk).use { zip ->
                zip.entries().asSequence()
                    .filter { it.name.startsWith("lib/") && it.name.endsWith(".so") && it.size > maxBytes.get() }
                    .map { "${apk.name}: ${it.name} ${it.size / 1_000_000} MB" }
                    .toList()
            }
        }
        if (oversized.isEmpty()) return
        val msg = "Unstripped native libraries were packaged (install the NDK: sdkmanager \"ndk;28.2.13676358\"):\n  " +
            oversized.joinToString("\n  ")
        if (strict.get()) throw GradleException(msg) else logger.warn("WARNING: $msg")
    }
}

/**
 * World base (infra/README.md, "World base"): the world map, world search index and region
 * borders bundled in the APK as assets/world/, so the map is never blank (first start,
 * offline, Private mode). The files listed in infra/world-base/world-base.lock (url, bytes,
 * sha256; written by the "World base" workflow) are downloaded once into the Gradle user
 * home, keyed by SHA-256, checked, and copied into generated assets with a world-base.json
 * naming them (read by packs/WorldBase.kt).
 *
 * The build never fails for the world base unless asked to: with -Porbit.worldBase=skip,
 * an offline build (--offline), an empty or missing lock (before the first published world
 * base) or a failed download or checksum, the APK has no assets/world/ and the app runs
 * without it. -Porbit.worldBase=require turns those cases (except skip) into errors.
 */
abstract class FetchWorldBase : DefaultTask() {
    @get:InputFile
    @get:Optional
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val lockFile: RegularFileProperty

    /** auto (default), skip or require. */
    @get:Input
    abstract val mode: Property<String>

    @get:Input
    abstract val offline: Property<Boolean>

    /** Downloads by SHA-256, shared by every variant and checkout (outside build/, so clean keeps it). */
    @get:Internal
    abstract val cacheDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    private class Entry(val kind: String, val name: String, val url: String, val bytes: Long, val sha256: String)

    /** Written when the run ended as intended (bundled, skipped, nothing to bundle); a failed download retries next build. */
    private val doneMarker: File get() = temporaryDir.resolve("done")

    init {
        outputs.upToDateWhen { doneMarker.isFile }
    }

    @TaskAction
    fun fetch() {
        doneMarker.delete()
        val world = outputDir.get().asFile.resolve("world")
        world.deleteRecursively()
        val m = mode.get()
        if (m !in setOf("auto", "skip", "require")) throw GradleException("orbit.worldBase must be auto, skip or require, got '$m'")
        if (m == "skip") {
            logger.lifecycle("World base: skipped (orbit.worldBase=skip); the APK has no bundled world map")
            doneMarker.writeText("skip")
            return
        }
        try {
            val bundled = fetchInto(world)
            if (!bundled && m == "require") throw GradleException("World base: nothing to bundle (empty or missing lock)")
            doneMarker.writeText(if (bundled) "bundled" else "empty lock")
        } catch (e: Exception) {
            world.deleteRecursively()
            if (m == "require") throw e as? GradleException ?: GradleException("World base: ${e.message}", e)
            logger.warn("WARNING: World base not bundled: ${e.message}. The app runs without it (online world map or downloaded regions only).")
        }
    }

    /** False when the lock lists nothing to bundle yet (before the first published world base). */
    private fun fetchInto(world: File): Boolean {
        val lock = lockFile.orNull?.asFile?.takeIf { it.isFile }
        if (lock == null) {
            logger.lifecycle("World base: no infra/world-base/world-base.lock; the APK has no bundled world map")
            return false
        }
        @Suppress("UNCHECKED_CAST")
        val doc = groovy.json.JsonSlurper().parse(lock) as Map<String, Any?>
        if (doc["v"] != 1) throw GradleException("${lock.name}: unsupported version ${doc["v"]}")
        val files = (doc["files"] as? List<*>).orEmpty().map { raw ->
            val f = raw as? Map<*, *> ?: throw GradleException("${lock.name}: a file entry is not an object")
            val name = f["name"] as? String ?: throw GradleException("${lock.name}: a file has no name")
            if (!name.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]*"))) throw GradleException("${lock.name}: bad file name '$name'")
            val url = f["url"] as? String ?: throw GradleException("$name: no url")
            if (!url.startsWith("https://") || !url.endsWith("/$name")) throw GradleException("$name: url must be https and end with /$name")
            val sha = (f["sha256"] as? String)?.lowercase()?.takeIf { it.matches(Regex("[0-9a-f]{64}")) }
                ?: throw GradleException("$name: bad sha256")
            val bytes = (f["bytes"] as? Number)?.toLong()?.takeIf { it > 0 } ?: throw GradleException("$name: bad bytes")
            Entry(f["kind"] as? String ?: "", name, url, bytes, sha)
        }
        if (files.isEmpty()) {
            logger.lifecycle("World base: ${lock.name} lists no files yet (run the World base workflow, then commit its lock); the APK has no bundled world map")
            return false
        }
        val cache = cacheDir.get().asFile.apply { mkdirs() }
        for (f in files) {
            val cached = cache.resolve(f.sha256)
            if (!(cached.isFile && cached.length() == f.bytes && sha256(cached) == f.sha256)) {
                if (offline.get()) throw GradleException("${f.name} is not in the cache and the build is offline")
                download(f, cached)
            }
            world.mkdirs()
            cached.copyTo(world.resolve(f.name), overwrite = true)
        }
        // What the app reads to know what is bundled (packs/WorldBase.kt).
        val manifest = buildString {
            append("{\"v\":1,\"version\":").append(groovy.json.JsonOutput.toJson(doc["version"]?.toString()))
            append(",\"built_at\":").append(groovy.json.JsonOutput.toJson(doc["built_at"] as? String))
            append(",\"maxzoom\":").append((doc["maxzoom"] as? Number)?.toInt()?.toString() ?: "null")
            append(",\"files\":[")
            files.forEachIndexed { i, f ->
                if (i > 0) append(',')
                append("{\"kind\":").append(groovy.json.JsonOutput.toJson(f.kind))
                append(",\"name\":").append(groovy.json.JsonOutput.toJson(f.name))
                append(",\"bytes\":").append(f.bytes).append(",\"sha256\":\"").append(f.sha256).append("\"}")
            }
            append("]}\n")
        }
        world.resolve("world-base.json").writeText(manifest)
        logger.lifecycle("World base ${doc["version"]}: ${files.joinToString { "${it.name} ${it.bytes / 1000} kB" }}")
        return true
    }

    private fun download(f: Entry, dest: File) {
        val part = File(dest.path + ".part")
        logger.lifecycle("World base: downloading ${f.url}")
        var conn = URI(f.url).toURL().openConnection() as HttpURLConnection
        // GitHub release assets redirect to their storage host.
        repeat(5) {
            conn.connectTimeout = 30_000
            conn.readTimeout = 60_000
            conn.instanceFollowRedirects = false
            val code = conn.responseCode
            if (code in 300..399) {
                val next = conn.getHeaderField("Location") ?: throw GradleException("${f.name}: redirect without a location")
                conn.disconnect()
                val target = URI(f.url).resolve(next)
                if (target.scheme != "https") throw GradleException("${f.name}: redirect to a non-https URL")
                conn = target.toURL().openConnection() as HttpURLConnection
            } else {
                if (code != 200) throw GradleException("${f.name}: HTTP $code")
                conn.inputStream.use { input -> part.outputStream().use { input.copyTo(it, 1 shl 16) } }
                conn.disconnect()
                val sha = sha256(part)
                val got = part.length()
                if (got != f.bytes || sha != f.sha256) {
                    part.delete()
                    throw GradleException("${f.name}: got $got bytes, sha256 $sha; the lock says ${f.bytes}, ${f.sha256}")
                }
                if (!part.renameTo(dest)) throw GradleException("${f.name}: could not store it in ${dest.parent}")
                return
            }
        }
        throw GradleException("${f.name}: too many redirects")
    }

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}

val worldBaseLock = rootProject.layout.projectDirectory.file("../../infra/world-base/world-base.lock")
val worldBaseMode = providers.gradleProperty("orbit.worldBase").orElse("auto")
val worldBaseCache = File(gradle.gradleUserHomeDir, "caches/orbit-world-base")

// Open-source licences of the runtime dependencies: assets/licenses/dependencies.json,
// generated per variant from the resolved runtime classpath (tools/licenses).
apply(from = "../tools/licenses/licenses.gradle.kts")
@Suppress("UNCHECKED_CAST")
val orbitLicenses = extra["orbitLicenses"] as (String, Configuration) -> TaskProvider<Task>
@Suppress("UNCHECKED_CAST")
val orbitLicensesDir = extra["orbitLicensesDir"] as (Task) -> DirectoryProperty

androidComponents {
    onVariants { variant ->
        val licenses = orbitLicenses(variant.name, variant.runtimeConfiguration)
        variant.sources.assets?.addGeneratedSourceDirectory(licenses, orbitLicensesDir)

        // The official and beta release builds: REQUEST_INSTALL_PACKAGES, the FileProvider and
        // the install-result receiver of the in-app updater. Debug builds (BuildConfig.UPDATER
        // false) never get it, nor do a test-signed build or a store build (-Porbit.updater=false).
        if (variant.buildType == "release" && updaterBuilt) {
            variant.sources.manifests.addStaticManifestFile("src/updater/AndroidManifest.xml")
        }

        // base * 10 + the ABI's digit for each split APK (abiVersionDigits above).
        val baseCode = android.defaultConfig.versionCode ?: throw GradleException("defaultConfig has no versionCode")
        variant.outputs.forEach { output ->
            val abi = output.filters.firstOrNull { it.filterType == FilterConfiguration.FilterType.ABI }?.identifier
                ?: return@forEach
            val digit = abiVersionDigits[abi] ?: throw GradleException("No versionCode digit for ABI $abi (abiVersionDigits)")
            output.versionCode.set(baseCode * 10 + digit)
        }

        val cap = variant.name.replaceFirstChar { it.uppercase() }
        val worldBase = tasks.register<FetchWorldBase>("fetchWorldBase$cap") {
            if (worldBaseLock.asFile.isFile) lockFile.set(worldBaseLock)
            mode.set(worldBaseMode)
            offline.set(gradle.startParameter.isOffline)
            cacheDir.set(worldBaseCache)
        }
        variant.sources.assets?.addGeneratedSourceDirectory(worldBase, FetchWorldBase::outputDir)

        val check = tasks.register<CheckNativeLibs>("checkNativeLibs$cap") {
            apkDir.set(variant.artifacts.get(SingleArtifact.APK))
            maxBytes.set(40_000_000L)
            strict.set(providers.gradleProperty("orbit.requireStrippedNativeLibs").map { it.toBoolean() }.orElse(false))
        }
        tasks.matching { it.name == "assemble$cap" }.configureEach { finalizedBy(check) }
    }
}
