package io.github.youndie.viddik.gradle

import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property

/**
 * Configuration for the `io.github.youndie.viddik` plugin, available as `viddik { }` in a consumer's
 * build script.
 *
 * Every property has a default derived from the module itself, so an empty `viddik { }` block — or no
 * block at all — is the normal case. Reach in here only where the derivation can't know the answer:
 * where the goldens live ([snapshotsDir]), how strict the comparison should be ([tolerancePercent]),
 * or whether verification belongs in `check` ([verifyOnCheck]).
 */
public interface ViddikExtension {
    /**
     * Name of the Kotlin JVM target that carries the screenshot fixtures, e.g. `"desktop"` for
     * `jvm("desktop")` or `"jvm"` for an unnamed `jvm()`.
     *
     * Auto-detected, and current Kotlin Gradle Plugin versions reject a second JVM target in the same
     * module anyway ("`jvm()` Kotlin Target Already Declared"), so this is a guard rather than
     * something to reach for. Ignored by a plain `kotlin("jvm")` module, which has no targets to
     * choose between.
     */
    public val jvmTarget: Property<String>

    /**
     * Where the golden PNGs live, relative to the module directory.
     *
     * Defaults to `src/<test source set>/snapshots` — `src/desktopTest/snapshots` for a
     * `jvm("desktop")` target, `src/jvmTest/snapshots` for an unnamed `jvm()`, `src/test/snapshots`
     * for a plain `kotlin("jvm")` module. Becomes the `viddik.snapshotsDir` system property.
     */
    public val snapshotsDir: Property<String>

    /**
     * Where a failed comparison writes its `_DIFF.png`, `_ACTUAL.png` and `_EXPECTED.png`, relative to
     * the module directory. Defaults to
     * viddik's own `build/reports/screenshots`. Becomes the `viddik.reportsDir` system property.
     */
    public val reportsDir: Property<String>

    /**
     * Share of pixels allowed to differ before a comparison fails. Unset by default, leaving viddik's
     * own 0.05% (plus a ±2 per-channel allowance), which is what the residual cross-OS difference
     * measures once fixtures bundle a font. Becomes the `viddik.tolerancePercent` system property.
     *
     * This is the threshold for the whole module. A single fixture that provably can't hold it says so
     * itself — `@ViddikScreenshot(tolerancePercent = ...)` — rather than being paid for by loosening
     * the check on every other fixture.
     */
    public val tolerancePercent: Property<Double>

    /**
     * How far a single channel may drift before a pixel counts as mismatched. Unset by default.
     * Becomes the `viddik.channelTolerance` system property.
     */
    public val channelTolerance: Property<Int>

    /**
     * How many mismatched pixels a comparison absorbs whatever the fixture's size — the floor beside
     * [tolerancePercent], which on its own is unfair to small fixtures. Unset by default, leaving
     * viddik's own 16. `0` turns the floor off. Becomes the `viddik.minMismatchedPixels` system
     * property.
     *
     * Only faint pixels are spent from it, see [floorChannelDelta].
     */
    public val minMismatchedPixels: Property<Int>

    /**
     * The largest single-channel difference a pixel may have and still be absorbed by
     * [minMismatchedPixels]; one past it fails the comparison however few there are. Unset by
     * default, leaving viddik's own 96 — twice the measured cross-OS residue (delta 47), and well short
     * of a changed glyph (a full stop: 12 px at delta 223). `255` restores a floor that counts pixels
     * only. Becomes the `viddik.floorChannelDelta` system property.
     */
    public val floorChannelDelta: Property<Int>

    /**
     * How many pronounced pixels — past [floorChannelDelta] — the share ([tolerancePercent]) may
     * absorb. A share grows with the canvas, so without this a screen-sized fixture lets through an
     * edit a one-row fixture fails: at 0.05% a 360×800 screen absorbs a status dot turning red. A
     * count does not grow, and cross-OS residue is faint, so 16–32 separates the two whatever the
     * fixture's size. Unset, the engine's default applies: 16 from 0.8, unlimited before it.
     * `Int.MAX_VALUE` is the comparison as it was before the option existed. Becomes the
     * `viddik.pronouncedPixelBudget` system property.
     */
    public val pronouncedPixelBudget: Property<Int>

