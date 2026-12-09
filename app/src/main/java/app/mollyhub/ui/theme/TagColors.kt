package app.mollyhub.ui.theme

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.Color

/** User-picked tag colours (分類與標籤, board 41b). Each swatch has a dark and a light pair (chip fill, text). */
object TagColors {
    data class Swatch(val name: String, val darkBg: Long, val darkFg: Long, val lightBg: Long, val lightFg: Long) {
        val bg get() = Color(if (Molly.light) lightBg else darkBg)
        val fg get() = Color(if (Molly.light) lightFg else darkFg)
    }

    val swatches = listOf(
        Swatch("琥珀", 0xFF4A3A12, 0xFFFFD58A, 0xFFFFEBC7, 0xFF8A5A00),
        Swatch("橙", 0xFF4A2A14, 0xFFFFB68A, 0xFFFFE4D6, 0xFFA04A12),
        Swatch("紅", 0xFF4A1C1C, 0xFFFF9C94, 0xFFFFE0DC, 0xFFB3261E),
        Swatch("粉", 0xFF4A1A33, 0xFFFFB0D0, 0xFFFFE0EE, 0xFFB0306A),
        Swatch("紫", 0xFF33244A, 0xFFD3BBFF, 0xFFECE5FF, 0xFF5B3FB0),
        Swatch("藍", 0xFF1C2E4A, 0xFFAFC8FF, 0xFFE3EAFB, 0xFF2F4FA0),
        Swatch("青", 0xFF123A3A, 0xFF8FE0D8, 0xFFDDF0F4, 0xFF1E6B7A),
        Swatch("綠", 0xFF1A3A26, 0xFF9BE3B4, 0xFFDDF3E5, 0xFF1E6B40),
        Swatch("橄欖", 0xFF33381A, 0xFFD4E08A, 0xFFEFEACD, 0xFF6B5A12),
        Swatch("灰", 0xFF2A2730, 0xFFCAC4D0, 0xFFEFE9EC, 0xFF6B5F67),
    )
    private val byName = swatches.associateBy { it.name }

    /** Tag name → swatch name, chosen by the user. Keys: plain names; food types and health are prefixed "食:" / "健:". */
    private val picked = mutableStateMapOf<String, String>()

    fun load(c: Context) {
        val p = c.getSharedPreferences("tag_colors", Context.MODE_PRIVATE)
        picked.clear()
        p.all.forEach { (k, v) -> if (v is String) picked[k] = v }
    }

    fun set(c: Context, key: String, swatch: String) {
        picked[key] = swatch
        c.getSharedPreferences("tag_colors", Context.MODE_PRIVATE).edit().putString(key, swatch).apply()
    }

    fun of(key: String): Swatch? = picked[key]?.let(byName::get)

    /** Light-mode middle tone between a tint and its ink: for bars, dots and other marks next to pale chips. */
    fun mid(bg: Color, fg: Color): Color = androidx.compose.ui.graphics.lerp(fg, bg, 0.42f)
}
