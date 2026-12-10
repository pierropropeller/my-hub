package app.mollyhub.ui.nav

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mollyhub.AppContainer
import app.mollyhub.ui.common.GlobalDay
import app.mollyhub.ui.theme.Molly
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.ZoneId

/**
 * Every section of the app (boards 51g–51j). Any 5 can sit in the navbar; all of them are always in the
 * title ▾ menu. 設定 is not a section, but it can take a navbar slot and is always at the bottom of the menu.
 * Colours: light tint (icon tile background) and ink, as drawn on the boards.
 */
enum class Source(val key: String, val label: String, val icon: ImageVector, val route: String, val tint: Long, val ink: Long) {
    NOTIF("notif", "通知", Icons.Outlined.Notifications, "notif", 0xFFFFD9E8, 0xFFC93D78),
    TIMELINE("timeline", "時間線", Icons.Outlined.Timeline, "timeline", 0xFFDDF3E5, 0xFF2F7A5A),
    SHOTS("shots", "截圖", Icons.Outlined.PhotoLibrary, "shots", 0xFFE3EAFB, 0xFF2F4FA0),
    LEDGER("ledger", "流水賬", Icons.AutoMirrored.Outlined.ReceiptLong, "ledger", 0xFFFFEBC7, 0xFF8A5A00),
    CLAUDE("claude", "Claude", Icons.Outlined.AutoAwesome, "claude", 0xFFFBE3D7, 0xFFB5562F),
    SETTINGS("settings", "設定", Icons.Outlined.Settings, "settings", 0xFFEFE9EC, 0xFF5E5560);

    val isSection get() = this != SETTINGS

    companion object {
        fun of(key: String) = entries.firstOrNull { it.key == key }
        val sections get() = entries.filter { it.isSection }
    }
}

/** Which sections sit in the navbar, in order (設定 › 底部按鈕). At most 5, at least 1. */
object NavSlots {
    const val MAX = 5
    /** Board default is 通知/歌單/時間線/流水賬/設定; 歌單 isn't built yet, so 截圖 keeps its place for now. */
    val DEFAULT = listOf(Source.NOTIF, Source.SHOTS, Source.TIMELINE, Source.LEDGER, Source.SETTINGS)
    private val state = MutableStateFlow(DEFAULT)
    val slots: StateFlow<List<Source>> get() = state
    private var loaded = false

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val raw = context.getSharedPreferences("nav", Context.MODE_PRIVATE).getString("slots", null) ?: return
        val list = raw.split(',').mapNotNull { Source.of(it) }.distinct().take(MAX)
        if (list.isNotEmpty()) state.value = list
    }

    fun set(context: Context, list: List<Source>) {
        val clean = list.distinct().take(MAX).ifEmpty { return }
        state.value = clean
        context.getSharedPreferences("nav", Context.MODE_PRIVATE).edit().putString("slots", clean.joinToString(",") { it.key }).apply()
    }
}

/** The title ▾ menu. One per screen tree; titles report into it, the overlay in Root draws it. */
class SourceMenu(val onPick: (Source) -> Unit) {
    var open by mutableStateOf(false)
    var current by mutableStateOf(Source.NOTIF)
    /** Index into [items] under the finger while dragging down from the title. */
    var hover by mutableStateOf<Int?>(null)
    val rects = mutableStateMapOf<Int, Rect>()
    val items: List<Source> get() = Source.sections + Source.SETTINGS

    fun hit(p: Offset): Int? = rects.entries.firstOrNull { it.value.contains(p) }?.key
    fun close() { open = false; hover = null }
    fun pick(s: Source) { close(); if (s != current) onPick(s) }
}

val LocalSourceMenu = staticCompositionLocalOf<SourceMenu?> { null }

/**
 * A section's title with a small ▾. Tap → the menu opens and stays; press and drag down → the menu opens,
 * the row under the finger lights up, and letting go switches to it.
 */
@Composable
fun SourceTitle(current: Source, modifier: Modifier = Modifier) {
    val menu = LocalSourceMenu.current
    var coords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    Row(modifier
        .onGloballyPositioned { coords = it }
        .pointerInput(menu, current) {
            if (menu == null) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown()
                menu.current = current
                var dragged = false
                while (true) {
                    val ev = awaitPointerEvent()
                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                    if (!ch.pressed) {
                        if (dragged) {
                            val h = menu.hover
                            if (h != null) menu.pick(menu.items[h]) else menu.hover = null
                        } else menu.open = !menu.open
                        break
                    }
                    if (!dragged && (ch.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                        dragged = true
                        menu.open = true
                    }
                    if (dragged) {
                        ch.consume()
                        val c = coords
                        menu.hover = if (c != null && c.isAttached) menu.hit(c.localToWindow(ch.position)) else null
                    }
                }
            }
        },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(current.label, fontWeight = FontWeight.Bold, fontSize = 22.sp)
        Icon(Icons.Outlined.KeyboardArrowDown, "切換分區", tint = Molly.Muted, modifier = Modifier.size(20.dp))
    }
}

