package app.mollyhub.ui.timeline

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material.icons.outlined.Tune
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.outlined.ViewWeek
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.mollyhub.timeline.DeviceEventType
import app.mollyhub.ui.common.AppIcon
import app.mollyhub.ui.common.EmptyState
import app.mollyhub.ui.common.Permissions
import app.mollyhub.ui.common.WeekStrip
import app.mollyhub.ui.common.weekdays
import app.mollyhub.ui.theme.Molly
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val hm = DateTimeFormatter.ofPattern("HH:mm")
private fun t(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(hm)

fun formatDuration(ms: Long): String {
    val s = ms / 1000
    val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
    return when {
        h > 0 -> "$h 小時 $m 分"
        m >= 5 -> "$m 分"
        m > 0 -> "$m 分 $sec 秒"
        else -> "$sec 秒"
    }
}

/** For the per-app chips: from 2 hours on, whole hours only (2 小時 1 分 → 2 小時). */
fun formatDurationChip(ms: Long): String = if (ms >= 2 * 3_600_000L) "${ms / 3_600_000L} 小時" else formatDuration(ms)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimelineScreen(vm: TimelineViewModel, onOpenMap: () -> Unit = {}, onOpenLocationSettings: () -> Unit = {}, onOpenSettings: () -> Unit = {}) {
    val s by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var granted by remember { mutableStateOf(Permissions.usageAccessGranted(context)) }
    LifecycleResumeEffect(Unit) {
        granted = Permissions.usageAccessGranted(context)
        if (granted) vm.refresh()
        onPauseOrDispose { }
    }

    var renaming by remember { mutableStateOf<app.mollyhub.location.NamedStay?>(null) }
    renaming?.let { st -> RenamePlaceDialog(st.place?.name ?: "", onDismiss = { renaming = null }) { name -> vm.nameStay(st.stay, name); renaming = null } }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("時間線", fontWeight = FontWeight.SemiBold) },
            actions = {
                IconButton(onClick = vm::toggleMonth) {
                    Icon(if (s.monthMode) Icons.Outlined.ViewWeek else Icons.Outlined.CalendarMonth, if (s.monthMode) "週檢視" else "選日期")
                }
                IconButton(onClick = onOpenSettings) { Icon(Icons.Outlined.Tune, "時間線設定") }
            },
        )
        if (!granted) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Molly.PinkContainer),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.BarChart, null, tint = Molly.OnPinkContainer)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("尚未開啟使用情況存取", color = Molly.OnPinkContainer, fontWeight = FontWeight.SemiBold)
                        Text("在系統設定中允許 MollyHub。開啟後會補回最近幾天的記錄。", color = Molly.OnPinkContainer, style = MaterialTheme.typography.bodySmall)
                    }
                    Button(onClick = {
                        context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }) { Text("前往開啟") }
                }
            }
        }

        if (s.monthMode) {
            MonthGrid(s, onPick = vm::selectDate, onShift = vm::shiftMonth)
            return@Column
        }

        MapBanner(s.location, onOpenMap, onOpenLocationSettings)

        WeekStrip(s.date, s.week, s.weekUsage.mapValues { (it.value / 60_000).toInt() }, onPick = vm::selectDate, onShift = vm::shiftWeek)

        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Stat("螢幕使用", formatDuration(s.screenMs), Modifier.weight(1f))
            Stat("解鎖", "${s.unlocks} 次", Modifier.weight(1f))
            val loc = s.location
            if (loc != null && (loc.settings.steps || loc.day.totalSteps > 0)) Stat("步數", "%,d".format(loc.day.totalSteps), Modifier.weight(1f))
        }
        if (s.topApps.isNotEmpty()) {
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(s.topApps, key = { it.packageName }) { a ->
                    Row(
                        Modifier.clip(RoundedCornerShape(10.dp)).border(1.dp, Molly.Line, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AppIcon(a.packageName, size = 20.dp)
                        Spacer(Modifier.width(6.dp))
                        Text("${a.label} ${formatDurationChip(a.ms)}", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }

        if (s.rows.isEmpty()) {
            EmptyState(
                Icons.Outlined.Timeline,
                "這天沒有使用記錄",
                if (granted) "系統只保留最近幾天的使用記錄，更早的日子無法補回。" else "開啟使用情況存取後才能記錄。",
            )
        } else {
            LazyColumn(contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp)) {
                items(s.rows, key = { r ->
                    when (r) {
                        is TimelineRow.Session -> "s${r.s.id}"
                        is TimelineRow.Device -> "d${r.e.id}"
                        is TimelineRow.Gap -> "g${r.g.id}"
                        is TimelineRow.Cluster -> "c${r.items.first().id}"
                        is TimelineRow.Place -> "p${r.p.stay.start}"
                        is TimelineRow.Move -> "m${r.m.start}"
                        is TimelineRow.Mock -> "k${r.m.start}"
                    }
                }) { r ->
                    when (r) {
                        is TimelineRow.Session -> SessionRow(r)
                        is TimelineRow.Device -> DeviceRow(r)
                        is TimelineRow.Gap -> GapRow(r)
                        is TimelineRow.Cluster -> ClusterRow(r)
                        is TimelineRow.Place -> PlaceRow(r, onRename = { renaming = r.p })
                        is TimelineRow.Move -> MoveRow(r)
                        is TimelineRow.Mock -> MockRow(r)
                    }
                }
            }
        }
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    Column(modifier.padding(vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = Molly.TextDim)
        Text(value, style = MaterialTheme.typography.titleLarge, color = Molly.Pink)
    }
}

/** Left rail of the light timeline (board 44a): a thin line with a dot; times live in the row, never in a column. */
@Composable
internal fun Rail(color: androidx.compose.ui.graphics.Color = Molly.Faint, big: Boolean = false) {
    val line = Molly.Line
    androidx.compose.foundation.Canvas(Modifier.width(20.dp).fillMaxHeight()) {
        drawLine(line, androidx.compose.ui.geometry.Offset(size.width / 2, 0f), androidx.compose.ui.geometry.Offset(size.width / 2, size.height), 1.5f)
        drawCircle(color, (if (big) 5f else 3.5f).dp.toPx(), androidx.compose.ui.geometry.Offset(size.width / 2, size.height / 2))
    }
}

/** Icon · name / "13:02 – 13:15" · duration on the right. */
@Composable
internal fun RangeRow(icon: @Composable () -> Unit, title: String, range: String, right: String, rail: androidx.compose.ui.graphics.Color = Molly.Faint,
                      titleColor: androidx.compose.ui.graphics.Color = Molly.Text, indent: Boolean = false, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min).padding(start = if (indent) 28.dp else 12.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Rail(rail)
        Spacer(Modifier.width(8.dp))
        Box(Modifier.padding(vertical = 8.dp)) { icon() }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = titleColor, maxLines = 1)
            Text(range, style = MaterialTheme.typography.bodySmall, color = Molly.TextDim, maxLines = 1)
        }
        Text(right, style = MaterialTheme.typography.labelLarge, color = Molly.Pink)
    }
}

