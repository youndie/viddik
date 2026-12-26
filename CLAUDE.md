# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this is

A screenshot-testing toolkit for Compose Multiplatform, analogous to Showkase (component catalog) +
Paparazzi (screenshot capture), but rendering through a real Compose Desktop/Skiko JVM window instead of
Android/LayoutLib — no emulator, no AVD, works headless in CI. Originally built inside a larger
monorepo as `screenshot-annotations`/`screenshot-processor`/`screenshot-testing-core`, extracted here as
its own project so unrelated repos can depend on it as an external artifact instead of `project(...)`.
Renamed `screenshot-*` → `viddik-*` (modules, packages, classes) as part of that extraction — see git
history for the exact rename map if cross-referencing old code/docs that still say
`DesktopScreenshot`/`ScreenshotComponent`/etc.

## Where the documentation lives

Three readers, three places. **README.md** is for someone deciding whether to use viddik: what it is,
the comparison table, installation, one fixture, the tasks, and a list of what else it does with a
link per topic — about 600 words, and it should stay near that. **`docs/*.md`** is for someone using
it: fixtures, running, the edit loop, portability, the showroom, design parity, configuration (with every plugin
option and the compatibility table), and `docs/agents.md`, the same facts as steps for an agent driving
viddik — a change to a command, a report file or a platform difference the matrix knows of belongs there
too. **This file** is for whoever changes the code: mechanisms,
measurements, dead ends. What changed in which version goes in the GitHub release notes, not in any
of the three. A new feature gets a section in the `docs/` file it belongs to and, if a newcomer needs
to know it exists, one line in README's list.

## Build & Test Commands

```bash
./gradlew build                                  # Build all 9 modules, and the whole gate: ktlint, the
                                                   # goldens, and both unit-test suites
./gradlew :viddik-testing-core:jvmTest            # Self-test suite (DemoViddik.kt) — NOT `test`, the
                                                   # module's jvm() target is unnamed so Gradle names the
                                                   # task jvmTest, not test (that only applies to plain
                                                   # kotlin("jvm") consumer modules)
./gradlew :viddik-testing-core:jvmTest -PsceneReuse=true --tests "*GeneratedViddikTests*"
                                                   # The same goldens through one shared scene (#40).
                                                   # Generated tests only: a shared scene cannot share
                                                   # a JVM with another Compose harness.
./gradlew :viddik-testing-core:jvmTest -Pfilter="Canary - Dialog"
                                                   # One fixture of the self-test suite; the consumer-
                                                   # facing spelling of this is the plugin's --component
./gradlew :viddik-processor:test                  # Fixture-metadata resolution (FixtureMetadataTest) and
                                                   # a 3000-fixture registry compiled with the Compose
                                                   # plugin (RegistryCompileTest, ~20 s) — plain
                                                   # kotlin("jvm"), so `test`, not `jvmTest`
./gradlew :viddik-gradle-plugin:test              # ViddikLayoutTest, the naming fork
./gradlew :viddik-matrix-report:test :viddik-android-capture:testAndroidHostTest
                                                   # The Android matrix's host-side halves (no emulator)
./gradlew publishForLoopTest -Dmaven.repo.local=$PWD/build/loop-test-repository
./gradlew :viddik-gradle-plugin:loopTest [-PloopTest.gradle=8.14]
                                                   # The edit loop from outside: a consumer's project
                                                   # against the artifacts just published. Six minutes;
                                                   # not in `check`. An absolute path: Maven's own rule
./gradlew -p samples :fixtures:viddikAndroidMatrix -PviddikMatrix.apiLevels=34
                                                   # The matrix end to end on one emulator (needs ANDROID_HOME)
./gradlew ktlintCheck                             # Style check (all 9 modules; jvmTest sourceSet in
                                                   # viddik-testing-core is deliberately excluded, see
                                                   # its build.gradle.kts — KSP-generated code lives there)
./gradlew ktlintFormat                            # Auto-fix style violations
./gradlew dokkaGenerate                           # Aggregated HTML docs at build/dokka/html/index.html
./gradlew publishToMavenLocal                     # Publish all 9 modules for local consumers to pick up
./gradlew :viddik-processor:publishToMavenLocal   # Single module, e.g. after a processor-only change
VIDDIK_RECORD_MODE=true ./gradlew :viddik-testing-core:jvmTest --tests "*runAllScreenshots*"
                                                   # Re-record the self-test golden PNGs (src/jvmTest/snapshots/).
                                                   # Only the ones a verification would reject: a record on a
                                                   # clean tree writes nothing. Add -Dviddik.forceRecord=true
                                                   # to rewrite the whole set (Compose/font/renderer bump).
```

CI: `.github/workflows/verify-goldens.yaml` runs `:viddik-testing-core:jvmTest` on every pull request
across `ubuntu-latest` / `macos-latest` / `windows-latest` (`fail-fast: false`, uploads the
`_DIFF.png` artifacts on failure), `samples.yaml` builds the consumer build — `:fixtures:viddikRecord`,
`:goldens-only:build` and the Android app on Linux, the iOS executable on a mac — `loop.yaml` runs
`loopTest` on the three systems — and `publish-viddik-snapshot.yaml` publishes on push to `main`. A release to Maven
Central is none of these: it is a dispatch of
`central.yaml` in **youndie/sborka**, described under "Publishing" below.
Dependencies are batched weekly by Renovate (`renovate.json5`) — Kotlin and KSP move together, and
anything under `org.jetbrains.compose` is labelled `goldens-may-change` because it can move a pixel:
those PRs need a re-record and a look at the diff, and the three-OS check failing on them is the
signal working, not a flake.

While iterating on viddik itself, downstream consumers resolve `io.github.youndie.viddik:viddik-*` via
`mavenLocal()` — after any change here, `publishToMavenLocal` before rebuilding them (the other two
sources, Central and `wip`, are under "Consumers"). Versions are bumped by hand in `gradle.properties`
(plain `version`, currently `0.10.4` — the head names the next release, see "Publishing");
Gradle/consumers cache by exact version+build hash so a republish under the same version is picked up
by build cache invalidation, not by version diffing — if a consumer's build looks stale after a
republish, `--no-build-cache` or bump the version.

Mutation testing: `viddik-processor`, `viddik-testing-core`, `viddik-gradle-plugin` and
`viddik-matrix-report` apply sborka's `io.github.youndie.sborka.mutation` (kaputt, version pinned by
sborka). Nothing is instrumented until `mutationTest` is named; then only lines changed since
`origin/main` get mutants, each run against the tests that reach it:
`./gradlew :viddik-testing-core:mutationTest -Pmutation.targets=jvm`. The first run's survivors are
issue #93.

## Module Structure

Dependency order: `viddik-annotations` (no deps on the others) → `viddik-testing-core` (depends on
`viddik-annotations`, KSP-processed by `viddik-processor` in its own `jvmTest`) / `viddik-showroom`
(depends on `viddik-annotations`) / any consumer module
(depends on both `viddik-annotations` + `viddik-testing-core`, KSP-processed by `viddik-processor`).
`viddik-gradle-plugin` depends on none of them at compile time — it only knows their coordinates.

