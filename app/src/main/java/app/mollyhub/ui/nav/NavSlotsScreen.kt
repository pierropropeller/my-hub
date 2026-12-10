package app.mollyhub.ui.nav

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.mollyhub.ui.common.SubPage
import app.mollyhub.ui.theme.Molly
import kotlin.math.roundToInt

private enum class Zone { NAV, OTHERS }

/**
 * 設定 › 底部按鈕 (boards 51k–51m). The top row IS the navbar: long-press a tile and drag it
 * left/right to reorder, down into 「其他分區」 to remove. Drag one up from 其他分區 to add it;
 * when the navbar is full, dropping on a tile swaps the two. Saves on release.
 *
 * One pointerInput covers both rows (keyed on Unit), so reordering mid-drag never restarts the
 * gesture — the old ⋮⋮ list keyed each handle on its row and cancelled after the first move.
 */
@Composable
fun NavSlotsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val slots by NavSlots.slots.collectAsState()
    val nav by rememberUpdatedState(slots)
    val others = Source.entries.filter { it !in slots }
    val othersNow by rememberUpdatedState(others)

    var dragged by remember { mutableStateOf<Source?>(null) }
    var origin by remember { mutableStateOf(Zone.NAV) }
    var px by remember { mutableFloatStateOf(0f) }
    var py by remember { mutableFloatStateOf(0f) }
    var navTop by remember { mutableFloatStateOf(0f) }
    var navBottom by remember { mutableFloatStateOf(0f) }
    var othersTop by remember { mutableFloatStateOf(0f) }
    var othersBottom by remember { mutableFloatStateOf(0f) }
    var width by remember { mutableFloatStateOf(1f) }
    var note by remember { mutableStateOf<String?>(null) }

    fun zoneAt(y: Float): Zone = if (y < (navBottom + othersTop) / 2) Zone.NAV else Zone.OTHERS
    fun colAt(x: Float): Int = (x / (width / NavSlots.MAX)).toInt().coerceIn(0, NavSlots.MAX - 1)

    /** What the rows look like if the finger lifted now: navbar, 其他分區, and the tile a full-navbar drop would swap with. */
    data class Preview(val nav: List<Source>, val others: List<Source>, val swapWith: Source?)
    fun preview(): Preview {
        val d = dragged ?: return Preview(nav, othersNow, null)
        val zone = zoneAt(py)
        val col = colAt(px)
        return when (origin) {
            Zone.NAV -> {
                val rest = nav - d
                if (zone == Zone.OTHERS && nav.size > 1) Preview(rest, othersNow + d, null)
                else Preview(rest.toMutableList().apply { add(col.coerceIn(0, rest.size), d) }, othersNow, null)
            }
            Zone.OTHERS -> when {
                zone != Zone.NAV -> Preview(nav, othersNow, null)
                nav.size < NavSlots.MAX ->
                    Preview(nav.toMutableList().apply { add(col.coerceIn(0, nav.size), d) }, othersNow - d, null)
                else -> Preview(nav, othersNow, nav[col.coerceIn(0, nav.lastIndex)])
            }
        }
    }

    SubPage("底部按鈕", onBack) {
        val density = LocalDensity.current
        val p = preview()
        Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp)
            .pointerInput(Unit) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { o ->
                        val zone = zoneAt(o.y)
                        val inRow = if (zone == Zone.NAV) o.y in navTop..navBottom else o.y in othersTop..othersBottom
                        val list = if (zone == Zone.NAV) nav else othersNow
                        val s = list.getOrNull(colAt(o.x))
                        if (inRow && s != null) {
                            dragged = s; origin = zone; px = o.x; py = o.y; note = null
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                    },
                    onDrag = { ch, d ->
                        if (dragged != null) { ch.consume(); px += d.x; py += d.y }
                    },
                    onDragEnd = {
                        val d = dragged
                        if (d != null) {
                            val pv = preview()
                            when {
                                pv.swapWith != null -> NavSlots.set(context, nav.map { if (it == pv.swapWith) d else it })
                                origin == Zone.NAV && zoneAt(py) == Zone.OTHERS && nav.size == 1 -> note = "最少要留一格"
                                else -> NavSlots.set(context, pv.nav)
                            }
                        }
                        dragged = null
                    },
                    onDragCancel = { dragged = null },
                )
            }
            .onGloballyPositioned { width = it.size.width.toFloat() }) {
            Column {
                Text("預覽", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text("長按一格拖左拖右換位置；拖落下面就移走", fontSize = 12.sp, color = Molly.Muted,
                    modifier = Modifier.padding(top = 2.dp, bottom = 10.dp))
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp).onGloballyPositioned {
                    navTop = it.positionInParent().y; navBottom = navTop + it.size.height
                }) {
                    for (i in 0 until NavSlots.MAX) {
                        val s = p.nav.getOrNull(i)
                        Cell(Modifier.weight(1f)) {
                            when {
                                s == null -> EmptySlot(faint = true)
                                s == dragged -> EmptySlot(faint = false)
                                else -> Tile(s, ring = s == p.swapWith)
                            }
                        }
                    }
                }
                HorizontalDivider(color = Molly.Line, modifier = Modifier.padding(top = 8.dp))
                Text("其他分區", fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 18.dp))
                Text("拖上去 navbar 就加入（滿 5 格會同放低嗰格對調）", fontSize = 12.sp, color = Molly.Muted,
                    modifier = Modifier.padding(top = 2.dp, bottom = 10.dp))
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp).onGloballyPositioned {
                    othersTop = it.positionInParent().y; othersBottom = othersTop + it.size.height
                }) {
                    for (i in 0 until NavSlots.MAX) {
                        val s = p.others.getOrNull(i)
                        Cell(Modifier.weight(1f)) {
                            when {
                                s == null -> Spacer(Modifier.size(56.dp))
                                s == dragged -> EmptySlot(faint = true, label = s.label)
                                else -> Tile(s)
                            }
                        }
                    }
                }
                HorizontalDivider(color = Molly.Line, modifier = Modifier.padding(top = 8.dp))
                if (note != null) Text(note!!, fontSize = 12.sp, color = Molly.Error, modifier = Modifier.padding(top = 12.dp))
                Text("navbar 最多 5 格、最少 1 格。\n「設定」都可以拎走：拎走之後由任何分區標題下拉，最底有「設定」。",
                    fontSize = 12.sp, color = Molly.Muted, lineHeight = 20.sp, modifier = Modifier.padding(top = 14.dp, bottom = 24.dp))
            }
            // The tile under the finger.
            dragged?.let { s ->
                val half = with(density) { 28.dp.toPx() }
                Box(Modifier.zIndex(2f).offset { IntOffset((px - half).roundToInt(), (py - half * 1.6f).roundToInt()) }) {
                    TileIcon(s, Modifier.scale(1.12f).shadow(10.dp, RoundedCornerShape(18.dp)))
                }
            }
        }
    }
}

