package io.github.youndie.viddik.core.preview.other

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp

/** The name of another in a file of the same name, in another package. */
@Preview
@Composable
private fun TwicePreview() = Box(Modifier.size(20.dp).background(Color.Blue))
