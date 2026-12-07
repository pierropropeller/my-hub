package app.mollyhub.ui.ledger

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mollyhub.ledger.LedgerEntryEntity
import app.mollyhub.ledger.LedgerParse
import app.mollyhub.ui.theme.Molly
import java.time.Instant
import java.time.ZoneId

internal object LedgerColors {
    val Green get() = Molly.Green
    val Muted get() = Molly.Muted
    val Yellow get() = Molly.Yellow
    val Line get() = Molly.Line
    val Chip get() = Molly.ChipLine
    val ChipBorder get() = Molly.ChipBorder
    private val avatars = listOf(0xFFFF8A80, 0xFF6DD58C, 0xFFB6CCFF, 0xFFF2C94C, 0xFFCDB8FF, 0xFF7FC8FF, 0xFFFF9A5C, 0xFFFFB0D0)
    private val cats = listOf(
        0xFF1F3A2A to 0xFF9FE3B4, 0xFF3D2A12 to 0xFFF7D08A, 0xFF232B3D to 0xFFB6CCFF, 0xFF2A2140 to 0xFFCDB8FF,
        0xFF3A1E2C to 0xFFFFB0D0, 0xFF1E3238 to 0xFF9FDCEB, 0xFF3A2418 to 0xFFFFC39A,
    )

    /** Light theme chips (board 44b): named ones first, the rest by hash. */
    private val lightNamed = mapOf(
        "餐飲" to (0xFFFFEBC7 to 0xFF8A5A00), "外賣" to (0xFFFFE4D6 to 0xFF8A3A00), "交通" to (0xFFECE5FF to 0xFF5B3FB0),
        "訂閱" to (0xFFE3EAFB to 0xFF2F4FA0), "轉帳收入" to (0xFFDDF3E5 to 0xFF1E6B40), "收入" to (0xFFDDF3E5 to 0xFF1E6B40),
        "內部轉帳" to (0xFFEFE9EC to 0xFF6B5F67), "購物" to (0xFFFFE6D6 to 0xFFA04A12), "買菜" to (0xFFE1F2D6 to 0xFF3B6B12),
    )
    private val lightCats = listOf(
        0xFFDDF3E5 to 0xFF1E6B40, 0xFFFFEBC7 to 0xFF8A5A00, 0xFFE3EAFB to 0xFF2F4FA0, 0xFFECE5FF to 0xFF5B3FB0,
        0xFFFFE0EE to 0xFFB0306A, 0xFFDDF0F4 to 0xFF1E6B7A, 0xFFFFE6D6 to 0xFFA04A12,
    )

    fun avatar(key: String) = Color(avatars[Math.floorMod(key.hashCode(), avatars.size)])
    fun category(name: String): Pair<Color, Color> = app.mollyhub.ui.theme.TagColors.of(name)?.let { it.bg to it.fg } ?:
        if (Molly.light) (lightNamed[name] ?: lightCats[Math.floorMod(name.hashCode(), lightCats.size)]).let { Color(it.first) to Color(it.second) }
        else cats[Math.floorMod(name.hashCode(), cats.size)].let { Color(it.first) to Color(it.second) }

