package io.github.youndie.viddik.core

import io.github.youndie.viddik.annotations.ViddikComponent
import io.github.youndie.viddik.core.preview.PreviewScanner
import io.github.youndie.viddik.core.preview.drawingPreview
import org.junit.jupiter.api.DynamicTest
import java.awt.image.BufferedImage
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.imageio.ImageIO

private const val RECORD_MODE_ENV = "VIDDIK_RECORD_MODE"
private const val FORCE_RECORD_PROPERTY = "viddik.forceRecord"
private const val FILTER_PROPERTY = "viddik.filter"
private const val PREVIEW_CLASSES_PROPERTY = "viddik.previewClasses"
private const val TEST_CLASSES_PROPERTY = "viddik.testClasses"
private const val PREVIEW_EXCLUDE_PROPERTY = "viddik.previewExclude"
private const val PREVIEW_EXCLUDE_SEPARATOR = '|'
private const val SNAPSHOTS_DIR_PROPERTY = "viddik.snapshotsDir"
private const val REPORTS_DIR_PROPERTY = "viddik.reportsDir"
private const val TOLERANCE_PERCENT_PROPERTY = "viddik.tolerancePercent"
private const val CHANNEL_TOLERANCE_PROPERTY = "viddik.channelTolerance"
private const val MIN_MISMATCHED_PIXELS_PROPERTY = "viddik.minMismatchedPixels"
private const val FLOOR_CHANNEL_DELTA_PROPERTY = "viddik.floorChannelDelta"
private const val PRONOUNCED_PIXEL_BUDGET_PROPERTY = "viddik.pronouncedPixelBudget"
private const val DEFAULT_SNAPSHOTS_DIR = "src/desktopTest/snapshots"
private const val DEFAULT_REPORTS_DIR = "build/reports/screenshots"

/** What a failed verification writes beside each other in the reports directory; see [ViddikEngine.verify]. */
private const val DIFF_SUFFIX = "_DIFF.png"
private const val ACTUAL_SUFFIX = "_ACTUAL.png"
private const val EXPECTED_SUFFIX = "_EXPECTED.png"
private const val CROP_SUFFIX = "_CROP.png"
private val REPORT_SUFFIXES = listOf(DIFF_SUFFIX, ACTUAL_SUFFIX, EXPECTED_SUFFIX, CROP_SUFFIX)

/** How every Git LFS pointer file begins; see [ViddikEngine.verify]. */
private const val LFS_POINTER_HEADER = "version https://git-lfs.github.com/spec/"

/** The run-level entry a recording run appends to its fixtures; see [ViddikEngine.recordTests]. */
internal const val RECORD_SUMMARY_TEST_NAME: String = "Record summary"

/** The run-level entry that ends a reused scene; see [ViddikEngine.dynamicTests]. */
internal const val CAPTURE_SESSION_TEST_NAME: String = "Capture session"

/**
 * What a recording run did with each fixture it rendered, so the run can say it once at the end
 * rather than a line per fixture.
 *
 * Keyed by display name and never cleared, rather than a pair of counters reset per run: this is a
 * singleton — the generated `@TestFactory` reaches [ViddikEngine.verify] through its defaults and has
 * nowhere to thread a per-run object through — and viddik's own suite calls
 * [ViddikEngine.dynamicTests] from other test classes in the same JVM. Counters would be reset or
 * inflated by those; per-fixture outcomes are simply overwritten by the run that produced them, and
 * [summary] only reads the fixtures it is asked about.
 */
internal object RecordTally {
    private const val NAMES_SHOWN = 10

    /** Display name to "was written", as opposed to kept. */
    private val outcomes = ConcurrentHashMap<String, Boolean>()

    fun wrote(displayName: String) {
        outcomes[displayName] = true
    }

    fun keptOne(displayName: String) {
        outcomes[displayName] = false
    }

    fun summary(displayNames: List<String>): String {
        val written = displayNames.filter { outcomes[it] == true }
        val kept = displayNames.count { outcomes[it] == false }
        // Neither written nor kept: the fixture threw before there was a picture to compare. Counted here
        // because leaving it out made a run in which everything failed say that all 0 goldens pass.
        val failed = displayNames.filter { outcomes[it] == null }
        if (failed.isNotEmpty()) {
            return "viddik record: ${failed.size} fixture(s) failed and were not recorded: ${listed(failed)}. " +
                "Wrote ${written.size} golden(s), kept $kept the verification already accepts." +
                if (written.isEmpty()) "" else " Written: ${listed(written)}"
        }
        if (written.isEmpty()) {
            return "viddik record: nothing to write — all $kept golden(s) already pass the " +
                "verification. --force (or -D$FORCE_RECORD_PROPERTY=true) rewrites them anyway."
        }
        return "viddik record: wrote ${written.size} golden(s), kept $kept the verification " +
            "already accepts. Written: ${listed(written)}"
    }

