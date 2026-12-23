package io.github.youndie.viddik.demo

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.sp
import io.github.youndie.viddik.annotations.ViddikScreenshot
import io.github.youndie.viddik.core.viddikTypography

/** Four letters drawn as blocks, made for this fixture: nobody mistakes them for a system face. */
internal const val BLOCKS_FONT = "fonts/blocks.ttf"

/**
 * The one fixture whose font Compose opens by its resource name, through the context class loader of
 * the thread that resolves it. When the file is not found there Compose says nothing and draws the
 * system's face, so a golden is what shows it.
 */
@ViddikScreenshot(name = "Resource font", group = "Demo", width = 160, height = 48)
@Composable
fun ResourceFontPreview() = ResourceFontText(BLOCKS_FONT)

@Composable
internal fun ResourceFontText(resource: String) {
    MaterialTheme(typography = viddikTypography()) {
        Text("ABCD", fontFamily = FontFamily(Font(resource)), fontSize = 32.sp, lineHeight = 40.sp)
    }
}
