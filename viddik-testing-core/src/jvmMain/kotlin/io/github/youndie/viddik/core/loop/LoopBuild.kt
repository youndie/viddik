package io.github.youndie.viddik.core.loop

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.OutputStream
import java.lang.reflect.InvocationTargetException
import java.net.URLClassLoader
import java.util.Locale

/** Brings the module's classes and resources up to date with its sources. */
internal fun interface LoopBuild {
    fun run(): Outcome

    sealed interface Outcome

    data object Built : Outcome

    /** [compile] when a compiler refused the sources, as opposed to the build itself being broken. */
    class Failed(
        val compile: Boolean,
        val messages: List<String>,
    ) : Outcome
}

/**
 * The module's own Gradle build, asked for over the Tooling API: the same daemon a terminal would use,
 * without starting a client JVM for every edit.
 *
 * Gradle does the compiling on purpose. It knows what depends on what — an `inline` body in another
 * file, a constant folded into its callers, a sibling module, KSP, resources — and a loop that
 * compiled the edited file by itself would be faster and would, for some of those, quietly draw the
 * old picture.
 *
 * The API comes from the Gradle that runs the build ([classpath] is `gradleTestKit()`), so no version
 * has to match and no repository has to be added; it lives in a loader of its own because it brings
 * its own Kotlin. Reflection is the price: eight calls, all of them public API since Gradle 1.
 */
