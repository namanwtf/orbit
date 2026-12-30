import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFramework

plugins {
    kotlin("multiplatform") version "2.4.21"
}

group = "org.orbitmaps"
version = "0.1.0"

// Kotlin Multiplatform library: one copy of the turn-guidance logic (phrasing,
// lanes, signs, speed, junction schematics) shared by the Android app (the JVM
// target, pulled in with includeBuild("../../packages/guidance-core")) and the
// iOS app (an XCFramework built from the iOS targets). commonMain has no JVM or
// platform dependency beyond the Kotlin stdlib, so it compiles for every target.
kotlin {
    explicitApi()

    jvm {
        // Target Java 17 bytecode on whatever JDK (>= 17) runs the build, like the
        // Android app module — no toolchain pin, so no separate JDK download.
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    val xcframeworkName = "GuidanceCore"
    val xcf = XCFramework(xcframeworkName)
    listOf(iosArm64(), iosSimulatorArm64(), iosX64()).forEach { target ->
        target.binaries.framework {
            baseName = xcframeworkName
            isStatic = true
            xcf.add(this)
        }
    }

    compilerOptions {
        allWarningsAsErrors.set(true)
    }

    sourceSets {
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

// The JVM unit tests (incl. the junction-schematic SVG dump). -PschematicOut=/dir
// writes the schematics built by the tests as SVG files there, for eyeballing.
tasks.named<Test>("jvmTest") {
    val out = providers.gradleProperty("schematicOut")
    if (out.isPresent) {
        systemProperty("orbit.guidance.schematicOut", out.get())
        outputs.upToDateWhen { false }
    }
    testLogging {
        events("failed", "skipped")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
