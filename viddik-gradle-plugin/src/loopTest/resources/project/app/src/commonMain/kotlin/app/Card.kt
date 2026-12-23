package app

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import lib.Sibling
import loop_test.app.generated.resources.Res
import loop_test.app.generated.resources.greeting
import org.jetbrains.compose.resources.stringResource

@Composable
fun Card() =
    Column {
        Text("body zero")
        Text(CONSTANT)
        Text(static)
        inlined { Text(it) }
        Text(signature(0))
        Text(moving)
        Text(stringResource(Res.string.greeting))
        Sibling()
    }
