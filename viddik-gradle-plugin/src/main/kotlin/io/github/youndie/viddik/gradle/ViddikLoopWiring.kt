package io.github.youndie.viddik.gradle

import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.artifacts.Configuration
import org.gradle.api.artifacts.component.ComponentIdentifier
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.gradle.api.file.FileCollection
import org.gradle.api.tasks.testing.Test
import org.gradle.language.base.plugins.LifecycleBasePlugin
import org.gradle.util.GradleVersion
import org.jetbrains.kotlin.gradle.dsl.KotlinProjectExtension
import java.io.File

internal const val LOOP_TASK = "viddikLoop"
internal const val LOOP_PREPARE_TASK = "viddikLoopPrepare"

private const val LOOP_DIR = "viddik/loop"
private const val VIDDIK_GROUP = "io.github.youndie.viddik"
private const val COMPOSE_RESOURCES = "components-resources"
private const val IDLE_PROPERTY = "viddik.loopIdleSeconds"
private const val IDLE_SECONDS = "900"

/** The oldest Gradle this version of the Kotlin plugin runs on, and so the oldest the loop is tested with. */
private const val OLDEST_GRADLE = "8.14"

/** Up front, like the plugin's other tasks, so that a build script can name them. */
internal fun Project.registerLoopTasks() {
    tasks.register(LOOP_PREPARE_TASK, ViddikLoopPrepareTask::class.java) {
        it.description = "Builds what the fixtures run on and describes it to the viddik loop."
    }
    tasks.register(LOOP_TASK, ViddikLoopTask::class.java) {
        it.group = LifecycleBasePlugin.VERIFICATION_GROUP
        it.description = "Starts a process that draws a fixture from the current sources in about a second."
    }
}

/**
 * Tells `viddikLoop` and the task it builds through what the module is.
 *
 * Neither changes anything else in the module: they read what `viddikRecord` was configured with, so
 * that a picture of the loop is drawn in the JVM a golden is.
 */
internal fun Project.wireLoop(
    recordTask: String,
    runtime: Configuration,
    runtimeClasspath: FileCollection,
    mainClasses: FileCollection,
    testClasses: FileCollection,
    designDir: String,
    snapshotsDir: String,
    reportsDir: String,
    designProperties: Map<String, String>,
) {
    val record = tasks.named(recordTask, Test::class.java)
    val loopDirectory = layout.buildDirectory.dir(LOOP_DIR)
    val java =
        provider {
            record
                .get()
                .javaLauncher.orNull
                ?.executablePath
                ?.asFile
                ?.absolutePath
                ?: File(System.getProperty("java.home"), "bin/java").path
        }
    val prepare = tasks.named(LOOP_PREPARE_TASK, ViddikLoopPrepareTask::class.java)
    prepare.configure { task ->
        requireSupportedGradle()
        val resolved = runtime.incoming.resolutionResult.rootComponent
        val artifacts = runtime.incoming.artifacts.resolvedArtifacts
        task.dependsOn(runtimeClasspath)
        task.runtimeClasspath.from(runtimeClasspath)
        task.artifacts.set(
            artifacts.zip(resolved) { found, root ->
                val kept = keptComponents(root)
                found.associate { it.file.absolutePath to (it.id.componentIdentifier !in kept) }
            },
        )
        task.clientClasspath.set(
            artifacts.zip(resolved) { found, root ->
                val needed = componentsNamed(root) { it.startsWith("viddik-testing-core") || it == "kotlin-stdlib" }
                found.filter { it.id.componentIdentifier in needed }.map { it.file.absolutePath }
            },
        )
        task.toolingClasspath.from(configurations.detachedConfiguration(dependencies.gradleTestKit()))
        task.jvmArguments.set(
            provider {
                loopArguments(record.get().allJvmArgs.filterNotNull()) +
                    designProperties.map { (key, value) -> "-D$key=$value" }
            },
        )
        task.javaExecutable.set(java)
        task.loopDir.set(loopDirectory)
        val gradleHome =
            gradle.gradleHomeDir
                ?: throw GradleException("The viddik loop needs a Gradle installation to build with.")
        val sources =
            extensions.getByType(KotlinProjectExtension::class.java).sourceSets.flatMap {
                it.kotlin.srcDirs + it.resources.srcDirs
            }
        val buildDir = layout.buildDirectory.get().asFile
        task.settings.putAll(
            mapOf(
                "root" to listOf(rootDir.absolutePath),
                "gradle-home" to listOf(gradleHome.absolutePath),
                "gradle-user-home" to listOf(gradle.gradleUserHomeDir.absolutePath),
                "task" to listOf(task.path),
                "start-task" to listOf(task.path.removeSuffix(LOOP_PREPARE_TASK) + LOOP_TASK),
                "working-dir" to listOf(record.get().workingDir.absolutePath),
                "design" to listOf(file(designDir).absolutePath),
                "source-root" to
                    (
                        rootProject.allprojects.map { it.projectDir } + rootDir +
                            gradle.includedBuilds.map { it.projectDir }
                    ).map { it.absolutePath }.distinct(),
                "source-dir" to sources.filterNot { it.startsWith(buildDir) }.map { it.absolutePath }.distinct(),
                "source-exclude" to listOf(snapshotsDir, reportsDir, designDir).map { file(it).absolutePath },
            ),
        )
        // Where `@Preview`s are looked for. Listed whether or not they exist yet; the build behind every
        // picture is what fills them, the test classes being compiled against them.
        task.settings.put("preview-classes", provider { mainClasses.files.map { it.absolutePath } })
        task.settings.put("test-classes", provider { testClasses.files.map { it.absolutePath } })
        task.settings.put(
            "idle-seconds",
            providers.gradleProperty(IDLE_PROPERTY).orElse(IDLE_SECONDS).map(::listOf),
        )
    }
    gradle.sharedServices.registerIfAbsent(ViddikLoopTask.STARTING_SERVICE, ViddikLoopStarting::class.java)
    tasks.named(LOOP_TASK, ViddikLoopTask::class.java).configure { task ->
        task.dependsOn(prepare)
        task.loopDir.set(loopDirectory)
        task.javaExecutable.set(java)
        task.scriptPath.set(
            loopDirectory.map { File(it.asFile, "viddik").relativeTo(rootDir).path },
        )
    }
}

