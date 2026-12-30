package app.mollyhub.ui.timeline

import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.DirectionsBus
import androidx.compose.material.icons.outlined.LocationOff
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.gestures.draggable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.mollyhub.location.DayAnalysis
import app.mollyhub.location.DayLocation
import app.mollyhub.location.NamedStay
import app.mollyhub.ui.theme.Molly
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val hm = DateTimeFormatter.ofPattern("HH:mm")
private fun t(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(hm)
private val chipBg get() = Molly.Glass

fun km(m: Double) = if (m < 1000) "${m.toInt()} m" else "%.1f km".format(m / 1000)

/** The small map above the calendar. Tap it for the full map. */
@Composable
fun MapBanner(loc: DayLocation?, onOpen: () -> Unit, onSetup: () -> Unit) {
    loc ?: return
    val cfg = loc.settings
    if (!cfg.enabled && !cfg.steps && !loc.hasAnything) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(RoundedCornerShape(16.dp))
                .background(Molly.Surface).clickable(onClick = onSetup).padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Place, null, tint = Molly.Pink)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("記錄每日路線和步數", fontWeight = FontWeight.SemiBold)
                Text("開啟後，時間線上方會顯示當日軌跡地圖", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
            }
        }
        return
    }
    if (loc.day.realPoints.isEmpty() && !(cfg.showMock && loc.day.mockSegments.isNotEmpty())) {
        // Steps only, or nothing recorded yet: a slim strip instead of an empty map.
        if (!cfg.enabled && loc.day.totalSteps == 0L) return
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(RoundedCornerShape(16.dp))
                .background(Molly.Surface).clickable(onClick = onOpen).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(if (cfg.enabled) Icons.Outlined.Place else Icons.AutoMirrored.Outlined.DirectionsWalk, null, tint = Molly.Pink, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                when {
                    loc.day.totalSteps > 0 && cfg.enabled -> "%,d 步 · 這天沒有位置記錄".format(loc.day.totalSteps)
                    loc.day.totalSteps > 0 -> "%,d 步".format(loc.day.totalSteps)
                    else -> "這天還沒有位置記錄"
                },
                style = MaterialTheme.typography.bodyMedium, color = if (loc.day.totalSteps > 0) Molly.Text else Molly.TextDim,
            )
        }
        return
    }
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).height(132.dp)
            .clip(RoundedCornerShape(20.dp)).background(Molly.MapBg),
    ) {
        val container = (androidx.compose.ui.platform.LocalContext.current.applicationContext as app.mollyhub.MollyHubApp).container
        val ckSpots by container.checkins.spots.collectAsStateWithLifecycle()
        val ckSettings by container.checkins.settings.collectAsStateWithLifecycle()
        val ckFix by container.checkins.lastFix.collectAsStateWithLifecycle()
        val day = loc.day.realPoints.firstOrNull()?.at?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate() } ?: java.time.LocalDate.now()
        val pins = remember(ckSpots, ckSettings, ckFix, day) { app.mollyhub.ui.checkin.mapPins(container.checkins, ckSpots, ckSettings, day) }
        DayMap(loc, interactive = false, modifier = Modifier.fillMaxSize(), paddingDp = 22f, pins = pins, pinDp = minOf(ckSettings.pinDp, 28))
        Box(Modifier.fillMaxSize().clickable(onClick = onOpen))
        Row(Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (cfg.steps || loc.day.totalSteps > 0) Chip("%,d 步".format(loc.day.totalSteps), Molly.OnPinkContainer, Icons.AutoMirrored.Outlined.DirectionsWalk)
            Chip("${km(loc.day.distanceM)} · ${distinctPlaces(loc.stays)} 個地點", Molly.Text, null)
        }
        Box(Modifier.align(Alignment.BottomEnd).padding(8.dp).size(30.dp).clip(CircleShape).background(chipBg), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.OpenInFull, "展開地圖", tint = Molly.Text, modifier = Modifier.size(15.dp))
        }
        Text("© OpenStreetMap", fontSize = 8.sp, color = Molly.TextDim.copy(alpha = 0.7f), modifier = Modifier.align(Alignment.BottomStart).padding(6.dp))
    }
}

