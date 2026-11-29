pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "orbit-android"
include(":app")

// The shared Kotlin/JVM libraries are compiled from source together with the
// app (Gradle composite build): no publishing step, and CI builds exactly the
// code in packages/. Each package also stays a standalone build with its own
// wrapper, tests and workflow.
for (name in listOf("search-core", "guidance-core", "transit-core")) {
    includeBuild("../../packages/$name") {
        dependencySubstitution {
            substitute(module("org.orbitmaps:$name")).using(project(":"))
        }
    }
}
