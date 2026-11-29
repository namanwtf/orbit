import com.android.build.api.artifact.SingleArtifact
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Versioning and signing for CI and release builds (docs/releasing.md). Everything
// comes from environment variables; with none set, a local build keeps the defaults
// below (versionCode 1, versionName 0.1.0, unsigned release APKs).
//
//   ORBIT_VERSION_CODE   versionCode (CI: the workflow run number)
//   ORBIT_COMMIT         git commit; versionName becomes "0.1.0-<first 7 characters>"
//   ORBIT_CHANNEL        "beta" or "test-signed": release APKs get the application id
//                        suffix ".beta" (they install next to debug and real release
//                        builds) and the versionName suffix "-beta" / "-test-signed"
//   ORBIT_RELEASE_KEYSTORE_FILE, ORBIT_RELEASE_KEYSTORE_PASSWORD,
//   ORBIT_RELEASE_KEY_ALIAS, ORBIT_RELEASE_KEY_PASSWORD
//                        sign release APKs with this key (all four, or none)
fun orbitEnv(name: String): String? = providers.environmentVariable(name).orNull?.trim()?.ifEmpty { null }

val ciVersionCode: Int? = orbitEnv("ORBIT_VERSION_CODE")?.let { raw ->
    raw.toIntOrNull()?.takeIf { it in 1..2_100_000_000 }
        ?: throw GradleException("ORBIT_VERSION_CODE must be a whole number from 1 to 2100000000, got '$raw'")
}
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
        versionCode = 1
        versionName = "0.1.0"
        ciVersionCode?.let { versionCode = it }
        ciCommit?.let { versionName = "$versionName-$it" }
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
            // Reproducible builds: no git state in the APK (F-Droid builds from a clean
            // checkout of the same commit and compares the result with ours).
            vcsInfo.include = false
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            signingConfig = signingConfigs.getByName("orbitTest")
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

    // No dependency metadata block in the APK or bundle: it is a blob encrypted with a
    // Google key that nobody else can read; F-Droid asks for it to be off (docs/releasing.md).
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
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
    // On-device Valhalla (routing/): the engine runs against the region pack's tile tar.
    implementation(libs.valhalla.mobile)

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

        val cap = variant.name.replaceFirstChar { it.uppercase() }
        val check = tasks.register<CheckNativeLibs>("checkNativeLibs$cap") {
            apkDir.set(variant.artifacts.get(SingleArtifact.APK))
            maxBytes.set(40_000_000L)
            strict.set(providers.gradleProperty("orbit.requireStrippedNativeLibs").map { it.toBoolean() }.orElse(false))
        }
        tasks.matching { it.name == "assemble$cap" }.configureEach { finalizedBy(check) }
    }
}
