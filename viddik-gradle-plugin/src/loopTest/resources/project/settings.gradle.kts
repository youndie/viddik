rootProject.name = "loop-test"

// What the README tells a consumer to declare, plus the directory this repository was published to for
// the test. Nothing else: the loop must not need a repository of its own.
pluginManagement {
    repositories {
        maven(uri("@REPOSITORY@"))
        gradlePluginPortal()
        mavenCentral()
    }
}
dependencyResolutionManagement {
    repositories {
        maven(uri("@REPOSITORY@"))
        google()
        mavenCentral()
    }
}

include(":app")
include(":lib")
