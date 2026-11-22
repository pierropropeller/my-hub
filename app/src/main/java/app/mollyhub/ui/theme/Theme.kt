package app.mollyhub.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object Molly {
    val Bg = Color(0xFF0D0B0E)
    val Surface = Color(0xFF17131A)
    val SurfaceHigh = Color(0xFF221B26)
    val Pink = Color(0xFFF27BB0)
    val PinkContainer = Color(0xFF5E1F3F)
    val OnPinkContainer = Color(0xFFFFD3E6)
    val Text = Color(0xFFEDE6EC)
    val TextDim = Color(0xFFA89BA6)
    val Outline = Color(0xFF3A3040)
    val Warn = Color(0xFFFFB86B)
    val Ok = Color(0xFF7FD6A4)
}

private val scheme = darkColorScheme(
    primary = Molly.Pink,
    onPrimary = Color(0xFF3B0A24),
    primaryContainer = Molly.PinkContainer,
    onPrimaryContainer = Molly.OnPinkContainer,
    secondary = Molly.Pink,
    secondaryContainer = Molly.PinkContainer,
    onSecondaryContainer = Molly.OnPinkContainer,
    background = Molly.Bg,
    onBackground = Molly.Text,
    surface = Molly.Bg,
    onSurface = Molly.Text,
    surfaceVariant = Molly.SurfaceHigh,
    onSurfaceVariant = Molly.TextDim,
    surfaceContainerLowest = Molly.Bg,
    surfaceContainerLow = Molly.Surface,
    surfaceContainer = Molly.Surface,
    surfaceContainerHigh = Molly.SurfaceHigh,
    surfaceContainerHighest = Molly.SurfaceHigh,
    outline = Molly.Outline,
    outlineVariant = Molly.Outline,
)

@Composable
fun MollyHubTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}
