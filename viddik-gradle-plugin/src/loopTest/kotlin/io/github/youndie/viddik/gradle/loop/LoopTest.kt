package io.github.youndie.viddik.gradle.loop

import io.github.youndie.viddik.gradle.loop.LoopProject.Companion.waitUntil
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.io.File
import kotlin.concurrent.thread

private const val CARD = "Loop - Card"
private const val OTHER = "Loop - Other"
private const val FONT = "Loop - Font"
private const val PLAIN = "Plain - PlainPreview"
private const val MAIN = "app/src/commonMain/kotlin/app"
private const val LABELS = "$MAIN/Labels.kt"
private const val CARD_FILE = "$MAIN/Card.kt"
private const val BUILD_FILE = "app/build.gradle.kts"
private const val PREVIEW_GOLDENS = "locale = \"en-US\"\n    previewGoldens = true"
private const val KSP = "com.google.devtools.ksp"
private const val CARD_FUNCTION = "app.FixturesKt.CardFixture"
private const val FIXTURES = "app/src/desktopTest/kotlin/app/Fixtures.kt"

/**
 * The loop from outside, against `viddikRecord`: after any edit the picture has to be, byte for byte,
 * the golden the same sources would record — or there has to be no picture.
 *
 * One project and one process for the whole class, because that is what is being tested: a process
 * that has been through all the edits before this one.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LoopTest {
    private val base = File(LoopProject.property("work"))
    private val project = LoopProject(File(base, "project"))

    /** Different in every test, so that a picture of another test's sources cannot pass for this one's. */
    private var edits = 0

    @BeforeAll
    fun create() {
        project.create()
        project.start()
    }

    @AfterAll
    fun end() = project.end()

    @BeforeEach
    fun running() {
        if (project.server()?.isAlive != true) project.start()
    }

    private fun next() = "edit ${++edits}"

    private fun edit(
        path: String,
        from: String,
        to: String,
    ) = project.edit(path, from, to)

    /** Expects a new picture of [fixture], and expects it to be the golden. */
    private fun assertDrawsTheGolden(
        fixture: String = CARD,
        changed: String? = null,
    ) {
        val before = lastPicture
        val answer = project.viddik("show", fixture)
        assertEquals("rendered", answer.status, "$answer\n${project.log}")
        assertEquals(0, answer.code)
        val picture = project.picture(fixture).readBytes()
        if (changed != null) {
            assertTrue(changed in answer.output, "$changed is not named in $answer")
            assertFalse(before.contentEquals(picture), "the picture did not change")
        }
        val golden = project.recorded(fixture)
        if (!golden.contentEquals(picture)) {
            // Which of the two is the old one is only told by looking, and the next test draws over both.
            val kept = File(base, "disagreement").apply { mkdirs() }
            File(kept, "loop.png").writeBytes(picture)
            File(kept, "recorded.png").writeBytes(golden)
            project.file("app/build.gradle.kts").copyTo(File(kept, "build.gradle.kts.txt"), overwrite = true)
            fail<Unit>("the loop and viddikRecord disagree, see $kept\n$answer\n${project.log}")
        }
        lastPicture = picture
    }

    private var lastPicture = ByteArray(0)

    private fun assertEditIsDrawn(
        path: String,
        from: String,
        to: String,
    ) {
        // The picture this edit has to differ from, whatever test ran before.
        assertEquals("rendered", project.viddik("show", CARD).status)
        lastPicture = project.picture(CARD).readBytes()
        edit(path, from, to)
        assertDrawsTheGolden(changed = path)
    }

    @Test
    fun `a composable's body`() = assertEditIsDrawn(CARD_FILE, "Column {\n", "Column {\n        Text(\"${next()}\")\n")

    @Test
    fun `a value initialised with its class`() = assertEditIsDrawn(LABELS, "static zero", next())

    @Test
    fun `a constant folded into its callers`() = assertEditIsDrawn(LABELS, "constant zero", next())

    @Test
    fun `the body of an inline function compiled into its callers`() = assertEditIsDrawn(LABELS, "inlined zero", next())

    @Test
    fun `a signature with a default value`() =
        assertEditIsDrawn(
            LABELS,
            "signature(n: Int) = \"signature \$n\"",
            "signature(n: Int, s: String = \"${next()}\") = \"\$n \$s\"",
        )

    @Test
    fun `a string resource`() =
        assertEditIsDrawn("app/src/commonMain/composeResources/values/strings.xml", "Hello zero", next())

    /** Which Compose looks for with the event thread's class loader, and passes over in silence. */
    @Test
    fun `a font opened by its resource name`() {
        assertDrawsTheGolden(FONT)
        project.font("viddik-testing-core/src/jvmMain/resources/fonts/Roboto-Variable.ttf")
        assertDrawsTheGolden(FONT, changed = LoopProject.FONT)
    }

    @Test
    fun `another module`() = assertEditIsDrawn("lib/src/commonMain/kotlin/lib/Sibling.kt", "sibling zero", next())

    @Test
    fun `the fixture itself and its size and a new one beside it`() {
        edit(FIXTURES, "width = 120, height = 40", "width = 160, height = 60")
        edit(FIXTURES, "Text(\"other\")", "Text(\"${next()}\")")
        assertDrawsTheGolden(OTHER)

        project.file(FIXTURES).appendText(
            "\n@ViddikScreenshot(name = \"New\", group = \"Loop\", width = 90, height = 30)\n" +
                "@Composable\nfun NewFixture() = Text(\"${next()}\")\n",
        )
        assertDrawsTheGolden("Loop - New")
        assertTrue("Loop - New" in project.viddik("list").output.lines())
    }

    /** Held to a golden like the others, which it has with `previewGoldens` only. */
    @Test
    fun `a private preview of the main sources`() {
        assertTrue(PLAIN in project.viddik("list").output.lines())
        edit(BUILD_FILE, "locale = \"en-US\"", PREVIEW_GOLDENS)
        try {
            assertDrawsTheGolden(PLAIN)

            edit("$MAIN/Plain.kt", "plain zero", next())

            assertDrawsTheGolden(PLAIN, changed = "Plain.kt")
        } finally {
            edit(BUILD_FILE, PREVIEW_GOLDENS, "locale = \"en-US\"")
        }
    }

    /** Not applied and not on the build's classpath: the plugin has to load without KSP's classes as well. */
    @Test
    fun `a module without KSP has its previews and is not silent about a fixture`() {
        val files = listOf("build.gradle.kts", BUILD_FILE, FIXTURES).map(project::file)
        val before = files.map { it.readText() }
        try {
            files.take(2).forEach { file ->
                file.writeText(file.readLines().filterNot { KSP in it }.joinToString("\n", postfix = "\n"))
            }
            val needless = project.gradle(":app:viddikVerify")
            assertNotEquals(0, needless.code, "$needless")
            assertTrue(KSP in needless.output && "previewGoldens = true" in needless.output, "$needless")

            assertEquals("rendered", project.viddik("show", PLAIN).status)
            val fixture = project.viddik("show", CARD)
            assertEquals("no-fixture", fixture.status, "$fixture")
            assertTrue(CARD_FUNCTION in fixture.output, "$fixture")

            edit(BUILD_FILE, "locale = \"en-US\"", PREVIEW_GOLDENS)
            val unregistered = project.gradle(":app:viddikVerify")
            assertNotEquals(0, unregistered.code, "$unregistered")
            assertTrue(CARD_FUNCTION in unregistered.output, "$unregistered")

            project.file(FIXTURES).writeText("package app\n")
            assertDrawsTheGolden(PLAIN)
        } finally {
            files.zip(before).forEach { (file, text) -> file.writeText(text) }
        }
        assertDrawsTheGolden(CARD)
    }

    @Test
    fun `an edit while Gradle is building`() {
        project.file("app/during-build.txt").writeText("1")
        assertDrawsTheGolden()
        assertTrue("moved, 1 to go" in project.file("$MAIN/Moving.kt").readText(), "the edit was not made")
    }

    @Test
    fun `sources that change during every build are stale and have no picture`() {
        project.viddik("show", CARD)
        project.file("app/during-build.txt").writeText("99")
        try {
            val answer = project.viddik("show", CARD)
            assertEquals("stale", answer.status, "$answer")
            assertNotEquals(0, answer.code)
            assertFalse(project.picture(CARD).exists())
        } finally {
            project.file("app/during-build.txt").delete()
        }
        assertDrawsTheGolden()
    }

    @Test
    fun `an edit right after a compile error`() {
        project.viddik("show", CARD)
        val good = project.file(CARD_FILE).readText()
        project.file(CARD_FILE).writeText(good + "\nval broken: Int = \"\"\n")

        val failed = project.viddik("show", CARD)

        assertEquals("compile-error", failed.status, "$failed")
        assertTrue(Regex("""Card\.kt:\d+:\d+ """).containsMatchIn(failed.output), "$failed")
        assertFalse(project.picture(CARD).exists(), "the picture of before the error is still there")

        project.file(CARD_FILE).writeText(good.replace("Column {\n", "Column {\n        Text(\"${next()}\")\n"))
        assertDrawsTheGolden()
    }

    @Test
    fun `a fixture that throws`() {
        val good = project.file(CARD_FILE).readText()
        project.file(CARD_FILE).writeText(good.replace("Column {\n", "Column {\n        error(\"on purpose\")\n"))

        val failed = project.viddik("show", CARD)

        assertEquals("render-error", failed.status, "$failed")
        assertTrue("on purpose" in failed.output && "Card.kt:" in failed.output, "$failed")
        assertFalse(project.picture(CARD).exists())
        project.file(CARD_FILE).writeText(good)
        assertDrawsTheGolden()
    }

    @Test
    fun `an edit that keeps the size and the timestamp`() {
        val source = project.file("$MAIN/Moving.kt")
        source.writeText("package app\n\nval moving = \"one\"\n")
        project.viddik("show", CARD)
        val stamp = source.lastModified()
        source.writeText("package app\n\nval moving = \"two\"\n")
        source.setLastModified(stamp)

        assertEquals("stale", project.viddik("show", CARD).status)
        assertFalse(project.picture(CARD).exists())

        source.setLastModified(stamp + 1_000)
        assertDrawsTheGolden()
    }

    private val moving get() = project.file("$MAIN/Moving.kt")

    private fun moving(value: String) = "package app\n\nval moving = \"$value\"\n"

    /** Puts other content of the same length where [moving] is, under its timestamp, and expects no picture of either. */
    private fun assertHiddenEditIsRefused(value: String) {
        val stamp = moving.lastModified()
        assertEquals(moving.length(), moving(value).length.toLong())
        moving.writeText(moving(value))
        moving.setLastModified(stamp)

        val answer = project.viddik("show", CARD)

        assertEquals("stale", answer.status, "$answer\n${project.log}")
        assertTrue("Moving.kt" in answer.output, "$answer")
        assertFalse(project.picture(CARD).exists())
        moving.setLastModified(stamp + 1_000)
        assertDrawsTheGolden()
    }

    @Test
    fun `an edit hidden behind one that only list built`() {
        project.viddik("show", CARD)
        moving.writeText(moving("four"))
        assertEquals(0, project.viddik("list").code)
        assertHiddenEditIsRefused("five")
    }

    @Test
    fun `an edit hidden as soon as the loop is started`() {
        project.viddik("stop")
        project.file("app/build/viddik/loop").deleteRecursively()
        moving.writeText(moving("ate"))
        project.start()
        assertHiddenEditIsRefused("six")
    }

    /** The visible edit falls between the starting build's compiler and the warm-up, so only the latter reads it. */
    @Test
    fun `an edit hidden behind one that only the warm-up built`() {
        project.viddik("stop")
        moving.writeText(moving("before"))
        val starting = thread { project.start(":app:theRest") }
        waitUntil("the process to serve", seconds = 120) { project.state.isFile }
        moving.writeText(moving("seven"))
        assertTrue(starting.isAlive, "the edit came too late")
        starting.join()
        waitUntil("the warm-up to end", seconds = 120) { "\nwarm" in project.log }
        assertHiddenEditIsRefused("eight")
    }

    @Test
    fun `a caller that hangs up does not keep it alive`() {
        project.file("gradle.properties").appendText("viddik.loopIdleSeconds=3\n")
        try {
            project.start()
            val server = project.server()!!
            project.hangUpAfterAsking("show", CARD)
            waitUntil("the idle process to end", seconds = 120) { !server.isAlive }
            assertFalse(project.state.exists())
        } finally {
            edit("gradle.properties", "viddik.loopIdleSeconds=3\n", "")
        }
    }

    @Test
    fun `a caller that hangs up during a restart leaves one process and not two`() {
        project.viddik("show", CARD)
        val before = project.server()!!
        edit(BUILD_FILE, "locale = \"en-US\"", "locale = \"fr\"")
        try {
            project.hangUpAfterAsking("show", CARD)
            waitUntil("the old process to end", seconds = 60) { !before.isAlive }
            waitUntil("the next one to serve", seconds = 60) { project.state.isFile }
            assertDrawsTheGolden()
        } finally {
            edit(BUILD_FILE, "locale = \"fr\"", "locale = \"en-US\"")
        }
    }

    @Test
    fun `a new dependency starts another process`() {
        project.viddik("show", CARD)
        val before = project.server()!!.pid()
        edit(
            BUILD_FILE,
            "// more dependencies",
            "implementation(\"org.jetbrains.kotlinx:kotlinx-collections-immutable:0.4.0\")",
        )
        edit(
            CARD_FILE,
            "Column {\n",
            "Column {\n        Text(kotlinx.collections.immutable.persistentListOf(\"${next()}\").first())\n",
        )

        assertDrawsTheGolden()

        assertNotEquals(before, project.server()!!.pid())
        assertFalse(ProcessHandle.of(before).map { it.isAlive }.orElse(false), "the old process is still there")
    }

    @Test
    fun `a setting in the build script starts another process`() {
        assertEquals("rendered", project.viddik("show", CARD).status)
        val english = project.picture(CARD).readBytes()
        val before = project.server()!!.pid()
        edit(BUILD_FILE, "locale = \"en-US\"", "locale = \"de\"")
        try {
            assertDrawsTheGolden()
            assertNotEquals(before, project.server()!!.pid())
            assertFalse(lastPicture.contentEquals(english), "the picture did not change")
        } finally {
            edit(BUILD_FILE, "locale = \"de\"", "locale = \"en-US\"")
        }
        assertDrawsTheGolden()
    }

    @Test
    fun `another Gradle is refused`() {
        project.viddik("show", CARD)
        project.wrapper.appendText("# another\n")

        val answer = project.viddik("show", CARD)

        assertEquals("stopped", answer.status, "$answer")
        assertNotEquals(0, answer.code)
        assertFalse(project.picture(CARD).exists())
        project.start()
        assertDrawsTheGolden()
    }

    @Test
    fun `a build script that does not compile`() {
        val good = project.file(BUILD_FILE).readText()
        project.file(BUILD_FILE).writeText("$good\nnonsense()\n")
        val answer = project.viddik("show", CARD)
        assertTrue(answer.status.endsWith("-error"), "$answer")
        assertTrue("nonsense" in answer.output, "$answer")
        assertFalse(project.picture(CARD).exists())
        project.file(BUILD_FILE).writeText(good)
        assertDrawsTheGolden()
    }

    @Test
    fun `the distance to a design`() {
        val design = project.file("app/src/desktopTest/snapshots/design/Loop_Card.png")
        design.parentFile.mkdirs()
        design.writeBytes(project.recorded(CARD))
        try {
            val same = project.viddik("show", CARD)
            assertTrue("0.00% of the pixels differ" in same.output, "$same")
            edit(CARD_FILE, "Column {\n", "Column {\n        Text(\"${next()} and a good deal more of it\")\n")
            val other = project.viddik("show", CARD, "--json")
            val percent = Regex("\"mismatchPercent\": ([0-9.]+)").find(other.output)!!.groupValues[1].toDouble()
            assertTrue(percent > 0.5, "$other")
            assertTrue(project.file("app/build/viddik/loop/out/design/Loop_Card_CROP.png").isFile)
        } finally {
            design.delete()
        }
    }

    /** And waits for it: until the build that started the loop is over, Gradle would offer it another daemon. */
    @Test
    fun `it builds in the daemon that started it`() {
        project.viddik("stop")
        val started = project.start(":app:theRest")
        val daemon = Regex("daemon (\\d+)").find(started.output)!!.groupValues[1].toLong()
        // Every one it built in, not the last: with two idle, Gradle may well go back to the first.
        val daemons = mutableSetOf<Long>()
        waitUntil("the warm-up to end", seconds = 120) {
            project.daemon()?.let { daemons += it.pid() }
            "\nwarm" in project.log
        }
        project.viddik("show", CARD)
        daemons += project.daemon()!!.pid()
        assertEquals(setOf(daemon), daemons, "the loop started a second daemon")
    }

    @Test
    fun `it ends when nobody asks`() {
        project.file("gradle.properties").appendText("viddik.loopIdleSeconds=3\n")
        try {
            project.start()
            val server = project.server()!!
            waitUntil("the idle process to end", seconds = 120) { !server.isAlive }
            assertFalse(project.state.exists())
            val answer = project.viddik("show", CARD)
            assertEquals(2, answer.code)
            assertTrue(":app:viddikLoop" in answer.output, "$answer")
        } finally {
            edit("gradle.properties", "viddik.loopIdleSeconds=3\n", "")
        }
    }

    @Test
    fun `it ends with the Gradle daemon`() {
        project.viddik("show", CARD)
        val server = project.server()!!
        val daemon = project.daemon()!!
        assertTrue(daemon.destroyForcibly())
        waitUntil("the process to follow its daemon", seconds = 30) { !server.isAlive }
        assertFalse(project.state.exists())
    }

    @Test
    fun `it ends when its directory is cleaned`() {
        project.viddik("show", CARD)
        val server = project.server()!!
        val cleaned = project.gradle(":app:clean")
        assertEquals(0, cleaned.code, "$cleaned")
        waitUntil("the process to notice", seconds = 30) { !server.isAlive }
    }

    @Test
    fun `it ends when told to`() {
        val server = project.server()!!
        assertEquals(0, project.viddik("stop").code)
        assertFalse(server.isAlive)
        assertFalse(project.state.exists())
        assertEquals(0, project.viddik("stop").code, "stopping what is not running")
    }

    /** With `build` and all in it, as a worktree made by copying is: the address of the first one's process too. */
    @Test
    fun `a copy of the project is not answered by the original`() {
        project.viddik("show", CARD)
        val original = project.server()!!.pid()
        val copy = LoopProject(File(base, "copy"))
        copy.dir.deleteRecursively()
        // Without Gradle's own `.gradle`, which its daemon keeps locked on Windows.
        project.dir.listFiles()!!.filter { it.name != ".gradle" }.forEach {
            it.copyRecursively(
                File(copy.dir, it.name),
            )
        }
        listOf("gradlew", "app/build/viddik/loop/viddik").forEach { copy.file(it).setExecutable(true) }
        try {
            val foreign = copy.viddik("show", CARD)
            assertEquals(2, foreign.code, "$foreign")
            assertEquals(2, copy.viddik("list").code)

            copy.start()
            copy.edit(CARD_FILE, "Column {\n", "Column {\n        Text(\"in the copy\")\n")
            val answer = copy.viddik("show", CARD)
            assertEquals("rendered", answer.status, "$answer")
            assertTrue(copy.dir.path in answer.output, "$answer")
            assertArrayEquals(copy.recorded(CARD), copy.picture(CARD).readBytes())

            assertEquals(original, project.server()!!.pid())
            assertDrawsTheGolden()
            assertFalse(project.picture(CARD).readBytes().contentEquals(copy.picture(CARD).readBytes()))
        } finally {
            copy.viddik("stop")
        }
        assertEquals(original, project.server()!!.pid())
    }
}
