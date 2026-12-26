package io.github.youndie.viddik.core.loop

import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * The warm half of the loop: a JVM that has Compose loaded, holds a connection to the module's Gradle
 * build, and draws one fixture per request. `viddikLoop` starts it and `ViddikLoopClient` talks to it.
 *
 * It is never anyone's child for long, so it looks after its own end: after [IDLE_SECONDS_KEY] without
 * a request, when its state file is gone or names another process (`clean`, a deleted worktree, a
 * second start), and on `stop`. It listens on the loopback interface only and answers whoever has the
 * token from that file and asks for the very directory it serves — a copied or reused directory
 * otherwise carries another worktree's address.
 */
public object ViddikLoopServer {
    private const val IDLE_SECONDS_KEY = "idle-seconds"
    private const val WATCH_MILLIS = 1_000L
    private const val WARM_UP_RENDERS = 5
    private const val STARTING_BUILD_SECONDS = 60L
    private const val DAEMON_SETTLES_MILLIS = 300L
    private const val POLL_MILLIS = 50L
    private const val TOKEN_BYTES = 16
    private const val SOCKET_TIMEOUT_MILLIS = 10_000
    private const val WRAPPER_PROPERTIES = "gradle/wrapper/gradle-wrapper.properties"
    private const val SCENE_REUSE_PROPERTY = "viddik.sceneReuse"

    /** Answered instead of a result when the next process, already starting, is the one to ask. */
    internal const val ASK_AGAIN: Int = 75

    /** Answered to a caller that asked for another directory, or without the token. */
    internal const val NOT_MINE: Int = 76

    @JvmStatic
    public fun main(args: Array<String>) {
        val files = LoopFiles(File(args[0]).canonicalFile)
        val log = LoopLog(files.log)
        try {
            Server(files, log).run()
        } catch (failure: Throwable) {
            log.failure(LoopLog.COULD_NOT_START, failure)
            exitProcess(1)
        }
    }

