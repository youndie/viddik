package io.github.youndie.viddik.core.loop

import java.io.File

/**
 * Every version of every source a build of the loop may have read, and through it the edits Gradle
 * would miss.
 *
 * Gradle recognises a changed file by its size and its timestamp, and only then reads it. Content put
 * in the place of a version it has read, under that version's size and timestamp — `cp -p`, `touch -r`,
 * an archive unpacked over the tree — is up to date to it, and the old classes would be drawn.
 *
 * What it knows is what the loop's own builds were given: the sources are remembered before each of
 * them, whatever it was for. A version that only somebody else's build read is not known here, and one
 * that came and went while a single build was running is not either.
 *
 * Kept in [file] as well, because Gradle's memory outlives this process, and the next one has to know
 * what the builds of this one read.
 */
internal class SourceMemory(
    private val file: File,
) {
    /** Path, size and timestamp, to the hash of the content that was there under them. */
    private val versions = HashMap<String, String>()

    init {
        if (file.isFile) {
            file.readLines().forEach { line ->
                val hash = line.substringBefore(SEPARATOR, "")
                // A line cut short by the end of a process is one version less, or one of a file that is not there.
                if (hash.length == HASH_LENGTH) versions.putIfAbsent(line.substring(HASH_LENGTH + 1), hash)
            }
        }
    }

    /** The files of [now] whose content is not what was read under the same size and timestamp. */
    fun hiddenIn(now: SourceSnapshot): List<String> =
        now.files
            .filter { (path, entry) -> versions[keyOf(path, entry)].let { it != null && it != entry.hash } }
            .keys
            .sorted()

    /** Called with the sources a build is about to read. The first content under a timestamp is the one Gradle has. */
    fun remember(now: SourceSnapshot) {
        val added = StringBuilder()
        now.files.forEach { (path, entry) ->
            val key = keyOf(path, entry)
            if (versions.putIfAbsent(key, entry.hash) == null) added.append("\n${entry.hash}$SEPARATOR$key")
        }
        if (added.isEmpty()) return
        file.parentFile.mkdirs()
        file.appendText(added.toString())
    }

    private fun keyOf(
        path: String,
        entry: SourceSnapshot.Entry,
    ) = "${entry.size}$SEPARATOR${entry.modified}$SEPARATOR$path"

    private companion object {
        const val SEPARATOR = '\t'
        const val HASH_LENGTH = 64
    }
}
