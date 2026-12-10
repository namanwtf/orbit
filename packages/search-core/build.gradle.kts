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

// Runs the pack builder (infra/scripts/build_search_index.py) on a small
// GeoJSONSeq sample so the tests also check what the Python side writes.
// Skipped when python3 is not installed.
val python3: String? = System.getenv("PATH")?.split(File.pathSeparator)
    ?.map { File(it, "python3") }?.firstOrNull { it.canExecute() }?.absolutePath
val builderScript = rootDir.resolve("../../infra/scripts/build_search_index.py").normalize()
val sampleIndex = layout.buildDirectory.file("sample-index.json")
val buildSampleIndex by tasks.registering(Exec::class) {
    onlyIf { python3 != null && builderScript.isFile }
    inputs.file("src/test/resources/sample.geojsonseq")
    inputs.file("src/main/resources/org/orbitmaps/search/translit.tsv")
    if (builderScript.isFile) inputs.file(builderScript)
    outputs.file(sampleIndex)
    environment("PYTHONDONTWRITEBYTECODE", "1")
    commandLine(
        python3 ?: "python3", "-I", builderScript.path,
        file("src/test/resources/sample.geojsonseq").path, sampleIndex.get().asFile.path, "sample",
    )
}

// The pack pipeline's binary index writer (infra/scripts/build-search-binary.sh):
// PackIndex in one jar with the Kotlin standard library.
val packIndexJar by tasks.registering(Jar::class) {
    archiveFileName.set("pack-index.jar")
    manifest { attributes("Main-Class" to "org.orbitmaps.search.PackIndex") }
    from(sourceSets.main.get().output)
    dependsOn(configurations.runtimeClasspath)
    from({ configurations.runtimeClasspath.get().filter { it.name.endsWith(".jar") }.map { zipTree(it) } })
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "META-INF/versions/**", "META-INF/*.kotlin_module")
}

tasks.test {
    useJUnit()
    dependsOn(buildSampleIndex)
    systemProperty("orbit.builderOutput", sampleIndex.get().asFile.absolutePath)
    // The benchmark test reads the public query set and, when present, the
    // real pack indexes at infra/data/search/*.json (override with
    // -Porbit.searchData=/path/to/search).
    val repoRoot = rootDir.parentFile.parentFile
    systemProperty("orbit.repoRoot", repoRoot.absolutePath)
    systemProperty("orbit.benchmark", file("benchmark/queries.json").absolutePath)
    systemProperty("orbit.ncrBenchmark", file("benchmark/delhi-ncr.json").absolutePath)
    systemProperty("orbit.indiaBenchmark", file("benchmark/india.json").absolutePath)
    (findProperty("orbit.searchData") as String?)?.let { systemProperty("orbit.searchData", it) }
    for (key in listOf("orbit.minHitRate", "orbit.query", "orbit.near", "orbit.ncrIndex", "orbit.ncrMinHit3", "orbit.indiaMinHit3")) {
        (findProperty(key) as String?)?.let { systemProperty(key, it) }
    }
    inputs.file("benchmark/queries.json")
    inputs.file("benchmark/delhi-ncr.json")
    inputs.file("benchmark/india.json")
    maxHeapSize = "1g"
    jvmArgs("-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-Dsun.jnu.encoding=UTF-8")
    testLogging {
        events("passed", "skipped", "failed")
        showStandardStreams = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
