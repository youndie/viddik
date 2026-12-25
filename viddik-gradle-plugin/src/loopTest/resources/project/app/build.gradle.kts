plugins {
    kotlin("multiplatform")
    kotlin("plugin.compose")
    id("org.jetbrains.compose")
    id("com.google.devtools.ksp")
    id("io.github.youndie.viddik")
}

kotlin {
    jvm("desktop")
    sourceSets {
        commonMain.dependencies {
            implementation(project(":lib"))
            implementation("org.jetbrains.compose.material3:material3:@COMPOSE@")
            implementation("org.jetbrains.compose.components:components-resources:@COMPOSE@")
            implementation("org.jetbrains.compose.ui:ui-tooling-preview:@COMPOSE@")
            // more dependencies
        }
        getByName("desktopTest").dependencies { implementation(compose.desktop.currentOs) }
    }
}

viddik {
    locale = "en-US"
}

// The rest of a build that has more to do than start the loop.
tasks.register("theRest") {
    mustRunAfter("viddikLoop")
    doLast {
        println("daemon ${ProcessHandle.current().pid()}")
        Thread.sleep(10_000)
    }
}

// An edit made while Gradle is building, at a moment a test can choose: `during-build.txt` says how
// many builds to do it in, and what it does is write another number into a source file.
tasks.named("viddikLoopPrepare") {
    val orders = layout.projectDirectory.file("during-build.txt").asFile
    val source = layout.projectDirectory.file("src/commonMain/kotlin/app/Moving.kt").asFile
    doLast {
        val left = orders.takeIf { it.isFile }?.readText()?.trim()?.toInt() ?: 0
        if (left > 0) {
            orders.writeText("${left - 1}")
            source.writeText("package app\n\nval moving = \"moved, $left to go\"\n")
        }
    }
}
