# Configuration

## Setup

Dependencies come from `google()` and `mavenCentral()`:

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}
```

The plugin itself is published to Maven Central, and Gradle finds it with nothing declared: the Gradle
Plugin Portal, where plugins are looked up by default, passes on what Central has. A build whose
`pluginManagement { repositories { } }` lists repositories of its own needs `gradlePluginPortal()` or
`mavenCentral()` among them.

Compose Multiplatform's desktop artifacts, which viddik brings with it, depend on `androidx.compose.runtime:runtime` and `androidx.lifecycle:*`, published to Google's
repository and not to Central: without `google()` the build fails with
`Could not find androidx.compose.runtime:runtime`, naming the artifact rather than the missing
repository.

```kotlin
// build.gradle.kts of the module that holds the fixtures
plugins {
    id("com.google.devtools.ksp") version "2.3.15" // with Kotlin 2.5.0
    id("io.github.youndie.viddik") version "<VERSION>"
}
```

The plugin adds the dependencies, puts the processor on the right KSP configuration, registers the
generated-source directory and the tasks.

KSP finds the `@ViddikScreenshot` fixtures and writes the registry, so a module with fixtures or with
`showroomTargets` needs it. From 0.10.4 a module with only plain `@Preview`s does not: the
[loop](loop.md#plain-previews) draws them without it, and
[`previewGoldens`](fixtures.md#goldens-for-plain-previews) records them. A fixture in a module without KSP is
an error that names it, not a fixture passed over.

KSP is yours to apply, because which of its versions fits depends on your Kotlin; the plugin says so when it is
missing and needed. KSP numbers its releases on its own since 2.3, so there is no KSP `2.5.0-…` to look for:
2.3.15 is the one viddik is built and tested with on Kotlin 2.5.0, and
[its releases](https://github.com/google/ksp/releases) say what a later one supports.

Compose is yours too: the plugin adds no `material3` or `compose.desktop` dependency, since it cannot know which of
them your fixtures use.

Getting those names right is the part the plugin exists for: a `jvm("desktop")` target needs
`kspDesktopTest` / `src/desktopTest/snapshots`, an unnamed `jvm()` needs `kspJvmTest` /
`src/jvmTest/snapshots`, and a plain `kotlin("jvm")` module needs `kspTest` plus the
platform-suffixed artifacts (`viddik-annotations-desktop`, `viddik-testing-core-jvm`) because it
can't resolve a multiplatform variant. Get one of those wrong by hand and nothing errors — KSP just
reports `SKIPPED` and the screenshot task passes with no tests in it.

### Trying a snapshot

Every change on `main` is published before it is released, to `https://reposilite.kotlin.website/snapshots`
(read is anonymous). A snapshot's version is the next release's with a build number after it: `0.8.0.61`
is build 61 on the way to `0.8.0`. The repository goes in **both** settings blocks, and beside it in
`pluginManagement` goes `gradlePluginPortal()`, which is no longer the default once the block is there:

```kotlin
// settings.gradle.kts, in pluginManagement { repositories { } } and dependencyResolutionManagement { repositories { } }
maven {
    url = uri("https://reposilite.kotlin.website/snapshots")
    content { includeGroupByRegex("io\\.github\\.youndie\\.viddik.*") }
}
```

A filter by group needs the regex, or one `includeGroup` per group: a plugin's marker sits in a group named
after its id, so the Android matrix's is `io.github.youndie.viddik.android-matrix`, which
`includeGroup("io.github.youndie.viddik")` does not cover.

A snapshot sorts above the release it leads to (`0.8.0.61` > `0.8.0`), so a build on one is not offered that
release as an upgrade: going back to Central is a hand edit of the version.

## Options

Every option has a default derived from the module; set only what you need.

```kotlin
viddik {
    tolerancePercent = 0.0
}
```

