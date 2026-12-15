package app.mollyhub.ui.checkin

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AddAPhoto
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Navigation
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import app.mollyhub.AppContainer
import app.mollyhub.checkin.CheckinRepository
import app.mollyhub.checkin.CheckinSettings
import app.mollyhub.checkin.CheckinSpot
import app.mollyhub.ui.theme.Molly
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val md = DateTimeFormatter.ofPattern("M/d")
private val mdhm = DateTimeFormatter.ofPattern("M/d HH:mm")
private fun local(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
private fun dayLabel(ms: Long): String {
    val z = local(ms)
    return "${z.monthValue}/${z.dayOfMonth}（${app.mollyhub.ui.common.weekdays[z.dayOfWeek.value - 1]}）${"%02d:%02d".format(z.hour, z.minute)}"
}
fun distLabel(m: Int) = if (m < 1000) "$m m" else "%.1f km".format(m / 1000.0)

/** A picture from files/checkin, decoded off the main thread and downsampled. */
@Composable
fun CheckinPhoto(file: File, modifier: Modifier, maxPx: Int = 1200, fit: Boolean = false) {
    val bm by produceState<android.graphics.Bitmap?>(null, file.path) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeFile(file.path, o)
                var sample = 1
                while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= maxPx) sample *= 2
                android.graphics.BitmapFactory.decodeFile(file.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
            }.getOrNull()
        }
    }
    Box(modifier.background(Molly.SurfaceHigh), contentAlignment = Alignment.Center) {
        bm?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = if (fit) ContentScale.Fit else ContentScale.Crop) }
    }
}

/** The spot's first picture (mine once checked in), else a pin on pink. Green ✓ badge when done. */
@Composable
fun SpotThumb(repo: CheckinRepository, s: CheckinSpot, size: Dp, radius: Dp = 10.dp, badge: Boolean = true) {
    Box(Modifier.size(size)) {
        val f = s.refPhotos.firstOrNull() ?: s.myPhotos.firstOrNull()
        if (f != null) CheckinPhoto(repo.file(f), Modifier.fillMaxSize().clip(RoundedCornerShape(radius)), maxPx = 300)
        else Box(Modifier.fillMaxSize().clip(RoundedCornerShape(radius)).background(Molly.PinkContainer), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.Place, null, tint = Molly.OnPinkContainer, modifier = Modifier.size(size * 0.5f))
        }
        if (badge && s.done) DoneBadge(Modifier.align(Alignment.TopEnd).offset(5.dp, (-5).dp), 18.dp)
    }
}

@Composable
fun DoneBadge(modifier: Modifier = Modifier, size: Dp = 18.dp) {
    Box(modifier.size(size).clip(CircleShape).background(Color.White).padding(2.dp).clip(CircleShape).background(Molly.Ok), contentAlignment = Alignment.Center) {
        Icon(Icons.Outlined.Check, "已打卡", tint = Color.White, modifier = Modifier.size(size * 0.62f))
    }
}

@Composable
private fun Pill(text: String, selected: Boolean, onClick: (() -> Unit)? = null) {
    Box(
        Modifier.height(32.dp).clip(RoundedCornerShape(16.dp))
            .then(if (selected) Modifier.background(Molly.PinkContainer) else Modifier.border(1.dp, Molly.ChipBorder, RoundedCornerShape(16.dp)))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, fontSize = 13.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
            color = if (selected) Molly.OnPinkContainer else Molly.TextDim)
    }
}

@Composable
private fun Divider() = Box(Modifier.fillMaxWidth().height(1.dp).background(Molly.Line))

private fun openNav(ctx: android.content.Context, s: CheckinSpot) {
    val label = Uri.encode(s.name)
    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:${s.lat},${s.lng}?q=${s.lat},${s.lng}($label)")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/search/?api=1&query=${s.lat},${s.lng}"))) } }
}

