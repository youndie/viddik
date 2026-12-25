package io.github.youndie.viddik.core.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.tooling.preview.PreviewWrapper
import androidx.compose.ui.tooling.preview.PreviewWrapperProvider
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog

// Previews as other people's projects have them, for PreviewScannerTest: nothing here knows of viddik.

@Composable
private fun Swatch(color: Color) = Box(Modifier.size(20.dp).background(color))

@Preview
@Composable
private fun DialogPreview() = Dialog(onDismissRequest = {}) { Box(Modifier.fillMaxSize().background(Color.Blue)) }

@Preview
@Composable
private fun PrivatePreview() = Swatch(Color.Red)

@Preview
@Composable
internal fun DefaultsPreview(color: Color = Color.Green) = Swatch(color)

@PreviewLightDark
@Composable
private fun ThemedPreview() = Swatch(if (isSystemInDarkTheme()) Color.Black else Color.Yellow)

@Preview(name = "Small", widthDp = 60, heightDp = 30)
@Preview(widthDp = 90, heightDp = 45)
private annotation class TwoSizes

@TwoSizes
@Composable
private fun SizedPreview() = Swatch(Color.Red)

@Preview(device = "spec:width=411dp,height=891dp,dpi=420")
@Composable
private fun DevicePreview() = Swatch(Color.Red)

@Preview
@Composable
private fun WholeScreenPreview() = Box(Modifier.fillMaxSize().background(Color.Blue))

@Preview(showBackground = true)
@Composable
private fun BackgroundPreview() = Box(Modifier.padding(20.dp)) { Swatch(Color.Red) }

@Preview
@Composable
private fun InspectedPreview() = Swatch(if (LocalInspectionMode.current) Color.Green else Color.Red)

private class Colors : PreviewParameterProvider<Color> {
    override val values = sequenceOf(Color.Red, Color.Green, Color.Blue)
}

@Preview
@Composable
private fun ParameterPreview(
    @PreviewParameter(Colors::class, limit = 2) color: Color,
) = Swatch(color)

private class Names : PreviewParameterProvider<String> {
    override val values = sequenceOf("red", "blue")
}

@Preview
@Composable
private fun NamedPreview(
    @PreviewParameter(Names::class) name: String,
) = Swatch(if (name == "red") Color.Red else Color.Blue)

/** As view states come out of a provider: no `toString()` of its own, and a callback inside. */
private class Plain

private data class State(
    val title: String,
    val plain: Plain = Plain(),
    val onClick: () -> Unit = {},
)

private class States : PreviewParameterProvider<State> {
    override val values = sequenceOf(State("one"))
}

@Preview
@Composable
private fun StatePreview(
    @PreviewParameter(States::class) state: State,
) = Swatch(if (state.title == "one") Color.Red else Color.Blue)

@Preview(name = "День")
@Preview(name = "Ночь")
@Composable
private fun CyrillicPreview() = Swatch(Color.Red)

private class Broken : PreviewParameterProvider<String> {
    override val values: Sequence<String> get() = error("no values today")
}

@Preview
@Composable
private fun BrokenProviderPreview(
    @PreviewParameter(Broken::class) name: String,
) = Swatch(if (name == "") Color.Red else Color.Blue)

private class BlueBehind : PreviewWrapperProvider {
    @Composable
    override fun Wrap(content: @Composable () -> Unit) {
        Box(Modifier.background(Color.Blue).padding(10.dp)) { content() }
    }
}

@Preview
@PreviewWrapper(BlueBehind::class)
@Composable
private fun WrappedPreview() = Swatch(Color.Red)

internal class InAClass {
    private val color = Color.Magenta

    @Preview
    @Composable
    fun MemberPreview() = Swatch(color)
}

@Preview
@Composable
private fun TwicePreview() = Swatch(Color.Red)

@Composable
@Suppress("unused")
private fun NotAPreview() = Swatch(Color.Red)
