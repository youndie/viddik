rootProject.name = "viddik"
enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

pluginManagement {
    repositories {
        // First, and filtered: an error from any repository in front of it (Central answers GitHub
        // runners 429) fails the plugin lookup as "was not found", with no status code, though the
        // plugin is right here. See sborka's docs/migration.md.
        // Written out by hand, and it has to be: `pluginManagement` is evaluated before any settings
        // plugin is applied — including the sborka one, which is fetched through it.
        maven("https://reposilite.kotlin.website/snapshots") {
            name = "wip-snapshots"
            content {
                // One group, and it is the only one there can be. The portfolio's move to
                // `io.github.youndie` is finished: nothing this build resolves is under
                // `ru.workinprogress` any more, and a filter naming a group the server is never asked
                // about reads as a dependency that is still there.
                includeGroupByRegex("io\\.github\\.youndie.*")
            }
        }
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
    // google() and mavenCentral() with their content filters, the shared `wip` catalog, and the check
    // that this repository's `.editorconfig` is the one the rest of them use.
    id("io.github.youndie.sborka.settings") version "0.5.0.142"
}

// `mavenLocal()` is gone. It arrived with the initial scaffold and nothing here ever needed it: no
// module resolves a `ru.workinprogress` coordinate, so all it could do is let a stale artifact in
// ~/.m2 win over the published one on somebody's machine and nowhere else.

include(":viddik-annotations")
include(":viddik-processor")
include(":viddik-testing-core")
include(":viddik-showroom")
include(":viddik-gradle-plugin")
// The Android matrix: opt-in through its own plugin id, and nothing above depends on either module.
include(":viddik-android-capture")
include(":viddik-matrix-report")
