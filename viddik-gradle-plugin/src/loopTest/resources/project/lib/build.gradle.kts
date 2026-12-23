plugins {
    kotlin("multiplatform")
    kotlin("plugin.compose")
    id("org.jetbrains.compose")
}

kotlin {
    jvm("desktop")
    sourceSets {
        commonMain.dependencies {
            implementation("org.jetbrains.compose.foundation:foundation:@COMPOSE@")
        }
    }
}
