// NO `package` LINE, AND THAT IS WHAT THIS FILE IS FOR (#98). The generated registry lives in a package
// of its own and calls fixtures by qualified name, which for these is a bare name it can only see through
// an import. The provider and the wrapper are named by the registry too, so there is one of each.

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.tooling.preview.PreviewWrapper
import androidx.compose.ui.tooling.preview.PreviewWrapperProvider
import androidx.compose.ui.unit.dp
import io.github.youndie.viddik.annotations.ViddikScreenshot

class DefaultPackageColors : PreviewParameterProvider<String> {
    override val values: Sequence<String> = sequenceOf("Red")
}

class DefaultPackageFrame : PreviewWrapperProvider {
    @Composable
    override fun Wrap(content: @Composable () -> Unit) {
        Box(Modifier.background(Color.Black).padding(4.dp)) { content() }
    }
}

@ViddikScreenshot(name = "Default package", group = "Demo", width = 40, height = 20)
@PreviewWrapper(DefaultPackageFrame::class)
@Composable
fun DefaultPackageFixture(
    @PreviewParameter(DefaultPackageColors::class) color: String,
) {
    Box(Modifier.fillMaxSize().background(if (color == "Red") Color.Red else Color.Blue))
}