// ───────────────────────── 55 map sheet: 打卡點 tab ─────────────────────────

/** The 打卡點 half of the full map's sheet: filter chips, 管理 ›, spots by distance. */
@Composable
fun CheckinPanel(c: AppContainer, onOpen: (String) -> Unit) {
    val repo = c.checkins
    val spots by repo.spots.collectAsState()
    val st by repo.settings.collectAsState()
    val fix by repo.lastFix.collectAsState()
    LaunchedEffect(Unit) { repo.refreshFix() }
    var filter by remember { mutableStateOf(0) }
    val todo = spots.filter { !it.done }; val done = spots.filter { it.done }
    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Pill("全部", filter == 0) { filter = 0 }
        Pill("未打卡 ${todo.size}", filter == 1) { filter = 1 }
        Pill("已打卡 ${done.size}", filter == 2) { filter = 2 }
        Spacer(Modifier.weight(1f))
        Text("管理 ›", color = Molly.Pink, fontWeight = FontWeight.Bold, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { onOpen("checkin-list") }.padding(6.dp))
    }
    val shown = when (filter) { 1 -> todo; 2 -> done; else -> spots }
        .sortedWith(compareBy<CheckinSpot> { it.done }.thenBy { if (it.done) -(it.checkedAt ?: 0L) else (repo.distanceNow(it) ?: Int.MAX_VALUE).toLong() })
    if (shown.isEmpty()) Text(
        if (spots.isEmpty()) "還沒有打卡點。叫 Claude 用 checkin_add 加，或者在這裏的地圖上長按一個位置。" else "沒有符合的打卡點。",
        style = MaterialTheme.typography.bodySmall, color = Molly.TextDim, modifier = Modifier.padding(vertical = 12.dp))
    shown.forEach { s ->
        @Suppress("UNUSED_EXPRESSION") fix
        val d = repo.distanceNow(s)
        val near = !s.done && d != null && d <= st.radiusM
        Divider()
        Row(Modifier.fillMaxWidth().clickable { onOpen("checkin/${s.id}") }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            SpotThumb(repo, s, 48.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(s.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sub = if (s.done) listOfNotNull("${local(s.checkedAt!!).format(md)} 打卡", s.feel).joinToString(" · ") else s.note.ifBlank { s.address ?: "" }
                Text(sub, style = MaterialTheme.typography.bodySmall, color = Molly.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            when {
                near -> Button(onClick = { onOpen("checkin/${s.id}?go=1") }, colors = ButtonDefaults.buttonColors(containerColor = Molly.Pink, contentColor = Molly.OnPink),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp)) { Text("打卡", fontWeight = FontWeight.Bold) }
                s.done -> Text("已打卡", color = Molly.Ok, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                d != null -> Text(distLabel(d), color = Molly.TextDim, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            }
        }
    }
}

// ───────────────────────── 55a / 55c spot detail ─────────────────────────

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CheckinSpotScreen(c: AppContainer, id: Long, startCheckIn: Boolean, onBack: () -> Unit) {
    val repo = c.checkins
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val spots by repo.spots.collectAsState()
    val st by repo.settings.collectAsState()
    val fix by repo.lastFix.collectAsState()
    LaunchedEffect(Unit) { repo.refreshFix() }
    val s = spots.firstOrNull { it.id == id }
    if (s == null) {
        Column(Modifier.fillMaxSize().background(Molly.Bg)) {
            TopAppBar(title = {}, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回") } })
            Text("這個打卡點已經刪除了。", color = Molly.TextDim, modifier = Modifier.padding(20.dp))
        }
        return
    }
    @Suppress("UNUSED_EXPRESSION") fix
    val dist = repo.distanceNow(s)
    val near = dist != null && dist <= st.radiusM
    var sheet by remember { mutableStateOf(startCheckIn && !s.done) }
    var menu by remember { mutableStateOf(false) }
    var editNote by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmUndo by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize().background(Molly.Bg)) {
        Column(Modifier.fillMaxSize()) {
            if (s.done) TopAppBar(
                title = { Text(s.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回") } },
                actions = { IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "更多") }; Menu(menu, { menu = false }, { rename = true }, { confirmDelete = true }) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Molly.Bg),
            )
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                if (s.done) DoneHeader(repo, s) else Hero(repo, s, onBack) { menu = true }
                if (!s.done) Box(Modifier.align(Alignment.End)) { Menu(menu, { menu = false }, { rename = true }, { confirmDelete = true }) }
                Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (s.done) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.clip(RoundedCornerShape(14.dp)).background(Molly.OkBg).padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                                DoneBadge(size = 16.dp); Spacer(Modifier.width(6.dp)); Text("已打卡", color = Molly.OkText, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                            s.feel?.let { Pill(it, true) }
                            Text(listOfNotNull(dayLabel(s.checkedAt!!), s.checkDistM?.let { "距離 ${distLabel(it)}" }).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                        }
                        if (s.checkNote.isNotBlank()) Text(s.checkNote, style = MaterialTheme.typography.bodyLarge)
                        Divider()
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = { sheet = true }) { Text("改相片／感覺", fontWeight = FontWeight.Bold) }
                            TextButton(onClick = { confirmUndo = true }) { Text("取消打卡", color = Molly.TextDim, fontWeight = FontWeight.Bold) }
                        }
                        Divider()
                    } else {
                        Column {
                            Text(s.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                            Text(listOf(if (s.source == "claude") "Claude 加入" else "自己加入", local(s.addedAt).format(mdhm),
                                if (s.refPhotos.isEmpty()) "沒有參考圖" else "參考圖 ${s.refPhotos.size} 張").joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Place, null, tint = Molly.Pink, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(s.address ?: "%.5f, %.5f".format(s.lat, s.lng), fontWeight = FontWeight.SemiBold)
                            if (!s.done && dist != null) Text(
                                if (near) "在附近 · ${distLabel(dist)} · 步行約 ${(dist / 70).coerceAtLeast(1)} 分鐘" else "離你 ${distLabel(dist)}",
                                color = if (near) Molly.Pink else Molly.TextDim, fontWeight = if (near) FontWeight.Bold else FontWeight.Normal, fontSize = 13.sp)
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("備註", color = Molly.Pink, fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(1f))
                            Row(Modifier.clip(RoundedCornerShape(8.dp)).clickable { editNote = true }.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.Edit, null, tint = Molly.Pink, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(4.dp))
                                Text("編輯", color = Molly.Pink, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                        }
                        Text(s.note.ifBlank { "（沒有備註）" }, style = MaterialTheme.typography.bodyLarge, color = if (s.note.isBlank()) Molly.TextDim else Molly.Text)
                    }
                    if (s.tags.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        s.tags.forEach { Pill(it, false) }
                    }
                    if (!s.done) {
                        Divider()
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("走近時提醒我", fontWeight = FontWeight.SemiBold)
                                Text(if (st.alert) "${distLabel(st.radiusM)} 內，一天最多一次" else "時間線設定裏的「走近時提醒」關了",
                                    style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                            }
                            Switch(checked = s.alert, onCheckedChange = { on -> scope.launch { repo.update(s.id) { it.copy(alert = on) } } })
                        }
                    }
                    Spacer(Modifier.height(80.dp))
                }
            }
        }
        if (!s.done) Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Molly.Bg).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedButton(onClick = { openNav(ctx, s) }, modifier = Modifier.height(52.dp)) {
                Icon(Icons.Outlined.Navigation, null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("導航", fontWeight = FontWeight.Bold)
            }
            val can = near || st.allowFar
            Button(onClick = { sheet = true }, enabled = can, modifier = Modifier.weight(1f).height(52.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Molly.Pink, contentColor = Molly.OnPink)) {
                Icon(Icons.Outlined.Flag, null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
                Text(if (can) "打卡" else if (dist != null) "還差 ${distLabel(dist - st.radiusM)}" else "定位中…", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
        }
    }

    if (sheet) CheckInSheet(c, s, onDismiss = { sheet = false })
    if (editNote) TextDialog("備註", s.note, single = false, onDismiss = { editNote = false }) { v -> scope.launch { repo.update(s.id) { it.copy(note = v) } }; editNote = false }
    if (rename) TextDialog("名稱", s.name, single = true, onDismiss = { rename = false }) { v -> if (v.isNotBlank()) scope.launch { repo.update(s.id) { it.copy(name = v) } }; rename = false }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("刪除「${s.name}」？") },
        text = { Text("參考圖" + (if (s.myPhotos.isNotEmpty()) "和你拍的 ${s.myPhotos.size} 張相片" else "") + "會一併從手機刪除。") },
        confirmButton = { TextButton(onClick = { confirmDelete = false; scope.launch { repo.delete(setOf(s.id)); onBack() } }) { Text("刪除", color = Molly.Error) } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
    )
    if (confirmUndo) AlertDialog(
        onDismissRequest = { confirmUndo = false },
        title = { Text("取消打卡？") },
        text = { Text("會變回未打卡" + (if (s.myPhotos.isNotEmpty()) "，你拍的 ${s.myPhotos.size} 張相片會刪除" else "") + "。") },
        confirmButton = { TextButton(onClick = { confirmUndo = false; scope.launch { repo.undoCheckIn(s.id) } }) { Text("取消打卡", color = Molly.Error) } },
        dismissButton = { TextButton(onClick = { confirmUndo = false }) { Text("不要") } },
    )
}

@Composable
private fun Menu(open: Boolean, onDismiss: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit) {
    DropdownMenu(expanded = open, onDismissRequest = onDismiss) {
        DropdownMenuItem(text = { Text("改名") }, onClick = { onDismiss(); onRename() })
        DropdownMenuItem(text = { Text("刪除", color = Molly.Error) }, onClick = { onDismiss(); onDelete() })
    }
}

@Composable
private fun RoundBtn(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).clip(CircleShape).background(Molly.Glass)) {
        IconButton(onClick = onClick) { Icon(icon, desc, tint = Molly.Text) }
    }
}

