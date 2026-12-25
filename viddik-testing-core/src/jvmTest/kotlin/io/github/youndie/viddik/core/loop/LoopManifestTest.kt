package io.github.youndie.viddik.core.loop

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class LoopManifestTest {
    @TempDir
    lateinit var root: File

    @Test
    fun `only what is under a source directory is the module's own source`() {
        val outside = File(root.parentFile, "elsewhere/generated")
        val manifest =
            LoopManifest(
                listOf(
                    "root\t$root",
                    "source-dir\t${File(root, "app/src/commonMain/kotlin")}",
                    "source-dir\t$outside",
                ),
            )

        assertTrue(manifest.isOwnSource("app/src/commonMain/kotlin/app/Card.kt"))
        assertTrue(manifest.isOwnSource("../elsewhere/generated/Card.kt"))
        assertFalse(manifest.isOwnSource("app/src/commonMain/kotlinx/Card.kt"))
        assertFalse(manifest.isOwnSource("app/build.gradle.kts"))
        assertFalse(manifest.isOwnSource("buildSrc/src/main/kotlin/Plugin.kt"))
        assertFalse(manifest.isOwnSource("gradle/libs.versions.toml"))
    }
}
