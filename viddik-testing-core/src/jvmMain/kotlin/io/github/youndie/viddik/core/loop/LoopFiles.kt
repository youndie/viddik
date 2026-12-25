package io.github.youndie.viddik.core.loop

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions

/**
 * What one module's loop keeps on disk, all of it under `build/viddik/loop`: so `clean` takes it away,
 * and so two worktrees of a project, or two modules, have nothing in common.
 */
internal class LoopFiles(
    val dir: File,
) {
    /** The `java` argument file the process is started with; written by `viddikLoopPrepare`. */
    val serverArguments = File(dir, "server.args")

    /** What is behind the classpath, see [LoopManifest]; written by `viddikLoopPrepare`. */
    val manifest = File(dir, "loop.txt")

    /** Who is serving this directory; written by the process, gone when it is. */
    val state = File(dir, "state")
    val log = File(dir, "loop.log")

    /** There while the Gradle build that started the process is still running, see `viddikLoop`. */
    val starting = File(dir, "starting")

    /** The Gradle daemon of the last build, by its pid; written by `viddikLoopPrepare`. */
    val daemon = File(dir, "daemon")

    /** What the loop's builds have read so far, over all its processes: [SourceMemory]. */
    val memory = File(dir, "seen")

    /** The pictures and the JSON beside them. */
    val out = File(dir, "out")
}

/** `key<TAB>value` lines, a key as often as it has values. */
internal class LoopManifest(
    lines: List<String>,
) {
    private val values: Map<String, List<String>> =
        lines
            .filter { it.isNotBlank() }
            .groupBy({ it.substringBefore('\t') }, { it.substringAfter('\t', "") })

    fun all(key: String): List<String> = values[key].orEmpty()

    fun one(key: String): String = optional(key) ?: error("The loop's manifest has no \"$key\": run viddikLoop again.")

    fun optional(key: String): String? = values[key]?.firstOrNull()

    fun files(key: String): List<File> = all(key).map(::File)

    /** The sources of the module and of everything it is built with, as they are now. */
    fun sources(): SourceSnapshot =
        SourceSnapshot.of(
            base = File(one("root")),
            roots = files("source-root"),
            sourceDirs = files("source-dir"),
            excluded = files("source-exclude"),
        )

    /**
     * Whether the file a [SourceSnapshot] calls [name] is one of the module's own sources, which its tasks
     * read, and not one the build itself may be made of: a script, a catalogue, a plugin in `buildSrc`.
     */
    fun isOwnSource(name: String): Boolean {
        val file = File(one("root")).resolve(name).normalize()
        return files("source-dir").any { file.startsWith(it.normalize()) }
    }

    internal companion object {
        fun read(file: File): LoopManifest = LoopManifest(file.readLines())
    }
}

/** Where a running process answers, and the proof that it is the one that was asked. */
internal class LoopState(
    val port: Int,
    val pid: Long,
    val token: String,
    /** What the process was started with, see [ViddikLoopServer.identityOf]. */
    val identity: String,
) {
    fun write(file: File) {
        val text = "port\t$port\npid\t$pid\ntoken\t$token\nidentity\t$identity\n"
        file.parentFile.mkdirs()
        val temporary = File(file.parentFile, "${file.name}.$pid")
        temporary.delete()
        // The token is what stands between another user of the machine and this process, so the file
        // is the owner's before there is anything in it.
        // Windows has no such permissions; there a user's directories are not another's to read.
        if ("posix" in temporary.toPath().fileSystem.supportedFileAttributeViews()) {
            Files.createFile(
                temporary.toPath(),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")),
            )
        }
        temporary.writeText(text)
        Files.move(
            temporary.toPath(),
            file.toPath(),
            StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE,
        )
    }

    internal companion object {
        fun read(file: File): LoopState? =
            runCatching {
                val manifest = LoopManifest(file.readLines())
                LoopState(
                    port = manifest.one("port").toInt(),
                    pid = manifest.one("pid").toLong(),
                    token = manifest.one("token"),
                    identity = manifest.one("identity"),
                )
            }.getOrNull()
    }
}