/**
 * The recording's JVM arguments, without its agents. A coverage plugin attaches one to every test task and
 * has another task put the jar on disk first — Kover does — which a list of arguments does not say: the
 * process would be started with an agent nobody has unpacked, and end there. It would have nothing to
 * measure either.
 */
internal fun loopArguments(ofRecording: List<String>): List<String> =
    ofRecording.filterNot { AGENTS.any(it::startsWith) }

private val AGENTS = listOf("-javaagent:", "-agentpath:", "-agentlib:")

private fun requireSupportedGradle() {
    if (GradleVersion.current().baseVersion >= GradleVersion.version(OLDEST_GRADLE)) return
    throw GradleException(
        "viddikLoop needs Gradle $OLDEST_GRADLE or later, and this is ${GradleVersion.current().version}.",
    )
}

/**
 * What one process may keep between pictures: released libraries, and viddik. Everything else is loaded
 * anew, and everything not recognised is everything else — a class wrongly reloaded costs a few
 * milliseconds, a class wrongly kept is an old picture. The main classes of this very module come as
 * such an unrecognised one: Kotlin puts them on the test configuration as plain files.
 *
 * A library is not kept if it is Compose resources, which holds what it has read in statics and looks
 * for it through the loader of its own classes, or depends on anything that is not kept: a class
 * loaded once cannot refer to one that is loaded every time.
 */
internal fun keptComponents(root: ResolvedComponentResult): Set<ComponentIdentifier> {
    val components = reachable(root)
    val dependents = mutableMapOf<ComponentIdentifier, MutableSet<ComponentIdentifier>>()
    components.forEach { component ->
        component.dependencies.filterIsInstance<ResolvedDependencyResult>().forEach {
            dependents.getOrPut(it.selected.id, ::mutableSetOf) += component.id
        }
    }
    val reloaded = mutableSetOf<ComponentIdentifier>()
    val queue =
        ArrayDeque(
            components
                .filter { component ->
                    val module = component.moduleVersion
                    val released = component.id is ModuleComponentIdentifier || module?.group == VIDDIK_GROUP
                    !released || module?.name?.startsWith(COMPOSE_RESOURCES) == true
                }.map { it.id },
        )
    while (queue.isNotEmpty()) {
        val next = queue.removeFirst()
        if (reloaded.add(next)) queue += dependents[next].orEmpty()
    }
    return components.map { it.id }.toSet() - reloaded
}

private fun componentsNamed(
    root: ResolvedComponentResult,
    matches: (String) -> Boolean,
): Set<ComponentIdentifier> =
    reachable(root).filter { it.moduleVersion?.name?.let(matches) == true }.map { it.id }.toSet()

private fun reachable(root: ResolvedComponentResult): Set<ResolvedComponentResult> {
    val found = linkedSetOf<ResolvedComponentResult>()
    val queue = ArrayDeque(listOf(root))
    while (queue.isNotEmpty()) {
        val next = queue.removeFirst()
        if (!found.add(next)) continue
        next.dependencies.filterIsInstance<ResolvedDependencyResult>().forEach { queue += it.selected }
    }
    return found
}