    private class Server(
        private val files: LoopFiles,
        private val log: LoopLog,
    ) {
        private val manifest = LoopManifest.read(files.manifest)
        private val identity = identityOf(files)
        private val wrapper = File(manifest.one("root"), WRAPPER_PROPERTIES)
        private val wrapperAtStart = wrapper.contentOrNull()
        private val idleNanos = TimeUnit.SECONDS.toNanos(manifest.one(IDLE_SECONDS_KEY).toLong())
        private val activity = LoopActivity()
        private val requests = Any()
        private val build =
            GradleLoopBuild(
                classpath = manifest.files("tooling"),
                rootDir = File(manifest.one("root")),
                gradleHome = File(manifest.one("gradle-home")),
                userHome = File(manifest.one("gradle-user-home")),
                javaHome = File(manifest.one("gradle-java-home")),
                locale = Locale.forLanguageTag(manifest.one("gradle-locale")),
                task = manifest.one("task"),
            )
        private val renderer =
            LoopRenderer(
                hot = manifest.files("hot"),
                outDir = files.out,
                designDir = File(manifest.one("design")),
                previewClasses = manifest.files("preview-classes"),
                testClasses = manifest.files("test-classes"),
            )
        private val session =
            LoopSession(
                build = build,
                renderer = renderer,
                sources = manifest::sources,
                memory = SourceMemory(files.memory),
                isOwnSource = manifest::isOwnSource,
                obsolete = ::obsolete,
            )
        private val socket = ServerSocket(0, 0, InetAddress.getLoopbackAddress())
        private val state =
            LoopState(
                port = socket.localPort,
                pid = ProcessHandle.current().pid(),
                token = ByteArray(TOKEN_BYTES).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) },
                identity = identity,
            )

        /** Set once the state file is no longer this process's to watch: the next one is starting. */
        @Volatile
        private var replaced = false

        fun run() {
            // One scene per render, whatever the module's runs use. A shared one outlives the render,
            // and with it a composition whose classes are gone by the time it is disposed of.
            System.setProperty(SCENE_REUSE_PROPERTY, "false")
            Generation.disableJarCaching()
            build.connect()
            state.write(files.state)
            log.line("serving ${files.dir} on port ${state.port}, pid ${state.pid}")
            watch()
            // Holding the lock, so that a request made meanwhile waits for a warm process instead of
            // paying for a cold one.
            thread(name = "viddik-loop-warm-up") {
                activity.during { synchronized(requests, ::warmUp) }
                log.line("warm")
            }
            while (true) {
                val caller = socket.accept()
                thread(name = "viddik-loop-request") { caller.use(::serve) }
            }
        }

        /**
         * The first render of a JVM takes over half a second and the fifth some 40 ms; the first build
         * over a new connection is as much slower than the next. The renders come first: the build
         * that started this process has just built the classes, and may still be running — asked for
         * another build now, Gradle would start a second daemon beside the one that is busy.
         */
        private fun warmUp() {
            try {
                renderer.names().firstOrNull()?.let { first -> repeat(WARM_UP_RENDERS) { renderer.draw(first) } }
            } catch (failure: Exception) {
                log.failure("warm-up", failure)
            }
            val patience = System.nanoTime() + TimeUnit.SECONDS.toNanos(STARTING_BUILD_SECONDS)
            while (files.starting.exists() && System.nanoTime() < patience) Thread.sleep(POLL_MILLIS)
            Thread.sleep(DAEMON_SETTLES_MILLIS)
            try {
                // Two builds, being the first of this process: see LoopSession.buildOf.
                session.warmUp()
            } catch (failure: Exception) {
                log.failure("warm-up", failure)
            }
            renderer.forget()
        }

        private fun watch() {
            thread(name = "viddik-loop-watch", isDaemon = true) {
                var missing = 0
                while (true) {
                    Thread.sleep(WATCH_MILLIS)
                    if (replaced) return@thread
                    // Twice, because on Windows a file somebody else is reading can be refused for a moment.
                    missing = if (LoopState.read(files.state)?.token == state.token) 0 else missing + 1
                    if (missing == 2) end("the state file is gone or another's")
                    if (activity.idleLongerThan(idleNanos)) end("idle")
                    if (activity.none && !daemonIsAlive()) end("the Gradle daemon is gone")
                }
            }
        }

        /**
         * The daemon of the last build. Whoever ended it — `./gradlew --stop`, a kill — wanted this
         * project's processes gone, and this one is no use to anybody without it. One that ends in the
         * middle of a request does not count: that request brings up the next.
         *
         * Known by its number alone. A start time read by another JVM is off by up to a second on Linux, and
         * a number given out again only means that this process ends by being idle instead.
         */
        private fun daemonIsAlive(): Boolean {
            val pid =
                runCatching {
                    files.daemon
                        .readText()
                        .trim()
                        .toLong()
                }.getOrNull() ?: return true
            return ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false)
        }

        private fun serve(caller: Socket) {
            caller.soTimeout = SOCKET_TIMEOUT_MILLIS
            val request =
                caller
                    .getInputStream()
                    .bufferedReader()
                    .readLine()
                    ?.split('\t') ?: return

            fun reply(
                code: Int,
                text: String,
            ) {
                caller.getOutputStream().write("$code\n$text".encodeToByteArray())
                caller.getOutputStream().flush()
                // Said in full before the process may end: an abrupt end takes unread bytes with it.
                caller.shutdownOutput()
            }
            val (token, dir, command) = request.takeIf { it.size >= REQUEST_FIELDS } ?: return
            val known = MessageDigest.isEqual(token.encodeToByteArray(), state.token.encodeToByteArray())
            if (!known || File(dir).canonicalFile != files.dir) {
                reply(NOT_MINE, "")
                return
            }
            activity.touch()
            // Not behind the lock: a build that hangs is exactly when somebody wants this to end.
            if (command == "stop") {
                try {
                    reply(0, "stopped\n")
                } finally {
                    end("asked to stop")
                }
            }
            if (command == "ping") {
                reply(0, "")
                return
            }
            activity.during {
                synchronized(requests) {
                    try {
                        val reply = answer(command, request.drop(REQUEST_FIELDS))
                        reply(reply.code, reply.text)
                        if (reply.last) end("cannot go on")
                        if (renderer.stuck) replace("a render never ended")
                    } catch (restart: LoopSession.Restart) {
                        replace(restart.reason) { reply(ASK_AGAIN, restart.reason) }
                    } catch (failure: Throwable) {
                        log.failure(command, failure)
                        reply(1, "failed: $failure (see ${files.log})\n")
                    }
                }
            }
        }

        private fun answer(
            command: String,
            arguments: List<String>,
        ): Reply {
            when (command) {
                "show" -> {
                    val answer = session.show(arguments.first())
                    session.save(answer, files.out)
                    return Reply(
                        answer.status.exitCode,
                        if (JSON in arguments) answer.json() else answer.text(),
                        last = answer.status == LoopAnswer.Status.STOPPED,
                    )
                }

                "list" -> {
                    val (names, failure) = session.list()
                    return Reply(
                        failure?.status?.exitCode ?: 0,
                        failure?.text() ?: names.joinToString("") { "$it\n" },
                        last = failure?.status == LoopAnswer.Status.STOPPED,
                    )
                }

                else -> {
                    return Reply(LoopAnswer.Status.NO_FIXTURE.exitCode, "unknown command: $command\n")
                }
            }
        }

        /**
         * Whether the build now describes another process than this one: a dependency, a JVM argument,
         * an option of `viddik { }`, or another viddik. Those are what the process *is*, so nothing
         * short of a new one will do.
         */
        private fun obsolete(): LoopSession.Obsolete? {
            if (wrapper.contentOrNull() != wrapperAtStart) {
                return LoopSession.Obsolete("The Gradle wrapper changed. Run viddikLoop again.", restart = false)
            }
            if (identityOf(files) != identity) {
                return LoopSession.Obsolete("the classpath or the settings changed", restart = true)
            }
            return null
        }

        /**
         * Ends with another process in this one's place. Ends in any case: nobody watches this one from
         * here on, so were a caller who has hung up to keep it from its last line, nothing would end it.
         */
        private fun replace(
            why: String,
            lastWords: () -> Unit = {},
        ): Nothing {
            log.line("restarting: $why")
            replaced = true
            try {
                files.state.delete()
                try {
                    LoopProcess.start(files)
                } catch (failure: IOException) {
                    log.failure(LoopLog.COULD_NOT_START, failure)
                }
                lastWords()
            } finally {
                exitProcess(0)
            }
        }

        private fun end(why: String): Nothing {
            log.line("ending: $why")
            if (LoopState.read(files.state)?.token == state.token) files.state.delete()
            exitProcess(0)
        }
    }

    internal const val JSON = "--json"
    private const val REQUEST_FIELDS = 3

    private class Reply(
        val code: Int,
        val text: String,
        /** Whether this process ends once it has said so. */
        val last: Boolean = false,
    )

    private fun File.contentOrNull(): String? = if (isFile) hashOf(readBytes()) else null

    /**
     * Everything this process was started with: its arguments, what is behind them, and the content of
     * the jars that could be rewritten in place. One from Gradle's own module cache cannot be, its path
     * carries its hash.
     */
    internal fun identityOf(files: LoopFiles): String {
        val digest = sha256()
        digest.update(files.serverArguments.readBytes())
        digest.update(files.manifest.readBytes())
        LoopManifest
            .read(files.manifest)
            .files("warm")
            .filter { it.isFile && GRADLE_MODULE_CACHE !in it.invariantSeparatorsPath }
            .forEach { digest.update(hashOf(it.readBytes()).encodeToByteArray()) }
        return digest.hex()
    }

    private const val GRADLE_MODULE_CACHE = "/modules-2/files-2.1/"
}

/** Opened for a line at a time: a log held open is a `build` directory Windows will not delete. */
internal class LoopLog(
    private val file: File,
) {
    @Synchronized
    fun line(text: String) {
        try {
            file.parentFile.mkdirs()
            file.appendText("$text\n")
        } catch (_: IOException) {
            // The log is where this would have been said, and a picture is worth more than a line in it.
        }
    }

    fun failure(
        during: String,
        failure: Throwable,
    ) = line("$during: ${failure.stackTraceToString()}")

    internal companion object {
        const val COULD_NOT_START = "could not start"
    }
}