@Composable
private fun SessionRow(r: TimelineRow.Session, indent: Boolean = false) {
    val x = r.s
    RangeRow({ AppIcon(x.packageName, size = 32.dp) }, x.label, "${t(x.startAt)} – ${t(x.endAt)}", formatDuration(x.endAt - x.startAt), indent = indent)
}

@Composable
private fun ClusterRow(r: TimelineRow.Cluster) {
    var open by remember { mutableStateOf(false) }
    val apps = r.items.distinctBy { it.packageName }
    Column {
        RangeRow({
            Box(Modifier.width(36.dp)) {
                apps.take(2).forEachIndexed { i, a -> AppIcon(a.packageName, size = 24.dp, modifier = Modifier.padding(start = (i * 12).dp, top = (i * 8).dp)) }
            }
        }, apps.take(3).joinToString(" ⇄ ") { it.label }, "${t(r.start)} – ${t(r.end)} · 來回切換 ${r.items.size} 次", formatDuration(r.totalMs),
            modifier = Modifier.clickable { open = !open })
        if (open) r.items.forEach { SessionRow(TimelineRow.Session(it), indent = true) }
    }
}

@Composable
private fun DeviceRow(r: TimelineRow.Device) {
    val (icon, label) = when (r.e.type) {
        DeviceEventType.UNLOCK -> Icons.Outlined.LockOpen to "解鎖"
        DeviceEventType.LOCK -> Icons.Outlined.Lock to "鎖屏"
        DeviceEventType.SHUTDOWN -> Icons.Outlined.PowerSettingsNew to "關機"
        else -> Icons.Outlined.PowerSettingsNew to "開機"
    }
    SmallLine(t(r.e.at), icon, label, Molly.TextDim)
}

