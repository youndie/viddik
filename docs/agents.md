# Running viddik from an agent

This page is the same facts as the other docs, as steps, for an agent driving viddik in a project's
repository: "verify the goldens and fix what broke", "record the new screen", "find the rendering
problems across these Android levels". The interface is Gradle and files. viddik has no agent mode and
judges nothing itself; what it promises is that the files say everything and a run never goes green by
doing nothing — and the checks below are how to hold it to that.

Replace `:yourModule` with the module that applies `id("io.github.youndie.viddik")`. In a build of one
module there is nothing to replace it with: `./gradlew viddikVerify`, `build/viddik/loop/viddik`. If no module
applies it, [the README](../README.md#installation) has the setup; a module that only has plain `@Preview`s
needs no KSP, from 0.10.4 on.

### What to put into the project's `AGENTS.md`

An agent does not know that a project has viddik until the project says so. This is enough, with the module's
own name in it:

```markdown
## Looking at UI changes

After editing a composable, look at it. Do not guess from the code, and do not record a golden to see it.

- Once per session: `./gradlew :yourModule:viddikLoop`
- After every edit: `yourModule/build/viddik/loop/viddik show "<group> - <name>"`, then open the PNG it names.
  Names: `yourModule/build/viddik/loop/viddik list`. One at a time: the next `show` deletes that PNG.
- Exit code 0 is the only one that comes with a picture of the current sources. On any other, read the
  message and open no PNG. "not running": run `viddikLoop` again.
- When the change is done: `./gradlew :yourModule:viddikVerify`. If a golden differs, open its `_CROP.png` in
  `yourModule/build/reports/screenshots/`. Only if that difference is what the task asked for, record it with
  `./gradlew :yourModule:viddikRecord --component "<group> - <name>"`, look at the new golden and run
  `viddikVerify` again.
- At the end: `yourModule/build/viddik/loop/viddik stop`.

How it works: https://github.com/youndie/viddik/blob/main/docs/agents.md
```

## 1. Which command for which job

| job | command |
|---|---|
| see a composable after each edit | `./gradlew :yourModule:viddikLoop` once, then the script it names (section 2) |
| check the goldens | `./gradlew :yourModule:viddikVerify` |
| one fixture, or a few | `./gradlew :yourModule:viddikVerify --component "Buttons - Primary"` (substring, `*` and `?` wildcards) |
| write the goldens a verification would reject | `./gradlew :yourModule:viddikRecord` |
| rewrite every golden (Compose, font or renderer bump) | `./gradlew :yourModule:viddikRecord --force` |
| capture on Android levels and compare them | `./gradlew :yourModule:viddikAndroidMatrix -PviddikMatrix.apiLevels=29,31,34,36` |
| only some fixtures on the matrix | add `"-PviddikMatrix.filter=Buttons\|Surfaces - Sheet"` (patterns separated by `\|`) |
| a level below 29 | start an emulator of that level, then `ANDROID_SERIAL=emulator-5554 ./gradlew :yourModule:connectedAndroidDeviceTest`, then `viddikAndroidMatrixReport` |
| make each level's last run its baseline | `./gradlew :yourModule:viddikAndroidMatrixBaseline` |

Gradle's own `--tests` cannot select a fixture (they are dynamic tests); `--component` and the
matrix filter can. A record on an unchanged tree writes nothing, by design.

## 2. Editing a composable and looking at it

Do not record a golden to see what an edit did. Start the loop once, then ask it after every edit:

```bash
./gradlew :yourModule:viddikLoop                                        # once; returns when it is up
yourModule/build/viddik/loop/viddik list                                # what there is to draw
yourModule/build/viddik/loop/viddik show "Buttons - Primary" --json     # after every edit
```

`show` builds the module and draws that one fixture in about a second (0.57 s in a module of 6
fixtures, 0.90 s in one of 1000, on an idle M4 Mac mini). The first start takes as long as compiling the module
does, and with a Gradle version new to the machine up to a minute more. On Windows the script is `viddik.bat`.

**What to draw.** A `@ViddikScreenshot` fixture, or a plain `@Preview`, a `private` one included, as
`"<file> - <function>"`. If the composable has neither, write one next to the others: a `@Preview` is enough to
look at it. For a state that is hard to reach (an error, a long name, an empty list), write a preview of that
state rather than editing the component to force it. One that fails with `Local… not provided` lacks what the
application's window provides; give it that in a wrapper
([fixtures.md](fixtures.md#what-every-fixture-stands-in-previewwrapper)).

**The answer** of an edit that worked:

```json
{
  "status": "rendered",
  "fixture": "Buttons - Primary",
  "messages": [],
  "png": "/…/yourModule/build/viddik/loop/out/Buttons_Primary.png",
  "pngSha256": "abc4efe3cae2…",
  "width": 400,
  "height": 56,
  "sources": "ff54ba9f37ee6c9e",
  "changedSources": ["yourModule/src/commonMain/kotlin/Buttons.kt"],
  "pictureChanged": true,
  "design": null,
  "gradleMillis": 415,
  "totalMillis": 512
}
```

**Read the exit code first**, then `status`:

| exit | `status` | what to do |
|---|---|---|
| 0 | `rendered` | open `png` |
| 1 | `compile-error` | fix the code: `messages` have file, line and column |
| 1 | `build-error` | fix what `messages` name: a build script, a dependency |
| 1 | `render-error` | the composable threw: `messages` have the exception and where in your code |
| 1 | `stale` | sources changed during the build: finish editing and ask again. If a file is named as changed unseen, `touch` it |
| 2 | `no-fixture` | the name means none, or several: take an exact one from `messages` |
| 2 | `stopped` | run `viddikLoop` again |
| 2 | none, the line is `not running: …` | run `viddikLoop` again |

The last row is the one to be careful with. Nobody is there to answer, so it is a line of text **even with
`--json`**, and the picture and `answer.json` of the last question are **still on disk**. Everywhere else the old
picture is gone when the new one could not be drawn. It happens after 15 minutes without a question, when the
Gradle daemon ends (`./gradlew --stop`), and after `clean`.

**Then look at the picture:**

1. Open the PNG. `rendered` says that it is of the current sources, not that it is right.
2. `changedSources` names the files that are new since the last picture, so after an edit yours is among them. It
   is empty if you ask twice, and for the first picture after a start.
3. `pictureChanged: false` after an edit that should show means that this fixture does not draw what you
   edited: draw another one. `null` means there is no earlier picture of it to compare with.
4. To compare with the picture before, copy it away before you ask: every question deletes the last one's
   picture. For the same reason ask one question at a time.
5. With a reference in the module's `snapshots/design/`, `design.mismatchPercent` is the distance to it, and
   `design.crop` shows the reference, the picture and the difference side by side. Work it down, then
   leave it: rasterizers differ, so it does not reach zero ([design-parity.md](design-parity.md)).
6. When it is right, run `viddikVerify` and see section 4 for what fails. The loop neither writes nor checks a
   golden. `viddik stop` when you are done.

A fixture's picture is, byte for byte, the golden `viddikRecord` would write from the same sources. A plain
`@Preview` has a golden only if the module sets `previewGoldens = true`
([fixtures.md](fixtures.md#goldens-for-plain-previews)).

The loop is a process that outlives the command that started it, and the script talks to it over the loopback
interface. A sandbox that ends background processes with each command, or forbids local connections, leaves
`not running` every time. Allow it, or go without the loop: `viddikVerify --component "<group> - <name>"` draws
the fixture too, slower, and writes `_ACTUAL.png` when it differs from its golden.

The rest is in [loop.md](loop.md).

## 3. Where the results are, and how to tell the run did its job

**JVM** — `build/reports/screenshots/`:

- `summary.json`: `compared`, `failed`, `counts` by status, and `fixtures` with one entry each — `status` (`match`, `mismatch`, `size`,
  `missingGolden`, `unreadableGolden`, `error`), the numbers, the `regions` that changed, the thresholds
  that decided it, and the paths below. Read this rather than the console. After a `--component` run
  the entries of all the *other* fixtures are still those of an earlier run: read only the ones you
  asked for, or go by `verifiedAt`.
- per failing fixture: `<name>_CROP.png` (open this first), `_ACTUAL.png`, `_EXPECTED.png`, `_DIFF.png`.

**Matrix** — `build/reports/viddik-matrix/`:

- `index.html`, `summary.json` (every cell: status, share, pronounced pixels, regions, and for an empty
  cell `missing`: `refused`, `tooLarge`, `lost`, `notInRun`, with the device's `reason`);
- `triage.json`: the suspects, ranked (section 5);
- `baseline.json`: each fixture against its level's baseline, when there are baselines;
- crops: `<level>/crop/` against the reference, `triage/<level>/` for suspects,
  `<level>/baseline-crop/` against the baseline.
- the kept captures in `build/viddik-matrix/{managed,connected}/api<N>/`: `failures.txt` (fixtures that
  threw), `does-not-fit.txt` (too large for the device), `pulled-nothing-at` (that level's latest run
  pulled nothing, and the column is an earlier run's).

**A green Gradle run is not proof on its own.** Before reporting success, check what the run should
have produced:

- verify: after a run of the whole module, `summary.json`'s `compared` is the number of fixtures you
  expected, and `failed` is 0;
- record: the console's `viddik record: wrote N golden(s), kept M` line, one per shard that had a fixture to
  record, and none with Gradle's `-q` (`viddik record: N fixture(s) failed and were not recorded` when some
  threw), and `git status` names exactly the goldens you meant to change;
- matrix: the console has a line per level you asked for, its `refused`, `lost` and `not in its run` are what
  you expect, no column says it is an earlier run's, and `index.html` has a column per level.

## 4. A verification failed: stale golden or regression?

1. Open `<name>_CROP.png`: the golden, the render and the diff side by side at 1:1.
2. If the task you were given meant to change that fixture, and the crop shows that change, the golden is
   stale: record it (`viddikRecord --component "<group> - <name>"`), look at the new PNG and run
   `viddikVerify` again.
3. If the task did not mean to change it, it is a regression: fix the code, not the golden.
4. Never re-record to make a check pass without having looked at the crop, and never raise a tolerance
   to silence a fixture. `@ViddikScreenshot(tolerancePercent = ...)` exists for one thing, text under a
   blur or other `RenderEffect` ([portability.md](portability.md)), not for a fixture that changed.
5. `missingGolden` is a new fixture: record it with `viddikRecord` (the `VIDDIK_RECORD_MODE` in the message
   is for setups without the plugin). `unreadableGolden` whose message says "Git LFS pointer"
   means the checkout needs `git lfs pull`, not a re-record.

## 5. Finding rendering problems across Android levels

1. Run every level on **one device profile and one renderer** (`viddikAndroidMatrix` does, for the
   managed levels; the levels below 29 need an emulator of the same profile). Columns of different
   density are not compared with each other, and renderers differ by up to ~0.4% on their own.
2. Read `triage.json`. Each suspect has `reasons` with numbers, `disagreesWith`, a `crop` against the
   level closest to the others, and a `rerun` command. The odd-one-out signal needs at least four levels
   with a capture of the fixture.
3. Look at each suspect's crop and decide: defect, or a known platform difference. These are platform
   differences, not defects — do not report them:
   - glyph rasterization and anti-aliasing (every level differs a little);
   - shadows before API 28 (coloured shadows arrive in 28);
   - status bar height, so a tall sheet sits a few dp lower on some levels;
   - below 28 a window hands focus to its first field, so a field's focused border shows there;
   - edge-to-edge is enforced only from 35 (the harness compensates; a residue can remain);
   - renderer differences, when the columns were not all on one renderer.
4. Confirm a defect with its `rerun` command: a finding worth reporting comes back on the same level.
5. Report fixture × level, the reason, and the crop.
6. With baselines (`baseline.json`), a fixture that changed on **some levels only** since the baseline
   is the regression case; one that changed on every level is the component, and wants a new baseline.

## 6. Machine care

- An emulator takes several GB. Check free memory before starting one, and do not start one when the
  machine is short; the API 27 image is known to leak host memory over a long run.
- Never let a connected run reach a phone: set `ANDROID_SERIAL` to the emulator's serial
  (`emulator-NNNN`), always. Without it the run installs on every device adb sees.
- Put a time limit on a matrix run from outside (`timeout`, your runner's limit). Stopping the Gradle
  client does not stop the daemon's build, and a wedged emulator can hold it for hours.
- An emulator left running by an interrupted run takes the next run's tests: `adb devices` shows it,
  `adb -s emulator-NNNN emu kill` stops it. A level stuck `offline` after a snapshot load wants
  `cleanManagedDevices`.

More on each: [running.md](running.md), [android-matrix.md](android-matrix.md),
[configuration.md](configuration.md).
