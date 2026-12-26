package io.github.youndie.viddik.core.loop

import io.github.youndie.viddik.annotations.ViddikComponent
import io.github.youndie.viddik.core.DesignParityResult
import io.github.youndie.viddik.core.DesignParityStatus
import io.github.youndie.viddik.core.DiffCrop
import io.github.youndie.viddik.core.GeneratedRegistry
import io.github.youndie.viddik.core.ImageDiffer
import io.github.youndie.viddik.core.ViddikEngine
import io.github.youndie.viddik.core.captureComposable
import io.github.youndie.viddik.core.preview.PreviewScanner
import io.github.youndie.viddik.core.preview.drawingPreview
import io.github.youndie.viddik.core.writePng
import java.awt.image.BufferedImage
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.imageio.ImageIO
import kotlin.concurrent.thread

/** What a [LoopSession] draws with. */
internal interface LoopDrawing {
    fun names(): List<String>

    /** Draws the fixture [query] means, or throws [NoPicture]. */
    fun draw(query: String): Drawn

    /**
     * Takes away every picture an earlier answer left, of any fixture: the edit since may have changed
     * them all. Called before anything else is done for a request, so that whatever goes wrong after it
     * leaves no picture behind — and refuses to go on if one cannot be taken away.
     */
    fun forget()

    /** Nothing was drawn, and [messages] say why. */
    class NoPicture(
        val status: LoopAnswer.Status,
        val fixture: String?,
        val messages: List<String>,
    ) : Exception(messages.firstOrNull())

    class Drawn(
        val fixture: String,
        val png: File,
        val width: Int,
        val height: Int,
        val design: LoopAnswer.Design?,
    )
}