internal class GradleLoopBuild(
    classpath: List<File>,
    private val rootDir: File,
    private val gradleHome: File,
    private val userHome: File,
    private val javaHome: File,
    private val locale: Locale,
    private val task: String,
) : LoopBuild,
    Closeable {
    private val loader =
        URLClassLoader(classpath.map { it.toURI().toURL() }.toTypedArray(), ClassLoader.getPlatformClassLoader())
    private var connection: Any? = null

    /** Fails now, with a sentence, on a Gradle whose Tooling API is not there. */
    fun connect() {
        try {
            withLoader { connection ?: open().also { connection = it } }
        } catch (missing: ReflectiveOperationException) {
            throw IllegalStateException(UNUSABLE, missing)
        } catch (missing: LinkageError) {
            throw IllegalStateException(UNUSABLE, missing)
        }
    }

    override fun run(): LoopBuild.Outcome {
        val first = attempt()
        if (first !is Attempt.Lost) return (first as Attempt.Finished).outcome
        // The daemon went away — killed, or out of memory — which says nothing about the sources. A
        // new connection starts another one.
        close()
        return when (val second = attempt()) {
            is Attempt.Finished -> second.outcome
            is Attempt.Lost -> LoopBuild.Failed(compile = false, messages = listOf(second.reason))
        }
    }

    private sealed interface Attempt {
        class Finished(
            val outcome: LoopBuild.Outcome,
        ) : Attempt

        class Lost(
            val reason: String,
        ) : Attempt
    }

    private fun attempt(): Attempt {
        connect()
        val errors = ByteArrayOutputStream()
        return try {
            withLoader { launch(errors) }
            Attempt.Finished(LoopBuild.Built)
        } catch (wrapped: InvocationTargetException) {
            val failure = wrapped.targetException
            val text = errors.toString(Charsets.UTF_8)
            if (failure.javaClass.name == BUILD_EXCEPTION) {
                Attempt.Finished(failureIn(text.ifBlank { rootMessage(failure) }))
            } else {
                Attempt.Lost(rootMessage(failure))
            }
        }
    }

    private fun open(): Any {
        val connectorType = loader.loadClass("$API.GradleConnector")
        val connector = connectorType.getMethod("newConnector").invoke(null)
        connectorType.getMethod("forProjectDirectory", File::class.java).invoke(connector, rootDir)
        connectorType.getMethod("useInstallation", File::class.java).invoke(connector, gradleHome)
        connectorType.getMethod("useGradleUserHomeDir", File::class.java).invoke(connector, userHome)
        return connectorType.getMethod("connect").invoke(connector)
    }

    private fun launch(errors: OutputStream) {
        val launcherType = loader.loadClass("$API.BuildLauncher")
        val launcher = loader.loadClass("$API.ProjectConnection").getMethod("newBuild").invoke(connection)

        fun call(
            name: String,
            type: Class<*>,
            value: Any,
        ) = launcherType.getMethod(name, type).invoke(launcher, value)
        call("forTasks", Array<String>::class.java, arrayOf(task))
        // Without watching the file system, Gradle looks at the files itself. Watching, it takes a file for
        // unchanged until the system has told it otherwise, and on a busy machine that can come after the
        // build has begun: the edit is not compiled, and the old picture passes for a new one.
        call("withArguments", Array<String>::class.java, arrayOf("--quiet", "--console=plain", "--no-watch-fs"))
        // The JVM of the daemon that is already running. Another one, equally good, would mean a
        // second daemon with nothing warm in it.
        call("setJavaHome", File::class.java, javaHome)
        call("setStandardError", OutputStream::class.java, errors)
        call("setStandardOutput", OutputStream::class.java, OutputStream.nullOutputStream())
        launcherType.getMethod("run").invoke(launcher)
    }

    /**
     * With the daemon's locale as this JVM's: Gradle takes a daemon in another locale for another
     * daemon, and this process has the one the pictures are drawn in. Nothing is drawn meanwhile.
     */
    private fun <T> withLoader(block: () -> T): T {
        val thread = Thread.currentThread()
        val loaderBefore = thread.contextClassLoader
        val localeBefore = Locale.getDefault()
        thread.contextClassLoader = loader
        Locale.setDefault(locale)
        try {
            return block()
        } finally {
            Locale.setDefault(localeBefore)
            thread.contextClassLoader = loaderBefore
        }
    }

    override fun close() {
        val open = connection ?: return
        connection = null
        try {
            withLoader { loader.loadClass("$API.ProjectConnection").getMethod("close").invoke(open) }
        } catch (_: ReflectiveOperationException) {
            // It threw while closing: a connection that is broken already, and is being let go of.
        }
    }

    internal companion object {
        private const val API = "org.gradle.tooling"
        private const val BUILD_EXCEPTION = "$API.BuildException"
        private const val UNUSABLE =
            "This Gradle does not offer the Tooling API the loop builds through. It is tested with Gradle 8.14 to 9.9."
        private const val COMPILER_ERROR = "e: "
        private const val MAX_MESSAGES = 20

        private fun rootMessage(failure: Throwable): String {
            val root = generateSequence(failure) { it.cause }.last()
            return root.message ?: root.toString()
        }

        /**
         * What Gradle printed, as an answer: the compiler's own lines when there are any, and
         * otherwise what Gradle says went wrong — without the advice it ends every failure with.
         */
        internal fun failureIn(output: String): LoopBuild.Failed {
            val lines = output.lines().map(String::trimEnd)
            val compiler = lines.filter { it.startsWith(COMPILER_ERROR) }.map(::withPlainPath).distinct()
            if (compiler.isNotEmpty()) return LoopBuild.Failed(compile = true, messages = compiler.take(MAX_MESSAGES))
            val said =
                lines
                    .dropWhile { !it.startsWith("* What went wrong") }
                    .drop(1)
                    .takeWhile { !it.startsWith("* Try") }
                    .filter(String::isNotBlank)
            return LoopBuild.Failed(
                compile = false,
                messages = said.ifEmpty { lines.filter(String::isNotBlank) }.take(MAX_MESSAGES),
            )
        }

        /** `e: file:///home/me/A.kt:3:5 …` → `e: /home/me/A.kt:3:5 …`, and `C:/…` on Windows. */
        private fun withPlainPath(line: String): String =
            line
                .replaceFirst(Regex("^e: file:///(?=[A-Za-z]:/)"), COMPILER_ERROR)
                .replaceFirst("e: file://", COMPILER_ERROR)
    }
}
