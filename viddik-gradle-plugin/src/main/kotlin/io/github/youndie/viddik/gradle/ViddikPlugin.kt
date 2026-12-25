package io.github.youndie.viddik.gradle

import com.google.devtools.ksp.gradle.KspAATask
import com.google.devtools.ksp.gradle.KspExtension
import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.ArtifactView
import org.gradle.api.artifacts.Configuration
import org.gradle.api.artifacts.component.ProjectComponentIdentifier
import org.gradle.api.artifacts.type.ArtifactTypeDefinition
import org.gradle.api.file.FileCollection
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.JavaExec
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.testing.Test
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent
import org.gradle.language.base.plugins.LifecycleBasePlugin
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinProjectExtension
import org.jetbrains.kotlin.gradle.plugin.KotlinTarget
import org.jetbrains.kotlin.gradle.targets.jvm.KotlinJvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask
import java.io.File
import java.util.concurrent.Callable

/**
 * Wires viddik screenshot testing into a module.
 *
 * Replaces the block every consumer used to copy: the dependencies (with the right coordinates for a
 * KMP or a plain JVM module), the KSP processor on the right configuration, the generated-source
 * directory, and a pair of tasks for recording and verifying goldens.
 *
 * ```kotlin
 * plugins {
 *     kotlin("multiplatform")
 *     id("com.google.devtools.ksp")
 *     id("io.github.youndie.viddik")
 * }
 * ```
 *
 * KSP is the consumer's to apply: which of its versions fits depends on their Kotlin version, so the
 * plugin can only check that it's there.
 */
public class ViddikPlugin : Plugin<Project> {
    /** The KSP argument is project-wide; a module with two JVM targets must not add it twice. */
    private var generateTestsOptionApplied = false

    /** The declarations transform is registered once per project, however many JVM targets it has. */
    private var declarationsTransformRegistered = false

    override fun apply(target: Project) {
        val extension = target.extensions.create(EXTENSION_NAME, ViddikExtension::class.java)
        extension.applyDefaults()

        // Registered up front so `tasks.named("viddikVerify") { }` works from the consumer's build
        // script; everything that needs to know the module's shape is configured in `afterEvaluate`,
        // once the target and the extension values are final.
        val verify =
            target.tasks.register(VERIFY_TASK, ViddikScreenshotTask::class.java) {
                it.group = LifecycleBasePlugin.VERIFICATION_GROUP
                it.description = "Verifies the recorded viddik screenshot goldens."
            }
        target.tasks.register(RECORD_TASK, ViddikRecordTask::class.java) {
            it.group = LifecycleBasePlugin.VERIFICATION_GROUP
            it.description = "Records viddik screenshot goldens that a verification would reject."
        }
        target.tasks.register(DESIGN_PARITY_TASK, ViddikScreenshotTask::class.java) {
            it.group = LifecycleBasePlugin.VERIFICATION_GROUP
            it.description = "Measures every fixture against its design reference PNG and writes a report."
        }
        target.tasks.register(SHOWROOM_TASK, JavaExec::class.java) {
            it.group = "application"
            it.description = "Opens this module's viddik component browser in a window."
        }

        target.registerLoopTasks()

        // Dependencies and generated sources are wired the moment the target appears, not in
        // `afterEvaluate`: KSP decides whether its task has anything to do by looking at whether its
        // configuration is empty, and it makes that call from its own `afterEvaluate` — which runs
        // first whenever KSP is applied before this plugin. A processor added later is simply never
        // seen, and the symptom is not an error but `kspTestKotlinDesktop SKIPPED` followed by a
        // screenshot task that passes with no tests in it.
        target.plugins.withId(KMP_PLUGIN_ID) {
            target.extensions
                .getByType(KotlinMultiplatformExtension::class.java)
                .targets
                .withType(KotlinJvmTarget::class.java)
                .all { jvmTarget ->
                    target.wireSources(extension, jvmTarget.layout())
                    target.wireKspDeclarations(extension, jvmTarget)
                }
            target.wireCommonRegistry(extension)
        }
        target.plugins.withId(JVM_PLUGIN_ID) {
            target.wireSources(extension, ViddikLayout.forJvm())
            target.wireKspDeclarations(
                extension,
                target.extensions.getByType(KotlinJvmProjectExtension::class.java).target,
            )
        }

        target.afterEvaluate { project ->
            val module = project.detectModule()
            project.requireKsp(module)
            project.wireTasks(extension, module)

            val verifyOnCheck =
                extension.verifyOnCheck.get() || project.providers.gradleProperty(VERIFY_PROPERTY).isPresent
            if (verifyOnCheck) {
                project.tasks.named(LifecycleBasePlugin.CHECK_TASK_NAME).configure { it.dependsOn(verify) }
            }
        }
    }

