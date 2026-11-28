import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    `java-library`
    kotlin("jvm") version "2.4.21"
}

group = "org.orbitmaps"
version = "0.1.0"

java {
    // Java 17 bytecode: usable from the Android app (D8) and any desktop JVM.
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        freeCompilerArgs.add("-Xjdk-release=17")
        allWarningsAsErrors.set(true)
    }
}

dependencies {
    // No runtime dependencies beyond the Kotlin standard library.
    testImplementation(kotlin("test-junit"))
    testImplementation("junit:junit:4.13.2")
}

tasks.test {
    useJUnit()
    // The benchmark test reads the public query set and, when present, the
    // real pack indexes at infra/data/search/*.json (override with
    // -Porbit.searchData=/path/to/search).
    val repoRoot = rootDir.parentFile.parentFile
    systemProperty("orbit.repoRoot", repoRoot.absolutePath)
    systemProperty("orbit.benchmark", file("benchmark/queries.json").absolutePath)
    (findProperty("orbit.searchData") as String?)?.let { systemProperty("orbit.searchData", it) }
    (findProperty("orbit.minHitRate") as String?)?.let { systemProperty("orbit.minHitRate", it) }
    inputs.file("benchmark/queries.json")
    maxHeapSize = "1g"
    testLogging {
        events("passed", "skipped", "failed")
        showStandardStreams = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
