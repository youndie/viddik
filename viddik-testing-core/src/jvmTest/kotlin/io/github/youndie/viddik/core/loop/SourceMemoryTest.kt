package io.github.youndie.viddik.core.loop

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class SourceMemoryTest {
    @TempDir
    lateinit var root: File

    private val file get() = File(root, "loop/seen")
    private val source get() = File(root, "project/src/A.kt")

    @Test
    fun `other content under a size and a timestamp it knows is hidden`() {
        val memory = SourceMemory(file)
        memory.remember(version("a", LONG_AGO))

        assertEquals(emptyList<String>(), memory.hiddenIn(version("a", LONG_AGO)))
        assertEquals(listOf("src/A.kt"), memory.hiddenIn(version("b", LONG_AGO)))
        assertEquals(emptyList<String>(), memory.hiddenIn(version("b", LONG_AGO + 1_000)), "its timestamp moved")
        assertEquals(emptyList<String>(), memory.hiddenIn(version("bb", LONG_AGO)), "its size changed")
    }

    @Test
    fun `the first content under a timestamp stays the known one`() {
        val memory = SourceMemory(file)
        memory.remember(version("a", LONG_AGO))
        memory.remember(version("b", LONG_AGO))

        assertEquals(listOf("src/A.kt"), memory.hiddenIn(version("b", LONG_AGO)))
        assertEquals(listOf("src/A.kt"), SourceMemory(file).hiddenIn(version("b", LONG_AGO)))
    }

    @Test
    fun `a line its process did not finish costs that line and no other`() {
        SourceMemory(file).remember(version("a", LONG_AGO))
        file.appendText("\n0123")
        SourceMemory(file).remember(version("a", LONG_AGO + 1_000))

        val next = SourceMemory(file)
        assertEquals(listOf("src/A.kt"), next.hiddenIn(version("b", LONG_AGO)))
        assertEquals(listOf("src/A.kt"), next.hiddenIn(version("b", LONG_AGO + 1_000)))
    }

    private fun version(
        text: String,
        stamp: Long,
    ): SourceSnapshot {
        source.apply { parentFile.mkdirs() }.writeText(text)
        source.setLastModified(stamp)
        return SourceSnapshot.of(File(root, "project"), listOf(File(root, "project")))
    }

    private companion object {
        const val LONG_AGO = 1_600_000_000_000L
    }
}
