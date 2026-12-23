package io.github.youndie.viddik.gradle.loop

import java.io.File
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

private const val COMMAND_TIMEOUT_MINUTES = 15L
private const val WAIT_MILLIS = 100L

/**
 * A project of a stranger: two modules, the published plugin, a Gradle wrapper of its own. Everything
 * is done to it the way they would — files are edited, `gradlew` and the script are run.
 */
class LoopProject(
    val dir: File,
) {
    private val windows = System.getProperty("os.name").startsWith("Windows")
    private val loopDir = File(dir, "app/build/viddik/loop")

    /** When the JVM of this run started, by the same clock as the processes it is compared with. */
    private val startedAt =
        ProcessHandle
            .current()
            .info()
            .startInstant()
            .get()
            .toEpochMilli()

    class Result(
        val code: Int,
        val output: String,
    ) {
        /** The answer's first word. */
        val status: String get() = output.substringBefore(' ').substringBefore('\n').trim()

        override fun toString() = "exit $code\n$output"
    }

    fun create() {
        dir.deleteRecursively()
        val template = File(property("template"))
        template.walkTopDown().filter { it.isFile }.forEach { file ->
            val target = File(dir, file.relativeTo(template).path)
            target.parentFile.mkdirs()
            target.writeText(
                file
                    .readText()
                    // As checked out on Windows; the edits of the tests are written with this one.
                    .replace("\r\n", "\n")
                    .replace("@REPOSITORY@", File(property("repository")).toURI().toString())
                    .replace("@VIDDIK@", property("viddik"))
                    .replace("@KOTLIN@", property("kotlin"))
                    .replace("@KSP@", property("ksp"))
                    .replace("@COMPOSE@", property("compose")),
            )
        }
        val root = File(property("root"))
        listOf("gradlew", "gradlew.bat", "gradle/wrapper/gradle-wrapper.jar").forEach {
            File(root, it).copyTo(File(dir, it)).setExecutable(true)
        }
        // Not in the template, which is copied as text.
        font("viddik-testing-core/src/jvmTest/resources/fonts/blocks.ttf")
        // A checkout on Windows gives the shell script CRLF line endings; only the .bat is run there.
        wrapper.writeText(
            """
            distributionBase=GRADLE_USER_HOME
            distributionPath=wrapper/dists
            distributionUrl=https\://services.gradle.org/distributions/gradle-${property("gradle")}-bin.zip
            zipStoreBase=GRADLE_USER_HOME
            zipStorePath=wrapper/dists
            """.trimIndent() + "\n",
        )
    }

    val wrapper get() = File(dir, "gradle/wrapper/gradle-wrapper.properties")

    fun file(path: String) = File(dir, path)

    /** Puts a font of viddik's own where the project's is. */
    fun font(from: String) {
        File(property("root"), from).copyTo(file(FONT), overwrite = true)
    }

    fun edit(
        path: String,
        from: String,
        to: String,
    ) {
        val file = file(path)
        val text = file.readText()
        check(from in text) { "\"$from\" is not in $path:\n$text" }
        file.writeText(text.replace(from, to))
    }

    fun gradle(vararg arguments: String): Result {
        val script = File(dir, if (windows) "gradlew.bat" else "gradlew").path
        return run(listOf(script) + arguments + "--console=plain")
    }

    /** Starts the loop and expects it to start. */
    fun start(vararg more: String): Result {
        val result = gradle(":app:viddikLoop", *more)
        check(result.code == 0) { "viddikLoop: $result" }
        return result
    }

    fun viddik(vararg arguments: String): Result {
        val script = File(loopDir, if (windows) "viddik.bat" else "viddik").path
        return run((if (windows) listOf("cmd", "/c") else emptyList()) + script + arguments)
    }

    /** Asks as the script does, and is gone — abruptly, so that the answer cannot be written — before there is one. */
    fun hangUpAfterAsking(vararg request: String) {
        val lines = state.readLines().associate { it.substringBefore('\t') to it.substringAfter('\t') }
        Socket(InetAddress.getLoopbackAddress(), lines.getValue("port").toInt()).use { socket ->
            val line = listOf(lines.getValue("token"), loopDir.path) + request
            socket.getOutputStream().write("${line.joinToString("\t")}\n".encodeToByteArray())
            socket.getOutputStream().flush()
            // Long enough for the request to be read, and much shorter than a build.
            Thread.sleep(WAIT_MILLIS)
            socket.setSoLinger(true, 0)
        }
    }

    /** What `viddikRecord` makes of [fixture] now. */
    fun recorded(fixture: String): ByteArray {
        val result = gradle(":app:viddikRecord", "--component", fixture, "--force", "-q")
        check(result.code == 0) { "viddikRecord: $result" }
        return File(dir, "app/src/desktopTest/snapshots/${pictureName(fixture)}").readBytes()
    }

    fun picture(fixture: String) = File(loopDir, "out/${pictureName(fixture)}")

    val state get() = File(loopDir, "state")
    val log get() = File(loopDir, "loop.log").takeIf { it.isFile }?.readText().orEmpty()

    /** The process that is serving, as its state file names it. */
    fun server(): ProcessHandle? =
        state
            .takeIf { it.isFile }
            ?.readLines()
            ?.firstOrNull { it.startsWith("pid\t") }
            ?.substringAfter('\t')
            ?.toLong()
            ?.let { ProcessHandle.of(it).orElse(null) }

    /** The Gradle daemon of the last build. Null while the file is being written, too. */
    fun daemon(): ProcessHandle? =
        File(loopDir, "daemon")
            .readText()
            .trim()
            .toLongOrNull()
            ?.let { ProcessHandle.of(it).orElse(null) }

    /** Ends what this project started, and only that: a daemon that was there before is somebody else's. */
    fun end() {
        if (state.isFile) viddik("stop")
        if (File(loopDir, "daemon").isFile) {
            daemon()?.takeIf { it.startedByThisRun() }?.destroyForcibly()
        }
    }

    private fun ProcessHandle.startedByThisRun() =
        info().startInstant().map { it.toEpochMilli() > startedAt - CLOCK_SLACK_MILLIS }.orElse(false)

    private fun run(command: List<String>): Result {
        val output = File.createTempFile("command", ".txt", dir)
        try {
            val process =
                ProcessBuilder(command)
                    .directory(dir)
                    .redirectErrorStream(true)
                    .redirectOutput(output)
                    .apply {
                        environment()["JAVA_HOME"] = property("java")
                        // A daemon in a locale that is neither the process's nor most machines': were
                        // the loop to ask for its own, there would be a second daemon.
                        environment()["JAVA_OPTS"] = "-Duser.language=pt -Duser.country=BR"
                    }.start()
            process.outputStream.close()
            if (!process.waitFor(COMMAND_TIMEOUT_MINUTES, TimeUnit.MINUTES)) {
                process.destroyForcibly()
                error("$command did not end:\n${output.readText()}")
            }
            return Result(process.exitValue(), output.readText())
        } finally {
            output.delete()
        }
    }

    companion object {
        const val FONT = "app/src/desktopMain/resources/fonts/app.ttf"
        private const val CLOCK_SLACK_MILLIS = 2_000L

        fun property(name: String): String =
            System.getProperty("viddik.loopTest.$name")
                ?: error("viddik.loopTest.$name is not set: run the loopTest task")

        /** What the golden of a fixture is called, and the loop's picture after it. */
        private fun pictureName(fixture: String) = fixture.replace(" - ", "_").replace(" ", "_") + ".png"

        fun waitUntil(
            what: String,
            seconds: Long,
            condition: () -> Boolean,
        ) {
            val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds)
            while (!condition()) {
                check(System.nanoTime() < end) { "Waited $seconds s for: $what" }
                Thread.sleep(WAIT_MILLIS)
            }
        }
    }
}