    /** Food 類型 chips (board 45c). Dark theme: the light text colour as a soft fill, light fill as text. */
    private val foodTypes = mapOf(
        "肉食" to (0xFFFFE4D6 to 0xFF8A3A00), "膳食纖維" to (0xFFE1F2D6 to 0xFF3B6B12), "點心" to (0xFFFFEBC7 to 0xFF8A5A00),
        "甜品" to (0xFFF1E2FA to 0xFF7A2FA0), "糖水" to (0xFFF1E2FA to 0xFF7A2FA0), "蛋白質" to (0xFFFFE0E6 to 0xFFA0304A),
        "健康碳水" to (0xFFEFEACD to 0xFF6B5A12), "主食" to (0xFFF3E6D8 to 0xFF7A4A1E), "0卡小透明" to (0xFFE3F3F6 to 0xFF1E6B7A),
        "飲料" to (0xFFE3EAFB to 0xFF2F4FA0), "醬料" to (0xFFEFE9EC to 0xFF6B5F67),
    )
    fun foodType(name: String): Pair<Color, Color> {
        app.mollyhub.ui.theme.TagColors.of("食:$name")?.let { return it.bg to it.fg }
        val (bg, fg) = foodTypes[name] ?: lightCats[Math.floorMod(name.hashCode(), lightCats.size)]
        return if (Molly.light) Color(bg) to Color(fg) else Color(fg).copy(alpha = 0.45f) to Color(bg)
    }
    val Healthy get() = app.mollyhub.ui.theme.TagColors.of("健:健康")?.fg ?: Molly.Green
    val Junk get() = app.mollyhub.ui.theme.TagColors.of("健:垃圾")?.fg ?: Molly.Red
}

internal fun money(v: Double, currency: String = "HKD") = LedgerParse.symbol(currency) + "%,.2f".format(v)

/** −HK$100.00 / +HK$350.00 / HK$1,200.00 (internal). */
internal fun signedMoney(e: LedgerEntryEntity): String {
    val sign = when { e.internal -> ""; e.direction == LedgerEntryEntity.IN -> "+"; else -> "−" }
    return sign + if (e.currency == "JPY") "JPY" + "%,.0f".format(e.amount) else money(e.amount, e.currency)
}

internal fun hkdShort(v: Double): String {
    val sign = if (v < 0) "−" else if (v > 0) "+" else ""
    return sign + "HK$" + "%,.0f".format(kotlin.math.abs(v))
}

internal fun sourceLabel(e: LedgerEntryEntity) = when (e.source) {
    LedgerEntryEntity.SRC_NOTIF -> "通知"
    LedgerEntryEntity.SRC_SHOT -> "截圖"
    LedgerEntryEntity.SRC_MCP -> "管家"
    else -> "手動"
}

internal fun timeOf(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())

@Composable
internal fun LetterAvatar(text: String, key: String, size: Dp = 36.dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(size / 2)).background(LedgerColors.avatar(key)), contentAlignment = Alignment.Center) {
        Text(text.take(1).uppercase(), color = Color(0xFF1F1A1D), fontWeight = FontWeight.ExtraBold, fontSize = (size.value * 0.4f).sp)
    }
}

@Composable
internal fun CategoryChip(name: String) {
    val (bg, fg) = LedgerColors.category(name)
    Text(name, color = fg, fontWeight = FontWeight.SemiBold, fontSize = 11.sp,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(bg).padding(horizontal = 6.dp, vertical = 1.dp))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> PickChips(options: List<Pair<T, String>>, selected: T?, modifier: Modifier = Modifier, onPick: (T) -> Unit) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { (v, n) ->
            val on = v == selected
            Row(Modifier.clip(RoundedCornerShape(16.dp)).background(if (on) Molly.PinkContainer else Color.Transparent)
                .border(1.dp, if (on) Color.Transparent else LedgerColors.Chip, RoundedCornerShape(16.dp))
                .clickable { onPick(v) }.padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(n, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall, color = if (on) Molly.OnPinkContainer else Molly.TextDim)
            }
        }
    }
}

@Composable
internal fun Tabs(options: List<Pair<String, String>>, selected: String, onPick: (String) -> Unit) {
    Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { (id, name) ->
            val on = id == selected
            Text(name, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall, color = if (on) Molly.OnPinkContainer else Molly.TextDim,
                modifier = Modifier.clip(RoundedCornerShape(16.dp)).background(if (on) Molly.PinkContainer else Color.Transparent)
                    .border(1.dp, if (on) Color.Transparent else LedgerColors.Chip, RoundedCornerShape(16.dp))
                    .clickable { onPick(id) }.padding(horizontal = 14.dp, vertical = 8.dp))
        }
    }
}
