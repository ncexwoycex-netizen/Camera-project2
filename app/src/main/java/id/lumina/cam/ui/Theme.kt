package id.lumina.cam.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Violet = Color(0xFFA99BFF)
val Bg = Color(0xFF07060B)

@Composable
fun LuminaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Violet,
            background = Bg,
            surface = Color(0xFF1C1A2B),
        ),
        content = content,
    )
}
