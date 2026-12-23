package io.github.youndie.viddik.core.loop

import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.system.exitProcess

/**
 * The cold half: what the `viddik` script runs. It asks the process its directory belongs to and
 * prints the answer; it loads next to nothing, because it is started for every question.
 */
public object ViddikLoopClient {
    private const val USAGE =
        """viddik show "<group> - <name>" [--json]   draw one fixture from the sources as they are now
viddik list                              every fixture of the module
viddik stop                              end the process
"""
    private const val USAGE_ERROR = 2
    private const val START_TIMEOUT_MILLIS = 60_000L
    private const val POLL_MILLIS = 25L
    private const val STOP_TIMEOUT_SECONDS = 10L
    private const val MAX_RESTARTS = 3

    @JvmStatic
    public fun main(args: Array<String>) {
        val files = LoopFiles(File(args[0]).canonicalFile)
        val command = args.getOrNull(1)
        val rest = args.drop(2)
        val code =
            when {
                command == "start" -> start(files)
                command == "stop" -> stop(files)
                command == "list" -> ask(files, listOf("list"))
                command == "show" && rest.isNotEmpty() && !rest.first().startsWith("--") -> ask(files, args.drop(1))
                else -> say(USAGE, USAGE_ERROR)
            }
        System.out.flush()
        exitProcess(code)
    }

    private fun ask(
        files: LoopFiles,
        request: List<String>,
    ): Int {
        repeat(MAX_RESTARTS) {
            val state = LoopState.read(files.state) ?: return notRunning(files)
            val reply = send(files, state, request) ?: return notRunning(files)
            when (reply.first) {
                ViddikLoopServer.ASK_AGAIN -> if (!awaitStart(files)) return failedToStart(files)
                ViddikLoopServer.NOT_MINE -> return notRunning(files)
                else -> return say(reply.second, reply.first)
            }
        }
        return say("the process restarted $MAX_RESTARTS times and is out of date again; see ${files.log}\n", 1)
    }

    private fun start(files: LoopFiles): Int {
        val running = LoopState.read(files.state)
        if (running != null && send(files, running, listOf("ping"))?.first == 0) {
            if (running.identity == ViddikLoopServer.identityOf(files)) return 0
            stop(files)
        }
        files.state.delete()
        files.log.delete()
        // This runs inside the build that has just compiled the module, and before anybody is told that
        // the loop is there: what that build read is known before the first edit that could hide it.
        SourceMemory(files.memory).remember(LoopManifest.read(files.manifest).sources())
        val process = LoopProcess.start(files)
        if (awaitStart(files, process)) return 0
        val said = if (process.isAlive) "" else process.errorStream.readBytes().decodeToString()
        process.destroyForcibly()
        return failedToStart(files, said)
    }

    private fun stop(files: LoopFiles): Int {
        val state = LoopState.read(files.state) ?: return say("not running\n", 0)
        val reply = send(files, state, listOf("stop"))
        if (reply == null || reply.first == ViddikLoopServer.NOT_MINE) {
            files.state.delete()
            return say("not running\n", 0)
        }
        // Only a process that has just answered with the right token is the one this pid names.
        ProcessHandle.of(state.pid).ifPresent { process ->
            try {
                process.onExit().get(STOP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            } catch (_: TimeoutException) {
                process.destroyForcibly()
            }
        }
        return say(reply.second, 0)
    }

    /** `null` when nobody is there. */
    private fun send(
        files: LoopFiles,
        state: LoopState,
        request: List<String>,
    ): Pair<Int, String>? =
        try {
            Socket(InetAddress.getLoopbackAddress(), state.port).use { socket ->
                val line = (listOf(state.token, files.dir.path) + request).joinToString("\t") { it.replace('\n', ' ') }
                socket.getOutputStream().write("$line\n".encodeToByteArray())
                socket.getOutputStream().flush()
                val reply = socket.getInputStream().readBytes().decodeToString()
                reply.substringBefore('\n').toIntOrNull()?.let { it to reply.substringAfter('\n') }
            }
        } catch (nobody: IOException) {
            null
        }

    private fun awaitStart(
        files: LoopFiles,
        process: Process? = null,
    ): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(START_TIMEOUT_MILLIS)
        while (System.nanoTime() < deadline) {
            if (LoopState.read(files.state) != null) return true
            if (process?.isAlive == false) return false
            // The next process is started by the last one, and this is all there is to see of it.
            if (process == null && LoopLog.COULD_NOT_START in
                files.log
                    .takeIf(File::isFile)
                    ?.readText()
                    .orEmpty()
            ) {
                return false
            }
            Thread.sleep(POLL_MILLIS)
        }
        return false
    }

    private fun notRunning(files: LoopFiles): Int {
        val task = runCatching { LoopManifest.read(files.manifest).one("start-task") }.getOrDefault("viddikLoop")
        return say("not running: start it with ./gradlew $task\n", USAGE_ERROR)
    }

    private fun failedToStart(
        files: LoopFiles,
        said: String = "",
    ): Int {
        val log = runCatching { files.log.readText() }.getOrDefault("")
        val why = (said + log).lines().take(LOG_LINES).joinToString("\n")
        return say("the process did not start (${files.log}):\n$why\n", 1)
    }

    private fun say(
        text: String,
        code: Int,
    ): Int {
        // UTF-8 whatever the console's code page: a fixture may be named in any alphabet, and what
        // reads this is more often a program than a person.
        System.out.write(text.encodeToByteArray())
        return code
    }

    private const val LOG_LINES = 20
}

/** Starts the serving process of a directory, detached from whoever asks. */
internal object LoopProcess {
    /**
     * Whoever started it may read the error stream, for a process that dies before it has a log, and
     * loses it by ending. The other two are nobody's: an inherited one would keep the terminal — or the
     * program waiting for the end of its output — until this process ends.
     */
    fun start(files: LoopFiles): Process {
        val manifest = LoopManifest.read(files.manifest)
        return ProcessBuilder(manifest.one("java"), "@${files.serverArguments.path}", files.dir.path)
            .directory(File(manifest.one("working-dir")))
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .start()
            .also { it.outputStream.close() }
    }
}