    /**
     * The default locale of the JVMs that record, verify and measure design parity, as a BCP 47 tag.
     * **`"en-US"` by default**, rather than whatever the host has: Compose Resources pick
     * `values-<lang>` by `Locale.getDefault()`, so a fixture showing a string resource rendered German
     * on a German runner and English on the next one, and the task stayed `UP-TO-DATE` across the
     * change because the locale was not one of its inputs. Set as `user.language`, `user.script`,
     * `user.country` and `user.variant` system properties, which are inputs. `null` leaves the host's
     * locale in place, as before this option existed.
     */
    public val locale: Property<String>

    /**
     * The default time zone of the JVMs that record, verify and measure design parity, as an id
     * `java.util.TimeZone` knows: `"UTC"`, `"Europe/Berlin"`, `"GMT+03:00"`. A component that formats a
     * date reads the default zone, so the same instant is another hour, or another day, in a golden
     * verified on a machine elsewhere. **Unset by default**, which leaves the host's zone: pinning one
     * would change the goldens of every module that already shows a time. Set as the `user.timezone`
     * system property, which is an input. An id the JVM does not know fails the build, because the JVM
     * itself would use GMT without a word.
     */
    public val timeZone: Property<String>

    /**
     * Whether the JVMs that record, verify and measure design parity run with `java.awt.headless`.
     * **`true` by default**: a capture renders offscreen and needs no window system, but a JVM that
     * initialises AWT on macOS becomes a foreground application — a Dock icon per fork, and a
     * fullscreen app on another Space is pushed aside every time a fork starts; on Windows the forks
     * appear in the taskbar. `false` is for a fixture that touches AWT itself (the clipboard, the
     * screen size) and gets a `HeadlessException`; on macOS the forks then still run as agents
     * (`apple.awt.UIElement`), with no Dock icon. The showroom is a real window and is not affected.
     */
    public val headless: Property<Boolean>

    /**
     * Where the design references live — PNGs exported from the design the fixtures were built to,
     * named exactly like the goldens (`<group>_<name>.png`), relative to the module directory.
     * Defaults to `design/` under [snapshotsDir]. Becomes the `viddik.designDir` system property.
     *
     * `viddikDesignParity` reads them; nothing ever writes them. A fixture without one is reported as
     * such and is not a failure — a module rarely has a design for every state of every component.
     */
    public val designDir: Property<String>

    /**
     * Share of pixels allowed to differ between a fixture and its design reference before the fixture
     * is reported as a mismatch. Unset by default, leaving viddik's own 5% — a design is drawn by a
     * different rasterizer than Compose, so the golden threshold would fail on anti-aliasing alone.
     * Becomes the `viddik.designTolerancePercent` system property.
     *
     * Separate from [tolerancePercent] on purpose: that one measures rendering noise between two runs
     * of the same code, this one measures how far the code is from its design.
     */
    public val designTolerancePercent: Property<Double>

    /**
     * How far a single channel may drift before a pixel counts as different from the design. Unset by
     * default, leaving viddik's own ±16, which is what anti-aliased edges drawn by two rasterizers
     * measure. Becomes the `viddik.designChannelTolerance` system property.
     */
    public val designChannelTolerance: Property<Int>

    /**
     * Whether `viddikDesignParity` fails on a fixture outside the design tolerance. `false` by
     * default: the task is a report, and a screen half-way to its design is the normal state of a
     * screen being built. Turn it on where matching the design is the acceptance criterion, for good
     * here or per run with `-Pviddik.designStrict`. Either way the run fails when no fixture had a
     * reference at all, which is a misconfiguration and not a result. Becomes the
     * `viddik.designStrict` system property.
     */
    public val designStrict: Property<Boolean>

