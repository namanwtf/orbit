import com.android.build.api.artifact.SingleArtifact
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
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
        versionCode = 1
        versionName = "0.1.0"
        // Emulator end-to-end test (src/androidTest, .github/workflows/android-e2e.yml).
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // The on-device router (valhalla-mobile) ships libvalhalla-wrapper.so with full debug
    // info: 133 MB for arm64-v8a, 7.6 MB once stripped. AGP strips native libraries only
    // when this NDK is installed (sdkmanager "ndk;28.2.13676358"); it is AGP 9.5's default,
    // pinned here so the dependency is visible. checkNativeLibs<Variant> below reports an
    // APK that was packaged without stripping.
    ndkVersion = "28.2.13676358"

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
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
