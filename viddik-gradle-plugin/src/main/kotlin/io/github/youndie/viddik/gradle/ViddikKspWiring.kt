package io.github.youndie.viddik.gradle

import com.google.devtools.ksp.gradle.KspAATask
import com.google.devtools.ksp.gradle.KspExtension
import org.gradle.api.Project
import org.gradle.api.artifacts.ArtifactView
import org.gradle.api.artifacts.Configuration
import org.gradle.api.artifacts.component.ProjectComponentIdentifier
import org.gradle.api.artifacts.type.ArtifactTypeDefinition
import org.jetbrains.kotlin.gradle.plugin.KotlinTarget
import java.util.concurrent.Callable

/**
 * What the plugin does to KSP, and the only class in it that names a KSP type.
 *
 * Apart from [ViddikPlugin] because a build may have no KSP at all. Gradle asks a plugin class for its
 * methods in order to decorate it, and one with a KSP type in its signature would fail such a build with a
 * `NoClassDefFoundError` before the plugin has run.
 */
internal class ViddikKspWiring {
    /** The KSP argument is project-wide; a module with two JVM targets must not add it twice. */
    private var optionsPassed = false

    /** The declarations transform is registered once per project, however many JVM targets it has. */
    private var declarationsTransformRegistered = false

    /** Which test classes the processor is to write, if it is the one that writes them. */
    fun passOptions(
        project: Project,
        extension: ViddikExtension,
    ) {
        if (optionsPassed) return
        optionsPassed = true
        // With `showroomTargets` or `previewGoldens` on there is exactly one producer of the test class and it is
        // not the processor: KSP would be running over an empty test source set and skip. Telling
        // it `generateTests=false` is what keeps the two from both writing
        // `GeneratedViddikTests.kt` should the consumer also leave a fixture in that source set.
        val option =
            extension.generateTests
                .zip(extension.showroomTargets) { tests, showroom -> tests && !showroom }
                .zip(extension.previewGoldens) { tests, previews ->
                    "$GENERATE_TESTS_OPTION=${tests && !previews}"
                }
        val shardsOption = extension.shards.map { "$SHARDS_OPTION=$it" }
        // A `CommandLineArgumentProvider` rather than `arg(key, value)`: the value is read at
        // execution time, by which point `viddik { }` has been evaluated. It is project-wide,
        // which is why the processor works out from the platforms it is handed whether the run in
        // front of it is the common one or a single JVM compilation.
        project.extensions.getByType(KspExtension::class.java).arg { listOf(option.get(), shardsOption.get()) }

        // The provider above delivers the options, but Gradle cannot see them: a
        // CommandLineArgumentProvider written as a lambda declares no inputs, so the KSP task's
        // cache key does not contain them. With `org.gradle.caching=true` that means changing
        // `generateTests` or `shards` restores a cached output generated under the *previous*
        // values — the feature silently does nothing, and which classes exist depends on cache
        // history. Found on a consumer suite, where `shards = 4` kept producing one test class
        // until the cache was bypassed.
        project.tasks.matching { it.name.startsWith(KSP_TASK_PREFIX) }.configureEach { task ->
            task.inputs.property(GENERATE_TESTS_OPTION, option)
            task.inputs.property(SHARDS_OPTION, extension.shards)
        }
    }