/** What each section has on [day], for the menu's right column ("32 條", "8.2k 步"…). */
@Composable
private fun dayCounts(c: AppContainer, day: LocalDate): Map<Source, String> {
    val v by produceState(emptyMap<Source, String>(), day) {
        val zone = ZoneId.systemDefault()
        val from = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val to = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val off = zone.rules.getOffset(day.atStartOfDay()).totalSeconds * 1000L
        val out = mutableMapOf<Source, String>()
        runCatching { c.notifications.observeDayCounts(from, to, off).first().sumOf { it.count } }.getOrNull()?.let { out[Source.NOTIF] = "$it 條" }
        runCatching { c.screenshots.dao.observeDayCounts(from, to, off).first().sumOf { it.count } }.getOrNull()?.let { out[Source.SHOTS] = "$it 張" }
        runCatching { c.ledger.observeRange(from, to).first().size }.getOrNull()?.let { out[Source.LEDGER] = "$it 筆" }
        value = out.toMap()
        runCatching { c.location.stepsByDay(listOf(day))[day] }.getOrNull()?.let { s ->
            out[Source.TIMELINE] = if (s >= 10_000) "%.1fk 步".format(s / 1000.0) else "$s 步"
        }
        (ClaudeDayIndex.createdCount(day) ?: runCatching { c.claudeDays.cached(day)?.chats?.size }.getOrNull())?.let { out[Source.CLAUDE] = "$it 個" }
        value = out.toMap()
    }
    return v
}

/** The menu itself, drawn over everything (board 51h). */
@Composable
fun SourceMenuOverlay(c: AppContainer, menu: SourceMenu, inNavbar: List<Source>) {
    if (!menu.open) return
    androidx.activity.compose.BackHandler { menu.close() }
    val day by GlobalDay.date.collectAsState()
    val counts = dayCounts(c, day)
    Box(Modifier.fillMaxSize().background(Molly.Bg.copy(alpha = 0.75f))
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { menu.close() }) {
        Column(Modifier.statusBarsPadding().padding(start = 12.dp, end = 12.dp, top = 58.dp).fillMaxWidth()
            .shadow(16.dp, RoundedCornerShape(24.dp)).clip(RoundedCornerShape(24.dp)).background(Molly.Surface)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
            .padding(horizontal = 6.dp, vertical = 10.dp)) {
            Text("${day.monthValue}/${day.dayOfMonth} · 按住標題往下拉，放手切換（也可以點一下再揀）", fontSize = 11.sp, color = Molly.Muted,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 6.dp))
            menu.items.forEachIndexed { i, s ->
                if (s == Source.SETTINGS) {
                    HorizontalDivider(color = Molly.Line, modifier = Modifier.padding(top = 4.dp))
                    Row(Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(16.dp))
                        .background(if (menu.hover == i) Molly.SurfaceHigh else Color.Transparent)
                        .onGloballyPositioned { menu.rects[i] = it.boundsInWindow() }
                        .clickable { menu.pick(s) }.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(s.icon, null, tint = Molly.TextDim, modifier = Modifier.size(18.dp))
                        Text("設定", fontSize = 14.sp, color = Molly.TextDim)
                    }
                    return@forEachIndexed
                }
                val hot = menu.hover == i
                val cur = s == menu.current
                val (tint, ink) = sourceColors(s)
                Row(Modifier.fillMaxWidth().height(if (hot) 56.dp else 46.dp).clip(RoundedCornerShape(16.dp))
                    .background(if (hot) tint else Color.Transparent)
                    .onGloballyPositioned { menu.rects[i] = it.boundsInWindow() }
                    .clickable { menu.pick(s) }.padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(tint), contentAlignment = Alignment.Center) {
                        Icon(s.icon, null, tint = ink, modifier = Modifier.size(18.dp))
                    }
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(s.label, fontSize = if (hot) 17.sp else 15.sp, fontWeight = if (hot || cur) FontWeight.ExtraBold else FontWeight.Medium,
                            color = if (hot) ink else Molly.Text)
                        if (s !in inNavbar) Text("不在 navbar", fontSize = 10.sp, color = Molly.Muted)
                    }
                    Text(counts[s] ?: "", fontSize = 12.sp, color = Molly.Muted)
                }
            }
        }
    }
}

/** Light: the board's pale tile + ink. Dark: a dim tile with the light tint as ink. */
@Composable
fun sourceColors(s: Source): Pair<Color, Color> =
    if (Molly.light) Color(s.tint) to Color(s.ink) else Color(s.ink).copy(alpha = 0.28f) to Color(s.tint)

