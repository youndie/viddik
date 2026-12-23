package io.github.youndie.viddik.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters
import org.gradle.api.services.ServiceReference
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.UntrackedTask
import org.gradle.process.ExecOperations
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset
import java.util.Locale
import javax.inject.Inject

/**
 * Builds everything the module's fixtures run on and writes down what a process drawing them has to
 * be: its arguments, and which part of the classpath it may keep between edits.
 *
 * The loop runs this task before every picture, so what it writes also tells the running process
 * whether it is still the right one. A file is rewritten only when it differs, and none of them holds
 * the environment, which on a build machine is where the secrets are.
 */
@UntrackedTask(because = "It names the running Gradle daemon, and writing a few lines is cheaper than checking them.")
public abstract class ViddikLoopPrepareTask : DefaultTask() {
    /** The test runtime classpath, in order. Built because it is declared here; its content is not read. */
    @get:Internal
    public abstract val runtimeClasspath: ConfigurableFileCollection

    /** Absolute path of a resolved artifact → whether it is loaded anew for every picture. */
    @get:Internal
    public abstract val artifacts: MapProperty<String, Boolean>

    /** The jars the client needs, out of the same classpath. */
    @get:Internal
    public abstract val clientClasspath: ListProperty<String>

    /** `gradleTestKit()`: the Tooling API of the Gradle that is running, with everything it needs. */
    @get:Internal
    public abstract val toolingClasspath: ConfigurableFileCollection

    @get:Internal
    public abstract val jvmArguments: ListProperty<String>

    @get:Internal
    public abstract val javaExecutable: Property<String>

    /** The rest of `loop.txt`: keys the process reads, each with its values. */
    @get:Internal
    public abstract val settings: MapProperty<String, List<String>>

    @get:Internal
    public abstract val loopDir: DirectoryProperty

    @TaskAction
    public fun prepare() {
        val known = artifacts.get()
        // What is no artifact of a dependency is the module's own output, which every edit rewrites.
        val (hot, warm) = runtimeClasspath.files.partition { known[it.absolutePath] ?: true }
        val java = javaExecutable.get()
        val manifest =
            settings.get() +
                mapOf(
                    "java" to listOf(java),
                    "hot" to hot.map { it.absolutePath },
                    "warm" to warm.map { it.absolutePath },
                    "tooling" to toolingClasspath.files.map { it.absolutePath },
                    "gradle-java-home" to listOf(System.getProperty("java.home")),
                    "gradle-locale" to listOf(Locale.getDefault().toLanguageTag()),
                )
        val dir = loopDir.get().asFile
        dir.mkdirs()
        writeIfChanged(
            File(dir, "loop.txt"),
            manifest.toSortedMap().flatMap { (key, values) -> values.map { "$key\t$it" } }.joinToString("\n", "", "\n"),
        )
        val arguments = jvmArguments.get()
        val heap = if (arguments.any { it.startsWith("-Xmx") }) emptyList() else listOf(DEFAULT_HEAP)
        val classpath = warm.joinToString(File.pathSeparator) { it.absolutePath }
        writeArguments(File(dir, "server.args"), heap + arguments + listOf("-cp", classpath, SERVER_MAIN))
        writeArguments(
            File(dir, "client.args"),
            CLIENT_JVM_ARGUMENTS + listOf("-cp", clientClasspath.get().joinToString(File.pathSeparator), CLIENT_MAIN),
        )
        writeIfChanged(File(dir, "viddik"), unixScript(java))
        writeIfChanged(File(dir, "viddik.bat"), windowsScript(java))
        if (!File(dir, "viddik").setExecutable(true)) logger.info("viddik: could not make the script executable")
        writeIfChanged(File(dir, "daemon"), "${ProcessHandle.current().pid()}\n")
    }

