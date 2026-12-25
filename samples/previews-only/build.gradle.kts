plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
    id("io.github.youndie.viddik")
}

// THE THIRD SHAPE: a module that knows nothing of viddik but the plugin. It has `@Preview`s, private ones
// in `commonMain`, and no `@ViddikScreenshot`, no test source and no registry. KSP generates nothing here,
// so the test class can only come from the plugin and must not name a registry that is not there.
kotlin {
    jvm("desktop")
    iosArm64()

    sourceSets {
        commonMain.dependencies {
            implementation(wip.compose.runtime)
            implementation(wip.compose.foundation)
            implementation(wip.compose.ui.tooling.preview)
        }

        val desktopTest by getting {
            dependencies {
                implementation(compose.desktop.currentOs)
            }
        }
    }
}

viddik {
    previewGoldens = true
    previewGoldensExclude = listOf("NowPreview")
}