- **viddik-annotations** — Kotlin Multiplatform (`android()`, `jvm("desktop")`, `iosArm64()`,
  `iosSimulatorArm64()`), Compose Multiplatform UI only (LazyColumn/Text/clickable — no platform
  APIs), so adding targets here is unconstrained.
  - **No `iosX64`.** Compose Multiplatform stopped publishing the Intel-simulator variant, and asking
    for it fails resolution of *every* compose artifact in `commonMain` ("Unresolved platforms:
    [iosX64]") rather than of that one target.
  - **`applyDefaultHierarchyTemplate()` is called explicitly**, because the root `gradle.properties`
    sets `kotlin.mpp.applyDefaultHierarchyTemplate=false`. Without it `kotlin.sourceSets.names` has no
    `iosMain` and the two iOS targets have nowhere to share an actual.
  - **`*KotlinMetadata` runs with `-Werror` again** (previously suppressed through 0.8 while
    `compose-multiplatform` was on 1.12 and `compose-material3` on `1.12.0-alpha03`, whose
    `org.jetbrains.androidx.lifecycle` vs `androidx.lifecycle` klibs collided by `unique_name` on
    `compileIosMainKotlinMetadata`). Both converged on `1.13.0`, so the scoped `-Werror` exception
    in `viddik-annotations` and `viddik-showroom` is gone.
  - `ViddikScreenshot` (`annotations/ViddikScreenshot.kt`) — the marker annotation (`name`, `group`,
    `width`, `height`, `darkVariant`, `tolerancePercent`, `captureAtMillis`). Every size parameter defaults to `UNSPECIFIED`
    (`Int.MIN_VALUE`, in `ViddikComponent.kt`) rather than to its old literal, because KSP substitutes
    defaults before the processor sees them: without a value nobody would write by hand, "omitted" and
    "written out as 400" are indistinguishable, and falling back to `@Preview` would override a
    deliberate 400. Resolution order per field is argument here → `@Preview` field → viddik default
    (400 / `AUTO_HEIGHT` / `"Default"` / the function's own name). `tolerancePercent` has the same
    shape for the same reason (`UNSPECIFIED_TOLERANCE = -1.0`, a share of pixels nobody writes) but no
    `@Preview` field to fall back to — like `darkVariant`, it is viddik's own. `captureAtMillis` too
    (`UNSPECIFIED_CAPTURE_TIME = -1L`), see "Capture at a moment of the clock" below.
  - `ViddikComponent` (`annotations/ViddikComponent.kt`) — runtime data class the processor emits into
    the generated registry (`name`, `group`, `width`, `height`, `content: @Composable () -> Unit`).
    `AUTO_HEIGHT = -1` lives here too.
  - `ViddikPreviewLabel` (`annotations/ViddikPreviewLabel.kt`) — optional interface
    (`val previewLabel: String`) a `@PreviewParameter` provider's value type can implement for a
    descriptive golden-file name instead of a bare index; see the processor bullet below for the
    fallback behavior.
  - `ViddikShowroom` (`ViddikShowroom.kt`) — the portable component browser: a search field over a
    list grouped by `group`, click navigates to a full-screen detail view with a `← group/name` back
    row. Used as the interactive desktop browser (`ViddikShowroom(GeneratedViddikRegistry.components)`
    in a `JavaExec`-launched window), as the Android and iOS one through `viddik-showroom`, and
    self-tested as three ordinary screenshots in `DemoViddik.kt` (list, mid-search, no matches).
    - Search is `matchesQuery` — `internal`, and unit-tested from the module's own `commonTest`
      rather than promoted to public API to make it reachable. The query is split on whitespace and
      every token has to appear in `"$group $name"`, case-insensitively, so `wid but` finds
      `Widgets / Button`. Whitespace-only is an empty query and matches everything; a stray space
      emptying the list would read as "this module has no components".
    - `grouped` is `groupBy { }.entries.sortedBy { it.key }` and not `toSortedMap()`: the latter
      returns a `java.util.SortedMap` and stopped compiling the day this module grew iOS targets.
    - The clear button draws `×` (U+00D7) and not `✕`: a glyph the font does not have is not just
      drawn wrong, it moves its neighbours, and this one has to survive whatever font a consumer's
      theme brings.
    - Insets (`WindowInsets.safeDrawing`) are handled here rather than in each host, so an embedded
      showroom keeps its search field out from under a notch. `safeDrawing` is empty on desktop, so
      the goldens are unaffected.
  - `ViddikShowroomState` (`ViddikShowroomState.kt`) — `query` + `selected`, hoisted and optional
    (`ViddikShowroom` remembers one if you pass none, so every old call site still compiles). It
    exists for the Android back gesture: only a `BackHandler` in the host can close the detail view
    instead of the activity, and this module must not depend on `androidx.activity` to provide one —
    activity 1.11 drags in the KMP `androidx.lifecycle`/`savedstate` artifacts, and this module
    publishes iOS klibs. `viddik-showroom` owns that dependency instead. It is also what lets a
    screenshot fixture photograph a mid-search screen, which otherwise needs typing to reach.
  - `ViddikStableGlyphs.kt` — `LocalViddikCapture` (`compositionLocalOf { false }`, provided as `true`
    only by `CaptureEngine`) and `Modifier.viddikStableGlyphs()`, the one thing a consumer has to
    write by hand for text under a blur/glass layer to be portable. `internal expect fun
    Modifier.glyphPerspectiveNudge()` has the platform halves: the desktop actual concats the 1e-9
    term onto the drawing canvas, the Android one returns the receiver. See "The hole: text inside a
    filtered layer".
  - `LocalViddikDarkTheme` (`ViddikTheme.kt`) — `compositionLocalOf { false }`. There's no real "system
    dark mode" on a JVM/desktop test harness, so `darkVariant = true` fixtures must read this local
    themselves and branch their own `MaterialTheme` (see `DemoViddik.kt`'s `SampleTextPreview`) — the
    processor only wraps the dark-variant content in `CompositionLocalProvider(LocalViddikDarkTheme
    provides true) { ... }`, it doesn't force a theme.

- **viddik-showroom** — Kotlin Multiplatform (`android()`, `jvm("desktop")`, both iOS targets), the
  optional host layer and the only viddik artifact that ever belongs on a consumer's `main`.
  - `ViddikShowroomApp` (commonMain) — `ViddikShowroom` inside a default `MaterialTheme`, with the
    state hoisted so the back handler can reach it. `ViddikShowroom` itself imposes no theme, which is
    what the capture engine wants; a running app wants the opposite.
  - `ViddikShowroomBackHandler` — `internal expect`, `androidx.activity.compose.BackHandler` on
    Android and nothing on the other two. It lives HERE and not in `viddik-annotations` for the
    dependency reason recorded above: `androidx.activity` brings AndroidX's own KMP `lifecycle` and
    `savedstate`, whose klibs collide by `unique_name` with the `org.jetbrains.androidx` forks
    Compose Multiplatform ships. Confining it to `androidMain` of this module keeps it off the iOS
    metadata classpath.
  - `ViddikShowroomActivity` (androidMain) — abstract `ComponentActivity`, one `components` override.
    `ViddikShowroomUIViewController` (iosMain) — a `ComposeUIViewController` factory, PascalCase by
    Compose Multiplatform convention with ktlint's `function-naming` suppressed for it.
  - Both take the registry as an argument rather than looking it up. The desktop launcher's reflection
    works because a Gradle task assembles its classpath; on a device the registry is an ordinary
    reference in the consumer's own module, so a fixture that stopped compiling is a build error and
    not an empty list at launch — and Kotlin/Native has no reflective lookup to offer anyway.

- **viddik-processor** — Plain `kotlin("jvm")`, KSP `SymbolProcessor`. Publication needs an explicit
  `publishing { publications { create<MavenPublication>("maven") { from(components["java"]) } } }`
  block in its own `build.gradle.kts` — `maven-publish`/the `viddik.publishing` convention plugin does
  NOT auto-create one for a plain-jvm module the way it does for `kotlin("multiplatform")` targets.
  - **Which run is this?** KSP options are project-wide — one `ksp { arg(...) }` map for every run in
    a module — so `viddik.generateTests` cannot say "tests for the JVM run, registry only for the
    common one". `ViddikProcessorProvider` reads it off `environment.platforms` instead: a run over
    one compilation reports that compilation's single platform, a run over `commonMain` reports every
    target the module has. `shouldGenerateTests = generateTests && !commonRun && jvmRun`, because
    JUnit 5 is a JVM library and a `commonMain` run has to emit code every target compiles.
  - `ViddikProcessorProvider` — `SymbolProcessorProvider`, registered via
    `src/main/resources/META-INF/services/com.google.devtools.ksp.processing.SymbolProcessorProvider`
    (a one-line file naming `io.github.youndie.viddik.processor.ViddikProcessorProvider` — **if you
    rename this class, this file must be updated too**, or KSP fails at runtime with `Provider ... not
    found` even though everything compiles fine). Reads the `viddik.generateTests` KSP option
    (`environment.options["viddik.generateTests"] != "false"`) — consumers that only want the browser
    registry and not JUnit5 test generation (e.g. an Android app module) set
    `ksp { arg("viddik.generateTests", "false") }`.
  - `FixtureMetadata.kt` — how a fixture's name, size and theme are decided, deliberately free of KSP
    so it can be unit-tested without standing up a compilation (`FixtureMetadataTest`, 12 tests; this
    module had no test source set before). `resolveFixture()` takes `ScreenshotArgs` + a nullable
    `PreviewArgs` and returns null after reporting through an `onError` callback rather than picking a
    winner when the two contradict each other.
  - `RegistryEmitter.kt` — the registry's KotlinPoet, KSP-free for the same reason: `registryFiles()`
    takes the resolved entries and returns the files, and `RegistryCompileTest` compiles them.
    **The registry is chunked, one file per 200 entries** (`REGISTRY_CHUNK_SIZE`), and both halves
    of that are load-bearing. One `buildList` put every entry in `GeneratedViddikRegistry.<clinit>`,
    ~35 bytes each, and the JVM's 64 KB per method ended it between 1000 and 2000 fixtures ("Method
    too large", found by a synthetic 2000-fixture benchmark on 01.10.2026). Splitting into functions
    of one file was measured and is not enough: the Compose compiler hoists every capture-free `content`
    lambda into a `ComposableSingletons` class *per file*, ~18 bytes each in its `<clinit>`, which
    was 55 KB at 3000 fixtures. So `components` concatenates `viddikRegistryChunkN()` — `internal`
    top-level functions, each in `GeneratedViddikRegistryChunkN.kt` with its own singletons — in
    order, because `dynamicTests` shards by index. The test holds every generated method under
    16 KB, a quarter of the limit, and checks that the singletons were there to measure. A shrinking
    module was checked too: KSP deletes the chunk files a run no longer writes.
    A fixture in a file without `package` is imported by name (`inDefaultPackage`, #98): its qualified name
    is a bare one, which the generated package does not see. Its provider and wrapper need nothing, being
    `ClassName`s that KotlinPoet imports by itself. `DefaultPackageViddik.kt` is that shape in the self-test.
  - `ViddikSymbolProcessor` — scans `@ViddikScreenshot`-annotated functions, one-shot (`invoked` guard,
    since KSP calls `process()` repeatedly across rounds). Also reads
    `androidx.compose.ui.tooling.preview.Preview` off the same function when there is one —
    `name`/`group`/`widthDp`/`heightDp`/`uiMode`. That exact FQN is the point: Compose Multiplatform
    1.12 ships it in common and it is the same one Android uses, so a single annotation is read by the
    IDE preview pane, by Android's screenshot tooling and by viddik. The legacy
    `androidx.compose.desktop.ui.tooling.preview.Preview` is deliberately not read — it cannot serve
    Android, which is the whole reason for reading `@Preview` at all. Bare `@Preview` is **not**
    scanned here (the loop and `previewGoldens` find them another way, see "Plain previews" under the loop): `@ViddikScreenshot` stays the opt-in, because capturing every preview in a codebase would
    turn IDE-only previews into goldens, most of which cannot render headless (the official Android
    tool reached the same conclusion with its own separate `@PreviewTest` marker).
    - `uiMode` and `darkVariant` are different questions and must not be conflated: `uiMode =
      UI_MODE_NIGHT_YES` says *this* fixture is dark (one entry, wrapped in the dark composition local,
      no `" Dark"` suffix), while `darkVariant = true` asks for a *second* entry beside a light one.
      Both at once is a hard error — the alternative is a dark golden with an identical dark golden
      next to it. `uiMode` is a bit field, so the check is `(uiMode and 0x30) == 0x20`, not equality;
      the constants are mirrored from `AndroidUiModes` rather than depended on, since the processor is
      a plain JVM module with no Compose on its classpath.
    - **Multipreview expansion.** `@Preview` is repeatable and a multipreview is just an annotation
      class carrying several, so `collectPreviews()` recurses into annotations' *declarations* looking
      for more. Two shapes have to be unwrapped: `@Preview` written directly, and
      `Preview.Container` — a repeatable annotation read off an already-compiled declaration (which is
      what `@PreviewLightDark` is) arrives wrapped. `MAX_MULTIPREVIEW_DEPTH` is a backstop against an
      annotation cycle, which the compiler permits; `SKIPPED_ANNOTATIONS` keeps the walk from
      resolving half of stdlib's annotation graph per fixture. With several previews the
      `@ViddikScreenshot` name becomes a stem (`"$stem - $discriminator"`) — it cannot *be* the name,
      it would be the same one for all of them — and the discriminator is the preview's own name, or
      its index when it has none. Every built-in multipreview names its previews
      (`"Light"`/`"Dark"`, `"85%"`…`"200%"`, `"Phone"`/`"Tablet"`), so the index path is only for
      hand-rolled ones.
    - `darkVariant` alongside several previews is an error: it doubles every fixture the function
      produces, so one `@PreviewFontScale` would quietly become fourteen goldens.
    - **`fontScale`** is honoured by `CaptureEngine`, which overrides `LocalDensity`'s font scale and
      *only* its font scale. Scaling the density too would change what a dp is worth and resize every
      golden `@PreviewFontScale` produces — `ViddikDensityTest` pins both halves of that. Without this,
      `@PreviewFontScale` would record seven identical images.
    - **`device`** is read for its size only, and only in the `spec:` form (`parseDeviceSpec`).
      `dpi`/`orientation`/`isRound` are a density or a device shape a plain canvas has no equivalent
      for, and a named device (`id:pixel_5`) has its dimensions in Android's catalogue, not in the
      annotation. Both are `logger.warn` rather than errors on purpose: a fixture carrying `device` for
      the IDE's sake is still a good fixture, it just doesn't get that device. The size sits *below*
      an explicit `widthDp`/`heightDp` in precedence and above viddik's default.
    - **`@PreviewWrapper`** (`collectWrappers()`, same recursive walk) wraps the generated content
      lambda in `Wrapper().Wrap { fixture() }`. This is the answer to what this file used to call
      unsolvable — "Typography can't be forced onto a fixture from outside" is still true of the
      *composition*, but the wrapper is applied at codegen time, outside it. A project's own
      `@AppPreviews` annotation can therefore carry the bundled-font theme and the light/dark pair at
      once, and a fixture that forgets its harness stops being a way to record a golden drawn in the
      host's system font. More than one distinct wrapper resolving onto one function is an error. Rules enforced: must also be `@Composable`;
    all parameters must have defaults, **except** exactly one parameter annotated `@PreviewParameter`
    (mirrors Compose tooling's own convention) — that's the sole non-default-param exception.
    - Static entries (no `@PreviewParameter`) generate one `add(ViddikComponent(...))` call per
      annotation, plus a second one suffixed `" Dark"` wrapped in `CompositionLocalProvider` when
      `darkVariant = true`.
    - Parameterized entries can't be resolved at compile time (`PreviewParameterProvider.values` is a
      runtime `Sequence<T>`) — the processor instead generates code that instantiates the provider
      class **at runtime** and `.mapIndexed`s over `.values`, so KSP only ever needs the provider's
      qualified class name, not its contents. Label naming, precedence:
      `(param as? ViddikPreviewLabel)?.previewLabel ?: param.toString()`, `.take(60)`, **then the loop
      index is always appended** (`" #" + index`) regardless — this was a real bug fix: several
      variants of one downstream consumer's list-item state had identical `toString()` output in their
      first 60 characters and collapsed into one golden file before the index suffix was added
      unconditionally.
    - Generates `GeneratedViddikRegistry` (object, `val components: List<ViddikComponent>`, built from
      the chunk files described under `RegistryEmitter.kt`) always, and
      `GeneratedViddikTests` (a `@TestFactory` JUnit5 class calling `ViddikEngine.dynamicTests(...)`)
      only when `generateTests` is true. Both go in package `io.github.youndie.viddik.generated`.
    - KotlinPoet `CodeBlock`s use `·` (middle dot) as escaped literal spaces in generated string
      concatenation — plain spaces get collapsed/reformatted by KotlinPoet's own indentation logic.

- **viddik-testing-core** — Kotlin Multiplatform, but only ever declares a plain unnamed `jvm()` target
  (do not swap in a named `jvm("desktop")` here or the module's own `jvmMain`/`jvmTest` source-set
  folders stop matching and `compileKotlinJvm` silently goes `NO-SOURCE` — this exact mistake shipped
  once via a shared `wip.kmp-base-library` convention plugin that force-added Android/iOS/wasmJs
  targets this AWT-only module can't actually support). JUnit5 is isolated to this module — nothing
  else in the project has an opinion on test framework.
  - `CaptureEngine.captureComposable(width, height, compositionLocals, content)` — the actual capture,
    via `runDesktopComposeUiTest`. Requires `Dispatchers.setMain(UnconfinedTestDispatcher())` before
    composing (Compose Desktop UI tests don't auto-install a Main dispatcher the way Android
    instrumented/Robolectric tests do; anything using `collectAsStateWithLifecycle` or similar throws
    without it). `height == AUTO_HEIGHT` lays out in a tall fixed canvas (`MAX_AUTO_HEIGHT_CANVAS =
    4000px`), measures actual content height via `onGloballyPositioned`, and crops the final image —
    avoids hand-picking a `height = 680`-style magic number per fixture. The *scene* is that tall;
    the raster surface is not. It is created at the measured height (issue #31), because everything
    below it was encoded to PNG and decoded back only to be cropped away: 1.6 Mpx per capture to keep
    0.02 Mpx. Measured on this suite, 1353 ms of capture time became 764 ms with all 28 goldens
    byte-identical. A dialog capture is the exception and keeps the full canvas — it is centred in
    the window, and auto-height does not measure it reliably anyway. Content that opens
    `Dialog`/`Popup` produces a second semantics root — `onRoot()` throws `"Expected exactly '1' node
    but found '2'"` in that case, so the engine checks `onAllNodes(isRoot())` first and falls back to
    `onNode(isDialog())` for both the capture and the measured height. Auto-height is NOT reliable for
    dialog content (measured height has been observed as either the full canvas or an under-measured
    placeholder depending on what `isDialog()` matches in a given dialog tree) — fixtures that open a
    dialog directly or indirectly should always pass an explicit `height`. The image itself does not
    come from `captureToImage()`: the engine renders the scene (`SkikoComposeUiTest.scene`, public)
    into a `Surface` of its own whose canvas already carries the 1e-9 perspective term, which makes
    Skia rasterize glyph outlines with its own path rasterizer instead of the host font backend. That
    is what makes goldens portable across OSes, and doing it at the scene rather than at a node is
    what extends it to `Dialog`/`Popup`, which Compose renders into roots of their own — a dialog is
    then cropped out of the scene image by its semantics bounds.
  - `ImageDiffer` — pixel-for-pixel diff, paints every mismatched (or out-of-bounds) pixel solid red in
    the output `DiffResult.diffImage` so the artifact is a readable visual diff, not just a boolean.
    `DiffResult.matches(tolerancePercent: Double = DEFAULT_TOLERANCE_PERCENT)` — NOT a `val`, a
    function. `DEFAULT_TOLERANCE_PERCENT = 0.05` plus `DEFAULT_CHANNEL_TOLERANCE = 2` (per-channel
    slack, originally for lossless-codec decode differences between platform Skia builds, also covers
    the last few glyph-outline quantization pixels). It was 0.5 while cross-platform text rendering
    was unfixed — see "Cross-platform golden portability" for why it no longer needs to be.
    - **The pixel floor only absorbs faint pixels.** `DEFAULT_MIN_MISMATCHED_PIXELS = 16` passes a
      comparison whatever the share — but only when no mismatched pixel is past
      `DEFAULT_FLOOR_CHANNEL_DELTA = 96` (`DiffResult.pronouncedPixels == 0`; out-of-bounds pixels
      always count as pronounced). Before that the floor counted pixels only, and measured in
      screenshot-bench (01.10.2026) a full stop appended to a heading — 12–13 px at a channel delta of
      223 — passed verify on 8 of 10 fixtures even at zero tolerance, while the residue it exists for
      is faint: Linux-recorded goldens on macOS, N=50, at most 13 px at delta 47. This repository's own
      goldens measure delta ≤ 2 on Linux and macOS. 96 is twice the 47. Both are configurable:
      `viddik.minMismatchedPixels` / `viddik.floorChannelDelta`, the plugin's `minMismatchedPixels` /
      `floorChannelDelta`; `floorChannelDelta = 255` is the old count-only floor. The share
      (`tolerancePercent`) still counts every pixel alike — a per-fixture tolerance is how the
      filtered-layer hole, whose residue is *not* faint, is paid for.
    - **The share can be held to a count of pronounced pixels** (`pronouncedPixelBudget`, issue #64).
      A share grows with the canvas: at 0.05% a 360×800 screen absorbs a status dot turning red (90
      px at delta 199) that a one-row fixture fails at 0.45%, and since record shares the comparison
      the stale screen golden is kept too — downstream, a shared icon change rewrote 6 of ~30
      screens. `matches` now also requires `pronouncedPixels <= pronouncedPixelBudget` on the share
      path. **16 by default from 0.8** (`DEFAULT_PRONOUNCED_PIXEL_BUDGET`), unlimited before
      (`UNLIMITED_PRONOUNCED_PIXELS`, still the way to turn it off): a finite default fails goldens an
      edit had already gone past on the first verify after an upgrade, which made it a minor-version
      decision rather than a patch. 16 is what this module's `jvmTest` ran at on three OSes while the
      budget was opt-in. A fixture with its own `tolerancePercent` is exempt — `verify`'s default
      argument — because what it pays for is the filtered-layer residue, which is pronounced. The
      matrix report's `matches()` takes the default too, so a cell with a small but pronounced
      difference from its reference is `DIFFERS`, not `SAME`.
    - **Where it changed: `DiffResult.regions`** (#80). Mismatched pixels are binned into
      `REGION_CELL` (16 px) cells as the differ meets them, each cell keeping its exact bounding box,
      and cells touching each other (diagonals too) make one `DiffRegion`, largest first. Lazy, like
      `diffImage`, and the bins are allocated by the first mismatched pixel, so a comparison that
      matches pays nothing. 16 px keeps a changed word one region and two buttons a screen apart two.
      `summary.json` (verify and matrix) lists the 16 largest and counts the rest.
    - **`DiffCrop`, the change at a size it can be read at** (#79). Regions within `CROP_JOIN` (48 px)
      of each other share a box, at most `MAX_CROPS` (4) boxes with the rest joining the nearest, so
      every changed pixel is in some panel; each box plus `CROP_MARGIN` (16 px) becomes one row of
      expected | actual | diff, scaled up by a whole factor (up to 8) when its shorter side is under
      96 px. `verify` writes it as `_CROP.png` beside the other three (and deletes it with them), the
      matrix report as `<slug>/crop/<file>` for every cell with a diff. The reason for it is the
      reader: a 1080×2400 pair scaled down to fit a viewer, or a vision model's input, loses exactly the
      one- or two-pixel changes the budget above exists to catch.
  - **Per-fixture tolerance** (0.3.1). `ViddikComponent.tolerancePercent: Double?` carries what
    `@ViddikScreenshot(tolerancePercent = ...)` asked for, and `ViddikEngine.verify` resolves
    component → `viddik.tolerancePercent` system property → `DEFAULT_TOLERANCE_PERCENT` in its own
    default argument, so an explicit call argument still wins over all three. It exists for the one
    rendering path that is not portable and cannot currently be fixed from the capture root — text
    inside a layer carrying a `RenderEffect`; see "The hole: text inside a filtered layer" below for
    the measured mechanism and the fix that does work. The alternative was raising the
    module-wide threshold, which un-checks every other fixture to cover one. Nullable rather than
    defaulted to the engine's number: a component carrying a copy of today's default would pin the
    fixture to it. The processor emits the argument **only when stated** — always emitting
    `tolerancePercent = null` would break every fixture in a module built against pre-0.3.1
    annotations, not just the ones using the feature — validates the range once per function rather
    than once per preview (a multipreview would otherwise repeat the complaint), refuses anything
    outside 0-100, and warns at exactly 100, which is a fixture that can no longer fail. Covered end
    to end: `FixtureMetadataTest` (resolution), `GeneratedToleranceTest` (that the processor actually
    *emits* it — the only test that reads `GeneratedViddikRegistry` back), `ViddikToleranceTest`
    (precedence, through `verify` against a deliberately unmatchable golden; disabled under
    `VIDDIK_RECORD_MODE`, which turns every verify into a write). Two demo fixtures carry
    `tolerancePercent = 0.2` purely so the codegen path is live in this repo's own suite — their
    goldens do not need it.
  - **Scene reuse** (`viddik.sceneReuse`, the plugin's `sceneReuse`, **on by default in the plugin, off in the engine** — issue #40).
    One `runDesktopComposeUiTest` is held open on a thread of its own (`CaptureSession`) and serves
    captures from a queue, instead of standing a scene up per fixture. Measured: 403 same-sized
    fixtures go from 13.3 to 5.7 ms per capture; this repo's own mixed-size suite from 22.4 to
    13.4 ms. Four things were paid for on the way and must not be undone:
    - **The window has to match the fixture's canvas.** A `Dialog` centres itself in the *window*,
      not in the scene, so `Canary/Dialog` came out 49–56% different while the session kept one
      window and only resized `ComposeScene.size`. The session therefore closes and reopens whenever
      the next fixture has another canvas — and `dynamicTests` sorts fixtures by size under reuse,
      or a suite whose sizes alternate reopens per fixture and gains nothing (measured: 15.5 s
      against 15.0 s before sorting).
    - **Only one Compose harness per JVM.** A run mixing own-scene captures with the shared one
      wedges — the same constraint #35 measured from the parallel side. That is why the CI step and
      the `-PsceneReuse=true` switch run `--tests "*GeneratedViddikTests*"` only: this module's other
      tests stand up harnesses of their own.
    - **The session must fail loudly.** The first version deadlocked silently: the worker died inside
      the harness, nothing answered, callers blocked forever, and an uncaught exception on a daemon
      thread goes to a stderr the test runner has taken over. It now records the failure and answers
      every waiting and future job with it, with a 120 s ceiling.
    - **A capture that throws retires its scene** (`retired`, issue #62). A fixture throwing
      mid-measure (duplicate `LazyColumn` keys) got its own exception back, but the scene was left
      half-way through a pass with the worker alive: `fatal` stayed empty, `start()` kept the scene,
      and every later fixture of that canvas waited out the 120 s and failed with a cause-less
      timeout — measured downstream as a ~20 s run turning into hours. Now the worker sets `retired`
      *before* answering and leaves the harness; the next `start()` joins its teardown (no pill: a
      retired scene takes no jobs) and opens a fresh one. A caller that times out sets `retired`
      too, so a wedge from some other cause costs one timeout, not one per fixture. The test that
      pins it (`a fixture that throws does not wedge the scene for the next one`) timed out at 30 s
      before the change.
    - **Every fixture arrives the same way.** The harness's own `setContent` is used once, for empty
      content; every fixture then goes through `ComposeScene.setContent`, so none of them is the
      special first one.
    `ViddikSceneReuseTest` pins the pixels (forward, reverse, repeated, and the three canaries with
    roots of their own), and `verify-goldens.yaml` runs the whole suite through both paths on three
    OSes — the flag is only worth having while they agree.
    - **Where the default lives is the design decision.** `sceneReuse.convention(true)` is on the
      *extension*, so it applies to the tasks this plugin registers — which run the generated
      screenshot tests and nothing else, the exact condition a shared scene needs. The engine's own
      `viddik.sceneReuse` stays off when the property is absent, so `captureComposable` and
      `ViddikEngine.verify` called from a hand-written test keep a scene per capture: there nobody
      can know what else shares the JVM. This module's own `jvmTest` is that case — it mixes
      `RerootingCanaryTest`'s harness with the generated fixtures, and would wedge if the engine
      defaulted to reuse.
  - **Capture at a moment of the clock** (`captureAtMillis` on `@ViddikScreenshot`,
    `ViddikComponent` and `captureComposable`). Content that is never idle — a busy spinner looping on
    `withFrameMillis` for as long as it is composed — could not be captured: with `autoAdvance` on,
    the harness's `waitForIdle` advances a frame while `frameRecomposer.hasPendingWork()`, and a
    parked frame awaiter is pending work forever. The shared scene timed out after 120 s (on 0.7.0
    taking the rest of the shard with it, #62); a scene of its own spun with no limit at all
    (`testTimeout` is infinite). Measured against CMP 1.12.1's `SkikoComposeUiTest`, three facts the
    shape rests on:
    - **A frozen clock does not wait for frame awaiters.** `isIdle()` only consults
      `hasPendingWork()` when `mainClock.autoAdvance` is on, so with it off `setContent` returns once
      the first composition is laid out, and `advanceTimeBy` runs the render loop's frames — one per
      16 ms, each with its recomposition — up to the moment. `autoAdvance` is set on *every* capture
      (`= captureAt == null`), so nothing frozen can reach the next fixture of a scene.
    - **`advanceTimeBy` rounds up to a whole frame**, and a fresh scene's clock starts at 0 with
      frames at 16 ms multiples: 500 draws the frame at 512. `ViddikEndlessAnimationTest` pins the
      512, since a harness that starts or steps its clock otherwise moves every such golden.
    - **The harness's `InfiniteAnimationPolicy` cancels infinite transitions only while
      `autoAdvance` is on.** A frozen capture therefore draws `rememberInfiniteTransition` at its
      moment rather than stopped; raw `withFrameMillis` loops were never covered by the policy at
      all, which is why the defect existed.
    **A timed fixture always gets a scene of its own** (`CaptureSession.captureAlone`: stop the shared
    one, capture through `captureInItsOwnScene`, let the next fixture reopen). The spinner that
    prompted this draws the frame time itself (angle = time modulo a turn), not the time since it
    started, so in a shared scene its picture depended on what was captured before it — measured with
    the routing removed: 97 px apart from a scene of its own on the *first* capture under reuse, before
    anything else ran. With it, both paths are byte-identical and the `Demo/Endless spinner` golden
    verifies through both on three OSes. Opt-in rather than a settle budget applied to everything: a
    fixture that unexpectedly never settles is a defect the timeout should keep reporting, and a
    budget would record it instead. The 120 s timeout's message now names this as the first suspect.
    The Android matrix reads it too, see `stageRunEnd` there.
  - **Sharding** (`viddik { shards = N }` → the `viddik.shards` KSP option, issue #35). The processor
    emits N `GeneratedViddikTests<k>` classes instead of one, each calling
    `dynamicTests(components, shard = k, shards = N)`, and the plugin sets `maxParallelForks = N` on
    verify and record. Four things make it non-obvious:
    - **The split is applied to the runtime registry, not at codegen time.** A `@PreviewParameter`
      fixture only becomes its entries when the registry is built, so the fixtures the processor
      sees are not the fixtures the run has.
    - **Both emitters have to shard.** The processor writes the class for fixtures in a test source
      set, `ViddikGenerateTestsTask` writes it for the `showroomTargets` shape, and their output is
      meant to stay identical. `samples/fixtures` sets `shards = 2` purely so the task's side of it
      is exercised on every pull request.
    - **An empty shard is normal; a filter matching nothing is not.** `dynamicTests` judges the
      `viddik.filter` failure against the whole module before slicing, or an over-narrow
      `--component` would fail in three forks and pass in the fourth.
    - **Design parity is not split**: it clears one report directory and rewrites one summary, so
      shard 0 measures everything and the others return no tests.
    **Two shards by default** (`shards.convention(2)`), and the number is a compromise between two
    measurements that disagree: on a downstream suite of 748 fixtures on an 8-core laptop, two forks
    took a verification from ~52 s to ~25 s and four to ~18 s; on a synthetic 400-fixture suite on a
    20-core Linux box, four forks took 19.7 s against one fork's 18.7 s — *slower*. The forks run
    concurrently in both cases (four test JVMs alive, load ~4, 5 GB of 16 GB used), so what does not
    scale is per-fork JVM and Compose/skiko start-up, ~1.9 s against ~7 ms per capture. A module with
    a few dozen fixtures should set `shards = 1`.
    - **The options have to be inputs of the KSP task, or they do nothing.** `KspExtension.arg { }`
      takes a `CommandLineArgumentProvider`; written as a lambda it declares no inputs, so the KSP
      task's cache key does not contain `viddik.generateTests` or `viddik.shards`. With
      `org.gradle.caching=true` Gradle then restores an output generated under the *previous* values
      and the setting silently does nothing — which is how `shards = 4` produced one test class
      three measurements in a row on a consumer build, and how `generateTests = false` has been
      quietly broken since it shipped. The plugin now also declares both as `inputs.property` on
      every `ksp*` task. A measurement that changes one of these settings must check that the
      generated classes actually changed; `--no-build-cache` is what exposed it.
  - **KSP reads a declarations-only snapshot of the main classes** (`kspDeclarationSnapshot`, on by
    default; `ViddikKspDeclarationsTask`, one `viddik<KspTask>Declarations` per JVM target). KSP re-runs
    on any change to a class on its classpath, and the Compose compiler puts
    `@FunctionKeyMeta(startOffset, endOffset)` on every composable, so retyping a literal changes every
    composable after it — measured on a 1000-fixture module, `kspTestKotlin` re-ran on every
    component edit (~0.8 s, `Dirty / All: 100%` in `-Pksp.incremental.log=true`) and produced the same
    registry. The snapshot keeps signatures, fields and constants, annotations, Kotlin metadata and
    resources, drops bodies, debug info, `FunctionKeyMeta`, synthetic and function-local classes, and
    rewrites a file only when its snapshot changes. `DeclarationSnapshotTest` pins both directions.
    - **The classpath swap lives in `taskGraph.whenReady`, not `configureEach`.** KSP fills
      `kspConfig.libraries` in the action it registers its task with, and Gradle runs that action
      after an earlier `configureEach` — which therefore sees an empty classpath, and anything it sets
      is appended to. A nested `tasks.named(...).configure` from there is rejected outright. The
      `dependsOn` on the snapshot task is declared in `configureEach`, because the graph is built by
      `whenReady`. Works with the configuration cache (stored and reused). Under isolated projects
      `whenReady` is allowed but `graph.allTasks` is not — it hands a project tasks created by other
      projects — so the task is found by path (`graph.hasTask`) and fetched from the project's own
      container.
    - **Project dependencies go through `ViddikDeclarationsTransform`** (issue #53). A module with
      no main sources and fixtures that draw components from sibling modules had nothing to snapshot:
      the components arrive as those modules' `jvmJar`, and a body edit there still left KSP 100% dirty.
      The transform (jar or class directory → `viddik-declarations`) snapshots each project artifact
      on the test compile classpath; the swap replaces exactly the project jars and class directories
      the two lenient artifact views return, so an artifact of another kind is neither dropped nor
      replaced. A transform rather than a task because it reads only the artifact, which isolated
      projects allow, and caches per artifact.
  - `ViddikEngine` — the record/verify harness (Paparazzi-equivalent). `VIDDIK_RECORD_MODE` env var
    (not a Gradle property — set it in the shell/CI step) toggles write-golden vs compare-and-fail.
    - **Recording writes only what a verification would reject** (`recordGolden`, issue #29). It renders
      the fixture, compares it with the existing golden through `ImageDiffer` at the same three
      thresholds `verify` resolved, and writes only when that comparison fails; `viddik.forceRecord`
      (the plugin's `--force`) skips the comparison. Measured on this repository's own suite before
      the change: a record on a clean tree rewrote 4 of 28 goldens, all 4 green under verify before
      and after — a PNG written from a render that differs only within tolerance is a new file
      carrying the same picture, which is review noise here and a new blob per file in a consumer
      whose goldens are in Git LFS. Afterwards: 0 of 28. An unreadable golden counts as a mismatch
      and is replaced, since repairing one is what a record is for. The record path of `dynamicTests`
      also appends one trailing test (`RECORD_SUMMARY_TEST_NAME`) that prints what the run wrote and
      what it kept — a silent no-op task reads exactly like a task that never ran. The tally behind it
      is keyed by fixture display name rather than a pair of counters, because `ViddikFilterTest`
      calls `dynamicTests` in the same JVM and would otherwise reset or inflate them.
    - **Verify, unlike record, fails on an unreadable golden — by name** (`readGolden`, issue #61).
      `ImageIO.read` returns `null` for a file it cannot decode, and that `null` reached the differ as
      a bare `NullPointerException`. The usual cause is Git LFS: a clone or `git worktree add` without
      `git lfs pull` leaves every golden a ~130-byte text pointer, and a suite-wide wall of NPEs read
      as cross-OS drift. A file starting with `version https://git-lfs.github.com/spec/` gets "is a
      Git LFS pointer … Run `git lfs pull`"; anything else gets "is not an image ImageIO can read".
      `ViddikUnreadableGoldenTest` pins both.
    - **A failed verification writes three files, not one** (issue #63): `_DIFF.png`, plus the render
      as `_ACTUAL.png` and a byte copy of the golden as `_EXPECTED.png`. The diff paints every
      mismatched pixel solid red over the render, so it shows where but never what — on a real
      screen the red block sits exactly over the text that changed — and the only way to see the new
      render was a record that overwrites the golden. On CI the reports directory is the uploaded
      artifact, so it has to be self-contained. `verify` deletes this fixture's three files before
      comparing, per fixture rather than the whole directory, because a shard or a `--component` run
      sees only some fixtures and must not wipe another fork's report. `ViddikVerifyReportTest`.
    - **`summary.json`, the same verification as data** (`ViddikVerifyReport.kt`, #80). Every fixture
      `verify` compares writes `<reportsDir>/results/<golden name>.json` — per fixture, like the PNGs,
      for the same shard and `--component` reason — and the verifying run appends one trailing test,
      `VERIFY_SUMMARY_TEST_NAME`, that gathers them into `<reportsDir>/summary.json` (written to a
      temporary file and moved, since two forks finish at about the same time; the last one has the
      fullest view, and the entries stay the authority). It also drops the entries of fixtures the
      module no longer has. An empty shard gets no summary test, so it stays empty. `verifiedAt` is the
      entry file's modification time, not a clock read: the build's `kapkan:wall-clock` rule refuses
      `System.currentTimeMillis()` in main code, and the file system's stamp needs no agreement
      between forks. A recording run writes no entries. `ViddikVerifyReportTest`.
    `viddik.snapshotsDir`/`viddik.reportsDir` **system properties** (not env vars) override the
    defaults (`src/desktopTest/snapshots`, `build/reports/screenshots`) — needed because different
    consumer modules name their JVM target differently (`jvm()` vs `jvm("desktop")`), and
    `GeneratedViddikTests` calls `dynamicTests(...)` with no parameters, so there's no way to thread an
    override through generated code; every consumer's `build.gradle.kts` sets these explicitly via
    `systemProperty(...)` on its `Test` task — see `viddik-testing-core/build.gradle.kts` itself for
    the pattern (`src/jvmTest/snapshots`, since this module's own target is unnamed `jvm()`). Same
    system-property override pattern for the diff tolerance: `viddik.tolerancePercent`.
    - `viddik.filter` selects a subset of fixtures, which is the only way to reach one component:
      `dynamicTests` is the sole entry point generated code calls, and Gradle's `--tests` can't see
      dynamic tests. Case-insensitive **substring** of `"$group - $name"` with `*`/`?` as wildcards
      (unanchored via `containsMatchIn`, so a bare `Primary` works without naming the group; regex
      metacharacters in the pattern are escaped and match literally). A filter matching nothing
      **throws**, listing the components that do exist — an over-narrow filter would otherwise be
      indistinguishable from a passing run. Because the filter lives in `dynamicTests` rather than in
      the processor, it reaches consumers that were built against an older `viddik-processor`; the
      surface `viddik-gradle-plugin` puts on it is `--component`. Covered by `ViddikFilterTest`
      (jvmTest), which counts the returned `DynamicTest`s without ever executing them — a
      `DynamicTest` doesn't capture anything until it runs.
  - **Design parity** (`ViddikDesignParity.kt` + `ViddikEngine.designParity` / the
    `viddik.designParity=true` branch of `dynamicTests`). A second comparison, against a PNG exported
    from the design the fixture was built to, in `<snapshotsDir>/design/` (`viddik.designDir`) under
    the same `fileNameFor` name as the golden. Its own numbers — `DEFAULT_DESIGN_TOLERANCE_PERCENT =
    5.0`, `DEFAULT_DESIGN_CHANNEL_TOLERANCE = 16`, `viddik.designTolerancePercent` /
    `viddik.designChannelTolerance` — because the reference is drawn by another rasterizer and the
    golden thresholds fail on anti-aliasing alone; the fixture's own `tolerancePercent` is deliberately
    not consulted. `designParity` returns a `DesignParityResult` (MATCH / MISMATCH / SIZE_MISMATCH /
    MISSING_REFERENCE) and never throws on a mismatch; it always writes `<name>_ACTUAL.png` and a
    `_DIFF.png` when any pixel differs, into `<reportsDir>/design/`. The run-level branch adds one
    trailing dynamic test, "Design parity summary", which rewrites `summary.json`/`summary.txt`
    (`DesignParityReport` — rewritten after every fixture too, so the files exist when a strict run
    stops early) and **fails when no fixture had a reference** — a wrong directory would otherwise be a
    green run of nothing. Per-fixture failure only under `viddik.designStrict=true`. The parity branch
    removes the previous run's `_ACTUAL`/`_DIFF`/`summary.*` from its report dir first, and only those
    names. Nothing in this path writes into `designDir`, and `ViddikDesignParityTest` keeps its
    references and its reports in two different directories for exactly that reason. Record mode is
    ignored here.
  - `ViddikFonts.kt` — everything here is `by lazy` top-level `val`s/plain functions in `jvmMain` (not
    `jvmTest`), so any consumer can use them, not just the self-test:
    - `ViddikFontFamily` — bundled Roboto, OFL, `src/jvmMain/resources/fonts/Roboto-Variable.ttf` (a
      single variable font covers every weight; Skia resolves the requested weight from the "wght"
      axis automatically via `FontVariation.Settings(weight, style)`, no static per-weight files
      needed). **Gotcha that cost real debugging time**: the ByteArray-loading `Font(identity, data,
      weight, style)` overload lives in `androidx.compose.ui.text.platform`, NOT
      `androidx.compose.ui.text.font` (where the Android `Font(resId: Int, ...)` overload lives) —
      importing the wrong package resolves to the resId overload silently and fails with a confusing
      "String but Int expected" compile error, not an unresolved-reference error.
    - `ViddikPlatformTextStyle` — forces `FontRasterizationSettings(smoothing = AntiAlias, hinting =
      None, subpixelPositioning = false)`. Hinting must stay `None` (every named level runs a
      platform-specific outline adjustment); smoothing must stay **on**, which is counterintuitive
      and only correct because `CaptureEngine` forces path rasterization — see "Cross-platform golden
      portability" for the numbers before changing either.
    - `normalizeVerticalMetrics(font: ByteArray): ByteArray` — rewrites `hhea` / `OS/2.sTypo*` /
      `OS/2.usWin*` in a TTF so all three agree, sets `USE_TYPO_METRICS`, and recomputes the affected
      table checksums plus `head.checkSumAdjustment` (fonts load fine without valid checksums in
      practice, but DirectWrite is the one backend known to care). Public on purpose: consumers
      bundling their own font need it as much as the bundled Roboto does.
    - `viddikTypography(base: Typography? = null)` — rebuilds all 15 Material3 text styles
      from `base` (defaulting to `Typography()`) with `ViddikFontFamily` + `ViddikPlatformTextStyle`
      applied. Both `ViddikPlatformTextStyle` and `viddikTypography` call
      `registerSkikoComposeImplementation()` before touching `PlatformParagraphStyle` or
      `Typography()` so fixtures and tests can construct styles before a Compose scene starts.
      Lowercase name deliberately (ktlint's `function-naming` rule flags PascalCase for anything not
      annotated `@Composable`, and this isn't one — the `.editorconfig` exception only covers
      `@Composable`).
    - Typography can't be forced onto a fixture from outside — `CaptureEngine` renders whatever
      `content()` the fixture passes in, and if that fixture calls its own `MaterialTheme(typography =
      ...)`, that always wins over anything provided further out. So every consumer calls
      `viddikTypography()` (or bundles its own normalized font) itself. Glyph rasterization is the
      opposite: `CaptureEngine` applies it to the capture root unconditionally, nothing to opt into.
  - `ViddikGlyphCoverage.kt` — `missingGlyphs(text, fontBytes = robotoBytes)` / `codepointsOf(font)`,
    a minimal cmap (format 4 and 12) reader. Pure diagnostic, no Compose involvement: it answers "will
    this string reach the host's fonts?" before a golden encodes the answer.
  - `DemoViddik.kt` (jvmTest) — the project's own self-test AND a living usage example. Also the one
    place a third-party dependency appears in this project: `io.github.kyant0:backdrop`, jvmTest only,
    for the `Demo/Glass over text` fixture. It is there because glass is the only rendering path that
    needs `viddikStableGlyphs()`, and a golden of it verified on three OSes is the only thing that
    proves the modifier does what it claims: static fixture,
    dark-variant fixture, a `ViddikShowroom` self-screenshot, and a `@PreviewParameter` fixture using a
    bare `String` (which can't implement `ViddikPreviewLabel`, demonstrating the `toString()` fallback
    naming path). `demoTypography` is `viddikTypography()` unconditionally — the demo has no font of
    its own, and that is the only reason these goldens reproduce on any OS. The committed PNGs were
    recorded on Windows and verify green on Linux (and vice versa), so a failure here is a real
    regression, not rendering noise; re-record with `VIDDIK_RECORD_MODE=true` and visually check the
    PNG (and the `_DIFF.png` in `build/reports/screenshots/`) before trusting either outcome.
    **Recording used to rewrite all of them** — a golden differing only within tolerance still got a
    new file, which is how adding the two `@Preview`-driven fixtures rewrote `Demo_Simple_Text*.png`
    by a single pixel at channel deviation 2. Recording leaves those alone now (issue #29; measured on
    this suite: 4 of 28 rewritten by a record on a clean tree, 0 after), so `git status` after a
    record names what actually moved. Still worth a look at what it names: the committed goldens were
    verified on three OSes, and a local re-record of one downgrades it to this machine's word.
    `-Dviddik.forceRecord=true` brings the old behaviour back for a deliberate re-record of the set.
  - `ViddikDensityTest` (jvmTest) — pins the harness at density 1, i.e. `1.dp == 1px`, and pins that a
    font scale moves text without moving the canvas. The equality was
    accidental until `@Preview` support (`CaptureEngine` passed a pixel count into
    `Modifier.width(...dp)` and nothing reconciled the two); now `widthDp` is read straight into a
    capture width, so a changed default would move every golden at once. Asserted rather than forced —
    overriding `LocalDensity` would move the goldens now, on a guess.

- **viddik-gradle-plugin** — plain `kotlin("jvm")` + `java-gradle-plugin`, plugin id
  `io.github.youndie.viddik`. Exists because the wiring it replaces was copied by hand into every
  consumer that predates it, each spelling the same names slightly differently.
  - `ViddikLayout` — the naming fork, and the only part with unit tests: `jvm("desktop")` →
    `kspDesktopTest`/`desktopTest`/`src/desktopTest/snapshots`, unnamed `jvm()` → `kspJvmTest`/
    `jvmTest`, plain `kotlin("jvm")` → `kspTest`/`test` plus the platform-suffixed artifacts
    (`viddik-annotations-desktop`, `viddik-testing-core-jvm`) a non-KMP-aware consumer needs.
  - **Dependencies and generated-source dirs are wired eagerly, NOT in `afterEvaluate`** — this is
    the one non-obvious thing in the plugin. KSP decides whether its task has anything to do by
    checking whether its configuration is empty, and it does that from *its own* `afterEvaluate`,
    which runs first whenever KSP is applied before this plugin. A processor added in our
    `afterEvaluate` is never seen, and the symptom isn't an error: `kspTestKotlinDesktop SKIPPED`,
    then `viddikRecord` failing with "No tests found for given includes". The wiring therefore
    happens from `targets.withType(KotlinJvmTarget).all { }` (KMP) / `plugins.withId` (JVM), with
    `dependencies.addAllLater(...)` on a `configurations.matching { }` so the extension's values are
    still read late and the plugins can be applied in either order. Same reason `viddik.generateTests`
    goes in as a `CommandLineArgumentProvider` rather than `ksp { arg(k, v) }`.
  - Task classpaths are wired in `afterEvaluate` (harmless there), but the three tasks are
    *registered* in `apply()` so a consumer can still write `tasks.named<Test>("viddikVerify") { }`
    in its own script body.
  - Task names are `viddikVerify`/`viddikRecord`/`viddikDesignParity`/`viddikShowroom`, not the `screenshotTest` the
    hand-wired consumers use — namespaced, and `screenshotTest` also collides with AGP's own
    screenshot-test source set concept in a KMP+Android module. Adopting the plugin in a consumer
    means updating its README/CI to the new names.
  - `viddikRecord` sets `VIDDIK_RECORD_MODE=true` and `outputs.upToDateWhen { false }`, which is the
    `--rerun` that used to be part of the incantation. It is a `ViddikRecordTask` — a subclass of
    `ViddikScreenshotTask` that adds `--force` (`viddik.forceRecord`, carried by the same kind of
    argument provider as `--component`, for the same "only known after configuration" reason), a
    separate type so the flag is offered by the one task it means anything for. It is also the one
    task with `STANDARD_OUT` in its `testLogging`: the engine's record summary is a `println` from a
    test, and without that it lands in the HTML report where nobody is looking during a record.
  - `viddikDesignParity` is the same `ViddikScreenshotTask` type with `viddik.designParity=true`,
    `viddik.designDir` (extension `designDir`, default `<snapshotsDir>/design`), the two design
    tolerances, and `viddik.designStrict` = `designStrict` **or** `-Pviddik.designStrict` on the
    command line (the `-Pviddik.verify` shape — the first real-path run on `samples/` showed the
    extension property alone was not reachable from CI). The references are declared as an input
    file tree, `upToDateWhen { false }` because a report that is skipped reports nothing, and a
    `doLast` prints `<reportsDir>/design/summary.txt` — the task passes with mismatches in it, so
    without that the numbers only exist in a file. `--component` works unchanged, since the filter
    lives in `dynamicTests`. There is no functional test of the wiring; the check is
    `cd samples && ../gradlew :fixtures:viddikDesignParity` with a PNG dropped into
    `fixtures/src/desktopTest/snapshots/design/` (gitignored with the goldens).
  - `ViddikScreenshotTask` (a `Test` subclass) exists only to carry `--component`, which sets the
    engine's `viddik.filter`. Gradle's own `--tests` can't select a fixture: they're JUnit5 *dynamic*
    tests under one `GeneratedViddikTests` class and `--tests` matches classes and methods only
    (measured — `--tests "*Primary*"` fails with "No tests found", `--tests "*GeneratedViddikTests*"`
    runs all of them). The value travels as a `CommandLineArgumentProvider` on
    `jvmArgumentProviders`, not `systemProperty(...)`: a command-line option isn't known until after
    configuration. It's `@Internal` on the task and `@Input` on the provider, which is what makes
    changing `--component` re-run an otherwise up-to-date verification. The type is
    `@DisableCachingByDefault` because the same type serves recording, whose real output — goldens in
    the source tree — is undeclared.
  - Both tasks set `testLogging { events(FAILED); exceptionFormat = FULL; showStackTraces = false }`.
    Gradle's default prints `IllegalStateException at GeneratedViddikTests.kt:10` and nothing else,
    so every failure — a pixel mismatch or a mistyped `--component` — meant opening the HTML report
    to read a message that was already a full sentence.
  - Versions travel as a **resource** (`generateViddikVersionResource` → `viddik-plugin.properties`),
    not generated Kotlin: nothing for ktlint or Dokka to trip over. The viddik version the plugin
    hands consumers defaults to the plugin's own, so processor and engine can't drift apart.
  - The CI `VERSION` override is applied to `project.version` directly in this module's
    `build.gradle.kts`, not left to `viddik.publishing`'s `afterEvaluate` — `java-gradle-plugin`
    captures `project.version` when it creates the plugin-marker publication, so patching the
    publications afterwards would leave the marker pointing at a version that was never published.
  - KGP and KSP are `compileOnly`: the consumer's own versions must win, KSP's especially, since
    which one fits depends on their Kotlin version. The plugin doesn't apply KSP, it checks for it
    and fails with the configuration name it would have used.
  - Current KGP rejects a second JVM target in one module outright ("`jvm()` Kotlin Target Already
    Declared"), so `viddik { jvmTarget = ... }` and the "more than one JVM target" error are guards,
    not live paths.
  - `ViddikShowroomLauncher` (in `viddik-testing-core`, jvmMain) is the `viddikShowroom` task's main
    class — it loads `GeneratedViddikRegistry` **reflectively** because that class is generated into
    the *consumer's* test source set and isn't visible here at compile time.
  - **`viddik { showroomTargets = true }`** is the registry-from-`commonMain` path, and the whole
    reason it exists is that a test source set is never compiled into an application: a registry
    generated there can be opened on the machine that ran the build and nowhere else.
    - The plugin adds the processor to `kspCommonMainMetadata`, puts
      `build/generated/ksp/metadata/commonMain/kotlin` on `commonMain`, and adds
      `viddik-annotations` to `commonMainApi`. The srcDir has to be in place before any compilation
      is configured, which is earlier than the extension is final, so it is registered as a
      *provider* that is empty while the feature is off. It used to be the plain path, on the theory
      that an srcDir that does not exist contributes no sources — and it broke every KMP module
      with KSP and the feature off (issue #44): `kspCommonMainKotlinMetadata` runs there even with an
      empty configuration, Gradle matches outputs to inputs by location, and the per-target KSP
      tasks, not ordered after it, fail the build. `samples/goldens-only` is that shape.
    - **Two sets of task dependencies, not one.** Every `KotlinCompilationTask` is ordered after
      `kspCommonMainKotlinMetadata`, and so is every task whose name starts with `ksp` — the
      per-target KSP tasks read `commonMain` too, and Gradle fails the build outright with "uses this
      output of task ... without declaring a dependency" when they are not.
    - **The JUnit 5 class is written by the plugin, not by KSP** (`ViddikGenerateTestsTask`), and this
      is the non-obvious part. KSP skips a source set with no Kotlin files in it at all
      (`kspTestKotlinDesktop NO-SOURCE`), and a module whose fixtures moved to `commonMain` typically
      has exactly that — so the processor never runs, no test class is written, and `viddikVerify`
      passes with no tests in it. A Gradle task with an output directory has no such escape. The
      plugin therefore also passes `viddik.generateTests=false` to KSP whenever `showroomTargets` is
      on, so the two can never both write `GeneratedViddikTests.kt`. The emitted source is character
      for character what the processor emits, under the same name, matched by the same
      `*GeneratedViddikTests*` filter.
    - The task's flag property is `showroomTargets` and not `enabled`: `Task` already has a Boolean
      `enabled`, and Gradle refuses to decorate a type that shadows it with an abstract property.
      It is an `@Input` rather than an `onlyIf` so that turning the feature off re-runs the task and
      removes the file, instead of skipping and leaving a test class behind.

- **The edit loop** (`viddikLoop`, `docs/loop.md`) — one fixture drawn from the current sources by a
  process that stays warm. `core.loop` in `viddik-testing-core` is the process and its client,
  `ViddikLoopTasks.kt` / `ViddikLoopWiring.kt` in the plugin start it. The one failure it must not have is an
  old picture passed for a new one, and most of its shape follows from that.
  - **Gradle compiles, and that was a choice against a faster one.** Compiling the edited module directly
    with the compiler's build tools API took 0.45–0.58 s against 0.7–0.8 s, and after an edit to the body
    of an `inline` function in another file it drew the old picture without a word (513 px). Do not bring
    it back, not behind a flag either. Also measured and dropped: a Gradle worker daemon that outlives the
    build (it does not, each build got a new process, 3.2 s), and `-t`.
  - **The Tooling API comes from `gradleTestKit()`.** `gradle-tooling-api` is published on repo.gradle.org
    only, and a repository in every consumer's settings was not worth asking for. `dependencies.gradleTestKit()`
    is public DSL and its files contain `org.gradle.tooling`, so it is loaded from there in a loader of its
    own (it brings its own Kotlin) and called by reflection. Checked on Gradle 8.5, 8.14, 9.0, 9.8.2 and
    9.9.4. Its first use has Gradle generate `gradle-api-<v>.jar`, once per version and machine.
  - **What is loaded anew** (`keptComponents`): everything that is not a released library, Compose resources,
    and whatever depends on them. The rule is stated from the side of what is *kept* because the opposite was
    wrong at once: Kotlin puts a module's main classes on its test configuration as plain files, and a rule
    that listed projects as hot kept them warm — old pictures forever. `components-resources` caches what it
    reads in statics and reads through its own class's loader, so kept warm it does not find the module's
    resources at all.
  - **Freshness is content.** `SourceSnapshot` before the build and after the render; unequal means again.
    Timestamps only ever make it distrust more: the same bytes written again are unequal.
  - **What Gradle cannot see is refused by name**: content that changed under an unchanged size and timestamp.
    `SourceMemory` keeps every (path, size, timestamp) → hash that a build of the loop was given, and all of
    them go through the one function that remembers first (`ofTheSourcesAsTheyAre`), the warm-up's included.
    The first version compared with the last `show` only, and behind an edit that `list` had compiled it drew
    the old picture as `rendered`. It is on disk (`seen`), because a restart is between two builds as well, and
    the client writes the first entry inside the starting build, before anybody hears that the loop is up. A
    version only somebody else's build read stays unknown: Gradle's own hash of a file is not public API, and
    the inode's change time, which would tell, does not exist on Windows and is late for every file `rsync -t`
    brings. `docs/loop.md` says so.
  - **The loop builds with `--no-watch-fs`.** Watching, Gradle takes a file for unchanged until the system has said
    otherwise, and an edit followed at once by a question can overtake that message. On a Mac mini at a load of 25 to
    35 it was 2 old pictures in 88 edits, answered `rendered` and naming the very file as changed; without watching, 0 in
    110 under the same load and 0 in 315 at 16 to 25. 0.10.0 and 0.10.1 have this. It showed as a flaky test: `a
    caller that hangs up during a restart` waited for a restart that an unseen `build.gradle.kts` never asked for.
    It costs nothing measurable: 0.54 s in the test project, and in aktual a build with nothing to do took 0.35 s.
  - **And it builds twice when anything but the module's own sources was touched** (`LoopSession.buildOf`). Gradle 9.8.2
    checks its configuration cache *before* `--no-watch-fs` has it drop what it remembers of the files (`--info` prints
    `Reusing configuration cache.` ahead of `Watching the file system is configured to be disabled`). After somebody's
    watched build in the same daemon, a `viddikRecord` in a terminal, an edit of `build.gradle.kts` the system had not
    reported yet went unseen, and the loop answered `rendered` with the picture of the old settings. It showed as one
    failure of `a setting in the build script starts another process` in many runs. In a project of its own, without
    viddik: 1 in 222 on a quiet machine, 5 in 77 with file events flooding in, 0 in 77 built twice, 0 in 77 after a
    build that did not watch. The first build has it forget. Sources are read by tasks, after that, and need one.
  - **A caller that hangs up must not matter.** Its reply throws, and once from the `catch` as well: the count
    of running work is in a `finally` (`LoopActivity`), and `replace` ends the process in one, since the watcher
    has already stopped by then.
  - **The process's identity** is its argument file, the manifest, and the content of the jars outside
    `modules-2`. `viddikLoopPrepare`, which the loop runs before every picture, writes the first two, so a
    changed dependency or option shows up as another identity and the process replaces itself.
  - **A second Gradle daemon was easy to get, twice over.** Gradle matches a daemon by its JVM's locale, and
    this process has the pictures' (`en-US`): the calls run with the daemon's as the default. And the
    process is started from inside a build, whose daemon is busy until it is over: a build service's
    `close` deletes a marker file, and the warm-up waits for that before it asks for a build.
  - The daemon's death is told by its pid alone. Comparing `ProcessHandle.startInstant` as well ended the
    loop at once under WSL: read from another JVM it is off by up to a second.
  - Scene reuse is off in it whatever the module has: a shared scene outlives the render, and with it a
    composition whose class loader is closed.
  - **The class loader has to be the event thread's too** (`GenerationEvents`, a queue pushed for the length of
    a `Generation`). The harness composes and lays out through `SwingUtilities.invokeAndWait`, so a
    `Font(resource = …)` is opened with the context class loader of `AWT-EventQueue-0`. An `EventQueue` keeps
    the loader of the thread that created it and gives it to every event thread it starts. In the loop that
    was the first render's: the picture of the warm-up was right, its generation was closed, and every later
    one had the system's face, `rendered` and without a word, because Compose catches the failure
    (`FontListFontFamilyTypefaceAdapter`). Setting the loader once per render would not hold, AWT ends an event
    thread after an idle second and the next has the queue's loader again. No test in a JVM of the test
    runner sees any of this, its own loader has every resource: `LoopResourceFontTest` starts a process.
  - The loop does not report a font that is not there. `viddikRecord` draws the same fallback for a mistyped
    name, so the picture *is* the golden; Compose drops the exception, and a warning would belong to both.
  - **Agents of the recording are left out** (`loopArguments`). A coverage plugin attaches `-javaagent:` to every
    `Test` task and has a task of its own unpack the jar, a dependency `allJvmArgs` does not carry: in the first
    outside project with Kover the process ended at once, `Error opening zip file or JAR manifest missing`.
  - **Plain previews** (`core.preview`). `PreviewScanner` reads the module's compiled main classes with ASM, not the
    sources with KSP, and calls what it finds through `ComposableMethod`. Of 637 previews in 16 public Compose
    Multiplatform projects (December 2026) 79% are in `commonMain`, which a KSP run over the test source set sees
    as a library, and 69% are `private`, which no generated code can call. Both `Preview` annotations have binary
    retention, so they are in the class file and invisible to reflection; the old desktop one has source
    retention and cannot be found at all.
    - Fixtures come first: previews are scanned only for `list` or when no fixture answers, so a name
      that meant one fixture before a module had previews still does, and a fixture costs no scan.
    - An argument of a value class (`Color`) arrives boxed from the provider and is a primitive in the
      function's signature: `unboxed`. Without it, `argument type mismatch`.
    - A provider runs during the scan, for `list` too. One that throws is kept and thrown to whoever asks for
      that picture, and to nobody else.
    - A preview is held to 800 px of height, which a `Dialog` in it does not see: one that fills its window met
      the auto-height ceiling. `TallerThanAutoHeight` is caught for a preview, which is drawn again at 800, and
      not for a fixture, which `viddikRecord` refuses as well.
    - **`viddik { previewGoldens = true }` gives them goldens.** The test class then comes from
      `ViddikGenerateTestsTask` and calls `ViddikEngine.moduleTests`, which looks the registry up by name
      (`GeneratedRegistry`): a module of previews alone has none, so generated code cannot refer to it, and KSP
      has nothing to run on there. The processor is told `generateTests=false`, as for `showroomTargets`. Off by
      default, and not to be turned on in a patch: every module with previews would fail its next verify.
      `samples/previews-only` is that shape, `loopTest` holds the loop's picture to the golden.
    - **Such a module needs no KSP** (#106), which decided three things. KSP's types are named in `ViddikKspWiring`
      and nowhere else (`ViddikWithoutKspTest`), since Gradle asks the plugin class for its methods to decorate it,
      and one with a KSP type in its signature would fail a build that has no KSP. 0.10.3 had none by luck:
      Kotlin compiles these lambdas to classes of their own, not to methods. With no
      `previewGoldens` either, the golden tasks depend on a `viddikRequireKsp` that throws, because a `doFirst` of a
      `Test` without test classes never runs: `NO-SOURCE`, green. And a `@ViddikScreenshot` without a registry
      fails the run by name (`PreviewScanner.fixturesIn` over main and test classes), in a module *with* KSP too, if its
      only fixtures are in the main sources without `showroomTargets`. KSP's output directory is a source directory
      only while KSP is applied, or a module that dropped it would draw its last registry until a `clean`.
    - **A golden's name must be the same in the next process and nobody else's.** `State(onClick=…$$Lambda/0x…@hash)`
      out of a provider is another name every time, so identity hashes are cut (`IDENTITY`). Uniqueness is judged by
      `fileNameFor` in lower case, not by the name: `День` and `Ночь` are both `____.png`. Fixtures have neither
      guard: the processor writes `toString()` as it is.
    - `@ViddikScreenshot` has binary retention since, or a fixture in `commonMain` with `@Preview` on it would be
      drawn twice.
    - Goldens on the same two outside projects: 764 of 764 recorded and verified in a new JVM (25.12.2026).
    - Tried on two outside projects with no change to their sources (25.12.2026): 13 of 13 in TeishuCan, and in
      three modules of aktual one variant of each of the 112 functions, 111 at first and the dialog above since.
      A picture there takes 1.3-1.7 s without an edit and 4-8 s after one, nearly all of it Gradle.
  - **Time it on a machine that does nothing else, and check that it does.** Under WSL the load of the
    Windows side is invisible: at 100% there the median was 1.3 s, with single pictures past ten, while
    `top` inside Linux showed 85% idle. The published numbers are an idle M4's.
  - `loopTest` compares with `viddikRecord` byte for byte after each kind of edit. `loop.yaml` runs it on
    three systems, plus Gradle 8.14, the oldest the Kotlin plugin 2.5 runs on.

- **The Android matrix** (`docs/android-matrix.md`) — opt-in, and strictly beside everything above:
  nothing in `ViddikPlugin`, `CaptureEngine` or `ViddikEngine` knows it exists.
  - `ViddikAndroidMatrixPlugin` (id `io.github.youndie.viddik.android-matrix`, same jar) is the only
    class in the plugin that names an AGP type; AGP's `gradle-api` is `compileOnly`, so a build that
    applies just `io.github.youndie.viddik` never loads one. It requires `showroomTargets = true` and
    `com.android.kotlin.multiplatform.library`. Device tests are switched on when the Android target
    appears (Compose wires its resources into a compilation at creation; one made from `finalizeDsl`
    gets an unset `copyAndroidDeviceTestComposeResourcesToAndroidAssets` output), or reused if the
    module already has them — `withDeviceTest` twice is an AGP error, and the device-test compilation
    is itself the `KotlinMultiplatformAndroidDeviceTest` DSL. Managed devices (`viddikApi<N>`, group
    `viddikMatrix`) are added in `finalizeDsl`. That copy task also fails in any module with device
    tests and `androidResources` off, matrix or not (CMP 1.12.1 + AGP 9.4.1), so the plugin disables
    it there instead of turning resources on.
  - `viddik-android-capture` (KMP, `android {}` only) runs on the device: `captureToImage()` (on API 24/25, which lack
    PixelCopy, `UiAutomation.takeScreenshot()` cropped to the node — not a software `View.draw()`, whose
    raster Skia would make the column differ for the capture's sake) of the
    fixture box inside `safeDrawingPadding()`, font scale through `DeviceConfigurationOverride`
    (a real `Configuration`, so 34+'s non-linear scaling applies), PNGs plus `device.json` and
    `fixtures.txt` into the `additionalTestOutputDir` instrumentation argument. For a managed device on
    API 29+ AGP does not query anything for it — it passes `/sdcard/Android/media/<pkg>/additional_test_output`
    — and pulls it back after the run (`Collecting additional test outputs` / `Pulling …` at `--info`).
    The file-name rule is a copy of `ViddikEngine.fileNameFor` (internal there), pinned by
    `ViddikMatrixFilesTest`. Each capture logs `Capturing <n>: <group> - <name>` under the `viddik` tag,
    which is what says how far a run got when its emulator died.
    - **One test, one Activity, one composition** (`captureAll`, generated by
      `ViddikGenerateAndroidMatrixTestTask`). A test per fixture started an Activity per fixture: 876
      fixtures took 25m47s a level, against about 7 minutes now (0.3 s a capture). `key(index)` gives each
      fixture its own slot table, and `clearStage` empties the stage between two so a dialog's window or a
      keyboard cannot reach the next capture. A rule shared across tests would not have done it:
      `AndroidJUnitRunner` finishes every Activity after each test. A fixture that throws costs a fresh
      Activity and nothing else; the test goes on and fails at the end, and `failures.txt` carries the
      reason per file for the page.
    - **Two window settings hold the columns comparable, and both were found as false differences.**
      `FLAG_NOT_FOCUSABLE`, because the reused window could take focus, which a fresh Activity never had
      time to: a field asking for focus raised the keyboard and the capture caught the inset animation
      half way. `enableEdgeToEdge()`, because the platform enforces edge-to-edge only from 35: below it
      `WindowInsets.navigationBars` read zero, so a bottom sheet padding itself by it sat one bar lower
      than on 36. Before: 64 fixtures past 5% and 7 past 25%, with 31 and 34 agreeing against 36. After:
      2 and 0, and what tops the page is an AGSL shader on 31. When two columns agree against a third,
      suspect the harness first.
    - **A fixture with `captureAtMillis` is a run of its own** (`stageRunEnd`): an activity whose clock is
      frozen before anything is composed, the fixture put on stage *before* `setContent` (with the clock
      frozen, `stage.current = index` afterwards would wait for a frame nobody advances), then
      `advanceTimeBy(moment)`. The stage's clock is shared by every fixture on it and only moves forward, so
      on it the moment would depend on how many fixtures ran first, the same reason the JVM side takes such a
      fixture out of the shared scene. Android's `ComposeIdlingResource` has the JVM harness's shape: with
      `autoAdvance` on it pumps up to 100 frames per check while the clock has awaiters, so a never-idle
      fixture used to end in Espresso's idling timeout and in `failures.txt`; frozen, only layout counts. The
      fixture is composed by `setContent` itself, so `started` is set before it, or a fixture throwing there
      would read as the harness failing and end the run. `Feedback / Busy spinner` and `… again` in the
      samples are one fixture at two places in the registry, and have to come out byte for byte the same.
    - **The capture is repeatable.** On the same renderer two complete runs were byte-identical on all
      811 captures of API 31 and of API 34, and a filtered run gave the same bytes as the full one (18 of
      18), so what a fixture looks like does not depend on what ran before it.
    - **A full-screen dialog below 28** used to keep whatever the screen held: 80-95% "different". Three
      routes now reach the same picture of the dialog's own window (`captureDialog`): `captureToImage()`
      from 28; `PixelCopy.request(window, …)` on 26/27, with the window's `surfaceInsets` added to the source
      rectangle by hand, read by reflection (a window with a shadow has a surface larger than itself, and
      on those two levels the rectangle is in surface coordinates: centred dialogs came out 84 px too
      far down and right and cut off, 44-59% from 24, and the first test of this, all sheets with no such
      margin, saw nothing; no rectangle at all scales the whole surface into the bitmap; 0.42% at most now);
      and on 24/25 two screenshots with the host painted black and then white,
      from which `pixelFromComposites` recovers the straight ARGB, alpha included: `over black = source`,
      `white - black = 1 - alpha`. That needs the dialog's dim off and the host's content hidden. It is
      taken as black, white, black and retried until the blacks agree, because a keyboard rising between
      two shots came out as a half-transparent sheet in both positions, identically on every run, so
      repeatability did not catch it; looking at the capture did. Measured on 40 sheets of one profile and
      renderer: 24 against 26 within 2.7%, two runs of each byte-identical on all 40, and a plain
      `ModalBottomSheet` on 24 and 27 within 0.46% of 36. What is left against 36 is real as far as it
      was looked at: taller sheets sit lower (a taller status bar), coloured shadows arrive in 28.
    - **A fixed 250 ms lost a race below 28**: one sheet of 658 came out on 27 without its pinned button,
      between two runs that agreed on the rest. `settled` takes a capture until two in a row agree, on
      the two routes with nothing forcing a redraw: PixelCopy of a dialog on 26/27 and any screenshot on
      24/25. Two full runs of 27 after that: 658 of 658 byte-identical, which for a one-in-658 race is
      evidence and not proof.
    - **It was not a race, or not only one.** The next full run lost the same sheet's pinned button and its
      scrim on 24 instead, 1 of 658, 10% from 27, with `settled` in place. The sheet draws that pinned block
      from another layer's recording, on purpose with no invalidation key, so a block a frame behind
      stays behind: Compose is idle, every frame is the same, and two agreeing captures prove nothing. From 28
      `captureToImage()` goes through a forced redraw; below it the capture copies the screen as it is. So
      `redrawLayers()` now calls `ViewRootForTest.invalidateDescendants()`, which re-records every layer, before
      every screenshot and every PixelCopy below 28, twice, waiting for a drawn frame after each pass
      (`awaitDraw`, an `OnDrawListener`). Measured on two full API 24 runs: the button came back (0.003% from
      26), 4 other captures drawn from a recorded layer changed by 1.6-2.3% (against both their earlier
      capture and 26), and 10 scrolled lists moved a thin band by up to 0.047%. **The second pass was a
      theory that did not hold**: that one layer had been recorded before the one it draws from. With it
      those captures came out byte for byte as with one pass. So the redraw makes them the same on every
      run, which the screen as it happened to be did not, and which of the two pictures is the device's own
      is open: nothing on a device re-records every layer at once. **On 26 and 27 it changes nothing**: a
      full run of each came out byte for byte as before the redraw existed, so the change is 24's alone, the
      one level that captures by screenshot rather than PixelCopy. Other levels agreeing does not settle it:
      what a consumer's component draws on these levels can be wrong on all of them. 31+ goes through
      `captureToImage()`'s own redraw, which invalidates the root only.
    - **`coverSystemBars` takes the system's pixels out of a dialog's capture, and its first shape invented
      some.** It extended the row next to each bar, on every level, so a pinned button reaching the
      navigation bar grew a block of its own colour below it, on all levels and not in the JVM golden, which
      read as a defect in the screen. The bottom band (navigation bar or keyboard, which on 24/25 is
      otherwise in the picture, half way up) now goes transparent. The top band is only touched on 24/25,
      where a screenshot has icons and a clock in it. It took the row under it, and that was the second
      invention: a sheet ending right under the status bar came out with a step above it, as wide as the
      first row of its rounded top (938 px on a 1080 px screen), 26 of 46 tall sheets on 24, about 2.3% from
      the same sheet on 26. A status bar is see-through around its icons, and what the two composites recover
      there is the window's own pixel, so each row now takes the colour most of it already has, and a row
      with no majority (a picture going under the bar) takes the row under the band. `Surfaces / Tall sheet`
      in the samples is that shape: 0.032% between 24 and 26 afterwards, the scrim above it identical. A sheet
      going under the bar loses its corners there, 0.119% on the shape measured.
    - **Below 28 a window always hands focus to its first focusable view.** `setInTouchMode(true)` was
      tried, on the theory that an untouched emulator is the cause, and changed nothing, down to the
      percent. So a sheet with a text field comes up focused on 24, 26 and 27 and not on 31, 34 and 36.
      The keyboard that follows was left in the picture at first, as a platform difference. It turned out not
      to be a dependable one: across two full runs of API 24 one form sheet came out lifted by the keyboard
      once and sitting at the bottom once, 75% of its pixels apart, and the only change between them was the
      timing `redrawLayers` added to earlier fixtures. So below 28 `keepKeyboardAway` bars the dialog's window
      from the keyboard (`FLAG_ALT_FOCUSABLE_IM`, which also stops one not yet up), hides one already up and
      waits it out, before the capture. The field keeps its focus. Measured on a full API 24 run: the six
      sheets that had the keyboard now sit where 31 and 34 put them, to within 4 dp, and every other capture
      was byte for byte as before; the focused field's border is the one difference left against 31+, where
      the field is not focused. `Surfaces / Sheet with a field` in the samples is that shape (24 against 26:
      0.033%). What was the harness's fault before that: only the sheet's window can dismiss
      that keyboard, and the host takes no focus, so it outlived the sheet and the next tall fixture "did not
      fit" a 1436 px safe area. `clearStage` asks through the dialog's window first.
    - **A filter with a space silently captured nothing.** AGP writes instrumentation arguments into an
      unquoted `am instrument` line: `Error: Invalid userId -2`, no test run, build green. The plugin
      form-encodes the value, `selected` decodes it. Patterns are `|`-separated: one substring made a look at a
      few groups of a large suite a full run.
    - **A filtered run adds to the level; anything else replaces it** (`keepRuns`, `ViddikKeptRuns.kt`).
      Replacing was the only rule, and with it a filtered run emptied the rest of the column, so getting a
      changed group of a few dozen fixtures onto a full page took a full run of every level, 6-16 minutes
      each on a 658-fixture suite. The capture writes `filter.txt` only when filtered, and the keeper merges
      such a run into what is kept: its PNGs, its `fixtures.txt` lines and what `failures.txt` /
      `does-not-fit.txt` say about its fixtures replace the old ones, a fixture it listed and did not capture
      loses its old PNG rather than keeping a stale one, and `device.json` stays the earlier one's so the
      column's age is that of the run most of it came from. A capture of another `sdkInt`/`model`/`density`
      replaces whatever the filter, since two densities are two sizes of every fixture, and so does a kept
      capture with no `fixtures.txt`, which cannot say which of its files are rows.
    - **A fixture too large for the device does not fail the test** (`does-not-fit.txt`, the report's
      `unfit` cells). On a suite with full-height screens about 200 fixtures do not fit the default profile,
      so every connected run failed, and its exit code said nothing: a run that died on compilation looked
      exactly like the others, and was read as one. Now only a fixture that
      threw fails `captureAll`, and the report counts "too large" apart (console, column headers,
      `summary.json` `tooLarge`/`tooLargeCaptures`, a note on the page) without failing on it. Captures from
      before this have the reason in `failures.txt`, and the report reads such a line as too large too
      (`oldUnfitReason`, by the message's own wording): a filtered run adds to a capture like that and
      keeps the lines of the fixtures it did not run, and on the first consumer run after 0.8.0 that was
      212 "refused" beside the run's own `does-not-fit.txt`.
    - **A connected run can take every capture and pull none.** AGP asks MediaStore for `/sdcard/Android`
      before the run, and with no row it passes no `additionalTestOutputDir` at all (seen in the `am instrument`
      line at `--info`): the capture falls back to its own external files directory, the tests are green, and
      nothing is pulled. The row is missing right after boot on some levels, and on the API 27 image until it
      is inserted, which `viddikPrepareConnectedEmulators` now does before the test task, on `emulator-*`
      serials only. Run without that task, API 27 reproduces the empty pull every time; with it, it pulls.
      **A separate case is not explained:** the first connected run of API 26 after a boot took 658 captures
      and pulled none, in two full runs out of two, and the run after it pulled everything. The capture had
      written to `…/files/test_data/viddik`, the directory AGP passed, the row was there before and after, and
      AGP did not start pulling at all: 7 s from the end of the test to the end of the build, against 74-88 s
      for a run that pulls 658 files. Neither run had `--info`, which is where AGP says what it pulls. Two boots
      of the samples with no pause did not repeat it. A third case, on API 27, broke both tells: the plugin had
      just inserted the MediaStore row, and the end of the test to the end of the build took 12 s against 15 s for
      the retry that pulled everything. All three empty pulls came right after a run of another level on the same
      serial, but so did a 27 that pulled fine. **"The first run after a boot" did not hold either**: later, with a
      cold boot (`-no-snapshot`) before every run, API 26 pulled nothing in 2 runs of 4, neither of them the
      first, about 9 s from the end of the test to the end of the build, and the message saying "each time on the
      first run of a level" had to go. What is left to look at is an `--info` log of the next one.
      A rescue from here is impossible, because AGP has uninstalled the test APK by then and the captures went
      with it. So `viddikKeepConnectedCaptures` fails the build when the results have a `captureAll` and nothing
      came back, quoting where logcat says the captures went and reading it (`emptyPullExplanation`):
      `…/files/viddik` is the fallback, `…/files/test_data/viddik` means AGP passed the directory and then did
      not pull it, which the first version of the message still blamed on MediaStore. The level comes from a
      `Capturing on API <n>` line the capture logs for exactly this, since no `device.json` came back, and the
      task leaves an empty `pulled-nothing-at` in that level's kept directory (the managed keeper does the same):
      the column still shows the run before, and the page says so whatever its age, which the day-old note
      alone did not. A successful keep replaces the directory, note and all. Without a `captureAll` it only warns, since a module's own device tests run through the same
      task and need not capture anything.
      **A run that never reached the device** left the old captures unmarked: on a compilation error the test
      task never runs, so neither did its finalizer. `viddikPrepareConnectedEmulators` now writes
      `build/viddik-matrix/connected/.pending/` (a `started` stamp and an `api<N>` per emulator, from
      `getprop ro.build.version.sdk`), every task of the module `mustRunAfter` it so it comes before the
      compilation, and the keeper finalizes it as well as the test (and `mustRunAfter` the test). Without
      results newer than the stamp, the pending levels get `pulled-nothing-at` and a warning. The stamp also
      bounds what is kept: AGP empties its pull directory only when its test starts, and the first version of
      this, checked by breaking the samples' device-test compilation, re-kept the previous day's API 26 pull
      as if it were new. A phone has no pending level, so the warning names none. The MediaStore query's spaces are backslash-escaped because a double
      quote does not survive the way through `ExecOperations` to adb on Windows: the query failed, and every
      emulator looked unindexed.
    - **Each connected run clears AGP's output directory**, so after 24, 26 and 27 only 27 reached the page.
      `viddikKeepConnectedCaptures` finalizes `connectedAndroidDeviceTest` and copies each run out to
      `build/viddik-matrix/connected/api<N>`, which is what the report reads. Keyed by the level in
      `device.json` and replaced whole (unless filtered, above), because AGP's directory is named after the serial: a level run again on
      another port used to leave its earlier run beside the new one. A task of its own with a plain file copy
      rather than `Copy`: a `Copy` with nothing to copy is `NO-SOURCE`, and the check above would never run.
    - **`adb pull` loses single files when the host is out of sockets** (`cannot connect to daemon …
      lacked sufficient buffer space`, again a process on the host holding thousands of them), AGP does not
      retry, and the test is long over. The report counts these apart from what the device refused (a
      `no capture` cell with nothing in `failures.txt`), in the console, the column headers and `summary.json`.
      Both used to be one number the reader had to take apart, and a level whose run was filtered or older was
      counted as lost too: a fixture missing from that level's own `fixtures.txt` is now a third count.
  - **Triage, the level that draws a fixture wrong** (`ViddikTriage.kt`, #78). The reference comparison
    cannot answer it: every level differs from the reference by the platform, so the largest share is
    usually shadows or glyphs. `triage` compares the levels of one density pairwise per fixture
    (`PairDistances`, each pair once, a size change as 100%) and calls a cell a suspect when it is the odd
    one out (median distance to the others ≥ 1% and ≥ 3× their spread), the odd size, nearly blank where
    the others are not (dominant colour ≥ 98% on a 4 px grid), or 5× its level's median distance from the
    reference. One region holding most of the change adds to the rank, never makes a suspect on its own —
    a level's shadows look like that too. **Odd one out needs three other levels** (`MIN_OTHERS`): on the
    samples' kept captures of 24, 26 and 34, the two old levels agreed against 34 and all four suspects
    were 34's shadows at ~3%; with four levels the rule holds as designed (the tests). The crop of a
    suspect is against the other level closest to the rest, not the reference, because the reference can
    be the odd one. `triage.json` carries a rerun command per suspect; the plugin passes `--project` for
    it, and below `MIN_MANAGED_API` it is a connected run. Cost: n(n-1)/2 diffs per fixture and density,
    with the row's captures held in memory, sequential (the report JVM has run out of heap before).
  - **Baselines per level** (`ViddikBaseline.kt`, `ViddikMatrixBaselineTask`, #81). The question triage
    cannot answer is which level a *change* broke; a level can answer it about itself, because two runs
    of it on one renderer are byte-identical (the repeatability measurement above).
    `viddikAndroidMatrixBaseline` copies each kept level, flat, into `baselineDir/api<N>-<density>/`
    (`baselineKeyOf` in the plugin and `baselineKey` in the report must agree; the modules share no code),
    and the report (`--baseline`) compares every capture with its level's copy at default thresholds and
    classes each fixture: `some` (changed on some compared levels, not all — the regression case),
    `everywhere` (the component), `unchanged`, or `changed` when only one level was compared and the
    class says nothing about levels. A baseline is refused, with a note, when model, `fingerprint`
    (`Build.FINGERPRINT`) or `renderer` differs: the capture now records both in `device.json`, the
    renderer as `GL_RENDERER` from a throwaway EGL pbuffer context (the display is left initialised,
    since HWUI shares it). That EGL probe was written without a device run (memory below the emulator
    threshold at the time); it is inside `runCatching`, so a failure is a null, not a lost run.
  - `viddik-matrix-report` (plain JVM) walks for `device.json`, compares every column with the
    reference through `ImageDiffer` at default thresholds, writes `build/reports/viddik-matrix/`.
    Run by `viddikAndroidMatrixReport` (`JavaExec` over a resolvable configuration, `isIgnoreExitValue` with a
    `doLast` that throws what the report wrote to `failure.txt`: Gradle reports a failed `JavaExec` as its exit
    value and nothing else). Both halves of how it
    is attached were paid for, by a run that failed on one level with another already pulled and wrote no
    page: it finalizes every `viddikApi<N>` task and not just the group, which never starts once a level
    has failed; and it is **not** a dependency of `viddikAndroidMatrix`, because Gradle cancels a task
    that is both a dependency and a finalizer along with the rest of a failed build (reproduced in a
    three-task build). An `onlyIf` decided in `taskGraph.whenReady` keeps it quiet when one level is run
    on its own, which would otherwise be told off for every level it did not ask for.
  - **Three things measured on the first real three-level run (AGP 9.4.1), each of which silently cost
    a column:**
    - **Device test tasks were UP-TO-DATE, once FROM-CACHE.** Gradle judges them by their test
      results, which it restores; the captures are not among its outputs, so nothing was pulled and
      API 31 vanished from the page with every test green. The plugin sets `upToDateWhen { false }`
      and `cacheIf { false }` on `viddikApi<N>AndroidDeviceTest`.
    - **The pull directory's name says nothing about the device.** In one group run AGP pulled API
      31 into `outputs/…/androidmain/viddikApi36/` and API 34 and 36 into
      `intermediates/…/androidDeviceTest/viddikApi<N>AndroidDeviceTest/`; a one-device run pulls into
      `outputs/…/viddikApi<N>/`. The report reads both roots and identifies a capture only by what
      `device.json` says (API level + model), taking the most recent where two agree. An earlier
      version keyed by directory name merged 31 into 36 and dropped it.
      **Run one level at a time it is worse**: API 31 went into `outputs/…/viddikApi36/` over the previous
      run's 36, API 34 into `intermediates/…/viddikApi34AndroidDeviceTest/`, a week-old 36 stayed beside it,
      and no `viddikApi31AndroidDeviceTest` directory existed at all. Reading those directories, the page could
      lose a level to the next run or show an old one as new. So `viddikKeepApi<N>Captures`, a finalizer of
      each `viddikApi<N>AndroidDeviceTest`, copies out the newest capture whose `device.json` says N and was
      written after a marker the device test touches in `doFirst`, into `build/viddik-matrix/managed/api<N>`,
      and the report no longer reads AGP's directories at all. The keep tasks are registered in `finalizeDsl`
      with the devices, because registering a task from a `configureEach` of the task container is refused.
    - **An emulator left running by an interrupted run** (here, the run that hit WSAENOBUFS — a
      process on the host holding ~11 500 sockets) stays on adb and took the next run's API 36 tests.
      The report says when a requested level produced nothing; `adb -s emulator-NNNN emu kill` clears it.
    - Dead end, for the record: scanning each capture into MediaStore (`MediaScannerConnection`) was
      tried for the missing API 31 on the theory that the pull consults MediaStore. It does not, for
      managed devices, and the scan changed nothing; the cause was the up-to-date check above.
    - `fixtures.txt` decides the rows when present, so a PNG left behind by a renamed fixture is not one.
    - **Each density has its own reference.** A fixture is laid out in dp, so a capture at another density is
      another size whatever it looks like. On a page of two profiles (the managed levels on a tall device, the
      low ones on another) every cell of the second said `size`: 1973 cells, 654 fixtures "by 25%+", and the
      low levels had to be compared by hand. Density and not model, because `Build.MODEL` comes with the system
      image. Columns are keyed by level, model and density, so a stale capture of a level on another profile is
      a second column and a note rather than silently winning or losing by its timestamp; a column more than a
      day older than the newest is called out too.
  - **Measured on the first consumer run (876 fixtures, AGP 9.4.1, Windows):**
    - **No managed device can capture below API 29.** Below 27 AGP refuses to create one, at task
      creation; on 27/28 it runs every test green and pulls nothing ("additionalTestOutput is not
      supported on Gradle managed devices running API level < 29"). The plugin keeps those levels in the
      report and makes no managed device for them (`MIN_MANAGED_API = 29`); they come from
      `connectedAndroidDeviceTest` on a hand-started emulator with `ANDROID_SERIAL`, kept per level for the
      report as described above.
    - **API 24/25 capture**: `UiAutomation.takeScreenshot()` cropped to the node, not a software
      `View.draw()`. Verified on a 7.0 emulator: correct crop, the module's own font loaded.
    - **Windows MAX_PATH loses captures silently.** AGP pulls with adb into
      `<module>/build/{outputs,intermediates}/…_additional_output/…/viddik/<name>.png`; with a ~190-char
      prefix every fixture name over ~70 chars fails (`adb: error: cannot create … Not a directory`, one
      line per file, the test itself green). A `subst` drive does not help — run from one, AGP pulled
      nothing at all and said nothing. Overriding `layout.buildDirectory` in the module's script fixes the
      pull and breaks the build: tasks configured before the override keep the old path, and the
      device-test APK came out without the test class ("OK (0 tests)"). What worked: driving each level
      with adb directly — install, `am instrument -e additionalTestOutputDir …`, `adb pull` into a short
      path.
      Fixed in `matrixFileNameFor`: a name over `MAX_FILE_NAME` (48) keeps its start and takes a hash of
      the whole name, `fixtures.txt` carries the real name (`file<TAB>title`) for the page, and a capture
      that does not come back now fails the task (`missingCapturesMessage`) instead of leaving a green run.
    - **Running the levels as one group stalled**: three emulators (27/31/34) stopped at the same
      minute, adb shell to all of them hung, qemu at 0% CPU, nothing in the crash db. One level per
      invocation went through; API 34 alone still lost its emulator once after ~200 tests (`device
      offline`), not reproducibly on the same fixture — sharding (`numShards`/`shardIndex`) worked around it.
    - A consumer whose app uses core library desugaring needs it in the matrix module too, or on 24/25
      every fixture touching kotlinx-datetime dies with `NoClassDefFoundError: java/time/LocalDate`.
      The plugin now orders the levels with `mustRunAfter`, every task of a level after every task of the
      levels below it, and sets `ignoreFailures` on the device test tasks: with the levels in sequence a
      failed fixture would otherwise stop every later level from starting. Setup boots an emulator too.
      Ordering setups among themselves and tests among themselves left `viddikApi36Setup` running beside
      `viddikApi34AndroidDeviceTest`: the test's emulator vanished at fixture 18 of 876 and the setup timed out.
    - **That setup also left a boot snapshot that loads and never comes up**, on every run after it:
      `Successfully loaded snapshot`, then `offline` until the run's `TimeoutException`. A cold boot of the
      same AVD took 32 s, and the snapshot rewritten on a quiet machine loaded in 5 s. So a level stuck
      `offline` wants `cleanManagedDevices`, not more retries.
    - **252 fixtures came out cut at both ends, and looked like a size difference.** `testTag` stood outside
      `requiredHeight`, so the node saw the size coerced to the safe area, `failIfItDoesNotFit` never fired,
      and `required*` centred the overflow: a 852 dp fixture (2236 px) came out 2146 px on 34/36 and 2211 on
      24/26/31, cut by half the difference at each end, which is also the "12 dp shift" on 31. The tag now
      sits inside `required*`, so such a fixture fails by name; that suite wants a taller `device`.
    - The base plugin insists on a JVM target even in a module that only wants the matrix.
    - `captureToImage()` refuses a dialog below API 28 ("Cannot currently capture dialogs on API lower
      than 28!"); see `captureDialog` above for what happens instead.
    - **The renderer is `android.testoptions.manageddevices.emulator.gpu`, and it matters.** AGP's default
      `auto-no-window` is rejected by the emulator, which falls back to `auto`, here llvmpipe. Fixtures with
      AGSL shaders crash qemu (0xC0000005) on a software renderer: on fresh boots, 5 of 8 survived on
      `swiftshader_indirect`, 5 of 8 on `auto`, 8 of 8 on `host`. Not caused by reusing the Activity (one
      per fixture crashed too, 2 of 5 survived) and not a race (200 ms pauses between fixtures: 3 of 10
      died). `host` then took all three levels through the 876 fixtures. The plugin says so at
      configuration when the property is anything else and a managed device is in the task graph (a
      connected run does not read it, and was told off anyway). Renderers do not agree on pixels: `host` against
      software differs on ~630 of 811 captures, by up to ~0.4%, so columns of a page must share a renderer.
      The hosted-runner workflow stays on swiftshader for lack of a GPU; the samples have no shaders.
    - `TaskStop`/killing the Gradle client does not stop the daemon's build: a swiftshader run with no
      limit of its own hung for 9 hours and helped exhaust the machine's memory. Limit a long run from
      outside, and shut its emulator down on timeout, which is what ends the build.
    - The API 27 aosp image leaks host memory: its qemu reached ~90 GB of commit in nine minutes on
      swiftshader (12 GB working set and a hang on the host GPU), and a system-managed pagefile grew to
      98 GB to cover it. Watch qemu's commit on 27; shard the run so each boot is short.

## `samples/` — a separate build, on purpose

`samples/` is its own Gradle build (`samples/settings.gradle.kts`), not a set of modules in this one.
It has to be: a plugin cannot be applied to a sibling module of the build that produces it, and the
whole point of these modules is to consume viddik the way a stranger's project does — through
`id("io.github.youndie.viddik")` and the published coordinates.

`includeBuild("..")` is declared **twice**, and both are load-bearing. Inside `pluginManagement` it
substitutes the plugin marker; at the top level it substitutes ordinary dependencies. With only the
first, `viddik-annotations` and `viddik-showroom` are looked up in a repository and reported missing
at whatever version `gradle.properties` currently states.

- `samples/fixtures` — fixtures in `commonMain`, `viddik { showroomTargets = true }`, and the iOS
  executable (`iosSimulatorArm64 { binaries.executable { entryPoint = "...showroomMain" } }`). This is
  the only place the commonMain-registry path is compiled at all.
- `samples/goldens-only` — the other shape and the common one: `jvm("desktop")` plus `iosArm64()`,
  fixtures in `desktopTest`, every setting at its default. It is here because the feature-off path
  once put the showroom directory on `commonMain` (issue #44), and `:fixtures`, with the feature on,
  could not see it. CI runs `build` on it, not only `viddikRecord`: the failure needs
  `kspCommonMainKotlinMetadata` in the task graph, and a record alone does not schedule it.
- `samples/previews-only` — plain `@Preview`s in `commonMain` and nothing of viddik's: no fixture, no test source,
  no registry, no KSP. `previewGoldens` on, one preview excluded because it is random.
- `samples/android-app` — `com.android.application`. **No `org.jetbrains.kotlin.android`**: AGP 9 has
  Kotlin support built in and refuses the plugin by name if you add it. Plugin versions are declared
  once in `samples/build.gradle.kts` with `apply false`, because Gradle rejects a versioned request
  for a plugin already on the build classpath.
- `samples/scripts/ios-showroom.sh` — links the executable, wraps it in a `.app` directory with a
  hand-written `Info.plist`, creates the simulator if it is missing, installs and launches. No Xcode
  project: an iOS application is a `UIApplicationMain`, a delegate owning a window and a root view
  controller, and all three come out of `platform.UIKit`. Three things stand between "it linked" and
  "it draws", and none of them is visible from the code — `@OverrideInit constructor() : super()` on
  the delegate (UIKit calls `[[Class alloc] init]`, and without it the app dies before any of its own
  code runs), `CADisableMinimumFrameDurationOnPhone` in the plist (Compose Multiplatform throws a main
  queue sanity check without it and shows nothing), and `UILaunchScreen` plus
  `UIApplicationSceneManifest` (without them the app is letterboxed and has no status bar).
- **The sample goldens are gitignored and CI runs `viddikRecord`, not `viddikVerify`.** The sample
  fixtures theme with MaterialTheme's default typography — as a consumer's own components do — so they
  draw in the host's system font and their PNGs are not portable between runners. Recording still
  exercises the whole path (registry from `commonMain`, test class from the plugin, every fixture
  through the engine); golden *portability* is what `verify-goldens.yaml` checks, on viddik's own
  suite, which bundles a font through `viddikTypography()`.

## Cross-platform golden portability

Solved — goldens record on one OS and verify on another. Getting here took a full measurement pass
(Windows native vs Linux in Docker, 17 rendering variants × 8 fixtures); the numbers below are
measured on this codebase, not guessed, and the dead ends are recorded so they don't get retried.
macOS was the one backend that couldn't be measured locally, and `verify-goldens.yaml` closed that
gap on the first PR: Windows-recorded goldens pass on `macos-latest` (CoreText, and arm64 — skiko
ships a separate native library per architecture) as well as on Linux and Windows.

Two independent causes, both now fixed at the source:

1. **Vertical font metrics.** Backends read them from *different tables of the same file*: FreeType
   (Linux) and CoreText (macOS) take `hhea`, DirectWrite (Windows) takes `OS/2.usWin*`. Roboto's
   disagree — 1900/−500 vs 1946/512, i.e. `skia.Font(...).metrics.ascent` = −12.988281 on Linux vs
   −13.302734 on Windows at 14px. Line height and baseline therefore differ per OS, and every line
   after the first in a paragraph drifts by a pixel. Fixed by `normalizeVerticalMetrics()`
   (`ViddikFonts.kt`), applied to the bundled font and exported for consumers' own fonts.
   Horizontal shaping was never the problem: skparagraph computes advances from the font tables, and
   `TextLayoutResult.getLineRight()` came out identical to four decimals on both OSes even though the
   raw scaler advances differ (FreeType rounds them to integers, DirectWrite doesn't).
2. **Glyph rasterization.** The host font backend rasterizes glyphs; everything else Skia draws goes
   through its own scan converter and was already byte-identical across platforms (verified with a
   text-free fixture: 0 differing pixels). Fixed by `Modifier.deterministicGlyphRasterization()`
   (`CaptureEngine.kt`), unconditional — see its comment for the `SkStrikeSpec::ShouldDrawAsPath`
   mechanism.

Measured, Windows vs Linux, exact-pixel mismatch across the harness fixtures:

| Configuration | Mismatch |
|---|---|
| Host fonts, platform-default rasterization | 1.93%–27.4% |
| Bundled font, platform-default rasterization | 0.76%–6.08% |
| Bundled font, forced `None` smoothing + `None` hinting (the old default) | 0.27%–5.65% |
| Bundled font, forced `AntiAlias` + `None` hinting, no path rasterization | 0.82%–8.66% — **worse**, per-OS mask AA |
| + normalized metrics, no path rasterization | 0.000%–7.48% (fixes layout, not rasterization) |
| + path rasterization, un-normalized metrics | 0.000%–5.09% (fixes rasterization, not layout) |
| **+ both (current)** | **0.000% on 6 of 8 fixtures** (byte-identical PNGs), 3 px within channel tolerance on the 7th |

Dead ends, don't retry without new evidence:

- **`AntiAlias` + `Slight` hinting** (explicitly requesting *Linux's own* `PlatformDefault` on both
  OSes): no improvement. Every named hinting level runs a platform-specific outline-adjustment
  algorithm; naming the same setting on both platforms doesn't make FreeType and CoreText agree.
- **Disabling anti-aliasing**, which is what the old default did: actively counterproductive once path
  rasterization is in play. An aliased mask turns every sub-pixel disagreement into a full 0↔255 pixel
  flip that no tolerance absorbs; with AA on, the same content comes out byte-identical.
- **Supersampling** (render at 4×/8× density, box-filter down): 0.88%–8.71%, no better than the
  baseline and worse on a shadowed Card. The residual is structural (sub-pixel layout shifts), not
  noise, so averaging doesn't remove it.
- **Making Skia use FreeType on macOS**: impossible without forking skiko. `skia-pack` builds macOS
  with `skia_use_fonthost_mac=true` and doesn't compile FreeType into that binary at all.

`ImageDiffer.DEFAULT_TOLERANCE_PERCENT = 0.05` (with `DEFAULT_CHANNEL_TOLERANCE = 2`) covers the
residual. Calibration: adding one character to a button label moves 1.32% of the pixels, so there are
~25× of headroom between "rendering noise" and "smallest realistic regression".

**Still not portable:** glyphs missing from the bundled font. Fallback goes to a host font — real CJK
on Windows, tofu in a bare container, Segoe UI Symbol for a ✕ — and no rendering setting fixes it.
Three ways to take the host out of that chain were implemented and measured; all three failed, so
don't spend the day re-deriving them (`ViddikGlyphCoverage.kt`'s header keeps the same list):

1. *Register extra fonts with Compose's fallback provider.* skparagraph resolves a missing glyph
   through the **default** font manager, and skiko's `FontMgrWithFallback` — the one Compose installs
   — asks the host first and registered fonts "as a last resort" (its own KDoc). Measured: a ✓✕★
   fixture still took its glyphs from Segoe UI Symbol on Windows and DejaVu on Linux, 21% mismatch.
2. *List several families on the text style* (the Flutter `fontFamilyFallback` shape). Doesn't run:
   `ParagraphBuilder.skiko.kt` sets `res.typeface = resolved.typeface`, pinning one typeface for the
   whole run, so per-character family resolution never happens.
3. *Replace the FontCollection's font managers by reflection.* Does remove the host, but a plain
   `TypefaceFontProvider` implements no character matching at all (every uncovered glyph becomes
   tofu), and registering per-weight instances via `Typeface.makeClone()` reintroduces platform
   differences — DirectWrite and FreeType don't produce identical variable-font instances. Measured:
   more failures than doing nothing.

What shipped instead is `ViddikGlyphCoverage.missingGlyphs(text, fontBytes)` — a cmap reader that
names the offending codepoints up front (`ViddikGlyphCoverageTest` pins the behavior) — and, since
issue #6, a capture-time check that uses it: `viddik.glyphCheck` (the plugin's `glyphCheck`) collects
the text of every semantics node after `waitForIdle` and refuses to photograph a fixture whose font
cannot draw it, naming the codepoint. `viddik.glyphCheckFont` points it at a module's own font.
**Opt-in on purpose**: the check reads one font, and a consumer bundling another would be failed for
fixtures that are perfectly portable. This module's own suite turns it on
(`viddik-testing-core/build.gradle.kts`), which is what keeps its fixtures honest. The cmap read is
memoised per font instance — without that it is a full parse per fixture.

Measured coverage of the bundled Roboto-Variable, for the record: `‹ « < × … •` yes; `← → ↑ ↓ ✕ ⟵ ◀
▲ ⌫ ≡ ⋮ ▸` no. `ViddikShowroom` itself draws `←` in its back row, so a fixture photographing the
detail view records a host-dependent golden — see #6, where the choice between covering the arrows
and using a covered character is the owner's.

`Dialog` content used to be the other gap, for a mechanical reason: the perspective term sat on a
modifier around the fixture, and Compose renders a dialog into a root of its own, which that modifier
never reached. Measured on a downstream consumer's suite of 422 fixtures (recorded on Windows,
verified on Linux): dialogs and bottom sheets were the only failures left, 36 of them, at 0.5–2.5%.
Moving the term to the scene's canvas — the engine renders the scene itself instead of calling
`captureToImage()` on a node — took that to 0. A consumer's own remaining diff, if any, is then either
a fixture drawing a character its font lacks, or a component building `TextStyle(...)` from scratch
(no `fontFamily`, so `FontFamily.Default` resolves to a host font).

**The locale is a host input too, and the plugin pins it** (`viddik { locale }`, `"en-US"` by
default, issue #65). Compose Resources pick `values-<lang>` by `Locale.getDefault()`: downstream, one
of two self-hosted runners started its JVMs German, and the same commit went green or red by runner.
Two Gradle details decide the shape. Gradle seeds every forked JVM's `user.language`/`user.country`/
`user.variant` from the *daemon's* locale and keeps them out of the task's `systemProperties` map
(an init-script probe sees only `user.script` there), so `JAVA_TOOL_OPTIONS` loses to the daemon and
the locale was never an up-to-date input; `systemProperty(...)` on the task does override the seeded
value (checked on the worker command line under a German daemon: the daemon `-Duser.language=de`,
both shard forks `en`), and `inputs.property("viddikLocale", tag)` makes it an input explicitly.
`localeSystemProperties` (`ViddikLocale.kt`, `ViddikLocaleTest`) sets every field, an empty one
included, and with `user.language` on the command line the JDK stops filling in the platform's
separate `user.language.format`, so formatting follows. The engine's own messages format numbers with
`Locale.ROOT` regardless — a German JVM printed `24,08%`.

**The time zone is a host input that is not pinned** (`viddik { timeZone }`, unset by default;
`ViddikTimeZone.kt`, `ViddikTimeZoneTest`). An outside project's first fixture showed a formatted date and
its golden held for one zone only. A default would move the goldens of every module that shows a time,
which is a minor version's decision, as the locale's was in 0.8. `user.timezone` is an ordinary system
property to Gradle, unlike the locale's, so it is an input of the task by itself. The id is checked in the
plugin because `TimeZone.getTimeZone` answers GMT for one it does not know, `+03:00` included, which
`ZoneId` accepts.

**The screenshot JVMs are headless** (`viddik { headless }`, `true` by default; `ViddikHeadless.kt`,
`ViddikHeadlessTest`). A capture never opens a window, but the JVM initialises AWT, and on macOS that
makes every test fork a foreground application: a Dock icon each, and a user in a fullscreen app on
another Space is pulled out to the desktop whenever a fork starts (Windows: taskbar entries). Measured
14.11.2026 with `lsappinfo list` polled during `:viddik-testing-core:jvmTest`: no property — the fork is
`type="Foreground"`; `-Dapple.awt.UIElement=true` — `type="UIElement"`; `-Djava.awt.headless=true` — no
entry at all. The whole of this module's jvmTest passed headless on macOS (and was already headless on
Linux CI, where the JDK goes headless by itself without `DISPLAY`); this module's own `Test` tasks set
both properties so the three-OS run keeps proving it. `apple.awt.UIElement` is set with headless off
too, for a consumer whose fixtures touch AWT (`HeadlessException` from the clipboard or the screen
size): its forks still stay out of the Dock. `viddikShowroom` is a `JavaExec` with a real window and
gets neither.

### The hole: text inside a filtered layer

Portability is solved for everything the scene canvas can reach, and there is exactly one place it
cannot reach: the content of a `saveLayer` that carries an image filter — `Modifier.blur`,
`graphicsLayer(renderEffect = ...)`, `drawBackdrop`, any glass effect. Measured 31.08.2026, three
independent probes, all reproducible from `viddik-testing-core`'s jvmTest:

1. **Skia alone, no Compose.** Draw one string; measure how much the rendering changes when the 1e-9
   term is added. No layer: 100 002 units of change (the mask-to-path switch). Inside a
   `saveLayer` with a blur filter, term on the outer canvas: **0** — Skia factors the perspective out
   of the CTM before rasterizing the layer's content, because image filters cannot work in a
   perspective space. Concatenated *inside* the layer instead: 51 279 (σ=8) / 99 999 (σ=0.01). So the
   mechanism viddik relies on is switched off precisely there, and glyphs go back to the host font
   backend.
2. **Through Compose, same answer.** Any `BlurEffect` — even σ=0.01, which smears nothing — zeroes the
   term's effect; `OffsetEffect(0, 0)`, an alpha layer, and a recorded `GraphicsLayer` with no effect
   all keep it (~109 000). It is not specific to `drawBackdrop`: plain `Modifier.blur` over text
   breaks identically. The bug report's own "blur is fine" fixtures only looked fine because they had
   no text in them.
3. **Cross-OS ground truth**, macOS/arm64 recorded, Linux/x86_64 verified, at viddik's own defaults
   (0.05%, ±2):

   | fixture | mismatch | verdict |
   |---|---|---|
   | text, no effect | 0.00% | pass |
   | text under `blur(2.dp)` | 1.40% | **fail** |
   | 28sp text under `blur(2.dp)` | 2.81% | **fail** |
   | text under `blur(8.dp)` | 0.05% | passes, but 7.68% of pixels differ within the ±2 channel slack |
   | any of the above with the term applied inside the layer | **0.00%** | pass |
   | geometry under `blur(8.dp)` | 0.00% | pass |

   Blur strength decides the amplitude, not whether the bug is there: a wide blur spreads the same
   difference until it hides under the channel tolerance. That is why one consumer's glass fixtures
   fail on one OS and pass on another with no pattern.

**The fix that works**, shipped as `Modifier.viddikStableGlyphs()` (`viddik-annotations`,
`ViddikStableGlyphs.kt` + a desktop/android actual): concatenate the term inside the filtered layer,
from a draw node that reads `LocalViddikCapture` at draw time. Measured above, cross-OS difference
goes to exactly 0.

Two things about its shape, both paid for once (0.3.2, after 0.3.1.17 shipped with the bug):

- **`this then Modifier.glyphPerspectiveNudge()`, never `then(glyphPerspectiveNudge())`.** The second
  form reads as "append one node" and is not: the extension's implicit receiver is the same chain, so
  it appends a copy of the whole chain plus the node. A `blur` in that chain is then applied twice —
  silently — and a `layerBackdrop` records its subtree twice, which takes the JVM down inside
  `SkRecordNoopSaveLayerDrawRestores` when the recording closes. That crash is what the bug report in
  issue #11 hit, and it was viddik's, not Skia's: the same canvas operations in a modifier that
  appended only itself never crashed.
- **The term is concatenated in and back out, not wrapped in save/restore.** The pair is exact —
  the perturbation is a single off-diagonal cell, so `(I + E)(I - E) = I` — and it keeps the node from
  leaving anything behind on a canvas it does not own.

`ViddikStableGlyphsTest` pins both halves of that bug: `io.github.kyant0:backdrop` is on the jvmTest
classpath so the crashing shape can be reproduced against the real library (a reconstruction of it
with `rememberGraphicsLayer` never crashed, and would have been a guard that fires at nothing), and a
padded fixture catches the silent chain doubling. Both were checked to fail with the bug reintroduced.
The `Demo/Glass over text` golden carries the other half of the claim — that the rendering is actually
portable — because that one can only be settled by `verify-goldens.yaml` running on three OSes.

Placement is what makes it awkward, and why it is a modifier rather than something `CaptureEngine`
does: it has to sit *inside* the blurred subtree, and Compose exposes no hook to inject it there —
`GraphicsLayer` is final, `SkiaBackedCanvas` is internal, and `nativeCanvas` requires that exact type,
so a delegating Compose `Canvas` cannot intercept `saveLayer` either. It therefore has to be written
where the glass is, which is usually production code — hence `viddik-annotations` (the module safe to
depend on from `main`) and hence the `LocalViddikCapture` gate: `CaptureEngine` provides `true`,
everything else leaves it `false` and the modifier returns the receiver untouched, so a component can
carry it without carrying it into production rendering. The local is provided *before* the caller's
own `compositionLocals`, so a caller can override it back to false — which is how
`ViddikStableGlyphsTest` pins the no-op half.

`ViddikStableGlyphsTest` (jvmTest) is the regression guard, and it needs only one OS: applying the
modifier inside a blurred layer must change the rendering by ~10^5 units (a mask-to-path switch moves
that much; the term's own geometric effect is a few hundred at most), and must change nothing at all
with `LocalViddikCapture` false. It is a proxy for portability, not portability itself — the two-OS
run above is the real claim, and the test says so in its own failure message.

Cost, measured at 800x600: the scene term is free (32 ms with and without); a `blur(24.dp)` roughly
doubles a capture (32 -> 56 ms); the inner term inside a blurred layer adds another ~1.7x on Linux
(56 -> 95 ms) and nothing on macOS. So a slow glass recording is the blur, not the determinism trick.

Dead end, measured: `SurfaceProps(isDeviceIndependentFonts = true)` on the capture surface changes
nothing at all, inside a filtered layer or outside it.

### The canaries (issue #14)

The hole above was found by a consumer's suite going red, and the Dialog/Popup one before it the same
way, months apart. `Canary/*` fixtures and `RerootingCanaryTest` (jvmTest) exist so the third one
shows up here instead. Measured 01.09.2026, CMP 1.12.0 / skiko 0.150.1:

| mechanism | term reaches the glyphs | needs `viddikStableGlyphs()` |
|---|---|---|
| no re-rooting, alpha layer | yes | no |
| `Dialog`, `Popup` | yes | no |
| `CompositingStrategy.Offscreen` | yes | no |
| shadow + non-rectangular clip | yes | no |
| a layer recorded and drawn back | yes | no |
| **`Modifier.blur`** | **no** | yes |
| **a runtime-shader `RenderEffect`** | **no** | yes |
| **a layer read back with `toImageBitmap()`** | **no** | yes |

Two of those three were predictions when #14 was filed and turned out to be true, which is the point:
the rule is not "blur is special", it is "an image filter or a read-back rasterizes the layer's
content in a space the scene matrix never reaches". Assume the next effect is a hole until measured.

The two halves are meant to be read together and neither is sufficient. `RerootingCanaryTest` runs on
one machine and answers "does the term reach the glyphs here", by rendering each shape with and
without the term and measuring how much changes (~76 000 units for a rasterizer switch, zero for no
switch). It cannot answer whether the pixels are the same on another OS. The `Canary/*` goldens answer
exactly that, and only because `verify-goldens.yaml` runs them on three OSes at once.

Rules a canary has to obey, each one paid for by #11:

- **it contains text.** Without glyphs it asserts that Skia's scan converter is deterministic, which
  was never in doubt — the bug report's own blur fixtures were green for that reason alone, and the
  bug looked like a backdrop-library problem for three weeks because of it.
- **the sharp variant, not the comfortable one.** The same defect measures 1.40% under `blur(2.dp)`
  and 0.05% under `blur(8.dp)`: a wide blur spreads the difference until the channel tolerance hides
  it.
- **it must be able to fail.** For the three holes, that is removing `viddikStableGlyphs()`; for the
  rest, `RerootingCanaryTest` fails the moment a mechanism changes sides.

Not covered, deliberately: colour glyphs. Bitmap glyph formats cannot be path-filled at all, so the
term is inapplicable by construction, and pinning it would mean committing a ~10 MB colour emoji font
to this repo. Today it is caught earlier — Roboto has no emoji, so `ViddikGlyphCoverage.missingGlyphs`
reports them — and that stops being true the day someone bundles a colour font.

`Popup` earned a fix on the way in: `CaptureEngine` asked for a dialog node whenever the scene had a
second root, so *any* fixture opening a popup — a dropdown menu, a tooltip — failed outright with
"Expected exactly '1' node ... (IsDialog is defined)". A popup now keeps the whole scene, which is
what it wants anyway: unlike a dialog it is positioned inside the window and belongs in the image
next to whatever it is anchored to.

A minimal Docker image (e.g. `eclipse-temurin:21-jdk`) needs `libgl1`/`libx11-6`/`libxext6`/
`libxrender1` installed or skiko's native lib won't load at all (`UnsatisfiedLinkError` at
`LibraryLoader.kt`) — Skiko links against libGL even for pure raster rendering. That container is how
the numbers above were measured; it is no longer needed to produce or verify goldens.

## Compose Multiplatform version coupling

`CaptureEngine` reaches past the public test API into `ComposeScene` and `org.jetbrains.skia`, so this
project is pinned to one CMP *line*, not to a range. Neither end of that coupling is declared anywhere
a resolver can see it: a consumer on a different line gets a `NoSuchMethodError` /
`IllegalAccessError` on the first captured frame, at runtime, with everything having compiled clean.
That is why `docs/configuration.md` carries a compatibility table and why a CMP line bump is a minor
version here.

The 1.11 → 1.12 port (viddik 0.2.0) was two independent breakages, both in `CaptureEngine.kt`:

- **`ComposeScene.render(canvas, nanoTime)` is gone**, split into `measureAndLayout()` + `draw(canvas)`.
  The frame time it used to take isn't missed: `waitForIdle()` has already settled the harness before
  the capture runs (or, with `captureAtMillis`, the frozen clock has been advanced to the moment), so
  there is no animation left to advance.
- **`org.jetbrains.skia.Matrix44` became a value class** in skiko 0.150.1, and its array constructor
  is no longer public — `Matrix44(*floatArrayOf(...))` stopped compiling. Spelling the sixteen floats
  as positional arguments works against both the old vararg constructor and the new one.

Do **not** pin skiko to reconcile a mismatch. It isn't declared here at all — it arrives transitively
with `compose.ui` and its version is chosen by CMP. Holding it back gets past the `Matrix44` error and
straight into the `ComposeScene` one, because the coupling is to the Compose API, not only to skiko.

CMP 1.12 also raised the Android floor: `viddik-annotations` compiled against `compileSdk = 37`, and
so had to any Android consumer of it. Its own goldens were unaffected — the committed PNGs, recorded
against 1.11, verified byte-identical against 1.12 (checked against a deliberately corrupted golden to
confirm the comparison was live, not vacuous).

The 1.12 → 1.13 port (viddik 0.9.0, alongside Kotlin 2.5.0, AGP 9.5.3, Gradle 9.8.2):

- **Skiko runtime registries moved to explicit startup registration.** In CMP 1.13,
  `PlatformParagraphStyle.<clinit>` reads `PlatformTextRegistry`, which is only populated once
  `registerSkikoComposeImplementation()` runs (inside `SkikoComposeUiTest.runTest`). Any top-level or
  pre-scene `ViddikPlatformTextStyle` / `viddikTypography()` evaluation throws
  `IllegalStateException: No Compose UI text implementation is registered` and poisons
  `PlatformParagraphStyle` for the JVM fork. `ViddikFonts.kt` calls the idempotent
  `registerSkikoComposeImplementation()` before initializing either, and `viddikTypography` takes
  `base: Typography? = null` so the default `Typography()` isn't evaluated before registration.
- **`runAndroidComposeUiTest` takes `ComposeUiTestConfig`** in `ViddikAndroidCapture.kt`.
- **Android floor raised to `compileSdk` 37.1** (`compileSdk { version = release(37) { minorApiLevel = 1 } }`),
  and AGP 9.5.3 `ExtractAnnotations` requires the Gradle daemon JVM to match toolchain 25
  (`gradle/gradle-daemon-jvm.properties` moved `21` → `25`).
- Committed goldens verify unchanged against 1.13 on Windows (both standalone and `-PsceneReuse=true`).

## Publishing (`io.github.youndie.sborka.publish`)

There is no `buildSrc` any more and no `viddik.publishing` script plugin: the setup that used to live
here is one of the shared conventions, applied by all 9 modules as `alias(libs.plugins.sborkaPublish)`.
It applies `maven-publish`, adds a sources jar for the plain `kotlin("jvm")` modules (KMP targets
publish their own per target), fills the POM from the `sborka.*` keys in `gradle.properties` (group,
repository slug, description, licence, developer, inception year), and registers the `wip` repository
at `https://reposilite.kotlin.website/snapshots`. `REPOSILITE_USER` / `REPOSILITE_SECRET` are read as
Gradle properties; CI passes them as `ORG_GRADLE_PROJECT_*` environment variables, which Gradle maps
to properties on its own.

**The version is the plain `version` key** in `gradle.properties` (`0.10.4`) — `viddik.version` was one
more name for the same thing — and `-PVERSION` wins over it when given. That is the whole difference
between the three channels:

| | version | how |
|---|---|---|
| `wip` snapshots | `0.10.4.<run number>` | push to `main`, `publish-viddik-snapshot.yaml` (`determine-version`) |
| Maven Central | `0.10.3`, the last release | dispatch `central.yaml` in `youndie/sborka`, version given there |
| `~/.m2` | `0.10.4` | `./gradlew publishToMavenLocal`, no credentials |

**The head names the next release, not the last one.** In Maven's ordering (and Renovate's) `X.Y.Z.N`
sorts *above* `X.Y.Z`, so a head left on a released number publishes builds that rank above the
release they came after: after 0.7.0 the head stayed `0.7.0`, `wip` got `0.7.0.49` (the release commit
itself) to `0.7.0.51`, and Renovate offered `0.7.0.51` to consumers instead of `0.7.0` from Central;
0.6.1 had done the same with `0.6.1.41`–`0.6.1.48`. Hence the order around a release: if it is not the
patch the head already names, the release PR moves the head to that number (a minor after `0.7.1.N`
builds is still above them); once the release is published and tagged, the next change moves the head
to the next patch, before anything else lands on `main`. Published builds are never removed — each one
is superseded by the first build under the new head.

`sborka.central=true` in `gradle.properties` is the whole of what makes the Central path possible: the
convention reads it and applies `com.vanniktech.maven.publish`, which is what produces the javadoc jar
and the detached signatures the portal requires. The four credentials — the portal user token and the
signing key — live in **sborka's** repository secrets and nowhere else, which is why the release
workflow lives there and not here: a `central.yaml` per library means a copy of the signing key per
library, and a key rotation that is silently half done the moment one is missed. The cost, said
plainly: the run appears in sborka's Actions tab rather than in this repository's.

```bash
gh workflow run central.yaml --repo youndie/sborka \
  -f repository=youndie/viddik -f ref=main -f version=0.10.4 \
  -f runner=ubuntu-latest -f konan-cache=true -f gate=true
```

The version is a Maven coordinate, without the `v`; the workflow refuses one that carries it.
`runner=ubuntu-latest` is not a compromise — a multiplatform module publishes its root and every
target from ONE host or the root points at variants nobody built, and Kotlin cross-compiles the Apple
klibs a publish uploads. `gate` runs this repository's own `check` on the tree being uploaded, rather
than trusting a tree that was green once.

**The upload stages; it does not release.** The workflow calls `publishToMavenCentral` and stops.
Somebody then reads the bundle at https://central.sonatype.com/publishing/deployments and presses
Publish: nothing is resolvable before that click and nothing can be changed after it, because a
version on Central can never be rewritten or taken back. The tag goes on the tree the bundle was built
from, once it is published — `v0.4.0` was placed that way, after the fact.

**A deployment can fail on signatures it does not have a problem with.** The 0.8.0 bundle came back
`FAILED` with "Could not find a public key by the key fingerprint" on some components and validated on
others, all signed by the one key (`…7C0F39E6788CAF49`) that had signed 0.7.0. The key is on
`keyserver.ubuntu.com` and not on `keys.openpgp.org`, so a lookup Central loses there fails the check.
Dropping the deployment and uploading again went through. Publishing the key to `keys.openpgp.org` as
well is what would make it not depend on one server.

Dokka (`org.jetbrains.dokka`, aggregated at root via `dependencies { dokka(projects.viddikAnnotations); ... }`)
is applied per module through the version catalog; ktlint arrives with `sborka.lint`, which pins the
tool as well as applying the plugin. `.editorconfig` sets
`ktlint_function_naming_ignore_when_annotated_with = Composable` project-wide — without it, ktlint
flags every PascalCase `@Composable` function name as a style violation.

## Consumers

Downstream consumers depend on `io.github.youndie.viddik:viddik-*` from one of three places, and which
one a given consumer is wired for is in its own `settings.gradle.kts`:

- **Maven Central**, from 0.4.0 on — a released version, no repository to declare beyond
  `mavenCentral()` and `google()` for dependencies, the second for the `androidx.*` artifacts Compose
  Multiplatform's desktop variants pull in. Nothing for the plugin: the Plugin Portal, the default of
  `pluginManagement`, answers for what is on Central. Checked on 25.12.2026 with an empty Gradle user home,
  0.10.1's marker and jar both downloaded from `plugins.gradle.org`; the docs asked for `mavenCentral()`
  there until then.
- **`wip`** (`https://reposilite.kotlin.website/snapshots`, read is anonymous) — every push to `main`
  as `<head>.<run number>` (`0.10.4.<run number>` now). This is where a version lives while it is
  being tried out in a consumer before it is worth a release. Such a build sorts above the release of
  the same head, so a consumer on one is not offered that release as an upgrade: moving it to Central
  is a hand edit.
- **`mavenLocal()`** — a fresh clone needs `publishToMavenLocal` run by hand first; there is no CI
  wiring that publishes viddik before building a consumer.

All three are legitimate; they differ in whether local iteration or a published version is what is
being tested against.

Since `viddik-gradle-plugin` exists, a consumer normally applies `id("io.github.youndie.viddik")` and
declares none of this by hand. Consumers that predate the plugin still carry the hand-rolled
version; migrating one means deleting its `screenshotTest` task, its `viddik-*` dependencies and its
`kotlin.srcDir("build/generated/ksp/...")` line, then renaming `screenshotTest` → `viddikVerify` in
its README and CI. The coordinates below are what the plugin picks for itself, and what you still
need with `viddik { addDependencies = false }`:

- **A KMP consumer module** (e.g. a `jvm("desktop")` target) depends on the base coordinates without a
  target suffix (`io.github.youndie.viddik:viddik-annotations:<VERSION>`, `io.github.youndie.viddik:viddik-testing-core:<VERSION>`)
  since a KMP-aware consumer resolves the right variant through Gradle module metadata regardless of the
  producer's/consumer's local target *name* matching. KSP processor dependency example:
  `add("kspDesktopTest", "io.github.youndie.viddik:viddik-processor:<VERSION>")`.
- **A plain `kotlin("jvm")` consumer module**, NOT KMP-aware, needs the explicit platform-suffixed
  artifacts instead: `io.github.youndie.viddik:viddik-annotations-desktop:<VERSION>` (the `jvm("desktop")` target
  publication) and `io.github.youndie.viddik:viddik-testing-core-jvm:<VERSION>` (the unnamed `jvm()` target
  publication) plus `kspTest("io.github.youndie.viddik:viddik-processor:<VERSION>")`.