/** Draws a fixture out of the classes that are on disk now, the way `viddikRecord` draws it. */
internal class LoopRenderer(
    private val hot: List<File>,
    private val outDir: File,
    private val designDir: File? = null,
    /** The module's own compiled classes, which is where its plain `@Preview`s are looked for. */
    private val previewClasses: List<File> = emptyList(),
    /** Those of its tests, where a fixture may be that no registry has. */
    private val testClasses: List<File> = emptyList(),
    private val timeoutSeconds: Long = RENDER_TIMEOUT_SECONDS,
    private val capture: (ViddikComponent) -> BufferedImage = ::captureFixture,
) : LoopDrawing {
    /** Set by a render that never ended. Its thread cannot be stopped, so this process is spent. */
    @Volatile
    var stuck: Boolean = false
        private set

    override fun names(): List<String> =
        generation().use { generation ->
            val fixtures = components(generation)
            (fixtures + previews(generation, fixtures)).map(::nameOf).ifEmpty {
                throw nothing(unregistered(fixtures))
            }
        }

    override fun draw(query: String): LoopDrawing.Drawn =
        generation().use { generation ->
            val fixtures = components(generation)
            val component = pick(fixtures, query) { previews(generation, fixtures) }
            val isFixture = fixtures.any { it === component }
            val image =
                try {
                    if (isFixture) captureInTime(component) else drawingPreview(component, ::captureInTime)
                } catch (never: TimeoutException) {
                    stuck = true
                    throw LoopDrawing.NoPicture(
                        LoopAnswer.Status.RENDER_ERROR,
                        nameOf(component),
                        listOf(
                            "Not drawn after $timeoutSeconds s. A fixture that is never idle — a spinner looping on " +
                                "frames — needs `captureAtMillis` to say which moment of it to draw.",
                        ),
                    )
                } catch (failure: Throwable) {
                    throw LoopDrawing.NoPicture(
                        LoopAnswer.Status.RENDER_ERROR,
                        nameOf(component),
                        describe(failure, generation),
                    )
                }
            val png = File(outDir, ViddikEngine.fileNameFor(component))
            writePng(image, png)
            LoopDrawing.Drawn(nameOf(component), png, image.width, image.height, designOf(component, image))
        }

    override fun forget() {
        outDir.walkBottomUp().filter { it.isFile }.forEach { file ->
            check(file.delete() || !file.exists()) { "$file is an old picture and cannot be deleted: is it open?" }
        }
    }

    /** On a thread of its own, because content that never settles never returns either. */
    private fun captureInTime(component: ViddikComponent): BufferedImage {
        val result = CompletableFuture<BufferedImage>()
        thread(name = "viddik-loop-render", isDaemon = true) {
            try {
                result.complete(capture(component))
            } catch (failure: Throwable) {
                result.completeExceptionally(failure)
            }
        }
        return try {
            result.get(timeoutSeconds, TimeUnit.SECONDS)
        } catch (failure: ExecutionException) {
            throw failure.cause ?: failure
        }
    }

    private fun generation() = Generation(hot, LoopRenderer::class.java.classLoader)

    private fun components(generation: Generation): List<ViddikComponent> =
        try {
            GeneratedRegistry.components(generation).orEmpty()
        } catch (failure: InvocationTargetException) {
            // A @PreviewParameter provider runs here, and it is the module's code.
            throw LoopDrawing.NoPicture(
                LoopAnswer.Status.RENDER_ERROR,
                null,
                describe(failure.targetException, generation),
            )
        }

    private fun previews(
        generation: Generation,
        fixtures: List<ViddikComponent>,
    ) = PreviewScanner(previewClasses, generation).scan(fixtures)

    /**
     * The exact name wins; otherwise what `--component` accepts, as long as it means one fixture.
     *
     * Previews are only looked at when no fixture answers to [query]. A name that meant one fixture goes
     * on meaning it, however many previews the module has with that word in them.
     */
    private fun pick(
        fixtures: List<ViddikComponent>,
        query: String,
        previews: () -> List<ViddikComponent>,
    ): ViddikComponent {
        fixtures.firstOrNull { nameOf(it) == query }?.let { return it }
        val pattern = ViddikEngine.globToRegex(query)

        fun List<ViddikComponent>.matching() = filter { pattern.containsMatchIn(nameOf(it)) }
        var components = fixtures
        var matching = fixtures.matching()
        if (matching.size != 1) {
            val found = previews()
            found.firstOrNull { nameOf(it) == query }?.let { return it }
            components = fixtures + found
            if (matching.isEmpty()) matching = found.matching()
        }
        matching.singleOrNull()?.let { return it }
        val unregistered = unregistered(fixtures)
        if (components.isEmpty()) throw nothing(unregistered)
        val (sentence, names) =
            if (matching.isEmpty()) {
                "No fixture matches \"$query\". This module has:" to components
            } else {
                "\"$query\" matches ${matching.size} fixtures, and one picture is one fixture:" to matching
            }
        val shown = names.take(NAMES_SHOWN).map { "  ${nameOf(it)}" }
        val rest = if (names.size > NAMES_SHOWN) listOf("  … ${names.size - NAMES_SHOWN} more") else emptyList()
        throw LoopDrawing.NoPicture(LoopAnswer.Status.NO_FIXTURE, null, listOf(sentence) + shown + rest + unregistered)
    }

    private fun nothing(unregistered: List<String>) =
        LoopDrawing.NoPicture(
            LoopAnswer.Status.NO_FIXTURE,
            null,
            unregistered.ifEmpty {
                listOf("This module has nothing to draw yet: no @ViddikScreenshot fixture and no @Preview.")
            },
        )

    /** Why a fixture somebody can see in the sources is not among [fixtures], if there is one. */
    private fun unregistered(fixtures: List<ViddikComponent>): List<String> {
        if (fixtures.isNotEmpty()) return emptyList()
        val found = PreviewScanner.fixturesIn(previewClasses + testClasses)
        return if (found.isEmpty()) emptyList() else listOf(PreviewScanner.withoutRegistry(found))
    }

    private fun designOf(
        component: ViddikComponent,
        image: BufferedImage,
    ): LoopAnswer.Design? {
        val reports = File(outDir, DESIGN_DIR)
        val result = ViddikEngine.compareWithDesign(component, image, designDir, reports)
        if (result.status == DesignParityStatus.MISSING_REFERENCE) return null
        return LoopAnswer.Design(
            status =
                when (result.status) {
                    DesignParityStatus.MATCH -> "match"
                    DesignParityStatus.SIZE_MISMATCH -> LoopAnswer.SIZE
                    else -> "mismatch"
                },
            reference = result.reference.absolutePath,
            mismatchPercent = result.mismatchPercent,
            tolerancePercent = ViddikEngine.designTolerancePercent,
            referenceWidth = result.referenceWidth ?: 0,
            referenceHeight = result.referenceHeight ?: 0,
            diff = result.diff?.absolutePath,
            crop = result.diff?.let { crop(result, image) },
        )
    }

    private fun crop(
        result: DesignParityResult,
        image: BufferedImage,
    ): String? {
        val reference = ImageIO.read(result.reference) ?: return null
        val diff = ImageDiffer.diff(reference, image, ViddikEngine.designChannelTolerance)
        val crop = DiffCrop.render(reference, image, diff) ?: return null
        val file = File(result.actual.parentFile, result.actual.name.replace("_ACTUAL.png", "_CROP.png"))
        writePng(crop, file)
        return file.absolutePath
    }

    /** The failure as the module's author would want to read it: what, and where in their own code. */
    private fun describe(
        failure: Throwable,
        generation: Generation,
    ): List<String> {
        val causes = generateSequence(failure) { it.cause }.take(MAX_CAUSES).toList()
        val frames =
            causes
                .last()
                .stackTrace
                .filter { generation.owns(it.className) }
                .take(FRAMES_SHOWN)
                .map { "  at ${it.className}.${it.methodName} (${it.fileName}:${it.lineNumber})" }
        return causes.asReversed().map { it.toString().lineSequence().first() }.distinct() + frames
    }

    internal companion object {
        const val DESIGN_DIR = "design"
        private const val RENDER_TIMEOUT_SECONDS = 60L
        private const val NAMES_SHOWN = 50
        private const val FRAMES_SHOWN = 5
        private const val MAX_CAUSES = 5

        fun nameOf(component: ViddikComponent): String = "${component.group} - ${component.name}"
    }
}

private fun captureFixture(component: ViddikComponent): BufferedImage =
    captureComposable(
        width = component.width,
        height = component.height,
        fontScale = component.fontScale,
        captureAtMillis = component.captureAtMillis,
        content = component.content,
    )
