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
 */
internal class LoopSession(
    private val build: LoopBuild,
    private val renderer: LoopDrawing,
    private val sources: () -> SourceSnapshot,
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

    /** The sources as last read. Gradle has seen them, or something later. */
    private var seen: SourceSnapshot? = null

    /** Files whose last edit Gradle cannot see, each until its size or its timestamp moves. */
    private val hidden = sortedSetOf<String>()

    /** The sources the last picture was made from. */
    private var pictured: SourceSnapshot? = null

    /** Fixture to the hash of its last picture. */
    private val lastPictures = HashMap<String, String>()

    fun show(query: String): LoopAnswer {
        val started = System.nanoTime()
        var gradleNanos = 0L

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
        var before = readSources()
        var moved = emptyList<String>()
        repeat(ATTEMPTS) {
            if (hidden.isNotEmpty()) {
                return answer(
                    LoopAnswer.Status.STALE,
                    messages =
                        listOf(
                            "Changed with the size and the timestamp kept, which Gradle takes for unchanged — " +
                                "`touch` and ask again:",
                        ) + hidden.map { "  $it" },
                )
            }

            val buildStarted = System.nanoTime()
            val outcome = build.run()
            gradleNanos += System.nanoTime() - buildStarted

            val drawn =
                if (outcome is LoopBuild.Built) {
                    stopIfObsolete()?.let { return answer(LoopAnswer.Status.STOPPED, messages = listOf(it)) }
                    draw(query)
                } else {
                    null
                }

            val after = readSources()
            if (after.untouchedSince(before)) {
                if (outcome is LoopBuild.Failed) return answer(outcome.status(), messages = outcome.messages)
                return when (drawn) {
                    is LoopDrawing.Drawn -> {
                        answer(LoopAnswer.Status.RENDERED, drawn.fixture, picture = pictureOf(drawn, after))
                    }

                    is LoopDrawing.NoPicture -> {
                        answer(drawn.status, drawn.fixture, drawn.messages)
                    }

                    else -> {
                        error("a build that succeeded was not drawn")
                    }
                }
            }
            renderer.forget()
            moved = after.changedSince(before)
            before = after
        }
        return answer(
            LoopAnswer.Status.STALE,
            messages =
                listOf("The sources changed during each of $ATTEMPTS builds. Ask again once they are written.") +
                    moved.take(NAMES_SHOWN).map { "  $it" },
        )
    }

    private fun readSources(): SourceSnapshot {
        val now = sources()
        seen?.let { before ->
            hidden.removeIf { !now.looksUnchanged(it, before) }
            hidden += now.invisibleSince(before)
        }
        seen = now
        return now
    }

    /** Every fixture of the module as it is now, or the answer to why there is no list. */
    fun list(): Pair<List<String>, LoopAnswer?> {
        val outcome = build.run()
        if (outcome is LoopBuild.Failed) {
            return emptyList<String>() to LoopAnswer(outcome.status(), messages = outcome.messages)
        }
        stopIfObsolete()?.let {
            return emptyList<String>() to LoopAnswer(LoopAnswer.Status.STOPPED, messages = listOf(it))
        }
        return try {
            renderer.names() to null
        } catch (none: LoopDrawing.NoPicture) {
            emptyList<String>() to LoopAnswer(none.status, messages = none.messages)
        }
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