| option | default | what it does |
|---|---|---|
| `snapshotsDir` | `src/<test source set>/snapshots` | where the goldens live |
| `reportsDir` | `build/reports/screenshots` | where a failed comparison writes its `_DIFF.png`, `_ACTUAL.png`, `_EXPECTED.png` and `_CROP.png`, and every comparison its entry in `summary.json` |
| `tolerancePercent` | 0.05 | share of pixels allowed to differ ([portability.md](portability.md#how-a-comparison-decides)) |
| `channelTolerance` | 2 | how far a channel may differ with the pixel still counting as equal |
| `minMismatchedPixels` | 16 | the pixel floor; 0 turns it off |
| `floorChannelDelta` | 96 | the floor only absorbs pixels within this delta; 255 makes it count pixels only |
| `pronouncedPixelBudget` | 16 | how many pixels past `floorChannelDelta` the share may absorb; `Int.MAX_VALUE` for no limit, the default before 0.8 ([portability.md](portability.md#how-a-comparison-decides)) |
| `verifyOnCheck` | `false` | make `check` depend on `viddikVerify`; `-Pviddik.verify` does it for one run |
| `excludeFromTestTask` | `true` | keep the generated tests out of the module's ordinary test task |
| `shards` | 2 | test classes and forks to spread the fixtures over ([running.md](running.md#speed)) |
| `sceneReuse` | `true` | serve every capture from one Compose scene |
| `kspDeclarationSnapshot` | `true` | let KSP see only declarations, so body edits don't re-run it |
| `locale` | `"en-US"` | default locale of the screenshot JVMs; `null` keeps the host's ([portability.md](portability.md#locale-pinned-for-you)) |
| `timeZone` | the host's | default time zone of the screenshot JVMs, such as `"UTC"`; from 0.10.3 ([portability.md](portability.md#time-zone-yours-to-pin)) |
| `headless` | `true` | start the screenshot JVMs with `java.awt.headless`, so they open no Dock icon or taskbar entry; `false` for a fixture that touches AWT ([running.md](running.md#no-windows-no-dock-icons)) |
| `glyphCheck` | off | fail a fixture whose text the font cannot draw ([portability.md](portability.md#glyphs-the-font-does-not-have)) |
| `glyphCheckFont` | bundled Roboto | the font `glyphCheck` reads |
| `designDir` | `<snapshotsDir>/design` | the design PNGs for [design parity](design-parity.md) |
| `designTolerancePercent` | 5.0 | share of pixels allowed to differ from the design |
| `designChannelTolerance` | 16 | per-channel allowance against the design |
| `designStrict` | `false` | fail on a design mismatch; `-Pviddik.designStrict` for one run |
| `showroomTargets` | `false` | generate the registry from `commonMain` for Android and iOS ([showroom.md](showroom.md#on-android-and-ios)) |
| `previewGoldens` | `false` | goldens for the module's plain `@Preview`s too; from 0.10.3 ([fixtures.md](fixtures.md#goldens-for-plain-previews)) |
| `previewGoldensExclude` | none | previews to leave out of them, as patterns like `--component`'s |
| `generateTests` | `true` | `false` generates the registry only, no JUnit 5 tests |
| `jvmTarget` | found by itself | name of the JVM target with the fixtures; Kotlin allows one per module, so there is normally nothing to set |
| `addDependencies` | `true` | `false` to declare the viddik artifacts yourself |
| `viddikVersion` | the plugin's version | version of the artifacts the plugin adds |

`viddikLoop` has no options of its own in `viddik { }`; it reads what is set for `viddikRecord`. How long
it stays without a question is a Gradle property, `viddik.loopIdleSeconds=900` in `gradle.properties`
([loop.md](loop.md#how-long-it-lives)).

## Compatibility

`viddik-testing-core` renders through `ComposeScene` and skiko directly, so each viddik line is bound
to one Compose Multiplatform line. A mismatch does not fail compilation: it shows up on the first
captured frame as `NoSuchMethodError` or `IllegalAccessError`.

| viddik | Compose Multiplatform | Kotlin |
|---|---|---|
| 0.9 – 0.10 | 1.13 | 2.5 |
| 0.2 – 0.8 | 1.12 | 2.4 |
| 0.1 | 1.11 | 2.4 |

viddik 0.7 and later need JDK 21 to build against: the artifacts and the plugin are published for it, and an
older toolchain fails resolution with "No matching variant". An Android consumer of
`viddik-annotations` needs `compileSdk` 37.1 (`compileSdk { version = release(37) { minorApiLevel = 1 } }`),
which Compose Multiplatform 1.13 requires of everything that depends on it. Which version brought which feature is in the
[release notes](https://github.com/youndie/viddik/releases).

## Declaring the dependencies by hand

With `addDependencies = false` — or without the plugin at all:

```kotlin
dependencies {
    // KMP consumer (e.g. your own jvm("desktop") target) — base coordinates, no target suffix:
    testImplementation("io.github.youndie.viddik:viddik-annotations:<VERSION>")
    testImplementation("io.github.youndie.viddik:viddik-testing-core:<VERSION>")
    add("kspDesktopTest", "io.github.youndie.viddik:viddik-processor:<VERSION>")

    // Plain kotlin("jvm") consumer, NOT KMP-aware — needs the explicit per-target artifacts instead:
    // testImplementation("io.github.youndie.viddik:viddik-annotations-desktop:<VERSION>")
    // testImplementation("io.github.youndie.viddik:viddik-testing-core-jvm:<VERSION>")
    // kspTest("io.github.youndie.viddik:viddik-processor:<VERSION>")
}
```

`viddik-annotations` is the lightweight API surface (the `@ViddikScreenshot` marker, `ViddikComponent`,
`ViddikShowroom`) — safe to depend on from any Compose Multiplatform target: `android()`, `jvm()` and
iOS. `viddik-processor` is the KSP codegen (registry + JUnit5 tests). `viddik-testing-core` is the
JVM-only capture/diff/record engine (JUnit5 + Compose Desktop) — only ever needed on a
`test`/`jvmTest`/`desktopTest` classpath, never `main`. `viddik-showroom` is the optional host layer:
an Android activity and an iOS view controller over the same browser, and the only artifact you would
ever put on `main`.
