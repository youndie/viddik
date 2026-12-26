# The edit loop

`viddikLoop` keeps a process warm that draws one fixture from the sources as they are now. It is for
whoever edits a composable and wants to see it — an agent, a script, a person with an editor — and
would otherwise wait for a `viddikRecord` each time.

```bash
./gradlew :yourModule:viddikLoop                                   # once: starts it, writes the script
yourModule/build/viddik/loop/viddik show "Buttons - Primary"       # after every edit
```

```
rendered  Buttons - Primary  400x56
  png      /…/yourModule/build/viddik/loop/out/Buttons_Primary.png
  picture  changed
  sources  43fae5ef5527b0ae, new since the last picture: yourModule/src/commonMain/kotlin/Buttons.kt
  design   3.41% of the pixels differ from /…/snapshots/design/Buttons_Primary.png (match, tolerance 5.0%)
  time     512 ms (Gradle 415)
```

On Windows the script is `viddik.bat`. The module needs nothing it does not have for `viddikRecord`: no
Android target, no other JDK, no repository beyond the ones in the README.

The picture of a fixture is the golden: the same renderer, fonts, locale and JVM settings as `viddikRecord`, and
CI compares the two byte for byte after each kind of edit, on Linux, macOS and Windows. So what looks
right here is what `viddikVerify` will hold the module to, on any of the three.

## What it answers

