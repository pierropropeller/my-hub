package app.mollyhub.ui.theme

import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/** Picks the dark or light value of a colour for the current theme. Safe outside composition (reads snapshot state). */
fun dl(dark: Long, light: Long): Color = Color(if (Molly.light) light else dark)

/**
 * App palette. Every value follows the current theme (設定 › 外觀); reading one inside a composable
 * recomposes it when the theme changes.
 */
object Molly {
    var light by mutableStateOf(false)
    var mapFollowsTheme by mutableStateOf(true)

    val Bg get() = dl(0xFF0D0B0E, 0xFFFFF8FA)
    val Surface get() = dl(0xFF17131A, 0xFFFFFFFF)
    val SurfaceHigh get() = dl(0xFF221B26, 0xFFF6EDF1)
    val Pink get() = dl(0xFFF27BB0, 0xFFC93D78)
    val OnPink get() = dl(0xFF2A0A1A, 0xFFFFFFFF)
    val PinkContainer get() = dl(0xFF5E1F3F, 0xFFFFD9E8)
    val OnPinkContainer get() = dl(0xFFFFD3E6, 0xFF4A0F2C)
    val Text get() = dl(0xFFEDE6EC, 0xFF1F1A1D)
    val TextDim get() = dl(0xFFA89BA6, 0xFF5E5560)
    val TextSoft get() = dl(0xFFCAC4D0, 0xFF3A3238)
    val Muted get() = dl(0xFF938F99, 0xFF7A6F77)
    val Faint get() = dl(0xFF605B66, 0xFFB3A8AF)
    val Outline get() = dl(0xFF3A3040, 0xFFE3D5DC)
    val Line get() = dl(0xFF2A2730, 0xFFEADFE4)
    val ChipLine get() = dl(0xFF4A4550, 0xFFE3D5DC)
    val ChipBorder get() = dl(0xFF6E5263, 0xFFD9B8C8)
    val Card get() = dl(0xFF1C1A1F, 0xFFF6EDF1)
    val PinkTint get() = dl(0xFF2A1621, 0xFFFFF0F5)
    val PinkText get() = dl(0xFFFFB0D0, 0xFFB0306A)
    val Warn get() = dl(0xFFFFB86B, 0xFF8A5A00)
    val WarnText get() = dl(0xFFF7D08A, 0xFF8A5A00)
    val WarnBg get() = dl(0xFF2E2410, 0xFFFFF1D6)
    val Yellow get() = dl(0xFFF2C94C, 0xFFD99A00)
    val Ok get() = dl(0xFF7FD6A4, 0xFF1E7B4A)
    val OkText get() = dl(0xFF9FE3B4, 0xFF1E7B4A)
    val OkBg get() = dl(0xFF13251A, 0xFFDDF3E5)
    val OkOnBg get() = dl(0xFFCFF5D9, 0xFF1E6B40)
    val Error get() = dl(0xFFFFB4AB, 0xFFB3261E)
    val Green get() = dl(0xFF6DD58C, 0xFF1E7B4A)
    val Red get() = dl(0xFFFF8A80, 0xFFD9534F)
    /** Translucent pill drawn over a map or banner. */
    val Glass get() = dl(0xC70D0B0E, 0xE6FFFFFF)
    val MapBg get() = dl(0xFF17141A, 0xFFF2EEF0)
    val Placeholder get() = dl(0xFF16201A, 0xFFEFE9EC)
    val BannerTop get() = dl(0xFF3B1027, 0xFFFFE1EE)
    val BannerBottom get() = dl(0xFF1A1218, 0xFFFFF8FA)
    val ChartLine get() = dl(0xFF7FB0FF, 0xFF2F6FD6)
    val ChartGrid get() = dl(0xFF3A2A33, 0xFFF1D3E0)
}

/** 設定 › 外觀. Kept in plain SharedPreferences so the first frame already has the right theme. */
object Appearance {
    const val SYSTEM = "system"
    const val LIGHT = "light"
    const val DARK = "dark"
    var mode by mutableStateOf(SYSTEM)
        private set

    private fun prefs(c: Context) = c.getSharedPreferences("appearance", Context.MODE_PRIVATE)

    fun load(c: Context) {
        val p = prefs(c)
        mode = p.getString("mode", SYSTEM) ?: SYSTEM
        Molly.mapFollowsTheme = p.getBoolean("map_follows", true)
        val sysDark = (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        Molly.light = isLight(sysDark)
        TagColors.load(c)
    }

    fun isLight(systemDark: Boolean) = when (mode) { LIGHT -> true; DARK -> false; else -> !systemDark }

    fun setMode(c: Context, m: String) { mode = m; prefs(c).edit().putString("mode", m).apply() }
    fun setMapFollows(c: Context, on: Boolean) { Molly.mapFollowsTheme = on; prefs(c).edit().putBoolean("map_follows", on).apply() }
}

private fun scheme(light: Boolean) = if (light) lightColorScheme(
    primary = Molly.Pink, onPrimary = Molly.OnPink, primaryContainer = Molly.PinkContainer, onPrimaryContainer = Molly.OnPinkContainer,
    secondary = Molly.Pink, onSecondary = Molly.OnPink, secondaryContainer = Molly.PinkContainer, onSecondaryContainer = Molly.OnPinkContainer,
    background = Molly.Bg, onBackground = Molly.Text, surface = Molly.Bg, onSurface = Molly.Text,
    surfaceVariant = Molly.SurfaceHigh, onSurfaceVariant = Molly.TextDim,
    surfaceContainerLowest = Molly.Surface, surfaceContainerLow = Molly.Surface, surfaceContainer = Molly.Surface,
    surfaceContainerHigh = Molly.Surface, surfaceContainerHighest = Molly.SurfaceHigh,
    outline = Molly.Outline, outlineVariant = Molly.Line, error = Molly.Error,
) else darkColorScheme(
    primary = Molly.Pink, onPrimary = Color(0xFF3B0A24), primaryContainer = Molly.PinkContainer, onPrimaryContainer = Molly.OnPinkContainer,
    secondary = Molly.Pink, secondaryContainer = Molly.PinkContainer, onSecondaryContainer = Molly.OnPinkContainer,
    background = Molly.Bg, onBackground = Molly.Text, surface = Molly.Bg, onSurface = Molly.Text,
    surfaceVariant = Molly.SurfaceHigh, onSurfaceVariant = Molly.TextDim,
    surfaceContainerLowest = Molly.Bg, surfaceContainerLow = Molly.Surface, surfaceContainer = Molly.Surface,
    surfaceContainerHigh = Molly.SurfaceHigh, surfaceContainerHighest = Molly.SurfaceHigh,
    outline = Molly.Outline, outlineVariant = Molly.Outline,
)

@Composable
fun MollyHubTheme(content: @Composable () -> Unit) {
    val light = Appearance.isLight(isSystemInDarkTheme())
    if (Molly.light != light) Molly.light = light
    MaterialTheme(colorScheme = scheme(light), content = content)
}