    internal companion object {
        const val SERVER_MAIN = "io.github.youndie.viddik.core.loop.ViddikLoopServer"
        const val CLIENT_MAIN = "io.github.youndie.viddik.core.loop.ViddikLoopClient"

        /** What Gradle gives a test JVM that says nothing about its heap. */
        private const val DEFAULT_HEAP = "-Xmx512m"

        /** It lives for some fifty milliseconds, and an optimising compiler is no use to it. */
        private val CLIENT_JVM_ARGUMENTS = listOf("-Xshare:auto", "-XX:TieredStopAtLevel=1", "-XX:+UseSerialGC")

        private fun writeIfChanged(
            file: File,
            text: String,
            charset: Charset = Charsets.UTF_8,
        ) {
            val bytes = text.toByteArray(charset)
            if (!file.isFile || !file.readBytes().contentEquals(bytes)) file.writeBytes(bytes)
        }

        /** The launcher reads these in the platform's own encoding, whatever `file.encoding` says. */
        private fun writeArguments(
            file: File,
            arguments: List<String>,
        ) = writeIfChanged(
            file,
            arguments.joinToString("\n", "", "\n", transform = ::quotedArgument),
            Charset.forName(System.getProperty("native.encoding") ?: Charset.defaultCharset().name()),
        )

        /** One argument of a `java @file`: quoted, because a space or a `#` ends it otherwise. */
        internal fun quotedArgument(argument: String): String =
            "\"" + argument.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

        /**
         * Finds everything beside itself. A copied worktree brings its `build` along, and a script that
         * named a directory would go on asking the original's process for pictures.
         */
        internal fun unixScript(java: String): String =
            """
            |#!/bin/sh
            |case "${'$'}0" in */*) dir="${'$'}{0%/*}" ;; *) dir=. ;; esac
            |exec '${java.replace("'", "'\\''")}' "@${'$'}dir/client.args" "${'$'}dir" "${'$'}@"
            |
            """.trimMargin()

        /** `%~dp0` ends in a backslash, which would escape the quote after it; hence the dot. */
        internal fun windowsScript(java: String): String =
            "@echo off\r\n\"$java\" \"@%~dp0client.args\" \"%~dp0.\" %*\r\n"
    }
}

/** Starts the process [ViddikLoopPrepareTask] described, unless it is running already. */
@UntrackedTask(because = "It starts a process.")
public abstract class ViddikLoopTask : DefaultTask() {
    @get:Internal
    public abstract val loopDir: DirectoryProperty

    @get:Internal
    public abstract val javaExecutable: Property<String>

    /** How the script is named from the directory the build was started in. */
    @get:Internal
    public abstract val scriptPath: Property<String>

    @get:ServiceReference(STARTING_SERVICE)
    internal abstract val starting: Property<ViddikLoopStarting>

    @get:Inject
    internal abstract val execOperations: ExecOperations

    @TaskAction
    public fun start() {
        val dir = loopDir.get().asFile
        starting.get().mark(File(dir, "starting"))
        val output = ByteArrayOutputStream()
        val result =
            execOperations.exec { spec ->
                spec.commandLine(javaExecutable.get(), "@${File(dir, "client.args")}", dir.path, "start")
                spec.standardOutput = output
                spec.errorOutput = output
                spec.isIgnoreExitValue = true
            }
        if (result.exitValue != 0) throw GradleException(output.toString(Charsets.UTF_8).trim())
        logger.lifecycle(
            """
            |The viddik loop is running and warming up. Ask it with
            |  ${scriptPath.get()} show "<group> - <name>"
            |  ${scriptPath.get()} list
            |  ${scriptPath.get()} stop
            """.trimMargin(),
        )
    }

    internal companion object {
        const val STARTING_SERVICE = "viddikLoopStarting"
    }
}

/**
 * Says when the build that started a loop is over, which only the end of a build service does.
 *
 * The new process warms up by asking Gradle for a build. While this one is running its daemon is busy,
 * and Gradle would answer by starting a second daemon, to be paid for in memory ever after.
 */
public abstract class ViddikLoopStarting :
    BuildService<BuildServiceParameters.None>,
    AutoCloseable {
    private val markers = mutableListOf<File>()

    internal fun mark(file: File) {
        file.parentFile.mkdirs()
        file.writeText("")
        synchronized(markers) { markers += file }
    }

    override fun close() {
        synchronized(markers) { markers.forEach { it.delete() } }
    }
}
