package io.github.youndie.viddik.core.preview

import io.github.youndie.viddik.annotations.AUTO_HEIGHT
import io.github.youndie.viddik.annotations.ViddikComponent
import io.github.youndie.viddik.core.ViddikEngine
import io.github.youndie.viddik.core.captureComposable
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.awt.image.BufferedImage
import java.io.File

private const val PACKAGE = "io.github.youndie.viddik.core.preview"
private const val RED = 0xFFFF0000.toInt()
private const val GREEN = 0xFF00FF00.toInt()
private const val BLUE = 0xFF0000FF.toInt()
private const val YELLOW = 0xFFFFFF00.toInt()
private const val BLACK = 0xFF000000.toInt()
private const val WHITE = 0xFFFFFFFF.toInt()
private const val MAGENTA = 0xFFFF00FF.toInt()

/** Against `PlainPreviews.kt`, compiled into this module's own test classes. */
class PreviewScannerTest {
    private val classes =
        File(
            PreviewScannerTest::class.java.protectionDomain.codeSource.location
                .toURI(),
        )
    private val scanner = PreviewScanner(listOf(classes), PreviewScannerTest::class.java.classLoader)
    private val everything = scanner.scan()
    private val previews =
        everything.filter { it.group.endsWith("PlainPreviews") || it.group == "InAClass" }

    private fun preview(
        name: String,
        group: String = "PlainPreviews",
    ): ViddikComponent =
        previews.singleOrNull { it.name == name && it.group == group }
            ?: error("no $group - $name in ${previews.map { "${it.group} - ${it.name}" }}")

    private fun ViddikComponent.drawn(): BufferedImage =
        captureComposable(width = width, height = height, fontScale = fontScale, content = content)

    private fun colorOf(
        name: String,
        group: String = "PlainPreviews",
    ) = preview(name, group).drawn().getRGB(10, 10)

    @Test
    fun `a private preview is drawn and a function without the annotation is not one`() {
        assertEquals(RED, colorOf("PrivatePreview"))
        assertTrue(previews.none { "NotAPreview" in it.name || "Swatch" in it.name })
    }

    @Test
    fun `parameters with default values keep them`() = assertEquals(GREEN, colorOf("DefaultsPreview"))

    @Test
    fun `uiMode is the system theme`() {
        assertEquals(YELLOW, colorOf("ThemedPreview - Light"))
        assertEquals(BLACK, colorOf("ThemedPreview - Dark"))
    }

    @Test
    fun `a multipreview of the module is as many previews as it carries`() {
        assertEquals(60 to 30, preview("SizedPreview - Small").let { it.width to it.height })
        assertEquals(90 to 45, preview("SizedPreview - #1").let { it.width to it.height })
        assertEquals(RED, colorOf("SizedPreview - Small"))
    }

    @Test
    fun `the size of a device spec is taken`() =
        assertEquals(411 to 891, preview("DevicePreview").let { it.width to it.height })

    @Test
    fun `what fills everything gets a screen and what does not gets its own height`() {
        assertEquals(AUTO_HEIGHT, preview("WholeScreenPreview").height)
        assertEquals(Preview.SCREEN_HEIGHT, preview("WholeScreenPreview").drawn().height)
        assertEquals(20, preview("PrivatePreview").drawn().height)
    }

    @Test
    fun `showBackground puts white behind`() {
        val image = preview("BackgroundPreview").drawn()
        assertEquals(WHITE, image.getRGB(5, 5))
        assertEquals(RED, image.getRGB(30, 30))
    }

    @Test
    fun `components see the inspection mode`() = assertEquals(GREEN, colorOf("InspectedPreview"))

    @Test
    fun `a parameter provider gives a preview per value up to its limit`() {
        assertEquals(RED, colorOf("NamedPreview - red #0"))
        assertEquals(BLUE, colorOf("NamedPreview - blue #1"))
        val colors = previews.filter { it.name.startsWith("ParameterPreview") }
        assertEquals(2, colors.size)
        assertEquals(listOf(RED, GREEN), colors.map { it.drawn().getRGB(10, 10) })
    }

    @Test
    fun `a provider that throws costs its own preview and says why`() {
        val failure = assertThrows<IllegalStateException> { preview("BrokenProviderPreview").drawn() }
        assertTrue(generateSequence<Throwable>(failure) { it.cause }.any { it.message == "no values today" })
    }

    @Test
    fun `a wrapper is around it`() {
        val image = preview("WrappedPreview").drawn()
        assertEquals(BLUE, image.getRGB(5, 5))
        assertEquals(RED, image.getRGB(20, 20))
    }

    @Test
    fun `a member of a class is drawn on an instance of it`() =
        assertEquals(MAGENTA, colorOf("MemberPreview", "InAClass"))

    @Test
    fun `a name has nothing in it that another process would name differently`() {
        val name = previews.single { it.name.startsWith("StatePreview") }.name
        assertFalse(Regex("@[0-9a-f]+|0x").containsMatchIn(name), name)
        assertTrue("title=one" in name && name.endsWith("#0"), name)
    }

    @Test
    fun `no two have one golden`() {
        val goldens = everything.map { ViddikEngine.fileNameFor(it).lowercase() }
        assertEquals(goldens.distinct(), goldens)
        assertEquals(2, previews.count { it.name.startsWith("CyrillicPreview") })
    }

    @Test
    fun `none has the golden of a fixture`() {
        val fixture = preview("PrivatePreview").copy(content = {})
        val beside = scanner.scan(listOf(fixture))
        assertEquals(everything.size, beside.size)
        assertTrue(beside.none { ViddikEngine.fileNameFor(it) == ViddikEngine.fileNameFor(fixture) })
    }

    @Test
    fun `a function that is a fixture already is not a preview as well`() =
        assertTrue(everything.none { "PreviewDrivenButton" in it.name || "MultiPreviewButton" in it.name })

    @Test
    fun `a fixture is found by its annotation, a preview is not one`() {
        val fixtures = PreviewScanner.fixturesIn(listOf(classes))
        assertTrue(fixtures.any { it.endsWith(".PreviewDrivenButton") }, "$fixtures")
        assertTrue(fixtures.none { "PlainPreviews" in it }, "$fixtures")
    }

    @Test
    fun `two of one name are told apart by their packages`() {
        assertEquals(RED, colorOf("TwicePreview", "$PACKAGE.PlainPreviews"))
        assertEquals(BLUE, colorOf("TwicePreview", "$PACKAGE.other.PlainPreviews"))
    }
}
