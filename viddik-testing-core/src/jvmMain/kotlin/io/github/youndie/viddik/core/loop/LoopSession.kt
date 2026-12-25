package io.github.youndie.viddik.core.loop

import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Answers one request at a time, and never with a picture of anything but the sources as they are.
 *
 * The order is the guarantee. The previous picture is deleted first, so nothing that goes wrong later
 * leaves one behind; the sources are read before the build and once more after the render, and only if
 * nobody wrote to them in between is the picture theirs. If somebody did, the whole of it is done
 * again, a few times, and then the answer is [LoopAnswer.Status.STALE] rather than a guess.
 *
 * That holds as far as Gradle sees the edits. Those it cannot see are [SourceMemory]'s to refuse, and
 * where even that ends is said there.
 */
internal class LoopSession(
    private val build: LoopBuild,
    private val renderer: LoopDrawing,
    private val sources: () -> SourceSnapshot,
    private val memory: SourceMemory,
    /** Whether a file is only read by the tasks of a build, and never by the build that sets them up. */
    private val isOwnSource: (String) -> Boolean,
    /** Why this process cannot serve what the build now describes, or `null` when it can. */
    private val obsolete: () -> Obsolete? = { null },
) {
    /** The process has to end; [restart] when another one like it, started now, would do. */
    class Obsolete(
        val reason: String,
        val restart: Boolean,
    )

    /** Thrown instead of an answer: the request has to be made again, to the next process. */
    class Restart(
        val reason: String,
    ) : Exception(reason)

    /** The sources the last build was asked for. */
    private var built: SourceSnapshot? = null

    /** The sources the last picture was made from. */
    private var pictured: SourceSnapshot? = null

    /** Fixture to the hash of its last picture. */
    private val lastPictures = HashMap<String, String>()

    /** What Gradle took for the question being answered. */
    private var gradleNanos = 0L

    fun show(query: String): LoopAnswer {
        val started = System.nanoTime()
        gradleNanos = 0L

        fun answer(
            status: LoopAnswer.Status,
            fixture: String? = null,
            messages: List<String> = emptyList(),
            picture: LoopAnswer.Picture? = null,
        ) = LoopAnswer(
            status,
            fixture,
            messages,
            picture,
            gradleMillis = TimeUnit.NANOSECONDS.toMillis(gradleNanos),
            totalMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started),
        )

        renderer.forget()
        return when (val current = ofTheSourcesAsTheyAre(discard = renderer::forget) { draw(query) }) {
            is Refused -> {
                answer(current.status, messages = current.messages)
            }

            is Current -> {
                when (val drawn = current.value) {
                    is LoopDrawing.Drawn -> {
                        answer(
                            LoopAnswer.Status.RENDERED,
                            drawn.fixture,
                            picture = pictureOf(drawn, current.sources),
                        )
                    }

                    is LoopDrawing.NoPicture -> {
                        answer(drawn.status, drawn.fixture, drawn.messages)
                    }

                    else -> {
                        error("a build that succeeded was not drawn")
                    }
                }
            }
        }
    }

    /** Every fixture of the module as it is now, or the answer to why there is no list. */
    fun list(): Pair<List<String>, LoopAnswer?> =
        try {
            when (val current = ofTheSourcesAsTheyAre { renderer.names() }) {
                is Refused -> emptyList<String>() to LoopAnswer(current.status, messages = current.messages)
                is Current -> current.value to null
            }
        } catch (none: LoopDrawing.NoPicture) {
            emptyList<String>() to LoopAnswer(none.status, messages = none.messages)
        }

    /** A build for its own sake. An edit it compiles is one Gradle has read, so it goes the way of the others. */
    fun warmUp() {
        ofTheSourcesAsTheyAre { }
    }

    private sealed interface Outcome<out T>

    private class Current<T>(
        val value: T,
        val sources: SourceSnapshot,
    ) : Outcome<T>

    private class Refused(
        val status: LoopAnswer.Status,
        val messages: List<String>,
    ) : Outcome<Nothing>

    /**
     * Builds, does [work] with what was built, and gives the result out only if it is of the sources as
     * they are. The one way to a build in this class: each build is something Gradle has read, and an
     * edit can only be told from what it has read if every one of them is remembered.
     */
    private fun <T> ofTheSourcesAsTheyAre(
        discard: () -> Unit = {},
        work: () -> T,
    ): Outcome<T> {
        var before = sources()
        var moved = emptyList<String>()
        repeat(ATTEMPTS) {
            val hidden = memory.hiddenIn(before)
            if (hidden.isNotEmpty()) {
                return Refused(
                    LoopAnswer.Status.STALE,
                    listOf(
                        "Changed with the size and the timestamp kept, which Gradle takes for unchanged — " +
                            "`touch` and ask again:",
                    ) + hidden.map { "  $it" },
                )
            }
            memory.remember(before)

            val buildStarted = System.nanoTime()
            val outcome = buildOf(before)
            gradleNanos += System.nanoTime() - buildStarted

            val result =
                when (outcome) {
                    is LoopBuild.Failed -> {
                        Refused(outcome.status(), outcome.messages)
                    }

                    is LoopBuild.Built -> {
                        stopIfObsolete()?.let { return Refused(LoopAnswer.Status.STOPPED, listOf(it)) }
                        Current(work(), before)
                    }
                }
            val after = sources()
            if (after.untouchedSince(before)) return result
            discard()
            moved = after.changedSince(before)
            before = after
        }
        return Refused(
            LoopAnswer.Status.STALE,
            listOf("The sources changed during each of $ATTEMPTS builds. Ask again once they are written.") +
                moved.take(NAMES_SHOWN).map { "  $it" },
        )
    }

    /**
     * Builds twice when the build itself may have changed. Gradle decides whether its configuration cache
     * still holds before it lets go of what it remembers of the files, and `--no-watch-fs` only means
     * that second step. What it remembers is from the build before, and if that was somebody's in a
     * terminal, which watches, an edit the system has not reported yet is not in it: the old configuration
     * is used, and nothing says so. The first of the two builds has it forget, whatever else it does.
     *
     * Sources are not affected, being read by the tasks, after that.
     */
    private fun buildOf(sources: SourceSnapshot): LoopBuild.Outcome {
        val last = built
        built = sources
        if (last == null || !sources.touchedSince(last).all(isOwnSource)) build.run()
        return build.run()
    }

    /** The reason to stop for good; [Restart] when a new process is all it takes. */
    private fun stopIfObsolete(): String? {
        val obsolete = obsolete() ?: return null
        if (obsolete.restart) throw Restart(obsolete.reason)
        return obsolete.reason
    }

    /** A [LoopDrawing.Drawn], or the [LoopDrawing.NoPicture] that came instead. */
    private fun draw(query: String): Any =
        try {
            renderer.draw(query)
        } catch (none: LoopDrawing.NoPicture) {
            none
        }

    private fun pictureOf(
        drawn: LoopDrawing.Drawn,
        madeFrom: SourceSnapshot,
    ): LoopAnswer.Picture {
        val sha256 = hashOf(drawn.png.readBytes())
        val changedSources = pictured?.let(madeFrom::changedSince).orEmpty()
        pictured = madeFrom
        val previous = lastPictures.put(drawn.fixture, sha256)
        return LoopAnswer.Picture(
            png = drawn.png.absolutePath,
            sha256 = sha256,
            width = drawn.width,
            height = drawn.height,
            sources = madeFrom.fingerprint,
            changedSources = changedSources,
            changed = previous?.let { it != sha256 },
            design = drawn.design,
        )
    }

    private fun LoopBuild.Failed.status() =
        if (compile) LoopAnswer.Status.COMPILE_ERROR else LoopAnswer.Status.BUILD_ERROR

    /** The JSON of [answer] beside its picture, or alone where the picture would have been. */
    fun save(
        answer: LoopAnswer,
        outDir: File,
    ) {
        outDir.mkdirs()
        File(outDir, ANSWER_FILE).writeText(answer.json())
    }

    internal companion object {
        const val ANSWER_FILE = "answer.json"
        private const val ATTEMPTS = 3
        private const val NAMES_SHOWN = 10
    }
}
