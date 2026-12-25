package io.github.youndie.viddik.core.loop

import io.github.youndie.viddik.core.preview.Preview
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.concurrent.CountDownLatch

private const val FIXTURE = "Demo - Simple Text"
private const val GOLDENS = "src/jvmTest/snapshots"

/** Against this module's own registry, which the parent of an empty [Generation] has. */
class LoopRendererTest {
    @TempDir
    lateinit var out: File

    private val renderer by lazy { LoopRenderer(hot = emptyList(), outDir = out, designDir = File(GOLDENS)) }

    /** The golden stands in for the design: the same name in another directory is all a reference is. */
    @Test
    fun `it draws what the golden is and measures it against a reference`() {
        val drawn = renderer.draw(FIXTURE)

        assertEquals(FIXTURE, drawn.fixture)
        assertTrue(drawn.png.isFile)
        val design = drawn.design!!
        assertEquals("match", design.status)
        assertTrue(design.mismatchPercent < 0.05, "${design.mismatchPercent}%")

        renderer.forget()
        assertFalse(drawn.png.exists())
        assertEquals(0, out.walk().count { it.isFile })
    }

    @Test
    fun `a fixture without a reference has no design`() {
        assertEquals(null, LoopRenderer(emptyList(), out, designDir = File(out, "none")).draw(FIXTURE).design)
    }

    @Test
    fun `a name that means several fixtures lists them and one that means none lists all`() {
        val several = assertThrows<LoopDrawing.NoPicture> { renderer.draw("Demo") }
        assertEquals(LoopAnswer.Status.NO_FIXTURE, several.status)
        assertTrue(several.messages.any { it.trim() == FIXTURE }, several.messages.toString())

        val none = assertThrows<LoopDrawing.NoPicture> { renderer.draw("No such thing") }
        assertTrue(none.messages.first().startsWith("No fixture matches"), none.messages.first())
    }

    @Test
    fun `an exact name wins over the fixtures it is a part of`() {
        val names = renderer.names()
        val part = names.first { name -> names.count { name in it } > 1 }
        assertEquals(part, renderer.draw(part).fixture)
    }

    private val withPreviews by lazy {
        val classes =
            File(
                LoopRendererTest::class.java.protectionDomain.codeSource.location
                    .toURI(),
            )
        LoopRenderer(hot = emptyList(), outDir = out, previewClasses = listOf(classes))
    }

    @Test
    fun `a plain preview is drawn by its name and listed with the fixtures`() {
        val name = "PlainPreviews - PrivatePreview"
        assertTrue(withPreviews.names().containsAll(listOf(FIXTURE, name)))
        assertEquals(name, withPreviews.draw(name).fixture)
        assertEquals(name, withPreviews.draw("privatepreview").fixture)
    }

    /** The height a preview is held to does not reach into it: a dialog has the whole window. */
    @Test
    fun `a dialog of a preview without a height has a screen to be in`() {
        val drawn = withPreviews.draw("PlainPreviews - DialogPreview")
        assertTrue(drawn.height in 1..Preview.SCREEN_HEIGHT, "${drawn.width}x${drawn.height}")
    }

    @Test
    fun `a name that means one fixture goes on meaning it`() {
        val names = renderer.names()
        val query = names.first { name -> names.count { name in it } == 1 }
        assertEquals(query, withPreviews.draw(query.uppercase()).fixture)
    }

    /** Not a real render: one left running would share this JVM with the scenes of every other test. */
    @Test
    fun `a render that does not end is an answer and spends the process`() {
        val over = CountDownLatch(1)
        val impatient =
            LoopRenderer(emptyList(), out, timeoutSeconds = 0) {
                over.await()
                error("nobody is waiting for this one")
            }
        assertFalse(impatient.stuck)

        val none = assertThrows<LoopDrawing.NoPicture> { impatient.draw(FIXTURE) }
        over.countDown()

        assertEquals(LoopAnswer.Status.RENDER_ERROR, none.status)
        assertTrue("captureAtMillis" in none.messages.single(), none.messages.toString())
        assertTrue(impatient.stuck)
    }
}
