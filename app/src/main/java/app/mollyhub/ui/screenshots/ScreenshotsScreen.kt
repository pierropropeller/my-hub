package app.mollyhub.ui.screenshots

import android.content.Intent
import android.graphics.BitmapFactory
import android.provider.Settings
import android.util.LruCache
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.ViewWeek
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.HideImage
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.mollyhub.screenshots.ScreenshotEntity
import app.mollyhub.ui.common.EmptyState
import app.mollyhub.ui.common.Permissions
import app.mollyhub.ui.common.WeekStrip
import app.mollyhub.ui.theme.Molly
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val thumbs = LruCache<String, ImageBitmap>(80)

private fun decode(path: String, maxSide: Int): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
    return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
}

@Composable
private fun rememberImage(path: String?, maxSide: Int): ImageBitmap? {
    val key = "$path@$maxSide"
    val img by produceState(thumbs.get(key), path) {
        if (value == null && path != null && File(path).exists()) {
            value = withContext(Dispatchers.IO) { decode(path, maxSide) }?.also { if (maxSide <= 400) thumbs.put(key, it) }
        }
    }
    return img
}

private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
fun triggerLabel(t: String) = when (t) { "open" -> "開啟時"; "interval" -> "定時"; "daily" -> "每日"; else -> "手動" }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ScreenshotsScreen(vm: ScreenshotsViewModel, snackbar: SnackbarHostState, onOpenRules: () -> Unit, onOpenText: (Long) -> Unit = {}) {
    val s by vm.state.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var serviceOn by remember { mutableStateOf(Permissions.screenshotServiceEnabled(context)) }
    LifecycleResumeEffect(Unit) { serviceOn = Permissions.screenshotServiceEnabled(context); onPauseOrDispose { } }
    var viewing by remember { mutableStateOf<ScreenshotEntity?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val selecting = s.selection.isNotEmpty()
    var monthMode by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        if (selecting) {
            TopAppBar(
                title = { Text("已選 ${s.selection.size} 張") },
                navigationIcon = { IconButton(onClick = vm::clearSelection) { Icon(Icons.Outlined.Close, "取消") } },
                actions = {
                    IconButton(onClick = vm::selectAll) { Icon(Icons.Outlined.SelectAll, "全選") }
                    IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Outlined.Delete, "刪除") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Molly.PinkContainer),
            )
        } else {
            TopAppBar(
                title = { app.mollyhub.ui.nav.SourceTitle(app.mollyhub.ui.nav.Source.SHOTS) },
                actions = {
                    IconButton(onClick = { vm.showMonth(java.time.YearMonth.from(s.date)); monthMode = true }) {
                        Icon(Icons.Outlined.CalendarMonth, "月曆")
                    }
                    IconButton(onClick = onOpenRules) { Icon(Icons.Outlined.Tune, "截圖規則") }
                },
            )
        }
        if (monthMode && !selecting) {
            val max = (s.monthCounts.values.maxOrNull() ?: 0).toFloat()
            app.mollyhub.ui.common.CalendarSheet(
                month = s.month, selected = s.date, onMonth = vm::showMonth,
                cell = { d -> s.monthCounts[d].let { v -> app.mollyhub.ui.common.CalCell(v?.let { "$it 張" } ?: "", app.mollyhub.ui.common.pinkTint((v ?: 0).toFloat(), max)) } },
                extremes = app.mollyhub.ui.common.extremes(s.monthCounts, "最多", "最少") { "$it 張" },
                note = "格子越粉當日截圖越多，今日未完不計。",
                onPick = { d -> vm.selectDate(d); monthMode = false }, onDismiss = { monthMode = false },
            )
        }
        WeekStrip(s.date, s.dayCounts, onPick = vm::selectDate, onVisible = vm::stripVisible)
        if (s.apps.size > 1) {
            androidx.compose.foundation.lazy.LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(s.apps.size) { i ->
                    val (p, label, n) = s.apps[i]
                    val on = s.app == p
                    androidx.compose.foundation.layout.Row(
                        Modifier.clip(RoundedCornerShape(10.dp)).background(if (on) Molly.PinkContainer else Molly.Surface)
                            .clickable { vm.pickApp(p) }.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        app.mollyhub.ui.common.AppIcon(p, size = 20.dp)
                        Spacer(Modifier.width(6.dp))
                        Text("$label $n", style = MaterialTheme.typography.labelMedium, color = if (on) Molly.OnPinkContainer else Molly.Text)
                    }
                }
            }
        }

        if (!serviceOn) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Molly.SurfaceHigh),
                modifier = Modifier.fillMaxWidth().padding(16.dp, 8.dp),
            ) {
                Column(Modifier.padding(14.dp)) {
                    Text("需要開啟無障礙服務", fontWeight = FontWeight.SemiBold)
                    Text("自動截圖靠「MollyHub 自動截圖」無障礙服務運作。開啟後再到右上角設定規則。",
                        style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                    Spacer(Modifier.height(8.dp))
                    val openA11y = app.mollyhub.ui.common.rememberAccessibilityOpener()
                    Button(onClick = openA11y) { Text("前往開啟") }
                }
            }
        }

        if (s.showToggle && !selecting) ShotTextToggle(s.mode, s.items.size, s.texts.size, vm::setMode)
        if (s.showText) {
            ScreenTextList(s.texts, onOpenText)
        } else if (s.items.isEmpty()) {
            EmptyState(icon = Icons.Outlined.PhotoLibrary, title = "這天沒有截圖", body = "在右上角設定哪些 App 開啟時、每隔幾分鐘或每天幾點自動截圖。")
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                contentPadding = PaddingValues(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(s.items, key = { it.id }) { shot ->
                    val sel = shot.id in s.selection
                    Column(
                        Modifier.combinedClickable(
                            onClick = { if (selecting) vm.toggle(shot.id) else viewing = shot },
                            onLongClick = { vm.toggle(shot.id) },
                        ),
                    ) {
                        Box(
                            Modifier.fillMaxWidth().aspectRatio(9f / 16f).clip(RoundedCornerShape(10.dp)).background(Molly.Surface)
                                .then(if (sel) Modifier.border(2.dp, Molly.Pink, RoundedCornerShape(10.dp)) else Modifier),
                            contentAlignment = Alignment.Center,
                        ) {
                            val img = rememberImage(shot.path, 360)
                            if (img != null) Image(img, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            else if (shot.path == null) Icon(Icons.Outlined.HideImage, "只剩 Notion 上的副本", tint = Molly.TextDim)
                            if (sel) Icon(Icons.Outlined.CheckCircle, null, tint = Molly.Pink,
                                modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(22.dp))
                        }
                        Text(timeFmt.format(Date(shot.takenAt)) + (offsetLabel(shot)?.let { " · $it" } ?: ""),
                            style = MaterialTheme.typography.labelSmall, color = Molly.TextDim, maxLines = 1,
                            modifier = Modifier.padding(top = 3.dp))
                    }
                }
            }
        }
    }

    viewing?.let { shot -> Viewer(shot) { viewing = null } }

    if (confirmDelete) {
        val n = s.selection.size
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("刪除 $n 張截圖？") },
            text = { Text("「只刪手機」會保留 Notion 上的副本；「兩邊都刪」連 Notion 裡的圖片也一起移除，無法復原。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    vm.delete(true) { scope.launch { snackbar.showSnackbar("已刪除 $it 張（手機與 Notion）") } }
                }) { Text("兩邊都刪", color = Molly.Warn) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { confirmDelete = false }) { Text("取消") }
                    TextButton(onClick = {
                        confirmDelete = false
                        vm.delete(false) { scope.launch { snackbar.showSnackbar("已從手機刪除 $it 張") } }
                    }) { Text("只刪手機") }
                }
            },
        )
    }
}