@Composable
private fun Chip(text: String, color: Color, icon: androidx.compose.ui.graphics.vector.ImageVector?) {
    Row(
        Modifier.clip(RoundedCornerShape(14.dp)).background(chipBg).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Icon(icon, null, tint = color, modifier = Modifier.size(14.dp)); Spacer(Modifier.width(4.dp)) }
        Text(text, color = color, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PlaceRow(r: TimelineRow.Place, onRename: () -> Unit) {
    val st = r.p.stay
    val end = if (r.stillThere) System.currentTimeMillis() else st.end
    RangeRow(
        icon = {
            Box(Modifier.size(32.dp).clip(CircleShape).background(Molly.PinkContainer), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Place, null, tint = Molly.OnPinkContainer, modifier = Modifier.size(18.dp))
            }
        },
        title = r.p.name,
        range = "${t(st.start)} – ${if (r.stillThere) "現在" else t(st.end)}" + (if (r.p.place == null) " · 長按命名" else ""),
        right = formatDuration(maxOf(st.end, end) - st.start),
        rail = Molly.Pink,
        modifier = Modifier.combinedClickable(onClick = {}, onLongClick = onRename),
    )
}

@Composable
fun MoveRow(r: TimelineRow.Move) {
    val m = r.m
    val walk = m.mode == "walk"
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(start = 12.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Rail(Molly.Pink)
        Spacer(Modifier.width(8.dp))
        Icon(if (walk) Icons.AutoMirrored.Outlined.DirectionsWalk else Icons.Outlined.DirectionsBus, null, tint = Molly.Pink, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        val parts = buildList {
            add("${if (walk) "步行" else "乘車"} ${km(m.distanceM)}")
            if (m.steps > 0) add("%,d 步".format(m.steps))
            add("${t(m.start)} – ${t(m.end)}")
        }
        Text(parts.joinToString(" · "), style = MaterialTheme.typography.labelMedium, color = Molly.PinkText, modifier = Modifier.weight(1f).padding(vertical = 6.dp), maxLines = 1)
        Text(formatDuration(m.end - m.start), style = MaterialTheme.typography.labelMedium, color = Molly.Pink)
    }
}

@Composable
fun MockRow(r: TimelineRow.Mock) {
    val m = r.m
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.width(28.dp))
            Icon(Icons.Outlined.LocationOff, null, tint = Molly.Muted, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text(if (m.suspicious) "可疑定位（瞬移）" else "模擬定位", color = Molly.TextSoft, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(formatDuration(m.end - m.start), style = MaterialTheme.typography.labelMedium, color = Molly.Muted)
            Spacer(Modifier.width(10.dp))
        }
        val lines = buildList {
            add("時間" to "${t(m.start)} – ${t(m.end)}")
            add("假位置" to (listOfNotNull(r.address?.let { "$it 附近" }, m.fromRealM?.let { "距離真實位置 ${km(it)}" }).joinToString("，").ifBlank { "%.4f, %.4f".format(m.lat, m.lng) }))
            add("期間" to "已從軌跡剔除 · 不計距離 · 步數照計真實")
        }
        lines.forEach { (k, v) ->
            Row(Modifier.padding(start = 52.dp, top = 4.dp, end = 10.dp)) {
                Text(k, style = MaterialTheme.typography.bodySmall, color = Molly.Muted, modifier = Modifier.width(56.dp))
                Text(v, style = MaterialTheme.typography.bodySmall, color = Molly.TextSoft)
            }
        }
    }
}

@Composable
fun RenamePlaceDialog(current: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("為這個地點命名") },
        text = {
            Column {
                OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("名稱") })
                Spacer(Modifier.height(6.dp))
                Text("之後在附近 150 m 內停留都會用這個名稱。", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
            }
        },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onSave(name.trim()) }) { Text("儲存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** Full-screen map: the day's track, steps per hour with a scrubber, and the list of places. */
@Composable
fun TimelineMapScreen(vm: TimelineViewModel, onBack: () -> Unit, onOpen: (String) -> Unit = {}) {
    val s by vm.state.collectAsStateWithLifecycle()
    val container = (androidx.compose.ui.platform.LocalContext.current.applicationContext as app.mollyhub.MollyHubApp).container
    val ckRepo = container.checkins
    val ckSpots by ckRepo.spots.collectAsStateWithLifecycle()
    val ckSettings by ckRepo.settings.collectAsStateWithLifecycle()
    val ckFix by ckRepo.lastFix.collectAsStateWithLifecycle()
    val pins = remember(ckSpots, ckSettings, ckFix, s.date) { app.mollyhub.ui.checkin.mapPins(ckRepo, ckSpots, ckSettings, s.date) }
    var spotsTab by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val loc = s.location
    var renaming by remember { mutableStateOf<NamedStay?>(null) }
    renaming?.let { st -> RenamePlaceDialog(st.place?.name ?: "", onDismiss = { renaming = null }) { n -> vm.nameStay(st.stay, n); renaming = null } }
    var scrub by remember(loc?.day?.realPoints?.size) { mutableFloatStateOf(-1f) }
    val pts = loc?.day?.realPoints.orEmpty()
    val highlight = if (scrub >= 0 && pts.isNotEmpty()) pts[(scrub * (pts.size - 1)).toInt().coerceIn(0, pts.size - 1)] else null

    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize().background(Molly.Bg)) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        val minSheet = 72.dp
        val maxSheet = (maxHeight - 96.dp).coerceAtLeast(minSheet)
        // The sheet starts at 400 dp (or a bit over half the screen in split screen) and can be dragged by its top.
        var sheet by androidx.compose.runtime.saveable.rememberSaveable { mutableFloatStateOf(-1f) }
        val sheetDp = if (sheet < 0) minOf(400.dp, maxHeight * 0.55f).coerceIn(minSheet, maxSheet) else sheet.dp.coerceIn(minSheet, maxSheet)
        val drag = androidx.compose.foundation.gestures.rememberDraggableState { dy ->
            sheet = (sheetDp - with(density) { dy.toDp() }).coerceIn(minSheet, maxSheet).value
        }
        if (loc != null) DayMap(loc, interactive = true, labels = true, highlight = highlight,
            modifier = Modifier.fillMaxWidth().height((maxHeight - sheetDp + 28.dp).coerceAtLeast(160.dp)), paddingDp = 48f,
            pins = pins, pinDp = ckSettings.pinDp, onPin = { onOpen("checkin/$it") })
        Row(Modifier.statusBarsPadding().padding(8.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(CircleShape).background(chipBg)) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回", tint = Molly.Text) }
            }
            Spacer(Modifier.weight(1f))
            Text(
                "${s.date.monthValue} 月 ${s.date.dayOfMonth} 日（${app.mollyhub.ui.common.weekdays[s.date.dayOfWeek.value - 1]}）",
                modifier = Modifier.clip(RoundedCornerShape(18.dp)).background(chipBg).padding(horizontal = 14.dp, vertical = 8.dp),
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.weight(1f))
            Spacer(Modifier.width(44.dp))
        }
        LazyColumn(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(sheetDp)
                .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(Molly.Surface)
                .padding(horizontal = 16.dp),
        ) {
            item {
                Box(Modifier.fillMaxWidth()
                    .draggable(drag, androidx.compose.foundation.gestures.Orientation.Vertical)
                    .padding(top = 10.dp, bottom = 12.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.width(36.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Molly.Outline))
                }
                // 當日軌跡 | 打卡點 N
                Row(Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(20.dp)).border(1.dp, Molly.ChipBorder, RoundedCornerShape(20.dp))) {
                    listOf(false to "當日軌跡", true to "打卡點 ${ckSpots.size}").forEach { (k, label) ->
                        val on = spotsTab == k
                        Box(Modifier.weight(1f).fillMaxSize().background(if (on) Molly.PinkContainer else Color.Transparent).clickable { spotsTab = k },
                            contentAlignment = Alignment.Center) {
                            Text(label, fontWeight = if (on) FontWeight.Bold else FontWeight.SemiBold, color = if (on) Molly.OnPinkContainer else Molly.TextDim)
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                if (spotsTab) { app.mollyhub.ui.checkin.CheckinPanel(container, onOpen); return@item }
                if (loc == null) return@item
                Row(Modifier.fillMaxWidth()) {
                    Big("步數", "%,d".format(loc.day.totalSteps), Modifier.weight(1f))
                    Big("距離", km(loc.day.distanceM), Modifier.weight(1f))
                    Big("地點", "${loc.stays.size} 個", Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                val label = highlight?.let { "${t(it.at)} · 拖動重播路線" } ?: "每小時步數 · 拖動滑桿在地圖上重播路線"
                Text(label, style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                Spacer(Modifier.height(6.dp))
                StepBars(loc.day.stepsByHour, highlight?.let { Instant.ofEpochMilli(it.at).atZone(ZoneId.systemDefault()).hour })
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    listOf("00", "06", "12", "18", "24").forEach { Text(it, fontSize = 11.sp, color = Molly.TextDim) }
                }
                if (pts.size >= 2) Slider(
                    value = scrub.coerceAtLeast(0f), onValueChange = { scrub = it },
                    colors = SliderDefaults.colors(thumbColor = Molly.Pink, activeTrackColor = Molly.Pink, inactiveTrackColor = Molly.Outline),
                )
                Spacer(Modifier.height(4.dp))
            }
            if (loc != null && !spotsTab) items(loc.stays.reversed(), key = { it.stay.start }) { st ->
                StopRow(loc.stays.indexOf(st) + 1, st, still = loc.stillThere && st === loc.stays.last(), onRename = { renaming = st })
            }
            item { Text("地圖 © OpenStreetMap contributors", fontSize = 10.sp, color = Molly.TextDim, modifier = Modifier.padding(vertical = 12.dp)) }
        }
    }
}

@Composable
private fun Big(k: String, v: String, modifier: Modifier) {
    Column(modifier) {
        Text(k, style = MaterialTheme.typography.labelMedium, color = Molly.TextDim)
        Text(v, style = MaterialTheme.typography.titleLarge, color = Molly.Pink, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun StepBars(hours: LongArray, highlightHour: Int?) {
    val max = (hours.maxOrNull() ?: 0L).coerceAtLeast(1L)
    val nowHour = java.time.LocalTime.now().hour
    Canvas(Modifier.fillMaxWidth().height(64.dp)) {
        val gap = 3.dp.toPx()
        val w = (size.width - gap * 23) / 24
        hours.forEachIndexed { h, v ->
            val bh = maxOf(3.dp.toPx(), size.height * v / max)
            val color = when {
                h == highlightHour -> Molly.OnPinkContainer
                v > 0 -> Molly.Pink
                else -> Molly.ChipLine
            }
            drawRoundRect(color, Offset(h * (w + gap), size.height - bh), Size(w, bh), CornerRadius(2.dp.toPx()))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StopRow(n: Int, st: NamedStay, still: Boolean, onRename: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().combinedClickable(onClick = {}, onLongClick = onRename).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(if (still) Molly.Pink else Molly.PinkContainer), contentAlignment = Alignment.Center) {
            Text("$n", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (still) Molly.OnPink else Molly.OnPinkContainer)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(st.name, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(if (still) "${t(st.stay.start)} 起 · 仍在此" else "${t(st.stay.start)} – ${t(st.stay.end)}", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
        }
        Text(formatDuration((if (still) System.currentTimeMillis() else st.stay.end) - st.stay.start), color = Molly.PinkText, style = MaterialTheme.typography.labelLarge)
    }
}

/** Places visited, counting a place you went back to (家, 公司…) once: same saved place, or within 120 m. */
internal fun distinctPlaces(stays: List<app.mollyhub.location.NamedStay>): Int {
    val seen = mutableListOf<app.mollyhub.location.NamedStay>()
    for (st in stays) {
        val dup = seen.any { o ->
            (st.place != null && o.place?.id == st.place.id) ||
                app.mollyhub.location.DayAnalysis.distance(o.stay.lat, o.stay.lng, st.stay.lat, st.stay.lng) < 120.0
        }
        if (!dup) seen += st
    }
    return seen.size
}