@Composable
private fun Cell(modifier: Modifier, content: @Composable () -> Unit) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) { content() }
}

@Composable
private fun TileIcon(s: Source, modifier: Modifier = Modifier) {
    val (bg, fg) = sourceColors(s)
    Box(modifier.size(56.dp).clip(RoundedCornerShape(18.dp)).background(bg), contentAlignment = Alignment.Center) {
        Icon(s.icon, null, tint = fg, modifier = Modifier.size(24.dp))
    }
}

@Composable
private fun Tile(s: Source, ring: Boolean = false) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box {
            TileIcon(s, if (ring) Modifier.border(3.dp, Molly.Pink, RoundedCornerShape(18.dp)) else Modifier)
            if (ring) Box(Modifier.align(Alignment.TopEnd).offset(8.dp, (-8).dp).size(20.dp).clip(CircleShape).background(Molly.Pink),
                contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.SwapVert, "對調", tint = Molly.OnPink, modifier = Modifier.size(14.dp))
            }
        }
        Text(s.label, fontSize = 12.sp)
    }
}

/** Dashed square: where the dragged tile will land (pink), or an unused navbar slot / the dragged tile's old place (grey). */
@Composable
private fun EmptySlot(faint: Boolean, label: String? = null) {
    val c = if (faint) Molly.Faint else Molly.Pink
    val fill = if (faint) Color.Transparent else Molly.PinkTint
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(56.dp).drawBehind {
            val r = CornerRadius(18.dp.toPx())
            drawRoundRect(fill, cornerRadius = r)
            drawRoundRect(c, topLeft = Offset(1.dp.toPx(), 1.dp.toPx()),
                size = androidx.compose.ui.geometry.Size(size.width - 2.dp.toPx(), size.height - 2.dp.toPx()), cornerRadius = r,
                style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))))
        })
        Text(label ?: " ", fontSize = 12.sp, color = Molly.Faint)
    }
}
