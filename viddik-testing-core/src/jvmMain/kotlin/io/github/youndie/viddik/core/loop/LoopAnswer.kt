package io.github.youndie.viddik.core.loop

import java.util.Locale

/**
 * One answer of the loop, as text for whoever reads the terminal and as JSON for whoever does not.
 *
 * Only [Status.RENDERED] comes with a picture. Everything else says why there is none, and by then the
 * previous picture is gone from its path: an answer nobody read closely must not leave a file there
 * that looks like the new one.
 */
internal class LoopAnswer(
    val status: Status,
    val fixture: String? = null,
    val messages: List<String> = emptyList(),
    val picture: Picture? = null,
    val gradleMillis: Long? = null,
    val totalMillis: Long? = null,
) {
    enum class Status(
        val label: String,
        val exitCode: Int,
    ) {
        RENDERED("rendered", 0),

        /** A compiler refused the sources. */
        COMPILE_ERROR("compile-error", 1),

        /** Gradle failed for another reason: a build script, a dependency, a task. */
        BUILD_ERROR("build-error", 1),

        /** The fixture threw. */
        RENDER_ERROR("render-error", 1),

        /** The sources kept changing under the build, or changed in a way Gradle cannot see. */
        STALE("stale", 1),

        /** No fixture, or more than one, answers to the name. */
        NO_FIXTURE("no-fixture", 2),

        /** The process cannot go on with what it was started with, and has ended. */
        STOPPED("stopped", 2),
    }

    class Picture(
        val png: String,
        val sha256: String,
        val width: Int,
        val height: Int,
        /** [SourceSnapshot.fingerprint] of the sources it was made from. */
        val sources: String,
        /** What is different in those sources since the last picture this process made of anything. */
        val changedSources: List<String>,
        /** Whether it differs from the last picture of this fixture; `null` when there was none. */
        val changed: Boolean?,
        val design: Design?,
    )

    class Design(
        val status: String,
        val reference: String,
        val mismatchPercent: Double,
        val tolerancePercent: Double,
        val referenceWidth: Int,
        val referenceHeight: Int,
        val diff: String?,
        val crop: String?,
    )

    fun text(): String =
        buildString {
            append(status.label)
            fixture?.let { append("  $it") }
            picture?.let { append("  ${it.width}x${it.height}") }
            append('\n')
            picture?.let { appendPicture(it) }
            messages.forEach { append("  $it\n") }
            totalMillis?.let { total ->
                append("  time     $total ms")
                gradleMillis?.let { append(" (Gradle $it)") }
                append('\n')
            }
        }

    private fun StringBuilder.appendPicture(picture: Picture) {
        append("  png      ${picture.png}\n")
        append(
            "  picture  " +
                when (picture.changed) {
                    null -> "the first one of this fixture"
                    true -> "changed"
                    false -> "the same as before, pixel for pixel"
                } + "\n",
        )
        append("  sources  ${picture.sources}")
        if (picture.changedSources.isNotEmpty()) {
            append(", new since the last picture: ")
            append(picture.changedSources.take(NAMES_SHOWN).joinToString())
            if (picture.changedSources.size > NAMES_SHOWN) append(", +${picture.changedSources.size - NAMES_SHOWN}")
        }
        append('\n')
        picture.design?.let { design ->
            append("  design   ${percent(design.mismatchPercent)}% of the pixels differ from ${design.reference}")
            append(" (${design.status}, tolerance ${design.tolerancePercent}%)\n")
            if (design.status == SIZE) {
                append("           the design is ${design.referenceWidth}x${design.referenceHeight}\n")
            }
            design.crop?.let { append("           side by side: $it\n") }
        }
    }

    fun json(): String =
        buildString {
            append("{\n  \"status\": ${status.label.quoted()}")
            fixture?.let { append(",\n  \"fixture\": ${it.quoted()}") }
            append(",\n  \"messages\": ${messages.array()}")
            picture?.let { picture ->
                append(",\n  \"png\": ${picture.png.quoted()}")
                append(",\n  \"pngSha256\": ${picture.sha256.quoted()}")
                append(",\n  \"width\": ${picture.width}")
                append(",\n  \"height\": ${picture.height}")
                append(",\n  \"sources\": ${picture.sources.quoted()}")
                append(",\n  \"changedSources\": ${picture.changedSources.array()}")
                append(",\n  \"pictureChanged\": ${picture.changed}")
                append(",\n  \"design\": ${picture.design?.json()}")
            }
            gradleMillis?.let { append(",\n  \"gradleMillis\": $it") }
            totalMillis?.let { append(",\n  \"totalMillis\": $it") }
            append("\n}\n")
        }

    private fun Design.json(): String =
        "{ \"status\": ${status.quoted()}, \"mismatchPercent\": ${percent(mismatchPercent)}, " +
            "\"tolerancePercent\": $tolerancePercent, \"reference\": ${reference.quoted()}, " +
            "\"referenceWidth\": $referenceWidth, \"referenceHeight\": $referenceHeight, " +
            "\"diff\": ${diff?.quoted()}, \"crop\": ${crop?.quoted()} }"

    internal companion object {
        const val SIZE = "size"
        private const val NAMES_SHOWN = 5
        private const val FIRST_PRINTABLE = 0x20

        private fun percent(value: Double): String = "%.2f".format(Locale.ROOT, value)

        private fun List<String>.array(): String = joinToString(prefix = "[", postfix = "]") { it.quoted() }

        private fun String.quoted(): String =
            buildString {
                append('"')
                this@quoted.forEach { character ->
                    when {
                        character == '"' -> append("\\\"")
                        character == '\\' -> append("\\\\")
                        character == '\n' -> append("\\n")
                        character == '\t' -> append("\\t")
                        character.code < FIRST_PRINTABLE -> append("\\u%04x".format(Locale.ROOT, character.code))
                        else -> append(character)
                    }
                }
                append('"')
            }
    }
}