    /**
     * How the module is built, and the classpath its screenshot tests run against.
     *
     * A KMP module and a plain `kotlin("jvm")` module differ in every name the wiring touches, which
     * is exactly the fork this plugin exists to hide.
     */
    private class ModuleShape(
        val layout: ViddikLayout,
        val mainClassesDirs: FileCollection,
        val testClassesDirs: FileCollection,
        val runtimeClasspath: FileCollection,
        /** The configuration behind [runtimeClasspath], for what only a resolution knows. */
        val runtime: Configuration,
    )

    private fun Project.detectModule(): ModuleShape =
        when {
            plugins.hasPlugin(KMP_PLUGIN_ID) -> {
                multiplatformShape()
            }

            plugins.hasPlugin(JVM_PLUGIN_ID) -> {
                jvmShape()
            }

            else -> {
                throw GradleException(
                    "The viddik plugin needs a Kotlin module to attach to: apply `kotlin(\"multiplatform\")` " +
                        "or `kotlin(\"jvm\")` in $displayName before `id(\"io.github.youndie.viddik\")`.",
                )
            }
        }

    private fun Project.multiplatformShape(): ModuleShape {
        val kotlin = extensions.getByType(KotlinMultiplatformExtension::class.java)
        val jvmTargets = kotlin.targets.withType(KotlinJvmTarget::class.java).toList()
        val configured = extensions.getByType(ViddikExtension::class.java).jvmTarget.orNull

        val jvmTarget =
            when {
                configured != null -> {
                    jvmTargets.firstOrNull { it.name == configured }
                        ?: throw GradleException(
                            "viddik { jvmTarget = \"$configured\" } names a target $displayName doesn't have. " +
                                "JVM targets here: ${jvmTargets.joinToString { it.name }.ifEmpty { "none" }}.",
                        )
                }

                jvmTargets.size == 1 -> {
                    jvmTargets.single()
                }

                jvmTargets.isEmpty() -> {
                    throw GradleException(
                        "viddik renders through a real Compose Desktop window, so $displayName needs a JVM " +
                            "target — add `jvm(\"desktop\")` (or a plain `jvm()`) to its `kotlin { }` block.",
                    )
                }

                else -> {
                    throw GradleException(
                        "$displayName has more than one JVM target (${jvmTargets.joinToString { it.name }}); " +
                            "say which one carries the screenshot fixtures via `viddik { jvmTarget = \"...\" }`.",
                    )
                }
            }

        val testCompilation = jvmTarget.compilations.getByName(TEST_COMPILATION)
        return ModuleShape(
            layout = jvmTarget.layout(),
            mainClassesDirs =
                jvmTarget.compilations
                    .getByName(MAIN_COMPILATION)
                    .output.classesDirs,
            testClassesDirs = testCompilation.output.classesDirs,
            runtimeClasspath = files(testCompilation.output.allOutputs, testCompilation.runtimeDependencyFiles),
            runtime = configurations.getByName(testCompilation.runtimeDependencyConfigurationName),
        )
    }

    /**
     * The test source set is read off the compilation rather than assembled from the target name:
     * they agree for a target declared the ordinary way, but the source set is where the generated
     * code and the goldens actually live, so it is the honest answer.
     */
    private fun KotlinJvmTarget.layout(): ViddikLayout =
        ViddikLayout.forMultiplatform(
            targetName = name,
            testSourceSetName = compilations.getByName(TEST_COMPILATION).defaultSourceSet.name,
        )