/** 55a: reference pictures, swipeable, with back / ⋯ floating on top. */
@Composable
private fun Hero(repo: CheckinRepository, s: CheckinSpot, onBack: () -> Unit, onMenu: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(260.dp).background(Molly.PinkContainer)) {
        if (s.refPhotos.isEmpty()) Icon(Icons.Outlined.Place, null, tint = Molly.OnPinkContainer, modifier = Modifier.align(Alignment.Center).size(72.dp))
        else {
            val pager = rememberPagerState { s.refPhotos.size }
            HorizontalPager(pager, Modifier.fillMaxSize()) { p -> CheckinPhoto(repo.file(s.refPhotos[p]), Modifier.fillMaxSize(), maxPx = 1600) }
            Text("參考圖", color = Molly.OnPinkContainer, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.BottomStart).padding(12.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xEBFFFFFF)).padding(horizontal = 10.dp, vertical = 3.dp))
            if (s.refPhotos.size > 1) {
                Text("${pager.currentPage + 1} / ${s.refPhotos.size}", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xB31F1A1D)).padding(horizontal = 10.dp, vertical = 3.dp))
                Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    s.refPhotos.indices.forEach { k ->
                        Box(Modifier.size(7.dp).clip(CircleShape).background(if (k == pager.currentPage) Color.White else Color.White.copy(alpha = 0.5f)))
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(8.dp)) {
            RoundBtn(Icons.AutoMirrored.Outlined.ArrowBack, "返回", onBack)
            Spacer(Modifier.weight(1f))
            RoundBtn(Icons.Outlined.MoreVert, "更多", onMenu)
        }
    }
}


