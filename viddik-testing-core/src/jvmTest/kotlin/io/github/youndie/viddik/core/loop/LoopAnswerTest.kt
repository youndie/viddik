package io.github.youndie.viddik.core.loop

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LoopAnswerTest {
    private val picture =
        LoopAnswer.Picture(
            png = "C:\\out\\A.png",
            sha256 = "abc",
            width = 100,
            height = 50,
            sources = "0123456789abcdef",
            changedSources = listOf("src/A.kt"),
            changed = true,
            design =
                LoopAnswer.Design(
                    status = "mismatch",
                    reference = "design/A.png",
                    mismatchPercent = 12.345,
                    tolerancePercent = 5.0,
                    referenceWidth = 100,
                    referenceHeight = 50,
                    diff = "design/A_DIFF.png",
                    crop = null,
                ),
        )

    @Test
    fun `a rendered answer names the picture, its sources and the distance to the design`() {
        val answer = LoopAnswer(LoopAnswer.Status.RENDERED, "Demo - A", picture = picture, totalMillis = 800)

        val text = answer.text()
        assertTrue(text.startsWith("rendered  Demo - A  100x50\n"), text)
        assertTrue("0123456789abcdef, new since the last picture: src/A.kt" in text, text)
        assertTrue("12.35% of the pixels differ from design/A.png (mismatch, tolerance 5.0%)" in text, text)

        val json = answer.json()
        assertTrue("\"png\": \"C:\\\\out\\\\A.png\"" in json, json)
        assertTrue("\"mismatchPercent\": 12.35" in json, json)
        assertTrue("\"crop\": null" in json, json)
        assertTrue("\"changedSources\": [\"src/A.kt\"]" in json, json)
    }

    @Test
    fun `an answer without a picture names none`() {
        val answer = LoopAnswer(LoopAnswer.Status.COMPILE_ERROR, messages = listOf("e: A.kt:1:1 \"x\"\tbad"))

        assertFalse("png" in answer.json() + answer.text())
        assertTrue("\"messages\": [\"e: A.kt:1:1 \\\"x\\\"\\tbad\"]" in answer.json(), answer.json())
        assertEquals("compile-error\n  e: A.kt:1:1 \"x\"\tbad\n", answer.text())
    }

    @Test
    fun `only a picture is a success`() {
        assertEquals(
            listOf(LoopAnswer.Status.RENDERED),
            LoopAnswer.Status.entries.filter { it.exitCode == 0 },
        )
    }
}