@Composable
private fun Viewer(shot: ScreenshotEntity, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Molly.Bg).verticalScroll(rememberScrollState())) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, "關閉") }
                Column(Modifier.weight(1f)) {
                    Text(shot.appLabel ?: shot.packageName ?: "?", fontWeight = FontWeight.SemiBold)
                    Text("${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(shot.takenAt))} · ${triggerLabel(shot.trigger)}" +
                        (offsetLabel(shot)?.let { "（開啟後 $it）" } ?: "") +
                        if (shot.notionSyncedAt != null && shot.notionSyncedAt > 0) " · 已同步 Notion" else "",
                        style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                }
            }
            val img = rememberImage(shot.path, 1600)
            if (img != null) Image(img, null, contentScale = ContentScale.FillWidth, modifier = Modifier.fillMaxWidth())
            else Text("手機上的檔案已刪除。", color = Molly.TextDim, modifier = Modifier.padding(16.dp))
            if (!shot.ocrText.isNullOrBlank()) {
                Text("辨識文字", color = Molly.Pink, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(16.dp, 16.dp, 16.dp, 4.dp))
                SelectionContainer { Text(shot.ocrText, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
            }
            if (!shot.screenText.isNullOrBlank()) {
                Text("畫面文字", color = Molly.Pink, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(16.dp, 16.dp, 16.dp, 4.dp))
                SelectionContainer { Text(shot.screenText, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}

/** "+0.5s" for shots taken when an app opened. */
private fun offsetLabel(shot: ScreenshotEntity): String? {
    val opened = shot.openedAt ?: return null
    val s = (shot.takenAt - opened).coerceAtLeast(0) / 1000.0
    return "+" + "%.1f".format(s).removeSuffix(".0") + "s"
}