`show` takes a fixture's name, or any part of it that means one fixture; `list` prints the names;
`stop` ends the process. With `--json` the answer of `show` is JSON
([an example](agents.md#2-editing-a-composable-and-looking-at-it)), and the same JSON is in
`build/viddik/loop/out/answer.json` either way. The exit code of `show` is 0 for `rendered` and for nothing else.

| status | exit | what happened |
|---|---|---|
| `rendered` | 0 | the picture is of the sources as they are; `png` has it |
| `compile-error` | 1 | the compiler's lines, with file, line and column |
| `build-error` | 1 | Gradle failed otherwise: a build script, a dependency |
| `render-error` | 1 | the fixture threw; the message and where in your code |
| `stale` | 1 | the sources kept changing while Gradle was building them, or one changed in a way Gradle cannot see |
| `no-fixture` | 2 | the name means none, or several; they are listed |
| `stopped` | 2 | start it again with `viddikLoop` |

If no process is there to answer, the script prints `not running: …` and exits with 2 as well. That is a line of
text even with `--json`, and what the last question left in `out/` stays there.

If the module has a design reference for the fixture ([design-parity.md](design-parity.md)), the
answer has the share of pixels that differ from it, and the three panels side by side in
`out/design/`.

## Plain `@Preview`s

From 0.10.3 the `@Preview`s a module has already are drawn as they are: nothing to annotate, `private` ones included.

```
yourModule/build/viddik/loop/viddik show "HomeScreen - HomeScreenPreview"
```

The name is the file and the function, with the preview's own name after it when it has one: `HomeScreen -
HomeScreenPreview - Dark`. A `group` on the annotation replaces the file. Two that would be called the
same get their package in front. `list` has them after the fixtures, and `show "part of a name"` looks
at them only if no fixture has that part.

They are found in the compiled main classes of the JVM target, so a preview in `commonMain` or in the
target's own source set is, and one in `androidMain` is not. What it stands in is what an IDE gives it:

- `LocalInspectionMode` is on, and `isSystemInDarkTheme()` is what `uiMode` says;
- `widthDp`, `heightDp`, `fontScale`, `showBackground`, `backgroundColor` and the size in a `spec:` device
  are used. `locale`, `apiLevel`, `wallpaper` and named devices are not;
- without a size it is 400 wide and as high as its content, up to 800. `showSystemUi` makes it 800 high,
  without drawing any system UI. A dialog that fills its window is 800 high too;
- multipreviews, `@PreviewParameter` with its `limit`, `@PreviewWrapper` and parameters with default values
  work.

A module that has no `@ViddikScreenshot` needs no KSP for this, from 0.10.4 on.

A hash in the name of a `@PreviewParameter` value (`State@1b2c3d4e`) is left out, since it is another one in
every process. A function with `@ViddikScreenshot` as well is listed once, as the fixture.

They have no golden unless the module asks for it with `previewGoldens = true`
([fixtures.md](fixtures.md#goldens-for-plain-previews)).

The old `androidx.compose.desktop.ui.tooling.preview.Preview` is not found: the compiler does not write it
into the class file. Import `androidx.compose.ui.tooling.preview.Preview` instead. It comes with
`org.jetbrains.compose.ui:ui-tooling-preview`.

## Why it does not show an old picture

An old picture passed for a new one is worse than none, so that is what most of this is built around:

- Gradle compiles. It knows that an `inline` body, a constant, a resource or another module changed the
  screen; the loop does not guess.
- Gradle is asked to look at the files itself (`--no-watch-fs`) rather than to wait for the system to say
  that one changed. On a busy machine that message can come after the build has started.
- The earlier pictures are deleted before anything else happens. If the answer is not `rendered`, there
  is no picture. Only `not running` is no such answer: with nobody there, nothing is deleted either.
- The content of every source and build file is read before the build and again after the render. An
  edit in between means building again, up to three times, and then `stale`.
- `sources` in the answer is a hash of what the picture was made from, with the files that are new in it.
- An edit that keeps a file's size and timestamp (`cp -p`, `touch -r`) is one Gradle does not see. The
  loop answers `stale` with the file's name until you `touch` it, if the version it replaced is one that
  a build of the loop was given: for `show`, for `list`, while warming up, or in an earlier process.
- A dependency, a JVM setting or an option of `viddik { }` is part of what the process is. When one
  changes the process replaces itself before answering, which takes a few seconds. A changed Gradle
  wrapper ends it.

What the loop cannot know is a version that only Gradle has read. Suppose you edit a file, run
`./gradlew viddikRecord` yourself, and then put other content of the same length in that file under the
same timestamp, all without asking the loop in between. Gradle takes the file for unchanged, and the loop
draws what was recorded; so would `viddikRecord`. The same goes for a version that came and was replaced
like that while a single build was running, the build that starts the loop included. An edit that gets a
timestamp of its own, which is what editors and agents make, is never affected.

Files that a build script reads from outside the project, and outside its included builds, are not
watched for edits *during* a build. Gradle still sees them on the next `show`.

## How long it takes

Measured on a Mac mini with an M4 and 16 GB, otherwise idle, from asking to the answer, the script's own
JVM included. One edit to a composable each time, medians of 21 pictures and 9 records, Gradle's daemon
warm for both:

| | `viddikLoop` | `viddikRecord --component … --force` |
|---|---|---|
| a module of 6 fixtures | 0.57 s | 1.65 s |
| a module of 1000 fixtures | 0.90 s | 2.04 s |

Most of it is Gradle: configuring, compiling, KSP. A picture takes some 40 ms. An edit that changes a
declaration makes KSP run again and costs up to a second more.

It warms up as soon as it is started, by drawing and building a few times, and a question asked
meanwhile waits for that. With a Gradle daemon that has been compiling the module already, the first
edit is then as fast as the next ones; in a new daemon the compiler is cold and it takes a few seconds.
The very first `viddikLoop` with a Gradle version also has Gradle generate a jar of its own API, once
per machine; that took up to a minute.

Both columns grow with whatever else the machine is doing. On a desktop at full load the same small
module took 1.3 s, and single pictures several times that.

`org.gradle.configuration-cache=true` matters more here than anywhere: without it Gradle configures
the project for every picture.

## How long it lives

One process per module and per checkout. It has a heap of 512 MB unless `viddikRecord` has another, and
ends by itself

- after 15 minutes without a question (`viddik.loopIdleSeconds` in `gradle.properties`);
- when the Gradle daemon it builds with ends, so `./gradlew --stop` takes it along;
- when `build/viddik/loop` is deleted, by `clean` or with the worktree. On Windows run `viddik stop` before
  removing a worktree: the module's directory cannot be deleted while a process works in it;
- on `viddik stop`.

Closing the terminal does not end it, just as it does not end the Gradle daemon; the first two do. It
listens on the loopback interface only, and answers whoever can read the token in its directory.

Two worktrees each have their own, a copied one included: a script asks the process of its own
directory or none.

## Limits

- Gradle 8.14, the oldest the Kotlin plugin runs on, or later. It is tested with 8.14 and with the version
  viddik builds with.
- One fixture per question, and one question at a time: a second waits for the first. A new question
  deletes the last one's picture, so read or copy it before asking again.
- A preview that animates on a frame loop of its own never comes to rest and is not drawn. Such a one has to
  be a `@ViddikScreenshot` with [`captureAtMillis`](fixtures.md#content-that-never-settles-captureatmillis).
- A `Font(resource = …)` whose file does not exist is drawn in the system's face without a word, by Compose
  and so by `viddikRecord` too. The answer is `rendered`: the picture is the golden.
- Builds of the loop get what is in `gradle.properties` and not the `-P` of the command that started it.
  Environment variables set on the `viddikRecord` task are not passed on either.
