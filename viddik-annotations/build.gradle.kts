plugins {
    kotlin("multiplatform")
    alias(wip.plugins.composeMultiplatform)
    alias(wip.plugins.composeCompiler)
    alias(wip.plugins.androidKotlinMultiplatformLibrary)
    alias(libs.plugins.dokka)
    alias(libs.plugins.sborkaKmp)
    alias(libs.plugins.sborkaLint)
    alias(libs.plugins.sborkaPublish)
}

kotlin {
    android {
        namespace = "io.github.youndie.viddik.annotations"
        compileSdk {
            version =
                release(37) {
                    minorApiLevel = 1
                }
        }
        minSdk = 24
        // `commonTest` exists now (ViddikShowroomSearchTest), and without this AGP warns on every
        // build that it can see the directory and is not running anything from it. Enabling the host
        // tests answers the warning by running them, which for a pure-logic test costs a JVM.
        withHostTest {}
    }

    jvm("desktop")

    // The showroom is the reason these are here: it is plain Compose Multiplatform, and a component
    // browser that can only be opened on the machine that runs the build is half a browser. Nothing
    // in this module touches a platform API, so the targets cost a compilation each and no code.
    // No iosX64: Compose Multiplatform stopped publishing the Intel-simulator variant, and asking
    // for it fails resolution of every compose artifact in commonMain rather than of that one target.
    iosArm64()
    iosSimulatorArm64()

    // Nothing in this build applies the default hierarchy template — `kotlin.sourceSets.names` has
    // no `iosMain` in it without this line — so the two iOS targets would otherwise have nowhere to
    // share the `glyphPerspectiveNudge` actual, and it would need writing out once per target.
    applyDefaultHierarchyTemplate()

    sourceSets {
        commonMain.dependencies {
            implementation(wip.compose.runtime)
            implementation(wip.compose.ui)
            implementation(wip.compose.foundation)
            implementation(libs.compose.material3)
        }

        // The module's first test source set. `matchesQuery` is the whole of the showroom's search
        // that can be judged without rendering anything, and it is `internal`, so it is tested from
        // inside the module rather than promoted to public API to make it reachable from elsewhere.
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}