    private fun Project.jvmShape(): ModuleShape {
        val sourceSets = extensions.getByType(JavaPluginExtension::class.java).sourceSets
        val testSourceSet = sourceSets.getByName("test")
        return ModuleShape(
            layout = ViddikLayout.forJvm(),
            mainClassesDirs = sourceSets.getByName("main").output.classesDirs,
            testClassesDirs = testSourceSet.output.classesDirs,
            runtimeClasspath = testSourceSet.runtimeClasspath,
            runtime = configurations.getByName(testSourceSet.runtimeClasspathConfigurationName),
        )
    }

    private fun Project.requireKsp(module: ModuleShape) {
        if (plugins.hasPlugin(KSP_PLUGIN_ID)) return
        throw GradleException(
            "viddik generates its component registry with KSP, which $displayName doesn't apply. Add " +
                "`id(\"com.google.devtools.ksp\")` — at a version that supports your Kotlin version — and the " +
                "plugin will put the processor on `${module.layout.kspConfigurationName}` for you.",
        )
    }

    /**
     * Everything that has to be in place before any other plugin looks: the generated-source
     * directory, the KSP argument and the dependencies.
     *
     * Runs while the build script is still being evaluated, so the extension's values aren't final
     * yet — hence the deferred dependencies in [addLater] and the argument provider rather than plain
     * reads.
     */
    private fun Project.wireSources(
        extension: ViddikExtension,
        layout: ViddikLayout,
    ) {
        // KSP writes the registry (and the test class) outside any source set the consumer declared,
        // so the compilation has to be told where to find it.
        val testSourceSet =
            extensions
                .getByType(KotlinProjectExtension::class.java)
                .sourceSets
                .getByName(layout.testSourceSetName)
        testSourceSet.kotlin.srcDir(layout.generatedSourceDir)

        // The test class of `showroomTargets` and of `previewGoldens`. Registered whether or not either is
        // on — the task itself writes nothing when both are off — because the source directory has to be
        // declared before the compilation is configured, and neither is final until then.
        // `srcDir` takes the provider rather than the path so Gradle knows which task fills it.
        val generateTests =
            tasks.register(
                "$GENERATE_TESTS_TASK_PREFIX${layout.testSourceSetName.replaceFirstChar { it.uppercaseChar() }}",
                ViddikGenerateTestsTask::class.java,
            ) { task ->
                task.description = "Writes the JUnit 5 class of the goldens when the processor cannot."
                // `this.layout` and not `layout`: the parameter of this function is the viddik one.
                task.outputDir.set(this.layout.buildDirectory.dir("$SHOWROOM_TESTS_DIR/${layout.testSourceSetName}"))
                task.showroomTargets.set(extension.showroomTargets)
                task.previewGoldens.set(
                    extension.previewGoldens.zip(extension.generateTests) { previews, tests -> previews && tests },
                )
                task.shards.set(extension.shards)
            }
        testSourceSet.kotlin.srcDir(generateTests.flatMap { it.outputDir })

        plugins.withId(KSP_PLUGIN_ID) {
            if (generateTestsOptionApplied) return@withId
            generateTestsOptionApplied = true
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
            extensions.getByType(KspExtension::class.java).arg { listOf(option.get(), shardsOption.get()) }

            // The provider above delivers the options, but Gradle cannot see them: a
            // CommandLineArgumentProvider written as a lambda declares no inputs, so the KSP task's
            // cache key does not contain them. With `org.gradle.caching=true` that means changing
            // `generateTests` or `shards` restores a cached output generated under the *previous*
            // values — the feature silently does nothing, and which classes exist depends on cache
            // history. Found on a consumer suite, where `shards = 4` kept producing one test class
            // until the cache was bypassed.
            tasks.matching { it.name.startsWith(KSP_TASK_PREFIX) }.configureEach { task ->
                task.inputs.property(GENERATE_TESTS_OPTION, option)
                task.inputs.property(SHARDS_OPTION, extension.shards)
            }
        }

        addViddikDependencies(extension, layout)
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
    private fun Project.wireKspDeclarations(
        extension: ViddikExtension,
        target: KotlinTarget,
    ) {
        plugins.withId(KSP_PLUGIN_ID) {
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

    /**
     * The `viddik { showroomTargets = true }` half: one registry, generated from `commonMain`, that
     * every target in the module compiles — which is the only way one reaches an Android or iOS app,
     * since a test source set is never built into one.
     *
     * KSP has no per-source-set options, so nothing here tells the processor to skip the JUnit 5 test
     * class; the processor works that out from the platforms this run covers. See
     * `ViddikProcessorProvider`.
     */
    private fun Project.wireCommonRegistry(extension: ViddikExtension) {
        val sourceSets = extensions.getByType(KotlinProjectExtension::class.java).sourceSets
        // Registered now, because it has to be in place before any compilation is configured, and that
        // is earlier than `showroomTargets` is final, so it is registered as a provider that is empty
        // while the feature is off. Registering the plain path is not harmless even though the
        // directory does not exist: `kspCommonMainKotlinMetadata` is scheduled in every KMP module
        // with KSP, Gradle matches outputs to inputs by location, and without the ordering below every
        // per-target KSP task fails with "uses this output of task ... without declaring a dependency"
        // (issue #44). `samples/goldens-only` is the module that shape builds in.
        sourceSets.getByName(COMMON_SOURCE_SET).kotlin.srcDir(
            extension.showroomTargets.map { on -> if (on) listOf(COMMON_GENERATED_DIR) else emptyList() },
        )

        addLater(COMMON_KSP_CONFIGURATION, extension, extension.showroomTargets) { version ->
            listOf("${ViddikLayout.forMultiplatform("desktop", "desktopTest").coordinates.processor}:$version")
        }
        // The fixtures now live in commonMain, so that is where @ViddikScreenshot has to resolve, and
        // `api` rather than `implementation` because the registry the processor writes beside them is
        // a `List<ViddikComponent>` that the app module reads.
        addLater(COMMON_API_CONFIGURATION, extension, extension.showroomTargets) { version ->
            listOf("${ViddikLayout.forMultiplatform("desktop", "desktopTest").coordinates.annotations}:$version")
        }

        afterEvaluate { project ->
            if (!extension.showroomTargets.get()) return@afterEvaluate
            // Every compilation reads the generated registry out of commonMain, and none of them is
            // ordered after the task that writes it — KSP wires that up per compilation, and the
            // metadata run is not one of theirs. Without this the first build of a clean checkout
            // fails on an unresolved `GeneratedViddikRegistry`, and the second one succeeds, which is
            // the most confusing shape a build error comes in.
            project.tasks.withType(KotlinCompilationTask::class.java).configureEach { task ->
                if (task.name != COMMON_KSP_TASK) task.dependsOn(COMMON_KSP_TASK)
            }
            // The per-target KSP tasks need it too, and they are not Kotlin compilations. Each of them
            // reads commonMain — that is how a fixture in commonMain is seen at all — and commonMain
            // now contains a directory another task writes. Gradle catches this one itself and fails
            // the build with "uses this output of task ... without declaring a dependency", so the
            // symptom is at least loud; the ordering is real either way.
            project.tasks
                .matching { it.name.startsWith(KSP_TASK_PREFIX) && it.name != COMMON_KSP_TASK }
                .configureEach { task -> task.dependsOn(COMMON_KSP_TASK) }
        }
    }

    private fun Project.wireTasks(
        extension: ViddikExtension,
        module: ModuleShape,
    ) {
        val layout = module.layout
        val generateTests = extension.generateTests.get()

        // Only now is the module's shape known, so this is where the default can be derived.
        val snapshotsDir = extension.snapshotsDir.getOrElse(layout.defaultSnapshotsDir)
        val shards = extension.shards.get().coerceAtLeast(1)
        configureScreenshotTask(VERIFY_TASK, extension, module, snapshotsDir, generateTests) { task ->
            // One class is one fork however high this is, which is why the fixtures are split into
            // `shards` classes in the first place.
            task.maxParallelForks = shards
            // A re-recorded golden has to re-run the comparison. A file tree rather than `inputs.dir`
            // so a module that hasn't recorded anything yet still reaches the task's own error
            // message ("No golden snapshot for ...") instead of failing on a missing directory.
            task.inputs
                .files(fileTree(snapshotsDir) { it.include("**/*.png") })
                .withPropertyName("viddikGoldens")
                .withPathSensitivity(PathSensitivity.RELATIVE)
        }
        configureScreenshotTask(RECORD_TASK, extension, module, snapshotsDir, generateTests) { task ->
            task.maxParallelForks = shards
            task.environment(RECORD_MODE_ENV, "true")
            // Recording is what the user asked for, not something to skip because the inputs happen
            // to look unchanged — this is the `--rerun` that used to be part of the incantation.
            task.outputs.upToDateWhen { false }
            // The engine ends a recording run with a line saying how many goldens it wrote and how
            // many it left alone, and that line is a `println` from a test. Without this it goes
            // into the HTML report and a run that wrote nothing — the normal outcome on an unchanged
            // tree — reads exactly like a run that never happened.
            task.testLogging { logging -> logging.events(TestLogEvent.FAILED, TestLogEvent.STANDARD_OUT) }
        }
        // `--force` travels the same way `--component` does, and for the same reason: a command-line
        // option is only known once the task has been configured.
        tasks.named(RECORD_TASK, ViddikRecordTask::class.java).configure { task ->
            task.jvmArgumentProviders.add(ViddikForceArgumentProvider(task.force))
        }
        val designDir = extension.designDir.getOrElse("$snapshotsDir/$DESIGN_SUBDIR")
        configureScreenshotTask(DESIGN_PARITY_TASK, extension, module, snapshotsDir, generateTests) { task ->
            task.systemProperty(DESIGN_PARITY_PROPERTY, "true")
            task.systemProperty(DESIGN_DIR_PROPERTY, designDir)
            extension.designTolerancePercent.orNull?.let { task.systemProperty(DESIGN_TOLERANCE_PERCENT_PROPERTY, it) }
            extension.designChannelTolerance.orNull?.let { task.systemProperty(DESIGN_CHANNEL_TOLERANCE_PROPERTY, it) }
            // The same shape as `-Pviddik.verify`: CI turns strictness on per run without the build
            // script having to know it is CI.
            val strict = extension.designStrict.get() || providers.gradleProperty(DESIGN_STRICT_PROPERTY).isPresent
            task.systemProperty(DESIGN_STRICT_PROPERTY, strict)
            task.inputs
                .files(fileTree(designDir) { it.include("**/*.png") })
                .withPropertyName("viddikDesignReferences")
                .withPathSensitivity(PathSensitivity.RELATIVE)
            // A report is what was asked for; a run that is skipped as up to date reports nothing.
            task.outputs.upToDateWhen { false }
            // Unlike verify, this task passes with mismatches in it, so the console has to carry the
            // numbers — the summary the engine writes is the only place they are all in one screen.
            val summary =
                file("${extension.reportsDir.getOrElse(DEFAULT_REPORTS_DIR)}/$DESIGN_SUBDIR/$DESIGN_SUMMARY_TXT")
            task.doLast {
                if (summary.exists()) task.logger.lifecycle(summary.readText().trimEnd())
            }
        }

        tasks.named(SHOWROOM_TASK, JavaExec::class.java).configure { task ->
            task.dependsOn(layout.testClassesTaskName)
            task.classpath = module.runtimeClasspath
            task.mainClass.set(SHOWROOM_MAIN_CLASS)
        }

        wireLoop(
            recordTask = RECORD_TASK,
            runtime = module.runtime,
            runtimeClasspath = module.runtimeClasspath,
            mainClasses = module.mainClassesDirs,
            designDir = designDir,
            snapshotsDir = snapshotsDir,
            reportsDir = extension.reportsDir.getOrElse(DEFAULT_REPORTS_DIR),
            designProperties =
                buildMap {
                    extension.designTolerancePercent.orNull?.let { put(DESIGN_TOLERANCE_PERCENT_PROPERTY, "$it") }
                    extension.designChannelTolerance.orNull?.let { put(DESIGN_CHANNEL_TOLERANCE_PROPERTY, "$it") }
                },
        )

        if (extension.excludeFromTestTask.get() && generateTests) {
            tasks
                .withType(Test::class.java)
                .matching { it.name == layout.testTaskName }
                .configureEach { task ->
                    task.filter {
                        it.excludeTestsMatching(GENERATED_TESTS_PATTERN)
                        // A module whose only tests are screenshots would otherwise fail the ordinary
                        // test task with "no tests found" the moment we exclude them.
                        it.isFailOnNoMatchingTests = false
                    }
                }
        }
    }

    private fun Project.addViddikDependencies(
        extension: ViddikExtension,
        layout: ViddikLayout,
    ) {
        val coordinates = layout.coordinates
        addLater(layout.implementationConfigurationName, extension) { version ->
            listOf("${coordinates.annotations}:$version", "${coordinates.testingCore}:$version")
        }
        addLater(layout.kspConfigurationName, extension) { version ->
            listOf("${coordinates.processor}:$version")
        }
        // The generated tests are JUnit 5; the engine and the launcher are only needed to run them.
        addLater(layout.runtimeOnlyConfigurationName, extension) {
            listOf(
                "org.junit.jupiter:junit-jupiter-engine:${ViddikPluginVersions.junitJupiter}",
                "org.junit.platform:junit-platform-launcher:${ViddikPluginVersions.junitPlatform}",
            )
        }
    }

    /**
     * Adds dependencies to a configuration without caring whether it exists yet — the KSP
     * configurations don't until KSP is applied, and the plugins can be applied in either order.
     *
     * The dependencies themselves stay behind a provider so that `viddik { }` still gets a say: this
     * runs while the build script is being evaluated, and reading the extension here would freeze
     * whatever the conventions happen to be at that moment.
     */
    private fun Project.addLater(
        configurationName: String,
        extension: ViddikExtension,
        gate: Provider<Boolean>? = null,
        notations: (version: String) -> List<String>,
    ) {
        val enabledProvider =
            if (gate == null) {
                extension.addDependencies
            } else {
                extension.addDependencies.zip(gate) { adding, gated -> adding && gated }
            }
        val declared =
            enabledProvider.zip(extension.viddikVersion) { enabled, version ->
                if (enabled) notations(version).map(dependencies::create) else emptyList()
            }
        configurations
            .matching { it.name == configurationName }
            .configureEach { it.dependencies.addAllLater(declared) }
    }

    private fun Project.configureScreenshotTask(
        name: String,
        extension: ViddikExtension,
        module: ModuleShape,
        snapshotsDir: String,
        generateTests: Boolean,
        extraConfiguration: (Test) -> Unit,
    ) {
        tasks.named(name, ViddikScreenshotTask::class.java).configure { task ->
            // Without this the task happily runs against stale classes and reports a green build.
            task.dependsOn(module.layout.testClassesTaskName)
            task.testClassesDirs = module.testClassesDirs
            task.classpath = module.runtimeClasspath
            task.useJUnitPlatform()
            task.filter { it.includeTestsMatching(GENERATED_TESTS_PATTERN) }
            // `--component` is only known after configuration, so it travels as a lazy JVM argument
            // rather than a `systemProperty`; being an input, changing it also re-runs a verification
            // that would otherwise be up to date.
            task.jvmArgumentProviders.add(ViddikFilterArgumentProvider(task.component))
            // The interesting part of a screenshot failure is the message — which fixture, how many
            // pixels, where the _DIFF.png went, or which components a mistyped --component missed.
            // Gradle's default logging shows only the exception type and a line number in generated
            // code, sending you to the HTML report for every failure.
            task.testLogging { logging ->
                logging.events(TestLogEvent.FAILED)
                logging.exceptionFormat = TestExceptionFormat.FULL
                logging.showStackTraces = false
            }

            task.systemProperty(SNAPSHOTS_DIR_PROPERTY, snapshotsDir)
            extension.reportsDir.orNull?.let { task.systemProperty(REPORTS_DIR_PROPERTY, it) }
            extension.tolerancePercent.orNull?.let { task.systemProperty(TOLERANCE_PERCENT_PROPERTY, it) }
            extension.channelTolerance.orNull?.let { task.systemProperty(CHANNEL_TOLERANCE_PROPERTY, it) }
            extension.minMismatchedPixels.orNull?.let { task.systemProperty(MIN_MISMATCHED_PIXELS_PROPERTY, it) }
            extension.floorChannelDelta.orNull?.let { task.systemProperty(FLOOR_CHANNEL_DELTA_PROPERTY, it) }
            extension.pronouncedPixelBudget.orNull?.let { task.systemProperty(PRONOUNCED_PIXEL_BUDGET_PROPERTY, it) }
            extension.sceneReuse.orNull?.let { task.systemProperty(SCENE_REUSE_PROPERTY, it) }
            extension.glyphCheck.orNull?.let { task.systemProperty(GLYPH_CHECK_PROPERTY, it) }
            if (extension.previewGoldens.get()) {
                // Relative, like the snapshots directory: a test runs in its project's directory, and an
                // absolute path would be another input on every machine. A build directory on another drive
                // has no relative one.
                val classes =
                    module.mainClassesDirs.files.map { it.relativeToOrSelf(projectDir).invariantSeparatorsPath }
                task.systemProperty(PREVIEW_CLASSES_PROPERTY, classes.joinToString(File.pathSeparator))
                extension.previewGoldensExclude
                    .get()
                    .takeIf { it.isNotEmpty() }
                    ?.let { task.systemProperty(PREVIEW_EXCLUDE_PROPERTY, it.joinToString("|")) }
            }
            extension.glyphCheckFont.orNull?.let { task.systemProperty(GLYPH_CHECK_FONT_PROPERTY, it) }
            // The host's locale is another input that leaks into a golden, through Compose Resources;
            // see ViddikLocale.kt. Null is the way back to whatever the host has. Declared as an input
            // of its own as well: Gradle keeps user.language/country/variant apart from the task's
            // `systemProperties` (it seeds them from the daemon's locale), so those alone are not
            // guaranteed to be what the up-to-date check and the cache key read.
            extension.locale.orNull?.let { tag ->
                task.systemProperties(localeSystemProperties(tag))
                task.inputs.property("viddikLocale", tag)
            }
            extension.timeZone.orNull?.let { task.systemProperties(timeZoneSystemProperties(it)) }
            // Offscreen captures need no window system, and a JVM that starts one on macOS takes the
            // user out of a fullscreen app; see ViddikHeadless.kt.
            task.systemProperties(windowlessSystemProperties(extension.headless.get()))

            if (!generateTests) {
                task.doFirst {
                    throw GradleException(
                        "`viddik { generateTests = false }` in $displayName, so no screenshot tests are " +
                            "generated here and there is nothing for :$name to run.",
                    )
                }
            }
            extraConfiguration(task)
        }
    }

    /**
     * `snapshotsDir` deliberately has no convention: its default depends on the module's shape, which
     * isn't known until `afterEvaluate` — see [wire].
     */
    private fun ViddikExtension.applyDefaults() {
        generateTests.convention(true)
        // Two forks and a shared scene by default: measured on a downstream suite of 748 fixtures,
        // the pair took a verification from 104 s to about 25 s. Both are defaults of the *plugin*
        // rather than of the engine, which matters — see ViddikExtension for what each one assumes,
        // and note that `captureComposable`/`verify` called directly keep the old behaviour.
        shards.convention(2)
        sceneReuse.convention(true)
        locale.convention(DEFAULT_LOCALE)
        headless.convention(true)
        kspDeclarationSnapshot.convention(true)
        verifyOnCheck.convention(false)
        excludeFromTestTask.convention(true)
        showroomTargets.convention(false)
        previewGoldens.convention(false)
        addDependencies.convention(true)
        designStrict.convention(false)
        viddikVersion.convention(ViddikPluginVersions.viddik)
    }

    private companion object {
        const val EXTENSION_NAME = "viddik"
        const val DEFAULT_LOCALE = "en-US"
        const val VERIFY_TASK = "viddikVerify"
        const val RECORD_TASK = "viddikRecord"
        const val DESIGN_PARITY_TASK = "viddikDesignParity"
        const val SHOWROOM_TASK = "viddikShowroom"

        const val KMP_PLUGIN_ID = "org.jetbrains.kotlin.multiplatform"
        const val JVM_PLUGIN_ID = "org.jetbrains.kotlin.jvm"
        const val KSP_PLUGIN_ID = "com.google.devtools.ksp"

        const val MAIN_COMPILATION = "main"
        const val TEST_COMPILATION = "test"
        const val COMPILE_TASK_PREFIX = "compile"
        const val KSP_DECLARATIONS_DIR = "viddik/ksp-declarations"
        const val DECLARATIONS_ARTIFACT_TYPE = "viddik-declarations"
        const val GENERATED_TESTS_PATTERN = "*GeneratedViddikTests*"
        const val SHOWROOM_MAIN_CLASS = "io.github.youndie.viddik.core.ViddikShowroomLauncher"

        const val VERIFY_PROPERTY = "viddik.verify"
        const val GENERATE_TESTS_OPTION = "viddik.generateTests"
        const val SHARDS_OPTION = "viddik.shards"
        const val COMMON_SOURCE_SET = "commonMain"
        const val COMMON_API_CONFIGURATION = "commonMainApi"
        const val COMMON_KSP_CONFIGURATION = "kspCommonMainMetadata"
        const val COMMON_KSP_TASK = "kspCommonMainKotlinMetadata"
        const val KSP_TASK_PREFIX = "ksp"
        const val GENERATE_TESTS_TASK_PREFIX = "viddikGenerateTestsFor"
        const val SHOWROOM_TESTS_DIR = "generated/viddik/tests"
        const val COMMON_GENERATED_DIR = "build/generated/ksp/metadata/commonMain/kotlin"
        const val RECORD_MODE_ENV = "VIDDIK_RECORD_MODE"
        const val SNAPSHOTS_DIR_PROPERTY = "viddik.snapshotsDir"
        const val REPORTS_DIR_PROPERTY = "viddik.reportsDir"
        const val TOLERANCE_PERCENT_PROPERTY = "viddik.tolerancePercent"
        const val CHANNEL_TOLERANCE_PROPERTY = "viddik.channelTolerance"
        const val MIN_MISMATCHED_PIXELS_PROPERTY = "viddik.minMismatchedPixels"
        const val FLOOR_CHANNEL_DELTA_PROPERTY = "viddik.floorChannelDelta"
        const val PRONOUNCED_PIXEL_BUDGET_PROPERTY = "viddik.pronouncedPixelBudget"
        const val SCENE_REUSE_PROPERTY = "viddik.sceneReuse"
        const val PREVIEW_CLASSES_PROPERTY = "viddik.previewClasses"
        const val PREVIEW_EXCLUDE_PROPERTY = "viddik.previewExclude"
        const val GLYPH_CHECK_PROPERTY = "viddik.glyphCheck"
        const val GLYPH_CHECK_FONT_PROPERTY = "viddik.glyphCheckFont"
        const val DESIGN_PARITY_PROPERTY = "viddik.designParity"
        const val DESIGN_DIR_PROPERTY = "viddik.designDir"
        const val DESIGN_TOLERANCE_PERCENT_PROPERTY = "viddik.designTolerancePercent"
        const val DESIGN_CHANNEL_TOLERANCE_PROPERTY = "viddik.designChannelTolerance"
        const val DESIGN_STRICT_PROPERTY = "viddik.designStrict"
        const val DESIGN_SUBDIR = "design"
        const val DESIGN_SUMMARY_TXT = "summary.txt"
        const val DEFAULT_REPORTS_DIR = "build/reports/screenshots"
    }
}