    /**
     * How many forks to spread the fixtures over. **Two by default.**
     *
     * Gradle divides test work by class, and all the fixtures live under one generated class, so
     * `maxParallelForks` alone does nothing. With this set, the processor emits that many classes,
     * each taking every Nth fixture at runtime, and the verify and record tasks get a matching
     * `maxParallelForks`.
     *
     * **Set it to 1 on a small suite.** Each fork pays its own JVM start plus Compose and skiko
     * class loading — measured at ~1.9 s, against ~7 ms per capture with [sceneReuse] on — so a
     * module with a few dozen fixtures pays more for the second fork than it saves, and this
     * repository's own 28-fixture suite is faster with one.
     *
     * What it is worth is also machine-dependent, which is the honest reason the default is two
     * rather than four: measured on a 748-fixture suite on an 8-core laptop, two forks took a
     * verification from ~52 s to ~25 s and four to ~18 s, while on a 20-core Linux box four forks
     * were *slower* than one on a synthetic 400-fixture suite. Measure before raising it.
     *
     * `viddikDesignParity` ignores it: that task writes one report for the module, and shard 0
     * measures everything.
     */
    public val shards: Property<Int>

    /**
     * Whether the run serves every capture from one shared scene instead of standing a scene up per
     * fixture. **On by default.** Becomes the `viddik.sceneReuse` system property.
     *
     * The default lives here, in the plugin, and not in the engine: the tasks this plugin registers
     * run the generated screenshot tests and nothing else, which is exactly the condition a shared
     * scene needs. `captureComposable` and `ViddikEngine.verify` called from your own test keep
     * standing up a scene per capture, because there the plugin cannot know what else shares the
     * JVM.
     *
     * Standing a scene up is most of what a capture costs — an *empty* capture measured 11.7 ms
     * against a median fixture's 12.1 ms — so sharing one takes a suite of same-sized fixtures from
     * ~13 ms per capture to ~6 ms. The scene is reopened whenever the next fixture has a different
     * canvas, because a `Dialog` centres itself in the window; a suite whose sizes alternate every
     * fixture therefore gains nothing, and one whose fixtures share a size gains the most.
     *
     * Two constraints come with it. The run must not contain other Compose tests that stand up a
     * harness of their own — a shared scene cannot share a JVM with one, and the run fails with
     * "the shared capture scene did not answer" rather than hanging; set this to `false` if your
     * verification task runs such tests. And the fixtures are visited in size order rather than
     * registry order, because the scene is reopened for each new canvas size.
     *
     * Measured on a downstream suite of 748 fixtures: 71 s to 52 s on its own, and the goldens are
     * identical either way — this repository's CI records its own suite through both paths on three
     * operating systems and compares.
     */
    public val sceneReuse: Property<Boolean>

    /**
     * Whether the test source set's KSP run reads a declarations-only snapshot of the main classes —
     * and of the other modules of this build it depends on — instead of the classes themselves. **On
     * by default.** Applies to JVM targets.
     *
     * The registry depends on the fixtures and on what their declarations say, never on a function
     * body. KSP cannot tell the two apart: it re-runs on any change to a class on its classpath, and
     * with Compose that is almost every edit — the compiler records each composable's source offsets
     * in `@FunctionKeyMeta`, so retyping one string literal changes every composable after it in the
     * file. The snapshot drops bodies, debug information and those offsets, and is rewritten only when
     * a declaration changes, so editing a component no longer re-runs KSP over every fixture. A module
     * that holds only fixtures and draws components from sibling modules gets the same through an
     * artifact transform over those modules' jars and class directories.
     *
     * Measured on a module of 1000 fixtures: editing a component and recording one golden went from
     * ~4.1 s to ~3.0 s, of which KSP had been ~0.8 s. Turn it off if a processor in the same KSP run
     * needs to see main classes as they are rather than their declarations — none of viddik's does.
     */
    public val kspDeclarationSnapshot: Property<Boolean>

    /**
     * Whether a capture refuses to photograph text the font cannot draw, instead of letting the host
     * draw it. Unset by default. Becomes the `viddik.glyphCheck` system property.
     *
     * A glyph missing from the font is resolved by whatever the machine has installed, so the golden
     * is stable where it was recorded and different elsewhere — and the pixels that move are the ones
     * *after* the character, which is why it is usually diagnosed as something else entirely.
     *
     * Off by default because the check can only read one font: turn it on in a module themed with
     * `viddikTypography()`, or point [glyphCheckFont] at the font the module bundles itself.
     */
    public val glyphCheck: Property<Boolean>

