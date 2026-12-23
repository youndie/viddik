plugins {
    kotlin("multiplatform") version "@KOTLIN@" apply false
    kotlin("plugin.compose") version "@KOTLIN@" apply false
    id("org.jetbrains.compose") version "@COMPOSE@" apply false
    id("com.google.devtools.ksp") version "@KSP@" apply false
    id("io.github.youndie.viddik") version "@VIDDIK@" apply false
}