@Composable
private fun GapRow(r: TimelineRow.Gap) {
    val g = r.g
    Card(
        colors = CardDefaults.cardColors(containerColor = Molly.WarnBg),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
            Icon(Icons.Outlined.WarningAmber, null, tint = Molly.Warn)
            Spacer(Modifier.width(10.dp))
            Column {
                Text("MollyHub 未運作 ${t(g.startAt)} – ${t(g.endAt)}（${formatDuration(g.endAt - g.startAt)}）", color = Molly.Warn, style = MaterialTheme.typography.bodyMedium)
                Text("${g.reason}。這段時間的 App 使用已從系統補回，通知無法補回。", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
            }
        }
    }
}

@Composable
private fun SmallLine(time: String, icon: ImageVector, label: String, color: androidx.compose.ui.graphics.Color) {
    Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min).padding(start = 12.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Rail()
        Spacer(Modifier.width(8.dp))
        Icon(icon, null, tint = color, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = color, modifier = Modifier.weight(1f).padding(vertical = 6.dp))
        Text(time, style = MaterialTheme.typography.labelMedium, color = Molly.TextDim)
    }
}

/** Month calendar: cell colour = screen time that day, orange dot = MollyHub had a gap that day. */
@Composable
private fun MonthGrid(s: TimelineUiState, onPick: (LocalDate) -> Unit, onShift: (Long) -> Unit) {
    val today = LocalDate.now()
    val max = (s.monthUsage.values.maxOrNull() ?: 0L).coerceAtLeast(1L)
    Column(Modifier.padding(horizontal = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { onShift(-1) }) { Icon(Icons.Outlined.ChevronLeft, "上個月") }
            Text("${s.month.year} 年 ${s.month.monthValue} 月", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
            IconButton(onClick = { onShift(1) }, enabled = s.month.atEndOfMonth() < today) { Icon(Icons.Outlined.ChevronRight, "下個月") }
        }
        Row(Modifier.fillMaxWidth()) {
            weekdays.forEach { Text(it, Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall, color = Molly.TextDim) }
        }
        val first = s.month.atDay(1)
        val lead = first.dayOfWeek.value - 1
        val cells = (0 until lead).map { null } + (1..s.month.lengthOfMonth()).map { s.month.atDay(it) }
        cells.chunked(7).forEach { week ->
            Row(Modifier.fillMaxWidth()) {
                (0 until 7).forEach { i ->
                    val d = week.getOrNull(i)
                    Box(Modifier.weight(1f).aspectRatio(1f).padding(3.dp)) {
                        if (d != null) {
                            val ms = s.monthUsage[d] ?: 0L
                            val alpha = if (ms == 0L) 0f else 0.25f + 0.75f * (ms.toFloat() / max)
                            Box(
                                Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp))
                                    .background(Molly.Pink.copy(alpha = alpha * 0.85f))
                                    .then(if (d == s.date) Modifier.border(2.dp, Molly.Pink, RoundedCornerShape(10.dp)) else Modifier)
                                    .clickable(enabled = d <= today) { onPick(d) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("${d.dayOfMonth}", color = if (d > today) Molly.Outline else Molly.Text, style = MaterialTheme.typography.labelLarge)
                                if (d in s.monthGapDays) {
                                    Box(Modifier.align(Alignment.TopEnd).padding(5.dp).size(6.dp).clip(CircleShape).background(Molly.Warn))
                                }
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text("顏色越深代表當天螢幕使用越久；橘點代表 MollyHub 當天曾停止運作。", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim, modifier = Modifier.padding(horizontal = 4.dp))
    }
}
