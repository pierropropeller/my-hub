package app.mollyhub.ui.timeline

import androidx.compose.ui.unit.sp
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
fun TimelineScreen(vm: TimelineViewModel, onOpenMap: () -> Unit = {}, onOpenLocationSettings: () -> Unit = {}, onOpenSettings: () -> Unit = {}, onOpen: (String) -> Unit = {}) {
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
            title = { app.mollyhub.ui.nav.SourceTitle(app.mollyhub.ui.nav.Source.TIMELINE) },
            actions = {
                IconButton(onClick = vm::toggleMonth) { Icon(Icons.Outlined.CalendarMonth, "月曆") }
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

        if (s.monthMode) TimelineCalendar(s, vm)

        MapBanner(s.location, onOpenMap, onOpenLocationSettings)

        WeekStrip(s.date, s.weekUsage.mapValues { (it.value / 60_000).toInt() }, onPick = vm::selectDate, onVisible = vm::stripVisible,
            below = { d, sel ->
                val st = s.weekSteps[d]
                val top = app.mollyhub.ui.common.isWeekMax(s.weekSteps, d)
                Text(st?.let(::kSteps) ?: " ", fontSize = 10.sp, lineHeight = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false,
                    color = if (top) app.mollyhub.ui.common.StripColors.green() else if (sel) Molly.PinkText else Molly.Muted)
            },
            badge = if (s.period.show) { d -> PeriodBadge(s.period.marks[d]) } else null,
        )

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
                        is TimelineRow.Checkin -> "ck${r.s.id}"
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
                        is TimelineRow.Checkin -> CheckinRow(r) { onOpen("checkin/${r.s.id}") }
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

/** 7.6k / 820 */
internal fun kSteps(v: Long) = if (v >= 1000) "%.1fk".format(v / 1000.0) else "$v"

/** 45f: 步數｜螢幕使用｜生理期 calendar sheet; orange dot = MollyHub had a gap that day; the corner drop = 生理期. */
@Composable
private fun TimelineCalendar(s: TimelineUiState, vm: TimelineViewModel) {
    var tab by remember { mutableStateOf("steps") }
    val pv = s.period
    if (!pv.show && tab == "period") tab = "steps"
    val maxUse = (s.monthUsage.values.maxOrNull() ?: 0L).toFloat()
    val badge: (LocalDate) -> (@Composable () -> Unit)? = { d -> pv.marks[d]?.let { m -> { PeriodBadge(m) } } }
    val periodTint = PeriodColors.periodTint
    val windowTint = PeriodColors.windowTint
    val predicted = PeriodColors.predicted
    app.mollyhub.ui.common.CalendarSheet(
        month = s.month, selected = s.date, onMonth = { vm.shiftMonth(it.monthValue.toLong() - s.month.monthValue + 12L * (it.year - s.month.year)) },
        cell = { d ->
            val gap = if (d in s.monthGapDays) Molly.Warn else null
            val b = if (pv.show) badge(d) else null
            val fut = b != null
            when (tab) {
                "steps" -> s.monthSteps[d].let { v -> app.mollyhub.ui.common.CalCell(v?.let(::kSteps) ?: "", app.mollyhub.ui.common.stepTier(v ?: 0L), gap, b, fut) }
                "screen" -> s.monthUsage[d].let { v -> app.mollyhub.ui.common.CalCell(v?.let { "%.1fh".format(it / 3_600_000.0) } ?: "", app.mollyhub.ui.common.pinkTint((v ?: 0L).toFloat(), maxUse), gap, b, fut) }
                else -> when (pv.marks[d]) {
                    app.mollyhub.period.DayMark.PERIOD -> app.mollyhub.ui.common.CalCell(periodDayLabel(pv, d), periodTint, null, b, true)
                    app.mollyhub.period.DayMark.PREDICTED -> app.mollyhub.ui.common.CalCell("預計", null, null, b, true, dashed = predicted)
                    app.mollyhub.period.DayMark.OVULATION -> app.mollyhub.ui.common.CalCell("排卵日", windowTint, null, b, true)
                    app.mollyhub.period.DayMark.WINDOW -> app.mollyhub.ui.common.CalCell("", windowTint, null, b, true)
                    null -> app.mollyhub.ui.common.CalCell()
                }
            }
        },
        extremes = when (tab) {
            "steps" -> app.mollyhub.ui.common.extremes(s.monthSteps, "最多", "最少") { "%,d 步".format(it) }
            "screen" -> app.mollyhub.ui.common.extremes(s.monthUsage.filterValues { it > 0 }, "最多", "最少") { formatDuration(it) }
            else -> periodRows(pv)
        },
        note = when (tab) {
            "steps" -> "滿 7 千步淺粉、1 萬步粉色；橘點是 MollyHub 那天曾停止運作。今日未完不計。"
            "screen" -> "格子越粉螢幕用得越久；橘點是 MollyHub 那天曾停止運作。今日未完不計。"
            else -> if (!pv.hasData) "還沒有記錄。叫管家記（period_save），或在 Notion Period/Log 加一行，時間線設定可以立即同步。"
                else "粉色是經期、虛線是預計" + (if (pv.ovulation) "、紫色是中段窗（下次經期前 14 日推算）" else "") + "，只是日曆估算。"
        },
        onPick = { if (it <= LocalDate.now()) vm.selectDate(it) }, onDismiss = vm::toggleMonth,
        tabs = listOf("steps" to "步數", "screen" to "螢幕使用") + (if (pv.show) listOf("period" to "生理期") else emptyList()), tab = tab, onTab = { tab = it },
        aheadMonths = if (pv.show) 3 else 0,
    )
}

/** "D1"… on real period days. */
private fun periodDayLabel(pv: PeriodView, d: LocalDate): String {
    var start = d
    while (pv.marks[start.minusDays(1)] == app.mollyhub.period.DayMark.PERIOD) start = start.minusDays(1)
    return "D${java.time.temporal.ChronoUnit.DAYS.between(start, d) + 1}"
}

/** The rows under the 生理期 grid: last start, next expected, the estimated ovulation day. */
@Composable
private fun periodRows(pv: PeriodView): List<app.mollyhub.ui.common.CalExtreme> {
    val st = pv.status ?: return emptyList()
    val today = LocalDate.now()
    return listOfNotNull(
        st.latest?.let { l ->
            app.mollyhub.ui.common.CalExtreme("上次", l.start, st.periodDay?.let { "經期第 $it 天" }
                ?: "已過 ${java.time.temporal.ChronoUnit.DAYS.between(l.start, today) + 1} 天", PeriodColors.drop)
        },
        st.nextStart?.let { n ->
            val left = java.time.temporal.ChronoUnit.DAYS.between(today, n)
            app.mollyhub.ui.common.CalExtreme("預計下次", n, when {
                left > 0 -> "還有 $left 天 · 週期 ${st.cycle}"
                left == 0L -> "今日 · 週期 ${st.cycle}"
                else -> "遲了 ${-left} 天"
            }, PeriodColors.predicted)
        },
        st.ovulation?.takeIf { pv.ovulation && st.nextStart != null && st.nextStart > today }?.let { o ->
            app.mollyhub.ui.common.CalExtreme("排卵日", o, if (o >= today) "中段窗 ${o.minusDays(5).monthValue}/${o.minusDays(5).dayOfMonth} 起" else "已過", PeriodColors.ovulation)
        },
    )
}

/** 打卡 · 名稱, with my photo (or the reference) and the 感覺 · 備註 line. */
@Composable
private fun CheckinRow(r: TimelineRow.Checkin, onClick: () -> Unit) {
    val s = r.s
    val repo = (androidx.compose.ui.platform.LocalContext.current.applicationContext as app.mollyhub.MollyHubApp).container.checkins
    RangeRow(
        icon = { app.mollyhub.ui.checkin.SpotThumb(repo, s.copy(refPhotos = s.myPhotos.ifEmpty { s.refPhotos }), 32.dp, 8.dp, badge = false) },
        title = "打卡 · ${s.name}",
        range = listOfNotNull(s.feel, s.checkNote.takeIf { it.isNotBlank() }).joinToString(" · ").ifBlank { "已打卡" },
        right = t(s.checkedAt!!),
        rail = Molly.Ok,
        modifier = Modifier.clickable(onClick = onClick),
    )
}
