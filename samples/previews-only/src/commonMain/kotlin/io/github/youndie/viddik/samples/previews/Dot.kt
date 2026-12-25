package io.github.youndie.viddik.samples.previews

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import kotlin.random.Random

@Composable
fun Dot(color: Color) = Box(Modifier.size(24.dp).background(color, CircleShape))

@PreviewLightDark
@Composable
private fun DotPreview() = Dot(Color.Red)

/** Another picture every time, which is what `previewGoldensExclude` is for. */
@Preview
@Composable
private fun NowPreview() = Dot(Color(Random.nextInt()))