/** 55c: reference vs mine, side by side. */
@Composable
private fun DoneHeader(repo: CheckinRepository, s: CheckinSpot) {
    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(s.refPhotos to "參考圖" + (if (s.source == "claude") "（Claude）" else ""), s.myPhotos to "我拍的 · ${local(s.checkedAt!!).format(DateTimeFormatter.ofPattern("HH:mm"))}").forEach { (list, label) ->
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val pager = rememberPagerState { list.size.coerceAtLeast(1) }
                Box(Modifier.fillMaxWidth().aspectRatio(0.875f).clip(RoundedCornerShape(14.dp)).background(Molly.SurfaceHigh), contentAlignment = Alignment.Center) {
                    if (list.isEmpty()) Text("沒有", color = Molly.TextDim)
                    else HorizontalPager(pager, Modifier.fillMaxSize()) { p -> CheckinPhoto(repo.file(list[p]), Modifier.fillMaxSize(), maxPx = 900) }
                }
                Text(label + (if (list.size > 1) " · ${pager.currentPage + 1}/${list.size}" else ""), fontSize = 12.sp, color = Molly.TextDim, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun TextDialog(title: String, initial: String, single: Boolean, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var v by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(v, { v = it }, singleLine = single, minLines = if (single) 1 else 3, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(onClick = { onSave(v.trim()) }) { Text("儲存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

// ───────────────────────── 55b check-in sheet ─────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CheckInSheet(c: AppContainer, s: CheckinSpot, onDismiss: () -> Unit) {
    val repo = c.checkins
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val photos = remember { mutableStateListOf<String>().apply { addAll(s.myPhotos) } }
    var feel by remember { mutableStateOf(s.feel) }
    var note by remember { mutableStateOf(s.checkNote) }
    var camFile by remember { mutableStateOf<File?>(null) }
    var saving by remember { mutableStateOf(false) }
    val added = remember { mutableListOf<String>() }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = camFile ?: return@rememberLauncherForActivityResult
        scope.launch { if (ok) repo.keepCameraFile(f)?.let { photos += it; added += it } else f.delete() }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(6)) { uris ->
        if (uris.isNotEmpty()) scope.launch { repo.importPhotos(uris).forEach { photos += it; added += it } }
    }
    fun cancel() { added.forEach(repo::deleteFile); onDismiss() }

    ModalBottomSheet(onDismissRequest = ::cancel, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Molly.Surface) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SpotThumb(repo, s, 44.dp, 8.dp, badge = false)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("打卡：${s.name}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val d = repo.distanceNow(s)
                    Text(listOfNotNull(dayLabel(s.checkedAt ?: System.currentTimeMillis()), d?.let { "距離 ${distLabel(it)}" }).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                }
            }
            Text("我的相片（可以不放）", color = Molly.Pink, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                photos.forEach { f ->
                    Box(Modifier.size(84.dp)) {
                        CheckinPhoto(repo.file(f), Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)), maxPx = 300)
                        Box(Modifier.align(Alignment.TopEnd).padding(4.dp).size(24.dp).clip(CircleShape).background(Color(0xB31F1A1D))
                            .clickable { photos.remove(f); if (f in added) { added.remove(f); repo.deleteFile(f) } }, contentAlignment = Alignment.Center) {
                            Icon(Icons.Outlined.Close, "移除", tint = Color.White, modifier = Modifier.size(14.dp))
                        }
                    }
                }
                AddTile(Icons.Outlined.AddAPhoto, "拍照") {
                    val f = repo.newCameraFile()
                    camFile = f
                    runCatching { camera.launch(FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)) }
                }
                AddTile(Icons.Outlined.PhotoLibrary, "相簿") { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
            }
            Text("現場感覺（可以不揀）", color = Molly.Pink, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CheckinSettings.FEELS.forEach { f -> Pill(if (f == "正") "正！" else f, feel == f) { feel = if (feel == f) null else f } }
            }
            OutlinedTextField(note, { note = it }, label = { Text("備註（可以不寫）") }, modifier = Modifier.fillMaxWidth(), singleLine = false, maxLines = 4)
            Button(
                onClick = {
                    saving = true
                    scope.launch {
                        // Pictures removed from an earlier check-in are deleted by update().
                        repo.checkIn(s.id, photos.toList(), feel, note)
                        added.clear()
                        onDismiss()
                    }
                },
                enabled = !saving,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Molly.Pink, contentColor = Molly.OnPink),
            ) { Text(if (s.done) "儲存" else "完成打卡", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
            if (!s.done) Text("沒有相片也可以直接按完成", fontSize = 12.sp, color = Molly.Muted, modifier = Modifier.align(Alignment.CenterHorizontally))
        }
    }
}

@Composable
private fun AddTile(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Column(
        Modifier.size(84.dp).clip(RoundedCornerShape(12.dp)).border(1.5.dp, Molly.ChipBorder, RoundedCornerShape(12.dp)).clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, tint = Molly.TextDim)
        Spacer(Modifier.height(4.dp))
        Text(label, fontSize = 12.sp, color = Molly.TextDim, fontWeight = FontWeight.SemiBold)
    }
}

// ───────────────────────── 55d list with multi-select ─────────────────────────

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun CheckinListScreen(c: AppContainer, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val repo = c.checkins
    val scope = rememberCoroutineScope()
    val spots by repo.spots.collectAsState()
    val fix by repo.lastFix.collectAsState()
    LaunchedEffect(Unit) { repo.refreshFix() }
    var filter by remember { mutableStateOf(0) }
    var byDistance by remember { mutableStateOf(false) }
    val selected = remember { mutableStateListOf<Long>() }
    var confirm by remember { mutableStateOf(false) }
    val selecting = selected.isNotEmpty()
    BackHandler(selecting) { selected.clear() }
    @Suppress("UNUSED_EXPRESSION") fix
    val shown = when (filter) { 1 -> spots.filter { !it.done }; 2 -> spots.filter { it.done }; else -> spots }
        .let { l -> if (byDistance) l.sortedBy { repo.distanceNow(it) ?: Int.MAX_VALUE } else l.sortedByDescending { it.addedAt } }

    Column(Modifier.fillMaxSize().background(Molly.Bg)) {
        if (selecting) TopAppBar(
            title = { Text("已選 ${selected.size} 個", fontWeight = FontWeight.Bold, color = Molly.OnPinkContainer) },
            navigationIcon = { IconButton(onClick = { selected.clear() }) { Icon(Icons.Outlined.Close, "取消選擇", tint = Molly.OnPinkContainer) } },
            actions = {
                TextButton(onClick = { val all = shown.map { it.id }; if (selected.containsAll(all)) selected.clear() else { selected.clear(); selected.addAll(all) } }) {
                    Text("全選", color = Molly.OnPinkContainer, fontWeight = FontWeight.Bold)
                }
                IconButton(onClick = { confirm = true }) { Icon(Icons.Outlined.Delete, "刪除", tint = Molly.OnPinkContainer) }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Molly.PinkContainer),
        ) else TopAppBar(
            title = { Text("打卡點", fontWeight = FontWeight.Bold) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Molly.Bg),
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Pill("全部 ${spots.size}", filter == 0) { filter = 0 }
            Pill("未打卡 ${spots.count { !it.done }}", filter == 1) { filter = 1 }
            Pill("已打卡 ${spots.count { it.done }}", filter == 2) { filter = 2 }
            Spacer(Modifier.weight(1f))
            Text(if (byDistance) "按距離 ▾" else "最近加入 ▾", fontSize = 12.sp, color = Molly.Muted,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { byDistance = !byDistance }.padding(6.dp))
        }
        if (shown.isEmpty()) Text("還沒有打卡點。叫 Claude 用 checkin_add 加就可以。", color = Molly.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(20.dp))
        LazyColumn(Modifier.weight(1f)) {
            items(shown, key = { it.id }) { s ->
                val sel = s.id in selected
                Column {
                    Divider()
                    Row(
                        Modifier.fillMaxWidth().background(if (sel) Molly.PinkTint else Color.Transparent)
                            .combinedClickable(
                                onClick = { if (selecting) { if (sel) selected.remove(s.id) else selected.add(s.id) } else onOpen("checkin/${s.id}") },
                                onLongClick = { if (!sel) selected.add(s.id) },
                            ).padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (selecting) {
                            Checkbox(sel, { on -> if (on) selected.add(s.id) else selected.remove(s.id) },
                                colors = CheckboxDefaults.colors(checkedColor = Molly.Pink))
                            Spacer(Modifier.width(4.dp))
                        }
                        SpotThumb(repo, s, 52.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(s.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val sub = if (s.done) listOfNotNull("${local(s.checkedAt!!).format(md)} 打卡", s.feel).joinToString(" · ")
                            else listOf(if (s.source == "claude") "Claude" else "自己", local(s.addedAt).format(md),
                                if (s.refPhotos.isEmpty()) "沒有參考圖" else "參考圖 ${s.refPhotos.size}").joinToString(" · ")
                            Text(sub, style = MaterialTheme.typography.bodySmall, color = Molly.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        val d = repo.distanceNow(s)
                        if (s.done) Text("已打卡", color = Molly.Ok, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        else if (d != null) Text(distLabel(d), color = Molly.TextDim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
    if (confirm) {
        val chosen = spots.filter { it.id in selected }
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("刪除 ${chosen.size} 個打卡點？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    chosen.take(12).forEach { s ->
                        Text(s.name + (if (s.done) "（已打卡" + (if (s.myPhotos.isNotEmpty()) "，連你拍的 ${s.myPhotos.size} 張相片" else "") + "）" else ""))
                    }
                    if (chosen.size > 12) Text("⋯ 還有 ${chosen.size - 12} 個", color = Molly.TextDim)
                    Text("參考圖和相片一併從手機刪除；時間線上的打卡記錄也會消失。", style = MaterialTheme.typography.bodySmall, color = Molly.Muted)
                }
            },
            confirmButton = { TextButton(onClick = { confirm = false; val ids = selected.toSet(); selected.clear(); scope.launch { repo.delete(ids) } }) { Text("刪除", color = Molly.Error) } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } },
        )
    }
}

// ───────────────────────── 55e 時間線設定 › 打卡點 ─────────────────────────

@Composable
fun CheckinSettingsSection(c: AppContainer, onOpenList: () -> Unit) {
    val repo = c.checkins
    val st by repo.settings.collectAsState()
    val spots by repo.spots.collectAsState()
    Text("打卡點", color = Molly.Pink, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 4.dp))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Molly.Surface)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("圖針小圖大小", fontWeight = FontWeight.SemiBold)
            Row(Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(20.dp)).border(1.dp, Molly.ChipBorder, RoundedCornerShape(20.dp))) {
                listOf("S" to "小", "M" to "中", "L" to "大").forEach { (k, label) ->
                    val on = st.pinSize == k
                    Box(Modifier.weight(1f).fillMaxSize().background(if (on) Molly.PinkContainer else Color.Transparent).clickable { repo.updateSettings { it.copy(pinSize = k) } },
                        contentAlignment = Alignment.Center) {
                        Text(label, fontWeight = if (on) FontWeight.Bold else FontWeight.SemiBold, color = if (on) Molly.OnPinkContainer else Molly.TextDim)
                    }
                }
            }
            // Live preview: three pins at the chosen size over a plain map-coloured strip.
            Row(Modifier.fillMaxWidth().height(96.dp).clip(RoundedCornerShape(16.dp)).background(Molly.MapBg).padding(horizontal = 24.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                val sample = spots.take(3)
                (0 until 3).forEach { i ->
                    Column(Modifier.padding(bottom = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        val s = sample.getOrNull(i)
                        Box(Modifier.size(st.pinDp.dp).clip(RoundedCornerShape((st.pinDp / 5).dp)).border(2.5.dp, Color.White, RoundedCornerShape((st.pinDp / 5).dp))) {
                            if (s != null) SpotThumb(repo, s, st.pinDp.dp, (st.pinDp / 5).dp, badge = false)
                            else Box(Modifier.fillMaxSize().background(Molly.PinkContainer))
                        }
                        Box(Modifier.size(6.dp).clip(CircleShape).background(Molly.Pink))
                    }
                }
            }
            Text("小 28 · 中 40 · 大 56；地圖拉遠時太擠的會疊成「+3」", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
        }
        Line()
        Toggle("已打卡地點常駐顯示", "開：任何一天的地圖都看到 ✓ 圖針\n關：只在打卡那天的地圖出現", st.showDone) { on -> repo.updateSettings { it.copy(showDone = on) } }
        Line()
        Toggle("未打卡地點顯示", "開：地圖上顯示未打卡的圖針\n關：地圖不顯示，只在打卡點列表看到；走近時仍會提醒", st.showTodo) { on -> repo.updateSettings { it.copy(showTodo = on) } }
        Line()
        Toggle("走近時提醒", "通知「你在 XX 附近」；模擬定位不算", st.alert) { on -> repo.updateSettings { it.copy(alert = on) } }
        Line()
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("多近才算附近", fontWeight = FontWeight.SemiBold)
                Text("提醒和打卡按鈕都用這個距離", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
            }
            val i = CheckinSettings.RADII.indexOf(st.radiusM).let { if (it < 0) 2 else it }
            OutlinedIconButton(onClick = { repo.updateSettings { it.copy(radiusM = CheckinSettings.RADII[i - 1]) } }, enabled = i > 0) { Text("−") }
            Text(distLabel(st.radiusM), color = Molly.Pink, fontWeight = FontWeight.Bold, modifier = Modifier.width(64.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            OutlinedIconButton(onClick = { repo.updateSettings { it.copy(radiusM = CheckinSettings.RADII[i + 1]) } }, enabled = i < CheckinSettings.RADII.lastIndex) { Text("+") }
        }
        Line()
        Toggle("沒在附近也可以打卡", "關：要在範圍內才按得到；開：任何地方都可以補打卡", st.allowFar) { on -> repo.updateSettings { it.copy(allowFar = on) } }
        Line()
        Row(Modifier.fillMaxWidth().clickable(onClick = onOpenList).padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("打卡點列表", fontWeight = FontWeight.SemiBold)
                Text("${spots.count { !it.done }} 個未打卡 · ${spots.count { it.done }} 個已打卡 · 長按可以多選刪除", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
            }
            Text("›", color = Molly.TextDim, fontSize = 20.sp)
        }
    }
}

@Composable
private fun Line() = Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(Molly.Outline))

@Composable
private fun Toggle(title: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** Spots for one day's map: not-done ones (if shown), done ones always or only on their day. */
fun mapPins(repo: CheckinRepository, spots: List<CheckinSpot>, st: CheckinSettings, day: java.time.LocalDate): List<app.mollyhub.ui.timeline.MapPin> =
    spots.filter { s ->
        if (s.done) st.showDone || local(s.checkedAt!!).toLocalDate() == day else st.showTodo
    }.map { s ->
        app.mollyhub.ui.timeline.MapPin(s.id, s.lat, s.lng, s.done, !s.done && repo.isNear(s),
            (s.refPhotos.firstOrNull() ?: s.myPhotos.firstOrNull())?.let(repo::file))
    }
