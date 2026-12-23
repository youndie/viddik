package io.github.youndie.viddik.core.loop

import io.github.youndie.viddik.core.loop.LoopAnswer.Status
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * The one failure the loop must not have — an old picture passed for the new one — with the build and
 * the renderer played by two small fakes, so that an edit can be made at exactly the wrong moment.
 *
 * The fake build "compiles" the source by copying it, and refuses one that says `broken`; the fake
 * renderer "draws" what was compiled. So a picture holding anything but the source is an old one.
 */
class LoopSessionTest {
    @TempDir
    lateinit var root: File

    private val source get() = File(root, "src/A.kt")
    private val compiled get() = File(root, "build/compiled")
    private val png get() = File(root, "build/out/A.png")

    /** Runs at the end of each build, which is when an edit is too late for it. */
    private var afterBuild: (build: Int) -> Unit = {}
    private var builds = 0
    private var obsolete: LoopSession.Obsolete? = null
    private var renderFails = false

    private val session by lazy {
        LoopSession(
            build = {
                builds++
                val text = source.readText()
                val outcome =
                    if ("broken" in text) {
                        LoopBuild.Failed(compile = true, messages = listOf("e: A.kt:1:1 broken"))
                    } else {
                        compiled.apply { parentFile.mkdirs() }.writeText(text)
                        LoopBuild.Built
                    }
                afterBuild(builds)
                outcome
            },
            renderer = Copying(),
            sources = { SourceSnapshot.of(root, listOf(root)) },
            obsolete = { obsolete },
        )
    }

    private inner class Copying : LoopDrawing {
        override fun names() = listOf("Demo - A")

        override fun draw(query: String): LoopDrawing.Drawn {
            if (renderFails) throw LoopDrawing.NoPicture(Status.RENDER_ERROR, "Demo - A", listOf("it threw"))
            png.parentFile.mkdirs()
            compiled.copyTo(png, overwrite = true)
            return LoopDrawing.Drawn("Demo - A", png, 1, 1, design = null)
        }

        override fun forget() {
            png.delete()
        }
    }

    @BeforeEach
    fun firstVersion() = edit("one")

    @Test
    fun `an edit is drawn and named`() {
        val first = show()
        assertEquals(Status.RENDERED, first.status)
        assertNull(first.picture!!.changed)
        edit("two")

        val second = show()

        assertEquals("two", png.readText())
        assertEquals(listOf("src/A.kt"), second.picture!!.changedSources)
        assertEquals(true, second.picture.changed)
        assertNotEquals(first.picture.sources, second.picture.sources)
        assertEquals(false, show().picture!!.changed)
    }

    @Test
    fun `an edit made during the build is built again and drawn`() {
        afterBuild = { if (it == 1) edit("two") }

        assertEquals(Status.RENDERED, show().status)

        assertEquals("two", png.readText())
        assertEquals(2, builds)
    }

    @Test
    fun `sources that never hold still are stale and leave no picture`() {
        afterBuild = { edit("version $it") }

        val answer = show()

        assertEquals(Status.STALE, answer.status)
        assertFalse(png.exists())
        assertTrue(answer.messages.any { "src/A.kt" in it }, answer.messages.toString())
    }

    @Test
    fun `a compile error takes the old picture away and the next edit is drawn`() {
        show()
        edit("broken")

        val failed = show()
        assertEquals(Status.COMPILE_ERROR, failed.status)
        assertFalse(png.exists(), "the picture of before the error")
        assertNull(failed.picture)

        edit("two")
        assertEquals(Status.RENDERED, show().status)
        assertEquals("two", png.readText())
    }

    @Test
    fun `an error that was mended during the build is not reported`() {
        edit("broken")
        afterBuild = { if (it == 1) edit("two") }

        assertEquals(Status.RENDERED, show().status)
        assertEquals("two", png.readText())
    }

    @Test
    fun `a render that throws takes the old picture away`() {
        show()
        renderFails = true
        edit("two")

        assertEquals(Status.RENDER_ERROR, show().status)
        assertFalse(png.exists())
    }

    @Test
    fun `an edit Gradle cannot see is refused until it can`() {
        show()
        val stamp = source.lastModified()
        source.writeText("two")
        source.setLastModified(stamp)

        assertEquals(Status.STALE, show().status)
        assertEquals(Status.STALE, show().status, "asking again does not make Gradle see it")
        assertFalse(png.exists())

        source.setLastModified(stamp + 1_000)
        assertEquals(Status.RENDERED, show().status)
        assertEquals("two", png.readText())
    }

    @Test
    fun `a process that is no longer the right one draws nothing`() {
        show()
        obsolete = LoopSession.Obsolete("another classpath", restart = true)
        assertThrows<LoopSession.Restart> { show() }
        assertFalse(png.exists())

        obsolete = LoopSession.Obsolete("another Gradle", restart = false)
        val answer = show()
        assertEquals(Status.STOPPED, answer.status)
        assertFalse(png.exists())
    }

    private fun show() = session.show("Demo - A")

    /** With a timestamp of its own, however fast the edits follow each other. */
    private fun edit(text: String) {
        source.apply { parentFile.mkdirs() }.writeText(text)
        source.setLastModified(nextStamp)
        nextStamp += 1_000
    }

    private var nextStamp = 1_600_000_000_000L
}
