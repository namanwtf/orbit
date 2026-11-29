import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm") version "2.4.21"
    `java-library`
}

group = "org.orbitmaps"
version = "0.1.0"

// Plain JVM library with no dependencies beyond the Kotlin stdlib, so the
// Android app can pull it in with includeBuild("../../packages/transit-core").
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
    // Opt-in runs on a real pack: -PbenchPack=/path/to/pack.bin (timings),
    // -PcheckPack=/path/to/pack.bin (RAPTOR vs connection scan on random queries).
    val extra = listOf("benchPack", "checkPack").filter { providers.gradleProperty(it).isPresent }
    for (name in extra) systemProperty("orbit.transit.$name", providers.gradleProperty(name).get())
    if (extra.isNotEmpty()) outputs.upToDateWhen { false }
    testLogging {
        events("failed", "skipped")
        showStandardStreams = extra.isNotEmpty()
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
