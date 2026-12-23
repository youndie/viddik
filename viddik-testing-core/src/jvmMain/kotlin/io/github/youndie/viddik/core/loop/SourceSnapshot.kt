package io.github.youndie.viddik.core.loop

import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest

/**
 * The content of everything a build could compile, at one moment.
 *
 * It answers two questions a picture's freshness hangs on, and answers them by content. Taken before
 * the build and again after the render, two equal snapshots say that no edit slipped in between, so
 * the picture is of the sources as they are; and against the last build that succeeded, it says which
 * files the picture is new because of — and whether Gradle is able to see that they changed
 * ([invisibleSince]).
 *
 * Timestamps are kept beside the content and only ever used to *distrust*: a file rewritten with the
 * same bytes between two snapshots makes them unequal, because what the build read in the meantime is
 * unknown.
 */
internal class SourceSnapshot(
    private val files: Map<String, Entry>,
) {
    class Entry(
        val hash: String,
        val size: Long,
        val modified: Long,
    )

    /** Names the sources a picture was made from: equal content, equal fingerprint, on any machine. */
    val fingerprint: String by lazy {
        val digest = sha256()
        files.toSortedMap().forEach { (path, entry) -> digest.update("$path\n${entry.hash}\n".encodeToByteArray()) }
        digest.hex().take(FINGERPRINT_LENGTH)
    }

    fun hashOf(path: String): String? = files[path]?.hash

    /** Whether nothing was written between the two, not even the same bytes again. */
    fun untouchedSince(before: SourceSnapshot): Boolean =
        files.keys == before.files.keys &&
            files.all { (path, now) ->
                val then = before.files.getValue(path)
                now.hash == then.hash && now.size == then.size && now.modified == then.modified
            }

    /** The files whose content differs from [before], those that appeared and those that went. */
    fun changedSince(before: SourceSnapshot): List<String> =
        (files.keys + before.files.keys).filter { files[it]?.hash != before.files[it]?.hash }.sorted()

    /**
     * Edits Gradle would miss: it recognises a changed file by its size and its timestamp, and only
     * then reads it. Content that changed under the same two — `cp -p`, `touch -r`, an archive
     * unpacked over the tree — is up to date to it, and the old classes would be drawn.
     */
    fun invisibleSince(before: SourceSnapshot): Set<String> =
        files
            .filter { (path, now) ->
                before.files[path]?.let { now.looksLike(it) && now.hash != it.hash } == true
            }.keys

    /** Whether [path] still has the size and the timestamp it has in [before]. */
    fun looksUnchanged(
        path: String,
        before: SourceSnapshot,
    ): Boolean {
        val then = before.files[path] ?: return false
        return files[path]?.looksLike(then) == true
    }

    private fun Entry.looksLike(other: Entry): Boolean = size == other.size && modified == other.modified

    internal companion object {
        private const val FINGERPRINT_LENGTH = 16
        private const val SOURCE_DIR = "src"
        private val ALWAYS_READ = setOf("kt", "java", "kts", "gradle", "properties", "toml", "lockfile")
        private val SKIPPED_DIRS = setOf("build", "node_modules")

        /**
         * Reads every file under a `src` directory of [roots], code and build files anywhere in them, plus
         * everything under [sourceDirs] — the module's own source directories, wherever they are.
         *
         * Build output, hidden directories and [excluded] (goldens, reports) stay out: they are not
         * what a picture is made from, and some of them change because one was made.
         */
        fun of(
            base: File,
            roots: List<File>,
            sourceDirs: List<File> = emptyList(),
            excluded: List<File> = emptyList(),
        ): SourceSnapshot {
            val skip = excluded.map { it.absoluteFile.toPath().normalize() }.toSet()
            val found = LinkedHashSet<Path>()
            roots.forEach { collect(it, skip, found, everything = false) }
            sourceDirs.forEach { collect(it, skip, found, everything = true) }
            val basePath = base.absoluteFile.toPath().normalize()
            return SourceSnapshot(
                found
                    .parallelStream()
                    .map { path -> nameOf(basePath, path) to read(path) }
                    .toList()
                    .mapNotNull { (name, entry) -> entry?.let { name to it } }
                    .toMap(),
            )
        }

        private fun collect(
            root: File,
            skip: Set<Path>,
            into: MutableSet<Path>,
            everything: Boolean,
        ) {
            val start = root.absoluteFile.toPath().normalize()
            if (!Files.isDirectory(start)) return
            Files.walkFileTree(
                start,
                object : SimpleFileVisitor<Path>() {
                    override fun preVisitDirectory(
                        dir: Path,
                        attrs: BasicFileAttributes,
                    ): FileVisitResult {
                        if (dir == start) return FileVisitResult.CONTINUE
                        val name = dir.fileName.toString()
                        val skipped = dir in skip || (!everything && (name in SKIPPED_DIRS || name.startsWith(".")))
                        return if (skipped) FileVisitResult.SKIP_SUBTREE else FileVisitResult.CONTINUE
                    }

                    override fun visitFile(
                        file: Path,
                        attrs: BasicFileAttributes,
                    ): FileVisitResult {
                        if (attrs.isRegularFile && (everything || file.isSource(start))) into.add(file)
                        return FileVisitResult.CONTINUE
                    }

                    // A file that vanished while the tree was walked is an edit like any other: the
                    // next snapshot does not have it, and the two come out unequal.
                    override fun visitFileFailed(
                        file: Path,
                        exc: IOException,
                    ): FileVisitResult = FileVisitResult.CONTINUE
                },
            )
        }

        private fun Path.isSource(root: Path): Boolean =
            fileName.toString().substringAfterLast('.', "") in ALWAYS_READ ||
                root.relativize(this).any { it.toString() == SOURCE_DIR }

        private fun nameOf(
            base: Path,
            path: Path,
        ): String = runCatching { base.relativize(path) }.getOrDefault(path).toString().replace(File.separatorChar, '/')

        private fun read(path: Path): Entry? =
            try {
                // The timestamp first: a write that lands between the two reads then belongs to a
                // later timestamp than the one kept, and the next snapshot differs.
                val attributes = Files.readAttributes(path, BasicFileAttributes::class.java)
                val bytes = Files.readAllBytes(path)
                Entry(hashOf(bytes), bytes.size.toLong(), attributes.lastModifiedTime().toMillis())
            } catch (gone: IOException) {
                null
            }
    }
}

internal fun sha256(): MessageDigest = MessageDigest.getInstance("SHA-256")

internal fun MessageDigest.hex(): String = digest().joinToString("") { "%02x".format(it) }

internal fun hashOf(bytes: ByteArray): String = sha256().apply { update(bytes) }.hex()