    /**
     * Path to the font [glyphCheck] reads, for a module that bundles its own instead of using
     * viddik's Roboto. Becomes the `viddik.glyphCheckFont` system property.
     */
    public val glyphCheckFont: Property<String>

    /**
     * Whether the KSP processor generates the JUnit 5 test class alongside the component registry.
     * `true` by default; set it to `false` in a module that only wants the registry for
     * [ViddikShowroom][io.github.youndie.viddik.ViddikShowroom] — an Android app module, typically.
     * Becomes the `viddik.generateTests` KSP argument.
     *
     * Turning this off leaves nothing for the verify task to run, so the task is not registered.
     */
    public val generateTests: Property<Boolean>

    /**
     * Whether `check` depends on the verify task. `false` by default, so goldens recorded on a CI
     * runner don't redden `./gradlew build` on a dev machine with different fonts.
     *
     * Passing `-Pviddik.verify` on the command line turns it on regardless — that's how CI opts in
     * without the build script having to know it's CI.
     */
    public val verifyOnCheck: Property<Boolean>

    /**
     * Whether the module's ordinary test task excludes the generated screenshot tests. `true` by
     * default: they're owned by the verify task, and running them from both places just does the work
     * twice against goldens the ordinary task has no reason to care about.
     */
    public val excludeFromTestTask: Property<Boolean>

    /**
     * Whether the plugin adds the viddik dependencies itself — annotations and testing-core on the
     * test source set, the processor on the matching KSP configuration, and the JUnit 5 runtime.
     * `true` by default.
     *
     * Set it to `false` to declare them by hand, e.g. to pin them through your own version catalog.
     */
    public val addDependencies: Property<Boolean>

    /**
     * Whether the component registry is generated from `commonMain` as well as compiled for the JVM,
     * so that every target the module has — Android and iOS included — can open the showroom.
     *
     * `false` by default, which is the shape viddik started with: fixtures live in the test source
     * set, the registry is generated there, and the only thing that can show it is the desktop window
     * `viddikShowroom` opens. A test source set is not compiled into an app, so that registry can
     * never reach a phone.
     *
     * Turning this on adds the processor to `kspCommonMainMetadata`, puts
     * `build/generated/ksp/metadata/commonMain/kotlin` on `commonMain`, and orders every compilation
     * after it. **The fixtures then have to live in `commonMain`**, not in the test source set — that
     * is the actual migration, and the rest is wiring.
     *
     * Goldens keep working: the JVM run over the test source set finds no fixtures of its own but
     * still emits the JUnit 5 class, over the registry `commonMain` produced, so `viddikVerify` and
     * `viddikRecord` are unchanged. Only [generateTests] interacts with this — the test class is
     * JUnit 5 and cannot be common, so it is emitted by the JVM run alone.
     */
    public val showroomTargets: Property<Boolean>

    /**
     * Whether the module's plain `@Preview` functions get goldens too, beside its `@ViddikScreenshot`
     * fixtures or without any. Off by default.
     *
     * They are found in the compiled main classes of the JVM target, `private` ones included, under the
     * names `viddik list` gives them. A function with both annotations is a fixture and is not drawn
     * twice. Turning this on means recording: until then `viddikVerify` fails for every preview without
     * a golden.
     */
    public val previewGoldens: Property<Boolean>

    /**
     * Previews that [previewGoldens] leaves out, in the syntax of `--component`: a part of
     * `"<group> - <name>"`, with `*` and `?` as wildcards. For what cannot hold a golden, such as a
     * preview of the current time or one that is never idle.
     */
    public val previewGoldensExclude: ListProperty<String>

    /**
     * Version of the `io.github.youndie.viddik:viddik-*` artifacts to add when [addDependencies] is on.
     * Defaults to the plugin's own version, which is what keeps the processor and the engine in step.
     */
    public val viddikVersion: Property<String>
}