    /**
     * Hands the test source set's KSP run a declarations-only snapshot of the main classes instead of
     * the classes themselves — see [ViddikExtension.kspDeclarationSnapshot] for why.
     *
     * The swap happens in `taskGraph.whenReady`, and has to: KSP fills its classpath in the action it
     * registers its task with, and Gradle runs that action *after* any `configureEach` declared
     * earlier, so a `configureEach` sees an empty classpath and anything it sets is appended to rather
     * than replaced. By `whenReady` every scheduled task is configured and none has been fingerprinted.
     * The dependency on the snapshot task is declared up front instead, because the graph is already
     * built by then.
     */
    fun wireDeclarations(
        project: Project,
        extension: ViddikExtension,
        target: KotlinTarget,
    ) {
        with(project) {
            registerDeclarationsTransform()
            val main = target.compilations.getByName(MAIN_COMPILATION)
            val test = target.compilations.getByName(TEST_COMPILATION)
            // compileTestKotlin → kspTestKotlin, compileTestKotlinDesktop → kspTestKotlinDesktop.
            val kspTaskName = test.compileKotlinTaskName.replaceFirst(COMPILE_TASK_PREFIX, KSP_TASK_PREFIX)
            val mainClasses = main.output.classesDirs
            val snapshot =
                tasks.register(
                    "viddik${kspTaskName.replaceFirstChar { it.uppercaseChar() }}Declarations",
                    ViddikKspDeclarationsTask::class.java,
                ) { task ->
                    task.description = "Snapshots the declarations of the main classes for :$kspTaskName."
                    task.classes.from(mainClasses)
                    task.outputDir.set(layout.buildDirectory.dir("$KSP_DECLARATIONS_DIR/$kspTaskName"))
                    task.onlyIf { extension.kspDeclarationSnapshot.get() }
                }
            // Other modules of this build on the test compile classpath, as they are and as snapshots.
            // Only jars and class directories, both sides: those are the two kinds the transform takes,
            // so every artifact swapped out has its snapshot swapped in, and anything else a project
            // publishes stays on the classpath untouched.
            val compileClasspath = configurations.getByName(test.compileDependencyConfigurationName)
            val projectArtifacts =
                files(
                    compileClasspath.projectArtifacts(ArtifactTypeDefinition.JAR_TYPE),
                    compileClasspath.projectArtifacts(ArtifactTypeDefinition.JVM_CLASS_DIRECTORY),
                )
            val projectDeclarations = compileClasspath.projectArtifacts(DECLARATIONS_ARTIFACT_TYPE)
            tasks.withType(KspAATask::class.java).configureEach { ksp ->
                if (ksp.name == kspTaskName) {
                    ksp.dependsOn(
                        extension.kspDeclarationSnapshot.map { on ->
                            if (on) listOf(snapshot, projectDeclarations) else emptyList()
                        },
                    )
                }
            }
            // By path, and through this project's own container: under isolated projects a project
            // may not touch tasks other projects put in the graph, which `graph.allTasks` does.
            val kspTaskPath = "${path.removeSuffix(":")}:$kspTaskName"
            gradle.taskGraph.whenReady { graph ->
                if (!extension.kspDeclarationSnapshot.get() || !graph.hasTask(kspTaskPath)) return@whenReady
                val libraries =
                    tasks
                        .named(kspTaskName, KspAATask::class.java)
                        .get()
                        .kspConfig.libraries
                val declared = files(*libraries.from.toTypedArray())
                libraries.setFrom(
                    files(
                        Callable {
                            val swapped = mainClasses.files + projectArtifacts.files
                            declared.filter { it !in swapped }
                        },
                    ),
                    projectDeclarations,
                    snapshot.flatMap { it.outputDir },
                )
            }
        }
    }

    /** The artifacts of other modules of this build on [this] classpath, with the given artifact type. */
    private fun Configuration.projectArtifacts(artifactType: String) =
        incoming
            .artifactView { view: ArtifactView.ViewConfiguration ->
                view.componentFilter { it is ProjectComponentIdentifier }
                view.attributes { it.attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, artifactType) }
                // Lenient: a project artifact of another kind has no snapshot, and is simply not in
                // either view — so it is neither removed from the classpath nor replaced.
                view.lenient(true)
            }.files

    /** Jar → snapshot and class directory → snapshot, registered once per project. */
    private fun Project.registerDeclarationsTransform() {
        if (declarationsTransformRegistered) return
        declarationsTransformRegistered = true
        listOf(ArtifactTypeDefinition.JAR_TYPE, ArtifactTypeDefinition.JVM_CLASS_DIRECTORY).forEach { from ->
            dependencies.registerTransform(ViddikDeclarationsTransform::class.java) { spec ->
                spec.from.attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, from)
                spec.to.attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, DECLARATIONS_ARTIFACT_TYPE)
            }
        }
    }

    private companion object {
        const val MAIN_COMPILATION = "main"
        const val TEST_COMPILATION = "test"
        const val COMPILE_TASK_PREFIX = "compile"
        const val KSP_TASK_PREFIX = "ksp"
        const val KSP_DECLARATIONS_DIR = "viddik/ksp-declarations"
        const val DECLARATIONS_ARTIFACT_TYPE = "viddik-declarations"
        const val GENERATE_TESTS_OPTION = "viddik.generateTests"
        const val SHARDS_OPTION = "viddik.shards"
    }
}
