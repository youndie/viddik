package app

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import io.github.youndie.viddik.annotations.ViddikScreenshot

@ViddikScreenshot(name = "Card", group = "Loop", width = 300, height = 300)
@Composable
fun CardFixture() = Card()

@ViddikScreenshot(name = "Other", group = "Loop", width = 120, height = 40)
@Composable
fun OtherFixture() = Text("other")
