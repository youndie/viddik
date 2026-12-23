package io.github.youndie.viddik.core.loop

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

private const val LONG_AGO = 1_600_000_000_000L

class SourceSnapshotTest {
    @TempDir
    lateinit var root: File

    @Test
    fun `every kind of input is read and build output is not`() {
        val read =
            listOf(
                "app/src/commonMain/kotlin/A.kt",
                "app/src/commonMain/composeResources/values/strings.xml",
                "app/src/commonMain/composeResources/font/F.ttf",
                "lib/sources/B.kt",
                "app/build.gradle.kts",
                "gradle/libs.versions.toml",
                "gradle.properties",
            )
        val notRead =
            listOf(
                "app/build/generated/C.kt",
                "app/build/tmp/x.properties",
                ".gradle/y.properties",
                "app/node_modules/src/z.kt",
                "README.md",
                "app/src/desktopTest/snapshots/Golden.png",
            )
        (read + notRead).forEach { write(it, "one") }

        read.forEach { path ->
            val before = snapshot()
            write(path, "two")
            assertEquals(listOf(path), snapshot().changedSince(before), path)
        }
        notRead.forEach { path ->
            val before = snapshot()
            write(path, "two")
            assertTrue(snapshot().untouchedSince(before), path)
        }
    }

    @Test
    fun `a file that appears and one that goes are changes`() {
        write("src/A.kt", "a")
        val before = snapshot()
        write("src/B.kt", "b")
        File(root, "src/A.kt").delete()

        assertEquals(listOf("src/A.kt", "src/B.kt"), snapshot().changedSince(before))
        assertFalse(snapshot().untouchedSince(before))
    }

    @Test
    fun `the fingerprint follows the content and nothing else`() {
        write("src/A.kt", "a")
        val one = snapshot().fingerprint
        File(root, "src/A.kt").setLastModified(LONG_AGO)
        assertEquals(one, snapshot().fingerprint)
        write("src/A.kt", "b")
        assertNotEquals(one, snapshot().fingerprint)
    }

    @Test
    fun `the same bytes written again are a touch and not a change`() {
        write("src/A.kt", "a")
        File(root, "src/A.kt").setLastModified(LONG_AGO)
        val before = snapshot()
        write("src/A.kt", "a")

        assertEquals(emptyList<String>(), snapshot().changedSince(before))
        assertFalse(snapshot().untouchedSince(before), "a build in between may have read something else")
    }

    @Test
    fun `an edit that keeps size and timestamp is one Gradle cannot see`() {
        write("src/A.kt", "a")
        File(root, "src/A.kt").setLastModified(LONG_AGO)
        val before = snapshot()
        write("src/A.kt", "b")
        assertEquals(emptySet<String>(), snapshot().invisibleSince(before), "its timestamp moved")

        File(root, "src/A.kt").setLastModified(LONG_AGO)
        assertEquals(setOf("src/A.kt"), snapshot().invisibleSince(before))
    }

    @Test
    fun `a source directory outside every root is read whole`() {
        val outside = File(root, "elsewhere").apply { mkdirs() }
        val project = File(root, "project").apply { mkdirs() }
        File(outside, "strings.xml").writeText("a")

        fun read() = SourceSnapshot.of(project, listOf(project), sourceDirs = listOf(outside))
        val before = read()
        File(outside, "strings.xml").writeText("b")
        assertEquals(listOf("../elsewhere/strings.xml"), read().changedSince(before))
    }

    private fun write(
        path: String,
        text: String,
    ) = File(root, path).apply { parentFile.mkdirs() }.writeText(text)

    private fun snapshot() =
        SourceSnapshot.of(root, listOf(root), excluded = listOf(File(root, "app/src/desktopTest/snapshots")))
}
