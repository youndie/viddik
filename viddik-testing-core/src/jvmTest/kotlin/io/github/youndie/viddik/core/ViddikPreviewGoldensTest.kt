package io.github.youndie.viddik.core

import io.github.youndie.viddik.annotations.ViddikComponent
import io.github.youndie.viddik.core.preview.Preview
import io.github.youndie.viddik.core.preview.PreviewScanner
import io.github.youndie.viddik.core.preview.drawingPreview
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File
import javax.imageio.ImageIO

private const val PREVIEW = "PlainPreviews - PrivatePreview"
private const val FIXTURE = "Demo - Preview driven"

/** `viddik { previewGoldens = true }` from the engine's side, over the previews of `PlainPreviews.kt`. */
class ViddikPreviewGoldensTest {
    private val classes =
        File(
            ViddikPreviewGoldensTest::class.java.protectionDomain.codeSource.location
                .toURI(),
        )
    private val before = PROPERTIES.associateWith(System::getProperty)

    @BeforeEach
    fun set() {
        PROPERTIES.forEach(System::clearProperty)
        System.setProperty(CLASSES, classes.path)
    }

    @AfterEach
    fun restore() =
        before.forEach { (name, value) ->
            if (value == null) System.clearProperty(name) else System.setProperty(name, value)
        }

    private fun names(
        shard: Int = 0,
        shards: Int = 1,
    ) = ViddikEngine.moduleTests(shard, shards).map { it.displayName }

    private fun preview(name: String): ViddikComponent =
        PreviewScanner(listOf(classes), javaClass.classLoader).scan().single { "${it.group} - ${it.name}" == name }

    @Test
    fun `the module's previews are tests beside its fixtures`() {
        val names = names()
        assertTrue(PREVIEW in names && FIXTURE in names, "$names")
        assertEquals(names.distinct(), names)
    }

    @Test
    fun `shards share the previews out`() {
        val split = (names(0, 2) + names(1, 2)).filterNot { it == VERIFY_SUMMARY_TEST_NAME }
        assertEquals(names().filterNot { it == VERIFY_SUMMARY_TEST_NAME }.sorted(), split.sorted())
    }

    @Test
    fun `an excluded preview is left out and a fixture is not`() {
        System.setProperty(EXCLUDE, "privatepreview|Themed*Dark|$FIXTURE")
        val names = names()
        assertFalse(PREVIEW in names || "PlainPreviews - ThemedPreview - Dark" in names)
        assertTrue("PlainPreviews - ThemedPreview - Light" in names && FIXTURE in names)
    }

    @Test
    fun `a filter reaches a preview`() {
        System.setProperty("viddik.filter", PREVIEW)
        assertEquals(listOf(PREVIEW, VERIFY_SUMMARY_TEST_NAME), names())
    }

    @Test
    fun `a preview is held to its golden`(
        @TempDir dir: File,
    ) {
        // The second one fills its window, which is the case that needs a height.
        val previews = listOf(PREVIEW, "PlainPreviews - DialogPreview").map(::preview)
        System.setProperty("viddik.snapshotsDir", dir.path)
        System.setProperty("viddik.reportsDir", File(dir, "reports").path)

        previews.forEach { preview -> drawingPreview(preview) { ViddikEngine.verify(it, record = true) } }
        assertEquals(Preview.SCREEN_HEIGHT, ImageIO.read(File(dir, "PlainPreviews_DialogPreview.png")).height)

        fun verified() =
            ViddikEngine
                .dynamicTests(fixtures = emptyList(), previews = previews, shard = 0, shards = 1)
                .filterNot { it.displayName == VERIFY_SUMMARY_TEST_NAME }
                .associate { it.displayName to runCatching { it.executable.execute() }.isSuccess }
        // Recording is what the environment variable makes of every one of these.
        if (System.getenv("VIDDIK_RECORD_MODE") == "true") return
        assertEquals(previews.associate { "${it.group} - ${it.name}" to true }, verified())

        File(dir, "PlainPreviews_DialogPreview.png")
            .copyTo(File(dir, "PlainPreviews_PrivatePreview.png"), overwrite = true)
        assertEquals(mapOf(PREVIEW to false, "PlainPreviews - DialogPreview" to true), verified())
    }

    @Test
    fun `nothing to draw is a failure`() {
        val failure =
            assertThrows<IllegalStateException> { ViddikEngine.requireSomething(emptyList(), listOf(classes)) }
        assertTrue("found nothing to draw" in failure.message.orEmpty())
    }

    /** The case of a module without KSP: nothing draws its fixtures, so nothing may be green about them. */
    @Test
    fun `fixtures without a registry are a failure that names them`(
        @TempDir empty: File,
    ) {
        val failure = assertThrows<IllegalStateException> { ViddikEngine.requireNoFixtures(listOf(empty, classes)) }
        val message = failure.message.orEmpty()
        assertTrue("Viddik" in message && "more, and no registry" in message, message)
        assertTrue("com.google.devtools.ksp" in message && "showroomTargets" in message, message)

        ViddikEngine.requireNoFixtures(listOf(empty, File(empty, "none")))
    }

    private companion object {
        const val CLASSES = "viddik.previewClasses"
        const val EXCLUDE = "viddik.previewExclude"
        val PROPERTIES =
            listOf(CLASSES, EXCLUDE, "viddik.filter", "viddik.snapshotsDir", "viddik.reportsDir", "viddik.sceneReuse")
    }
}
