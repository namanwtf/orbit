import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm") version "2.4.21"
    `java-library`
}

group = "org.orbitmaps"
version = "0.1.0"

// Plain JVM library with no dependencies beyond the Kotlin stdlib, so the
// Android app can pull it in with includeBuild("../../packages/guidance-core").
// Bytecode targets Java 17, which every supported Android toolchain accepts.
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        allWarningsAsErrors.set(true)
    }
    explicitApi()
}

dependencies {
    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
    // -PschematicOut=/some/dir writes the junction schematics built by the
    // tests as SVG files there, for eyeballing them in a browser.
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
