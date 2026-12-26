# Writing fixtures

A fixture is a `@Composable` marked `@ViddikScreenshot`, with only default-valued parameters. It
lives in the module's test source set — `src/desktopTest/kotlin` for a `jvm("desktop")` target,
`src/jvmTest/kotlin` for an unnamed `jvm()`, `src/test/kotlin` for a plain `kotlin("jvm")` module — or
in `commonMain` when the showroom has to reach Android and iOS ([showroom.md](showroom.md)).

```kotlin
import io.github.youndie.viddik.annotations.ViddikScreenshot
import io.github.youndie.viddik.core.viddikTypography

@ViddikScreenshot(name = "AppButton - Primary", group = "Buttons")
@Composable
fun AppButtonPrimaryPreview() {
    MaterialTheme(typography = viddikTypography()) {
        Button(onClick = {}) { Text("Continue") }
    }
}
```

`viddikTypography()` is the bundled font; it is what makes the golden the same on every operating
system ([portability.md](portability.md)). It comes with `viddik-testing-core`, which is JVM-only, so
fixtures in `commonMain` bundle a font of their own instead.

A fixture is composed on its own, with nothing of your application around it. A component that reads a
theme or a `CompositionLocal` its window usually provides fails with that library's own message, such as
`LocalSkinColors not provided`; [a wrapper](#what-every-fixture-stands-in-previewwrapper) is where to
provide them.

## Names and groups

Every fixture has a `group` (a section in the showroom) and a `name`; the golden is
`<group>_<name>.png` in the snapshots directory, with anything outside `[A-Za-z0-9_.-]` replaced by
`_`. Keep names ASCII: two names that differ only in non-ASCII characters end up as the same file.
`--component` and the showroom search match on `"$group - $name"`.

KSP generates one `GeneratedViddikRegistry` per module; its `components: List<ViddikComponent>` is
what the tests, the showroom and design parity all read. There is nothing to wire by hand.

## Metadata from `@Preview`

`@ViddikScreenshot` also works as a bare marker, with the details read off an
`androidx.compose.ui.tooling.preview.Preview` on the same function:

```kotlin
@ViddikScreenshot
@Preview(name = "AppButton - Primary", group = "Buttons", widthDp = 320)
@Composable
fun AppButtonPrimaryPreview() {
    MaterialTheme(typography = viddikTypography()) {
        Button(onClick = {}) { Text("Continue") }
    }
}
```

Worth doing because that one annotation is read by three different things: the IDE preview pane,
Android's own screenshot tooling, and viddik. `androidx.compose.ui.tooling.preview.Preview` is the same
annotation on Android and in `commonMain`, so a fixture declares its name and size once and every tool
agrees on them. It comes with `org.jetbrains.compose.ui:ui-tooling-preview`.

`@ViddikScreenshot` stays the opt-in: a `@Preview` alone is not a golden, since many are written purely for
the IDE. To look at one, [the loop](loop.md#plain-previews) draws it as it is. To have goldens of all of them,
[turn that on for the module](#goldens-for-plain-previews).

| `@Preview` field | becomes |
|---|---|
| `name`, `group` | the golden name and showroom group |
| `widthDp`, `heightDp` | the capture size in pixels — viddik renders at density 1 |
| `uiMode = UI_MODE_NIGHT_YES` | this fixture renders dark |

Precedence per field is: an argument on `@ViddikScreenshot`, then the `@Preview` field, then viddik's
default.

`darkVariant`, `tolerancePercent` and `captureAtMillis` are viddik's own — `@Preview` has no
counterpart for any of them, so those are only ever read off `@ViddikScreenshot`.

Note that `uiMode` and `darkVariant` mean different things: `uiMode` says *this* fixture is dark,
`darkVariant = true` asks for a **second**, dark copy beside the light one. Setting both is an error
rather than a silently duplicated dark golden.

### Multipreview

`@Preview` is repeatable, and a multipreview annotation is just an annotation class carrying several
of them — so one marker gives one fixture per preview, `@PreviewLightDark` and hand-rolled ones alike:

```kotlin
@Preview(name = "Small", fontScale = 0.85f, widthDp = 320)
@Preview(name = "Large", fontScale = 1.5f, widthDp = 320)
annotation class AppTypeScale

@ViddikScreenshot(name = "Body text", group = "Type")
@AppTypeScale
@Composable
fun BodyText() { ... }
```

That records `Type - Body text - Small` and `Type - Body text - Large`. With several previews the name
on `@ViddikScreenshot` becomes the stem and each `@Preview` says which one it is; a preview with no
name of its own falls back to its index, so names can't collapse into each other. Multipreviews built
out of multipreviews resolve too.

`darkVariant` is refused alongside several previews — it would silently double all of them. Say which
ones are dark with `@PreviewLightDark` or a night `uiMode` instead.

### `fontScale` and `device`

`fontScale` is honoured: it scales text inside the capture without resizing the canvas, so
`@PreviewFontScale` produces genuinely different goldens rather than seven identical ones.

`device` is read only for its size, and only in the `spec:` form — `spec:width=411dp,height=891dp`
sets the capture size. Everything else a spec can say (`dpi`, `orientation`, `isRound`) is a density or
a device shape a plain canvas has no equivalent for; those are **warned about and dropped**, not
errors, because a fixture carrying `device` for the IDE's sake is still a perfectly good fixture. Named
devices (`id:pixel_5`) are warned about and ignored.

## Goldens for plain `@Preview`s

From 0.10.3 a module can have a golden for every `@Preview` in it, with nothing to annotate:

```kotlin
viddik {
    previewGoldens = true
}
```

`viddikRecord` then records them beside the `@ViddikScreenshot` fixtures, `viddikVerify` checks them, and
`--component` finds them. A module without a single fixture works too, and from 0.10.4 it does not have to
apply KSP. It is off by default; until the first record after turning it on, `viddikVerify` fails for each
preview that has no golden.

Which previews are found, what they are called and what they are drawn in is what
[the loop](loop.md#plain-previews) does, and `viddik list` shows the names. A function that has
`@ViddikScreenshot` as well is a fixture and is recorded once, as that.

Some previews cannot hold a golden: one that shows the current time or random data, or an animation that
never settles. Leave them out by a part of the name, with `*` and `?` as wildcards, as for `--component`:

```kotlin
viddik {
    previewGoldens = true
    previewGoldensExclude = listOf("ClockPreview", "Loading*Dark")
}
```

Or make such a preview a fixture, which has `captureAtMillis` and a tolerance of its own.

A preview drawn in the default font has the host's font in its golden, which another operating system
will not reproduce. Give the previews a bundled one through a wrapper, below, or record and verify on one
system ([portability.md](portability.md)).

## What every fixture stands in: `@PreviewWrapper`

Your application's window gives a component its theme, its `CompositionLocal`s and its background. A
fixture has no window, so a wrapper gives it the same things, once for all fixtures:

```kotlin
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewWrapper
import androidx.compose.ui.tooling.preview.PreviewWrapperProvider

class AppPreviewTheme : PreviewWrapperProvider {
    @Composable
    override fun Wrap(content: @Composable () -> Unit) {
        MaterialTheme(typography = viddikTypography()) {
            CompositionLocalProvider(LocalAppStrings provides PreviewStrings) { // whatever yours needs
                Surface { content() }
            }
        }
    }
}

@ViddikScreenshot
@PreviewWrapper(AppPreviewTheme::class)
@Preview(name = "Primary", group = "Buttons")
@Composable
fun PrimaryButton() { ... }   // no theme call of its own
```

A theme can't be forced onto a composable from outside the composition, so without this every
fixture has to remember to call the theme that gives it the bundled font — and one that forgets
records a golden drawn in the host's system font, which is not portable. `@PreviewWrapper` puts the
theme in one place, and because it can sit on an annotation class, a project's own `@AppPreviews`
can carry the theme and the light/dark pair together.

## Dark variants

`darkVariant = true` generates a *second* registry entry automatically (`"... Dark"`), wrapped in
`CompositionLocalProvider(LocalViddikDarkTheme provides true)` — your fixture reads
`LocalViddikDarkTheme.current` itself to pick a color scheme, since there's no real "system dark mode"
on a JVM test harness:

```kotlin
@ViddikScreenshot(name = "Card", group = "Widgets", darkVariant = true)
@Composable
fun CardPreview() {
    val dark = LocalViddikDarkTheme.current
    MaterialTheme(
        colorScheme = if (dark) darkColorScheme() else lightColorScheme(),
        typography = viddikTypography(),
    ) {
        Card { Text("Hello") }
    }
}
```

## Size

Width defaults to 400px; height defaults to **auto** — the engine renders into a tall canvas, measures
the actual composed content height, and crops to it:

```kotlin
@ViddikScreenshot(name = "Chip", group = "Widgets") // height auto-fits (width 400px by default)
```

Pass `height` explicitly only for content that has no natural height of its own — `fillMaxSize()`/
`weight()` layouts, or anything that opens a `Dialog`/`Popup` (auto-height isn't reliable for dialog
content):

```kotlin
@ViddikScreenshot(name = "FullScreenBanner", group = "Screens", height = 800)
```

## Content that never settles: `captureAtMillis`

A capture normally waits until Compose is idle: every animation finished, nothing waiting for a frame.
Some content never gets there — a busy button whose spinner turns on a `withFrameMillis` loop for as
long as it is busy, a ticking clock, a progress bar drawn from the frame time. Waiting for it never
ends, and the fixture fails after the shared scene's 120 s, or hangs in a scene of its own.

Such a fixture names a moment of the test clock instead:

```kotlin
@ViddikScreenshot(name = "Save button - busy", group = "Buttons", captureAtMillis = 500)
@Composable
fun SaveButtonBusy() {
    AppTheme { SaveButton(busy = true, onClick = {}) }
}
```

The clock is stopped, the content is set, and the clock is advanced by exactly that much — in whole
16 ms frames, so 500 is the frame at 512 — before the picture is taken. The clock is virtual, so the
picture is the same on every run and every machine. Every animation in the fixture is at that moment:

- finite ones too, so pick a moment after the ones that should be over (an enter fade, a wipe);
- infinite transitions (`rememberInfiniteTransition`, an indeterminate progress indicator) run as
  well, where a capture that waits for idle stops them;
- the content's own clock starts where a fresh scene's does. A fixture with `captureAtMillis` always
  gets a scene of its own, even with `sceneReuse` on, so an animation that reads the frame time
  itself rather than the time since it started is drawn the same whatever was captured before it.
  That costs one scene start per such fixture.

Leave it unset everywhere else: a fixture that waits for idle shows each animation finished, which is
what most states want, and a fixture that unexpectedly never settles is a bug the timeout should
report rather than a picture to record. `captureComposable(captureAtMillis = …)` is the same for a
hand-written test. The Android matrix ([android-matrix.md](android-matrix.md)) captures such a fixture
the same way, at the same moment, on every level.

## Parameterized fixtures (`@PreviewParameter`)

Exactly one parameter annotated `@PreviewParameter` is allowed as the sole exception to "only default
parameters" — the same convention as Compose tooling's own `@Preview`:

```kotlin
@ViddikScreenshot(name = "Checkbox", group = "Widgets", darkVariant = true)
@Composable
fun CheckboxPreview(
    @PreviewParameter(CheckboxStateProvider::class) state: CheckboxPreviewState,
) {
    MaterialTheme {
        Checkbox(checked = state.checked, onCheckedChange = {}, enabled = state.enabled)
    }
}
```

One annotation gives one entry per provider value, each with its own golden, named
`<name> - <label> #<index>`. The label is the value's `previewLabel` when its type implements
`ViddikPreviewLabel`, its `toString()` otherwise, cut to 60 characters either way; the index is always
appended, so two values with the same label cannot overwrite each other's golden.

```kotlin
data class CheckboxPreviewState(
    val checked: Boolean,
    val enabled: Boolean,
) : ViddikPreviewLabel {
    override val previewLabel get() = if (enabled) "Enabled" else "Disabled"
}
```