    private fun listed(names: List<String>): String {
        val rest = if (names.size > NAMES_SHOWN) ", +${names.size - NAMES_SHOWN} more" else ""
        return names.take(NAMES_SHOWN).joinToString() + rest
    }
}

public object ViddikEngine {
    private val recordMode: Boolean
        get() = System.getenv(RECORD_MODE_ENV)?.toBooleanStrictOrNull() == true

    private val forceRecordMode: Boolean
        get() = System.getProperty(FORCE_RECORD_PROPERTY)?.toBooleanStrictOrNull() == true

    private val designParityMode: Boolean
        get() = System.getProperty(DESIGN_PARITY_PROPERTY)?.toBooleanStrictOrNull() == true

    private val defaultSnapshotsDir: File
        get() = File(System.getProperty(SNAPSHOTS_DIR_PROPERTY) ?: DEFAULT_SNAPSHOTS_DIR)

    private val defaultReportsDir: File
        get() = File(System.getProperty(REPORTS_DIR_PROPERTY) ?: DEFAULT_REPORTS_DIR)

    /**
     * Renders the fixture and compares it against its golden — or, under `VIDDIK_RECORD_MODE`, writes
     * that golden ([record], [recordGolden]).
     *
     * [record] and [force] are parameters and not only the environment variable and the
     * `viddik.forceRecord` property they default to, so that the two modes are reachable from a test
     * without setting an environment variable for the JVM that is running it.
     */
    public fun verify(
        component: ViddikComponent,
        snapshotsDir: File = defaultSnapshotsDir,
        reportsDir: File = defaultReportsDir,
        // A fixture that states its own budget wins over the run's, which is the entire point of
        // stating it: the global number is what the suite as a whole can hold, and a fixture only names
        // its own when it provably can't hold that. An explicit argument here still beats both.
        tolerancePercent: Double =
            component.tolerancePercent
                ?: System.getProperty(TOLERANCE_PERCENT_PROPERTY)?.toDoubleOrNull()
                ?: DEFAULT_TOLERANCE_PERCENT,
        channelTolerance: Int =
            System.getProperty(CHANNEL_TOLERANCE_PROPERTY)?.toIntOrNull() ?: DEFAULT_CHANNEL_TOLERANCE,
        minMismatchedPixels: Int =
            System.getProperty(MIN_MISMATCHED_PIXELS_PROPERTY)?.toIntOrNull() ?: DEFAULT_MIN_MISMATCHED_PIXELS,
        floorChannelDelta: Int =
            System.getProperty(FLOOR_CHANNEL_DELTA_PROPERTY)?.toIntOrNull() ?: DEFAULT_FLOOR_CHANNEL_DELTA,
        // A fixture that states its own tolerance does so for residue that is not faint — text under a
        // RenderEffect — so the run's budget of pronounced pixels, meant for everything else, does not
        // apply to it: the number it states is the whole of its allowance.
        pronouncedPixelBudget: Int =
            if (component.tolerancePercent != null) {
                UNLIMITED_PRONOUNCED_PIXELS
            } else {
                System.getProperty(PRONOUNCED_PIXEL_BUDGET_PROPERTY)?.toIntOrNull() ?: DEFAULT_PRONOUNCED_PIXEL_BUDGET
            },
        record: Boolean = recordMode,
        force: Boolean = forceRecordMode,
    ) {
        val fileName = fileNameFor(component)
        val goldenFile = File(snapshotsDir, fileName)
        val thresholds =
            VerifyReport.Thresholds(
                tolerancePercent = tolerancePercent,
                toleranceFrom = toleranceOrigin(component, tolerancePercent),
                channelTolerance = channelTolerance,
                minMismatchedPixels = minMismatchedPixels,
                floorChannelDelta = floorChannelDelta,
                pronouncedPixelBudget = pronouncedPixelBudget,
            )

        fun report(
            status: VerifyReport.Status,
            message: String? = null,
            expected: BufferedImage? = null,
            actual: BufferedImage? = null,
            diff: DiffResult? = null,
            files: Triple<File, File, File>? = null,
            crop: File? = null,
        ) {
            if (record) return
            VerifyReport.write(
                reportsDir,
                VerifyReport.Entry(
                    group = component.group,
                    name = component.name,
                    golden = goldenFile,
                    status = status,
                    thresholds = thresholds,
                    message = message,
                    expectedSize = expected?.let { it.width to it.height },
                    actualSize = actual?.let { it.width to it.height },
                    diff = diff,
                    diffFile = files?.first,
                    actualFile = files?.second,
                    expectedFile = files?.third,
                    cropFile = crop,
                ),
            )
        }

        val actual =
            try {
                captureComposable(
                    width = component.width,
                    height = component.height,
                    fontScale = component.fontScale,
                    captureAtMillis = component.captureAtMillis,
                    content = component.content,
                )
            } catch (failure: Throwable) {
                report(VerifyReport.Status.ERROR, message = failure.message ?: failure.toString())
                throw failure
            }

        if (record) {
            recordGolden(
                component = component,
                actual = actual,
                goldenFile = goldenFile,
                force = force,
                tolerancePercent = tolerancePercent,
                channelTolerance = channelTolerance,
                minMismatchedPixels = minMismatchedPixels,
                floorChannelDelta = floorChannelDelta,
                pronouncedPixelBudget = pronouncedPixelBudget,
            )
            return
        }

        // What an earlier failure of this fixture left behind, so that the report directory holds
        // this run's failures only. Per fixture rather than the whole directory: a shard or a
        // --component run sees only some of them, and must not wipe another fork's report.
        val reportStem = fileName.removeSuffix(".png")
        REPORT_SUFFIXES.forEach { File(reportsDir, reportStem + it).delete() }

        if (!goldenFile.exists()) {
            val message =
                "No golden snapshot for ${component.group}/${component.name} at ${goldenFile.path}. " +
                    "Run with $RECORD_MODE_ENV=true to record it."
            report(VerifyReport.Status.MISSING_GOLDEN, message = message, actual = actual)
            error(message)
        }

        val expected =
            try {
                readGolden(component, goldenFile)
            } catch (unreadable: IllegalStateException) {
                report(VerifyReport.Status.UNREADABLE_GOLDEN, message = unreadable.message, actual = actual)
                throw unreadable
            }
        val diff = ImageDiffer.diff(expected, actual, channelTolerance, floorChannelDelta)
        if (diff.matches(tolerancePercent, minMismatchedPixels, pronouncedPixelBudget)) {
            report(VerifyReport.Status.MATCH, expected = expected, actual = actual, diff = diff)
        } else {
            // The diff paints exactly the pixels that changed, so on its own it says where but never
            // what (#63). The render and a copy of the golden go beside it, which also makes the
            // directory a complete answer when it is the only thing a CI run uploads.
            val diffFile = File(reportsDir, reportStem + DIFF_SUFFIX)
            val actualFile = File(reportsDir, reportStem + ACTUAL_SUFFIX)
            val expectedFile = File(reportsDir, reportStem + EXPECTED_SUFFIX)
            writePng(diff.diffImage, diffFile)
            writePng(actual, actualFile)
            goldenFile.copyTo(expectedFile, overwrite = true)
            // The three above are full size; a change of a pixel or two in a screen is invisible once a
            // viewer scales them down. The crop is that change at 1:1, beside its golden (#79).
            val cropFile =
                DiffCrop.render(expected, actual, diff)?.let { crop ->
                    File(reportsDir, reportStem + CROP_SUFFIX).also { writePng(crop, it) }
                }
            // Naming where the tolerance came from matters once a fixture can carry its own: otherwise a
            // failure reads as "the suite's threshold" when it was really this fixture's own number.
            val toleranceOrigin =
                if (component.tolerancePercent == tolerancePercent) " from @ViddikScreenshot" else ""
            val sizeChanged = expected.width != actual.width || expected.height != actual.height
            val budget =
                if (pronouncedPixelBudget == UNLIMITED_PRONOUNCED_PIXELS) {
                    ""
                } else {
                    " with at most $pronouncedPixelBudget px past delta $floorChannelDelta " +
                        "(${diff.pronouncedPixels} are)"
                }
            val message =
                "Screenshot mismatch for ${component.group}/${component.name}: " +
                    "${diff.mismatchedPixels}/${diff.totalPixels} px differ (${"%.2f".format(
                        Locale.ROOT,
                        diff.mismatchPercent,
                    )}%, max channel delta ${diff.maxChannelDelta}; " +
                    "tolerance $tolerancePercent%$toleranceOrigin$budget or $minMismatchedPixels px " +
                    "within a channel delta of $floorChannelDelta). " +
                    "Diff saved to ${diffFile.path}, the render to ${actualFile.path}, " +
                    "the golden to ${expectedFile.path}" +
                    (cropFile?.let { ", the change at 1:1 to ${it.path}" } ?: "")
            report(
                if (sizeChanged) VerifyReport.Status.SIZE else VerifyReport.Status.MISMATCH,
                message = message,
                expected = expected,
                actual = actual,
                diff = diff,
                files = Triple(diffFile, actualFile, expectedFile),
                crop = cropFile,
            )
            error(message)
        }
    }

    /** Where the tolerance [verify] judged by came from, as `summary.json` names it. */
    private fun toleranceOrigin(
        component: ViddikComponent,
        tolerancePercent: Double,
    ): String =
        when (tolerancePercent) {
            component.tolerancePercent -> "fixture"
            System.getProperty(TOLERANCE_PERCENT_PROPERTY)?.toDoubleOrNull() -> "run"
            DEFAULT_TOLERANCE_PERCENT -> "default"
            else -> "argument"
        }

    /**
     * The golden [verify] compares against, or a failure that names the file.
     *
     * `ImageIO.read` answers `null` for a file it cannot decode, and that `null` used to reach the
     * differ as a bare `NullPointerException` — once per fixture, for a whole suite at a time when the
     * goldens are in Git LFS and the checkout never ran `git lfs pull` (a fresh clone, a
     * `git worktree add`): every PNG is then a ~130-byte text pointer. A wall of NPEs reads as "the
     * renderer broke", so the pointer gets a message of its own.
     */
    private fun readGolden(
        component: ViddikComponent,
        goldenFile: File,
    ): BufferedImage {
        val image = runCatching { ImageIO.read(goldenFile) }.getOrNull()
        if (image != null) return image
        val what = "Golden for ${component.group}/${component.name} at ${goldenFile.path}"
        error(
            if (isLfsPointer(goldenFile)) {
                "$what is a Git LFS pointer, not a PNG. Run `git lfs pull`."
            } else {
                "$what is not an image ImageIO can read. Run with $RECORD_MODE_ENV=true to replace it."
            },
        )
    }

    private fun isLfsPointer(file: File): Boolean {
        val header = LFS_POINTER_HEADER.encodeToByteArray()
        val head = file.inputStream().use { it.readNBytes(header.size) }
        return head.contentEquals(header)
    }

    /**
     * The recording half of [verify]: writes the golden only when the render is one the verification
     * would reject.
     *
     * Recording used to write every fixture unconditionally, and that is what makes a record on an
     * unchanged tree produce a diff — the render and the golden differ by exactly the residue the
     * comparison exists to absorb (a channel of anti-aliasing, a pixel of cross-OS layout), and a PNG
     * written from it is a new file even though it is the same picture to every check that looks at
     * it. Measured on this repository's own 28 fixtures: a record on a clean tree rewrote 4 of them,
     * all 4 green under `viddikVerify` before and after. Downstream, where the goldens are in Git LFS,
     * each such run is also a fresh blob per rewritten file.
     *
     * Comparing first, with the same differ and the same three thresholds the verification uses, makes
     * the rule exact: a golden the verification accepts is a golden the recording leaves alone, so what
     * a record leaves behind in `git status` is what actually moved.
     *
     * [force] is the way back to writing everything, for the re-record after a Compose, font or
     * renderer change — there "would the old comparison accept this" is not the question being asked.
     */
    private fun recordGolden(
        component: ViddikComponent,
        actual: BufferedImage,
        goldenFile: File,
        force: Boolean,
        tolerancePercent: Double,
        channelTolerance: Int,
        minMismatchedPixels: Int,
        floorChannelDelta: Int,
        pronouncedPixelBudget: Int,
    ) {
        val existing =
            if (force) {
                null
            } else {
                // A golden that cannot be read is one to replace, not one to fail the recording on:
                // recording is how a half-written or corrupted file is meant to be repaired.
                goldenFile.takeIf(File::exists)?.let { runCatching { ImageIO.read(it) }.getOrNull() }
            }
        if (existing != null) {
            val diff = ImageDiffer.diff(existing, actual, channelTolerance, floorChannelDelta)
            if (diff.matches(tolerancePercent, minMismatchedPixels, pronouncedPixelBudget)) {
                RecordTally.keptOne(displayNameFor(component))
                return
            }
        }
        writePng(actual, goldenFile)
        RecordTally.wrote(displayNameFor(component))
    }

    /**
     * Renders the fixture and measures it against the design it was built from — a PNG named exactly
     * like its golden would be, in [designDir] (`<snapshots>/design/` unless `viddik.designDir` says
     * otherwise). Never records: the reference is the designer's, and a run that could overwrite it
     * with the render would turn "does the code match the design" into "does the code match itself".
     *
     * Reports rather than judges. The result is returned, the render is written beside the reference
     * as `_ACTUAL.png` and a red-mask `_DIFF.png` whenever a pixel differs, so the next step — a
     * person or a tool deciding what to move — has both images and the number. Whether the number is
     * a failure is [dynamicTests]'s call, under `viddik.designStrict`.
     *
     * The fixture's own `@ViddikScreenshot(tolerancePercent)` is not consulted: it budgets rendering
     * noise between two runs of the same code, which is a different question from how far the code is
     * from its design.
     */
    public fun designParity(
        component: ViddikComponent,
        designDir: File = defaultDesignDir,
        reportsDir: File = defaultDesignReportsDir,
        tolerancePercent: Double = designTolerancePercent,
        channelTolerance: Int = designChannelTolerance,
    ): DesignParityResult {
        val actual =
            captureComposable(
                width = component.width,
                height = component.height,
                fontScale = component.fontScale,
                captureAtMillis = component.captureAtMillis,
                content = component.content,
            )
        return compareWithDesign(component, actual, designDir, reportsDir, tolerancePercent, channelTolerance)
    }

    /** [designParity] over a render that is already there, which is what the loop has. */
    internal fun compareWithDesign(
        component: ViddikComponent,
        actual: BufferedImage,
        designDir: File?,
        reportsDir: File,
        tolerancePercent: Double = designTolerancePercent,
        channelTolerance: Int = designChannelTolerance,
    ): DesignParityResult {
        val fileName = fileNameFor(component)
        val reference = File(designDir ?: defaultDesignDir, fileName)
        val actualFile = File(reportsDir, fileName.removeSuffix(".png") + "_ACTUAL.png")
        writePng(actual, actualFile)

        if (!reference.exists()) {
            return DesignParityResult(
                group = component.group,
                name = component.name,
                reference = reference,
                status = DesignParityStatus.MISSING_REFERENCE,
                mismatchedPixels = 0,
                totalPixels = actual.width * actual.height,
                renderedWidth = actual.width,
                renderedHeight = actual.height,
                referenceWidth = null,
                referenceHeight = null,
                actual = actualFile,
                diff = null,
            )
        }

        val expected = ImageIO.read(reference) ?: error("${reference.path} is not an image ImageIO can read")
        val diff = ImageDiffer.diff(expected, actual, channelTolerance)
        val diffFile =
            if (diff.mismatchedPixels > 0) {
                File(reportsDir, fileName.removeSuffix(".png") + "_DIFF.png").also { writePng(diff.diffImage, it) }
            } else {
                null
            }
        val status =
            when {
                expected.width != actual.width || expected.height != actual.height -> DesignParityStatus.SIZE_MISMATCH
                diff.mismatchPercent <= tolerancePercent -> DesignParityStatus.MATCH
                else -> DesignParityStatus.MISMATCH
            }
        return DesignParityResult(
            group = component.group,
            name = component.name,
            reference = reference,
            status = status,
            mismatchedPixels = diff.mismatchedPixels,
            totalPixels = diff.totalPixels,
            renderedWidth = actual.width,
            renderedHeight = actual.height,
            referenceWidth = expected.width,
            referenceHeight = expected.height,
            actual = actualFile,
            diff = diffFile,
        )
    }

    private val defaultDesignDir: File
        get() = System.getProperty(DESIGN_DIR_PROPERTY)?.let(::File) ?: File(defaultSnapshotsDir, DESIGN_SUBDIR)

    private val defaultDesignReportsDir: File
        get() = File(defaultReportsDir, DESIGN_SUBDIR)

    internal val designTolerancePercent: Double
        get() =
            System.getProperty(DESIGN_TOLERANCE_PERCENT_PROPERTY)?.toDoubleOrNull()
                ?: DEFAULT_DESIGN_TOLERANCE_PERCENT

    internal val designChannelTolerance: Int
        get() =
            System.getProperty(DESIGN_CHANNEL_TOLERANCE_PROPERTY)?.toIntOrNull()
                ?: DEFAULT_DESIGN_CHANNEL_TOLERANCE

    /**
     * Every `@ViddikScreenshot` fixture in the module, as one dynamic test each — or the subset named
     * by the `viddik.filter` system property.
     *
     * The filter exists because these are *dynamic* tests under a single generated class, which
     * Gradle's `--tests` (classes and methods only) can't reach into. It is a case-insensitive
     * substring match against `"$group - $name"`, with `*` and `?` as wildcards, so both `Primary`
     * and `Buttons*Dark` select something sensible.
     *
     * A filter that matches nothing fails loudly rather than reporting an empty, green run — an
     * accidentally over-narrow filter would otherwise look exactly like a passing verification.
     *
     * [shard] of [shards] takes every Nth fixture, which is how `viddik { shards = 4 }` puts them in
     * several forks. The default is the whole module, and generated code written against an older
     * version keeps calling it that way.
     */
    public fun dynamicTests(
        components: List<ViddikComponent>,
        shard: Int = 0,
        shards: Int = 1,
    ): List<DynamicTest> = dynamicTests(components, previews = emptyList(), shard, shards)

    /**
     * [dynamicTests] over everything the module this runs in has to draw: the fixtures of its registry,
     * if it has one, and its plain `@Preview`s. It is what `viddik { previewGoldens = true }` generates a
     * call to.
     *
     * The previews are those of the compiled classes in `viddik.previewClasses`, without the ones that
     * `viddik.previewExclude` names in the syntax of `--component`.
     */
    public fun moduleTests(
        shard: Int = 0,
        shards: Int = 1,
    ): List<DynamicTest> {
        val loader = ViddikEngine::class.java.classLoader
        val registered =
            try {
                GeneratedRegistry.components(loader)
            } catch (failure: InvocationTargetException) {
                throw failure.targetException
            }
        val classes = directories(PREVIEW_CLASSES_PROPERTY)
        if (registered == null) requireNoFixtures(classes + directories(TEST_CLASSES_PROPERTY))
        val fixtures = registered.orEmpty()
        val excluded =
            System
                .getProperty(PREVIEW_EXCLUDE_PROPERTY)
                .orEmpty()
                .split(PREVIEW_EXCLUDE_SEPARATOR)
                .filter { it.isNotBlank() }
                .map(::globToRegex)
        val previews =
            PreviewScanner(classes, loader)
                .scan(fixtures)
                .filter { preview -> excluded.none { it.containsMatchIn(displayNameFor(preview)) } }
        requireSomething(fixtures + previews, classes)
        return dynamicTests(fixtures, previews, shard, shards)
    }

    private fun directories(property: String): List<File> =
        System
            .getProperty(property)
            .orEmpty()
            .split(File.pathSeparatorChar)
            .filter { it.isNotBlank() }
            .map(::File)

    /** Without a registry a fixture is drawn by nobody, and the run must not be green about it. */
    internal fun requireNoFixtures(classes: List<File>) {
        val fixtures = PreviewScanner.fixturesIn(classes)
        check(fixtures.isEmpty()) { PreviewScanner.withoutRegistry(fixtures) }
    }

    /** A test class with no tests in it passes, and a run that drew nothing must not. */
    internal fun requireSomething(
        components: List<ViddikComponent>,
        classes: List<File>,
    ) {
        check(components.isNotEmpty()) {
            "`viddik { previewGoldens = true }` found nothing to draw: this module has no @ViddikScreenshot " +
                "fixture, and no @Preview that is not excluded in ${classes.joinToString { it.path }}. A preview " +
                "in androidMain is not among them, and neither is one with the old " +
                "androidx.compose.desktop.ui.tooling.preview.Preview."
        }
    }

    internal fun dynamicTests(
        fixtures: List<ViddikComponent>,
        previews: List<ViddikComponent>,
        shard: Int,
        shards: Int,
    ): List<DynamicTest> {
        val components = fixtures + previews
        val previewNames = previews.map(::displayNameFor).toSet()
        require(shards >= 1 && shard in 0 until shards) { "shard $shard of $shards is not a shard" }

        val pattern = System.getProperty(FILTER_PROPERTY)?.takeIf { it.isNotBlank() }
        val matching =
            if (pattern == null) {
                components
            } else {
                val regex = globToRegex(pattern)
                components.filter { regex.containsMatchIn(displayNameFor(it)) }
            }

        // Judged against the whole module rather than against this shard: once the fixtures are
        // split across JVMs an empty shard is the normal case, and the mistake worth failing on is a
        // filter that matches nothing *anywhere*.
        if (pattern != null && matching.isEmpty()) {
            error(
                "No @ViddikScreenshot component ${if (previews.isEmpty()) "" else "or @Preview "}" +
                    "matches $FILTER_PROPERTY=\"$pattern\". " +
                    "This module has: ${components.joinToString { "\"${displayNameFor(it)}\"" }}",
            )
        }

        // Design parity writes one report for the whole module — a directory it clears first and a
        // summary it rewrites — so it is not split: shard 0 measures everything and the others
        // contribute nothing. Splitting it would mean merging the report in the Gradle task.
        if (designParityMode) {
            return if (shard == 0) designParityTests(matching, components, previewNames) else emptyList()
        }

        // Every shard sees the same list in the same order and takes every Nth of it. It has to
        // happen here rather than at codegen time: a `@PreviewParameter` fixture only becomes its
        // entries when the registry is built, at runtime.
        val mine =
            if (shards == 1) matching else matching.filterIndexed { index, _ -> index % shards == shard }

        // A shared scene lives at one canvas size and has to be reopened for another (a Dialog
        // centres itself in the window, so the window must match the fixture). Visiting the sizes
        // in order turns one reopening per fixture into one per distinct size; without it this
        // repository's own suite, whose sizes alternate, gains nothing at all.
        // Goldens do not depend on the order — that is what ViddikSceneReuseTest is for.
        val ordered = if (sceneReuseEnabled) mine.sortedWith(bySize) else mine

        val tests =
            if (recordMode) {
                recordTests(ordered, previewNames)
            } else {
                verifyTests(ordered, components, previewNames)
            }

        // A reused scene outlives the fixtures by construction, so somebody has to end it: the
        // harness holds threads of its own, and a test JVM that will not exit is worse than a slow
        // one. Last in the list, after the record summary.
        return if (sceneReuseEnabled) {
            tests + DynamicTest.dynamicTest(CAPTURE_SESSION_TEST_NAME) { closeCaptureSession() }
        } else {
            tests
        }
    }

    /**
     * The `VIDDIK_RECORD_MODE` shape of the run: the same fixture-per-test list, plus one trailing
     * test that says what the run wrote.
     *
     * A recording that leaves an unchanged tree alone — see [recordGolden] — is silent by
     * construction, and a task that writes nothing and says nothing reads the same as one that never
     * ran. The summary is the run saying which of the two it was.
     */
    internal fun recordTests(
        selected: List<ViddikComponent>,
        previews: Set<String> = emptySet(),
    ): List<DynamicTest> {
        // A shard with nothing in it has nothing to say either. Its summary was "all 0 golden(s) already
        // pass", printed beside the shard whose one fixture had just failed.
        if (selected.isEmpty()) return emptyList()
        val names = selected.map(::displayNameFor)
        val perFixture =
            selected.map { component ->
                DynamicTest.dynamicTest(displayNameFor(component)) { drawing(component, previews) { verify(it) } }
            }
        return perFixture + DynamicTest.dynamicTest(RECORD_SUMMARY_TEST_NAME) { println(RecordTally.summary(names)) }
    }

    /**
     * The `viddik.designParity=true` shape of the run: one test per fixture that measures it against
     * its design reference and records the result, then one more that writes the summary and fails
     * if nothing was compared at all. A module with no references — or a `viddik.designDir` pointing
     * at the wrong place — would otherwise be a green run that measured nothing.
     *
     * A fixture's own test fails only under `viddik.designStrict`; by default the run is a report,
     * because a screen half-way through being built to a design is the normal state of a screen.
     */
    private fun designParityTests(
        selected: List<ViddikComponent>,
        all: List<ViddikComponent>,
        previews: Set<String>,
    ): List<DynamicTest> {
        val designDir = defaultDesignDir
        val reportsDir = defaultDesignReportsDir
        val tolerancePercent = designTolerancePercent
        val channelTolerance = designChannelTolerance
        val strict = System.getProperty(DESIGN_STRICT_PROPERTY)?.toBooleanStrictOrNull() == true
        val report = DesignParityReport(reportsDir, tolerancePercent, channelTolerance)

        // Only what a previous run of this mode left behind: a diff that no longer reproduces would
        // otherwise sit next to this run's summary, looking like part of it.
        reportsDir
            .listFiles()
            ?.filter {
                it.name.endsWith("_DIFF.png") || it.name.endsWith("_ACTUAL.png") ||
                    it.name.startsWith("summary.")
            }?.forEach { it.delete() }

        val perFixture =
            selected.map { component ->
                DynamicTest.dynamicTest("${displayNameFor(component)} [design]") {
                    val result =
                        drawing(component, previews) {
                            designParity(it, designDir, reportsDir, tolerancePercent, channelTolerance)
                        }
                    report.record(result)
                    val complaint =
                        when (result.status) {
                            DesignParityStatus.MISMATCH -> {
                                "Design mismatch for ${displayNameFor(component)}: " +
                                    "${result.mismatchedPixels}/${result.totalPixels} px differ " +
                                    "(${"%.2f".format(
                                        Locale.ROOT,
                                        result.mismatchPercent,
                                    )}%, tolerance $tolerancePercent% " +
                                    "at ±$channelTolerance per channel). Diff saved to ${result.diff?.path}"
                            }

                            DesignParityStatus.SIZE_MISMATCH -> {
                                "Design size mismatch for ${displayNameFor(component)}: rendered " +
                                    "${result.renderedWidth}x${result.renderedHeight}, reference " +
                                    "${result.referenceWidth}x${result.referenceHeight} (${result.reference.path})"
                            }

                            DesignParityStatus.MATCH, DesignParityStatus.MISSING_REFERENCE -> {
                                null
                            }
                        }
                    if (strict && complaint != null) error(complaint)
                }
            }
        val summary =
            DynamicTest.dynamicTest("Design parity summary") {
                report.write()
                println(report.text())
                if (report.compared.isEmpty()) {
                    error(
                        "No design reference matched any fixture in ${designDir.path}" +
                            (if (designDir.isDirectory) "" else " (the directory does not exist)") +
                            ". A reference is a PNG named like the fixture's golden, e.g. " +
                            "${all.firstOrNull()?.let(::fileNameFor) ?: "<group>_<name>.png"}; " +
                            "this module has: ${all.joinToString { "\"${displayNameFor(it)}\"" }}",
                    )
                }
            }
        return perFixture + summary
    }

    /**
     * The verifying shape of the run: a test per fixture, plus one trailing test that gathers what
     * they wrote into `summary.json` ([VerifyReport]). Nothing to gather in an empty shard, which
     * therefore stays empty.
     */
    private fun verifyTests(
        selected: List<ViddikComponent>,
        module: List<ViddikComponent>,
        previews: Set<String>,
    ): List<DynamicTest> {
        if (selected.isEmpty()) return emptyList()
        val perFixture =
            selected.map { component ->
                DynamicTest.dynamicTest(displayNameFor(component)) { drawing(component, previews) { verify(it) } }
            }
        val goldenNames = module.map(::fileNameFor).toSet()
        return perFixture +
            DynamicTest.dynamicTest(VERIFY_SUMMARY_TEST_NAME) {
                VerifyReport.writeSummary(defaultReportsDir, goldenNames)
            }
    }

    private fun <T> drawing(
        component: ViddikComponent,
        previews: Set<String>,
        draw: (ViddikComponent) -> T,
    ): T = if (displayNameFor(component) in previews) drawingPreview(component, draw) else draw(component)

    /** Width, then canvas height, then name, so a run visits each scene size once. */
    private val bySize =
        compareBy<ViddikComponent>(
            { it.width },
            { CaptureRequest.canvasHeightOf(it.height) },
            { displayNameFor(it) },
        )

    private fun displayNameFor(component: ViddikComponent): String = "${component.group} - ${component.name}"

    /**
     * Unanchored on purpose: `containsMatchIn` gives substring semantics, so a filter doesn't have to
     * spell out the group to reach a component.
     */
    internal fun globToRegex(pattern: String): Regex =
        buildString {
            pattern.forEach { character ->
                when (character) {
                    '*' -> append(".*")
                    '?' -> append('.')
                    else -> append(Regex.escape(character.toString()))
                }
            }
        }.toRegex(RegexOption.IGNORE_CASE)

    internal fun fileNameFor(component: ViddikComponent): String {
        val safe = "${component.group}_${component.name}".replace(Regex("[^A-Za-z0-9_.-]"), "_")
        return "$safe.png"
    }
}
