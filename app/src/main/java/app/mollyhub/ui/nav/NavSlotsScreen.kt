package app.mollyhub.ui.nav

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DragIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.mollyhub.ui.common.SubPage
import app.mollyhub.ui.theme.Molly
import kotlin.math.roundToInt

/** 設定 › 底部按鈕 (board 51j): tick up to 5, drag ⋮⋮ to sort. Unticked ones stay in the title ▾ menu. */
@Composable
fun NavSlotsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val slots by NavSlots.slots.collectAsState()
    // Ticked ones in navbar order, then the rest.
    var order by remember { mutableStateOf(slots + Source.entries.filter { it !in slots }) }
    var note by remember { mutableStateOf<String?>(null) }
    fun save(newOrder: List<Source>, ticked: Set<Source>) {
        order = newOrder
        NavSlots.set(context, newOrder.filter { it in ticked })
    }

    SubPage("底部按鈕", onBack) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text("預覽（${slots.size} 格）", fontSize = 12.sp, color = Molly.Muted, modifier = Modifier.padding(bottom = 10.dp))
            Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 14.dp)) {
                slots.forEachIndexed { i, s ->
                    val (bg, fg) = sourceColors(s)
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box {
                            Box(Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).background(bg), contentAlignment = Alignment.Center) {
                                Icon(s.icon, null, tint = fg, modifier = Modifier.size(22.dp))
                            }
                            Box(Modifier.align(Alignment.TopEnd).offset(6.dp, (-6).dp).size(18.dp).clip(CircleShape).background(Molly.Surface)
                                .border(1.dp, Molly.Line, CircleShape), contentAlignment = Alignment.Center) {
                                Text("${i + 1}", fontSize = 11.sp, color = Molly.Muted)
                            }
                        }
                        Text(s.label, fontSize = 12.sp)
                    }
                }
            }
            HorizontalDivider(color = Molly.Line)
            Text(note ?: "勾最多 5 個，拖 ⋮⋮ 排序。沒勾的仍然可以從標題下拉找到", fontSize = 12.sp,
                color = if (note != null) Molly.Error else Molly.Muted, modifier = Modifier.padding(top = 12.dp, bottom = 2.dp))

            val rowH = 52.dp
            val rowPx = with(LocalDensity.current) { rowH.toPx() }
            var dragging by remember { mutableStateOf<Source?>(null) }
            var dragY by remember { mutableFloatStateOf(0f) }
            order.forEachIndexed { i, s ->
                val ticked = s in slots
                val isDrag = dragging == s
                Row(Modifier.fillMaxWidth().height(rowH).zIndex(if (isDrag) 1f else 0f)
                    .offset { IntOffset(0, if (isDrag) dragY.roundToInt() else 0) }
                    .background(if (isDrag) Molly.SurfaceHigh else Color.Transparent),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Outlined.DragIndicator, "拖動排序", tint = Molly.Muted, modifier = Modifier.size(22.dp)
                        .pointerInput(s) {
                            detectDragGestures(
                                onDragStart = { dragging = s; dragY = 0f },
                                onDragEnd = { dragging = null; dragY = 0f; save(order, slots.toSet()) },
                                onDragCancel = { dragging = null; dragY = 0f },
                            ) { ch, d ->
                                ch.consume()
                                dragY += d.y
                                val from = order.indexOf(s)
                                val to = (from + (dragY / rowPx).roundToInt()).coerceIn(0, order.lastIndex)
                                if (to != from) {
                                    order = order.toMutableList().apply { removeAt(from); add(to, s) }
                                    dragY -= (to - from) * rowPx
                                }
                            }
                        })
                    val (bg, fg) = sourceColors(s)
                    Box(Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(bg), contentAlignment = Alignment.Center) {
                        Icon(s.icon, null, tint = fg, modifier = Modifier.size(17.dp))
                    }
                    Text(s.label, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    Box(Modifier.size(24.dp).clip(RoundedCornerShape(6.dp))
                        .background(if (ticked) Molly.Pink else Color.Transparent)
                        .border(if (ticked) 0.dp else 2.dp, if (ticked) Color.Transparent else Molly.Muted, RoundedCornerShape(6.dp))
                        .clickable {
                            val now = slots.toMutableSet()
                            note = null
                            if (ticked) { if (now.size == 1) { note = "最少要留一格"; return@clickable }; now -= s }
                            else { if (now.size >= NavSlots.MAX) { note = "最多 5 格，先取消一個"; return@clickable }; now += s }
                            save(order, now)
                        }, contentAlignment = Alignment.Center) {
                        if (ticked) Icon(Icons.Outlined.Check, "已選", tint = Molly.OnPink, modifier = Modifier.size(16.dp))
                    }
                }
                if (i < order.lastIndex) HorizontalDivider(color = Molly.Line)
            }
            Text("「設定」也可以拿掉：拿掉後從任何分區標題下拉最底的「設定」進去。", fontSize = 12.sp, color = Molly.Muted, lineHeight = 19.sp,
                modifier = Modifier.padding(top = 10.dp, bottom = 24.dp))
        }
    }
}
