package app.mollyhub.ui.wish

import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Search
import androidx.compose.ui.focus.onFocusChanged
import app.mollyhub.wish.WishPrefs
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.PathParser
import app.mollyhub.AppContainer
import app.mollyhub.ui.takeover.LineIcon
import app.mollyhub.ui.theme.Molly
import app.mollyhub.ui.theme.TagColors
import app.mollyhub.wish.WishEntity
import app.mollyhub.wish.WishLove
import app.mollyhub.wish.WishMoney
import app.mollyhub.wish.WishRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private const val HEART = "M2 9.5a5.5 5.5 0 0 1 9.591-3.676.56.56 0 0 0 .818 0A5.49 5.49 0 0 1 22 9.5c0 2.29-1.5 4-3 5.5l-5.492 5.313a2 2 0 0 1-3 .019L5 15c-1.5-1.5-3-3.2-3-5.5"
private val HeartDark = Color(0xFFA3245B)
private val HeartLight = Color(0xFFF6A9C9)
private val HeartLine = Color(0xFFC93D78)

private val day = DateTimeFormatter.ofPattern("M/d")
private fun date(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(day)
private fun daysSince(ms: Long) = ((System.currentTimeMillis() - ms) / 86_400_000L).coerceAtLeast(0)
private fun daysBetween(from: Long, to: Long) = ((to - from) / 86_400_000L).coerceAtLeast(0)

/**
 * 想要程度 heart (board 49b/49c): filled from the bottom by [love] 0–100 with a dark-top → light-bottom gradient;
 * at 100 a small white highlight appears top-left. With [onChange], dragging up/down (or tapping) on it sets the fill.
 */
@Composable
fun LoveHeart(love: Int, size: Dp, modifier: Modifier = Modifier, onChange: ((Int) -> Unit)? = null) {
    val path = remember { PathParser.createPathFromPathData(HEART).asComposePath() }
    fun at(y: Float, h: Float): Int { val s = h / 24f; return (((21f * s - y) / (17.5f * s)) * 100f).toInt().coerceIn(0, 100) }
    var m = modifier.size(size)
    if (onChange != null) m = m
        .pointerInput(Unit) { detectTapGestures { onChange(at(it.y, this.size.height.toFloat())) } }
        .pointerInput(Unit) {
            detectVerticalDragGestures(onDragStart = { onChange(at(it.y, this.size.height.toFloat())) }) { ch, _ ->
                ch.consume(); onChange(at(ch.position.y, this.size.height.toFloat()))
            }
        }
    Canvas(m) {
        val s = this.size.width / 24f
        val top = (21f - 17.5f * love / 100f) * s
        scale(s, s, pivot = Offset.Zero) {
            clipRect(top = top / s) {
                drawPath(path, Brush.verticalGradient(listOf(HeartDark, HeartLight), startY = 3.5f, endY = 21f))
            }
            drawPath(path, HeartLine, style = Stroke(width = 1.6f, join = StrokeJoin.Round))
            if (love >= 98) rotate(-25f, pivot = Offset(6.6f, 8.4f)) {
                drawOval(Color.White.copy(alpha = 0.95f), topLeft = Offset(5.3f, 6.8f), size = Size(2.6f, 3.2f))
            }
        }
    }
}

/** A photo from files/wish, decoded off the main thread and downsampled. */
@Composable
private fun WishPhoto(file: File, modifier: Modifier, maxPx: Int = 1200, fit: Boolean = false) {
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
    Box(modifier.background(Molly.SurfaceHigh)) {
        bm?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = if (fit) ContentScale.Fit else ContentScale.Crop) }
    }
}

/** Cover: first photo, else the chosen icon on its colour. */
@Composable
private fun WishCover(repo: WishRepository, w: WishEntity, size: Dp, radius: Dp) {
    val first = w.photoList.firstOrNull()
    if (first != null) WishPhoto(repo.file(first), Modifier.size(size).clip(RoundedCornerShape(radius)), maxPx = 300)
    else IconCover(w.icon, w.color, Modifier.size(size).clip(RoundedCornerShape(radius)), size * 0.46f)
}

@Composable
private fun IconCover(icon: String?, color: String, modifier: Modifier, iconSize: Dp) {
    val sw = TagColors.swatches.firstOrNull { it.name == color } ?: TagColors.swatches[3]
    Box(modifier.background(sw.bg), contentAlignment = Alignment.Center) {
        LineIcon(icon ?: HEART, iconSize, sw.fg)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Bar(title: String, onBack: () -> Unit, back: androidx.compose.ui.graphics.vector.ImageVector = Icons.AutoMirrored.Outlined.ArrowBack, actions: @Composable () -> Unit = {}) {
    TopAppBar(
        title = { Text(title, fontWeight = FontWeight.Bold) },
        navigationIcon = { IconButton(onClick = onBack) { Icon(back, "返回") } },
        actions = { actions() },
    )
}

// ───────────────────────── 49f 清單 v2 ─────────────────────────

private const val SPROUT = "M7 20h10 M10 20c5.5-2.5.8-6.4 3-10 M9.5 9.4c1.1.8 1.8 2.2 2.3 3.7-2 .4-3.5.4-4.8-.3-1.2-.6-2.3-1.9-3-4.2 2.8-.5 4.4 0 5.5.8z M14.1 6a7 7 0 0 0-1.1 4c1.9-.1 3.3-.6 4.3-1.4 1-1 1.6-2.3 1.7-4.6-2.7.1-4 1-4.9 2z"
private const val PACKAGE_CHECK = "M12 22V12 M16 17l2 2 4-4 M21 11.127V8a2 2 0 0 0-1-1.729l-7-4a2 2 0 0 0-2 0l-7 4A2 2 0 0 0 3 8v8a2 2 0 0 0 1 1.729l7 4a2 2 0 0 0 1.32.24 M3.29 7 12 12l8.71-5 M7.5 4.27l8.997 5.148"

/** Category chip colour: the user's tag colour if they picked one, else a swatch by position. */
internal fun catSwatch(name: String, all: List<String>): TagColors.Swatch {
    TagColors.of(WISH_COLOR + name)?.let { return it }
    val order = listOf("粉", "藍", "綠", "紫", "橙", "青", "琥珀", "紅", "橄欖", "灰")
    val i = all.indexOf(name).coerceAtLeast(0)
    return TagColors.swatches.first { it.name == order[i % order.size] }
}

internal const val WISH_COLOR = "物:"

@Composable
internal fun CatTag(name: String, all: List<String>, big: Boolean = false) {
    val sw = catSwatch(name, all)
    Text(name, fontSize = if (big) 13.sp else 11.sp, fontWeight = if (big) FontWeight.Bold else null, color = sw.fg, modifier = Modifier.clip(RoundedCornerShape(5.dp)).background(sw.bg).padding(horizontal = 5.dp, vertical = 1.dp))
}

/** 新分類 dialog, shared by the list and the editor. */
@Composable
internal fun NewCategoryDialog(onDismiss: () -> Unit, onAdd: (String) -> Unit) {
    var t by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("新分類") },
        text = { OutlinedTextField(t, { t = it }, singleLine = true, placeholder = { Text("例如 衫褲鞋袋、家居、送禮") }, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(enabled = t.isNotBlank(), onClick = { onAdd(t.trim()) }) { Text("加") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } })
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun WishListScreen(c: AppContainer, onBack: () -> Unit, onOpen: (String) -> Unit, bought: Boolean = false, pulled: Boolean = false) {
    val wantView = !bought && !pulled
    val repo = c.wishes
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val all by repo.dao.observeAll().collectAsState(initial = null)
    var cats by remember { mutableStateOf(WishPrefs.categories(ctx)) }
    var picked by remember { mutableStateOf(setOf<String>()) }
    var byLove by remember { mutableStateOf(true) }
    var adding by remember { mutableStateOf(false) }
    var sel by remember { mutableStateOf(setOf<Long>()) }
    var tagging by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val selecting = sel.isNotEmpty()
    androidx.activity.compose.BackHandler(selecting) { sel = emptySet() }
    LaunchedEffect(Unit) { cats = WishPrefs.categories(ctx) }
    val want = all.orEmpty().filter { it.wanted }
    val got = all.orEmpty().filter { it.bought }
    val gone = all.orEmpty().filter { it.pulled }
    // Categories typed elsewhere (MCP, older items) still show up as chips.
    val shownCats = (cats + all.orEmpty().flatMap { it.categoryList }).distinct()
    val base = if (pulled) gone.sortedByDescending { it.pulledAt }
        else if (bought) got.sortedByDescending { it.boughtAt }
        else if (byLove) want.sortedWith(compareByDescending<WishEntity> { it.love }.thenByDescending { it.createdAt }) else want
    val list = if (picked.isEmpty()) base else base.filter { w -> w.categoryList.any { it in picked } }
    val total = list.sumOf { WishMoney.hkd(it.price, it.currency) ?: 0.0 }
    val chosen = all.orEmpty().filter { it.id in sel }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            if (selecting) Bar("已選 ${sel.size} 件", { sel = emptySet() }, back = Icons.Outlined.Close) {
                IconButton(onClick = { tagging = true }) { LineIcon(TAG_ICON, 22.dp, Molly.Text) }
                IconButton(onClick = { deleting = true }) { Icon(Icons.Outlined.Delete, "刪除", tint = Molly.Error) }
            } else Bar(if (pulled) "已拔草" else if (bought) "已入手" else "物慾清單", onBack) {
                // 12/15: plain icons, no count badge (a badge reads like something to act on).
                if (wantView) Box(Modifier.size(48.dp).clickable { onOpen("wish-got") }, contentAlignment = Alignment.Center) {
                    LineIcon(PACKAGE_CHECK, 24.dp, Molly.Text)
                } else if (bought) Box(Modifier.size(48.dp).clickable { onOpen("wish-pulled") }, contentAlignment = Alignment.Center) {
                    LineIcon(SPROUT, 24.dp, Molly.Text)
                }
            }
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { WishChip("全部", picked.isEmpty(), null) { picked = emptySet() } }
                items(shownCats.size) { i ->
                    val n = shownCats[i]
                    WishChip(n, n in picked, catSwatch(n, shownCats), onLongClick = { onOpen("wish-cats") }) { picked = if (n in picked) picked - n else picked + n }
                }
                if (wantView) item {
                    Box(Modifier.height(36.dp).clip(RoundedCornerShape(10.dp)).border(1.dp, Molly.Outline, RoundedCornerShape(10.dp)).clickable { adding = true }
                        .padding(horizontal = 14.dp), contentAlignment = Alignment.Center) { Text("＋", color = Molly.TextDim) }
                }
            }
            if (selecting) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                val allOn = list.isNotEmpty() && list.all { it.id in sel }
                Text(if (allOn) "全不選" else "全選", color = Molly.PinkText, fontWeight = FontWeight.Bold, fontSize = 13.sp,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { sel = if (allOn) emptySet() else list.map { it.id }.toSet() }.padding(vertical = 4.dp))
                Spacer(Modifier.weight(1f))
                Text("${chosen.size} 件 · ≈ HK$%,.0f".format(chosen.sumOf { WishMoney.hkd(it.price, it.currency) ?: 0.0 }), color = Molly.Muted, fontSize = 12.sp)
            } else Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (wantView) Text((if (byLove) "最想要" else "最近加") + " ▾", color = Molly.PinkText, fontWeight = FontWeight.Bold, fontSize = 13.sp,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { byLove = !byLove }.padding(vertical = 4.dp))
                Spacer(Modifier.weight(1f))
                Text(if (list.isEmpty()) "" else "${list.size} 件 · ${if (pulled) "慳咗" else "合共"} ≈ HK$%,.0f".format(total), color = Molly.Muted, fontSize = 12.sp)
            }
            if (all != null && list.isEmpty()) Text(
                if (pulled) "未有拔草的東西" else if (bought) "未有入手的東西" else if (picked.isNotEmpty()) "這些分類未有東西" else "想要但不急的東西，撳右下角 ＋ 慢慢寫進來",
                color = Molly.Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
            LazyColumn(Modifier.background(Molly.Bg), contentPadding = PaddingValues(bottom = 96.dp)) {
                itemsIndexed(list, key = { _, w -> w.id }) { i, w ->
                    if (i > 0) HorizontalDivider(color = Molly.Line, modifier = Modifier.padding(horizontal = 16.dp))
                    val on = w.id in sel
                    Row(
                        Modifier.fillMaxWidth().background(if (on) Molly.PinkContainer.copy(alpha = 0.45f) else Color.Transparent)
                            .combinedClickable(
                                onClick = { if (selecting) sel = if (on) sel - w.id else sel + w.id else onOpen("wish/${w.id}") },
                                onLongClick = { sel = sel + w.id },
                            ).padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (selecting) Box(Modifier.size(22.dp).clip(CircleShape).background(if (on) Molly.Pink else Color.Transparent)
                            .border(1.5.dp, if (on) Molly.Pink else Molly.Faint, CircleShape), contentAlignment = Alignment.Center) {
                            if (on) Icon(Icons.Outlined.Check, null, Modifier.size(15.dp), tint = Molly.OnPink)
                        }
                        Box(Modifier.alpha(if (w.pulled) 0.62f else 1f)) { WishCover(repo, w, 52.dp, 14.dp) }
                        // 12/15: name / 日數 + 分類 / 備註 (tags no longer sit between two lines of text).
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(w.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(when {
                                    w.bought -> "入手 ${date(w.boughtAt!!)}" + (if (w.ledgerEntryId != null) " · 連到流水賬" else "")
                                    w.pulled -> "拔草 ${date(w.pulledAt!!)} · 想要過 ${daysBetween(w.createdAt, w.pulledAt)} 日"
                                    else -> "想要咗 ${daysSince(w.createdAt)} 日"
                                }, color = Molly.Muted, fontSize = 11.sp, maxLines = 1)
                                w.categoryList.forEach { CatTag(it, shownCats) }
                            }
                            w.note?.lineSequence()?.firstOrNull { it.isNotBlank() }?.let {
                                Text(it.trim(), color = Molly.TextDim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(WishMoney.text(w.price, w.currency) ?: "—", fontWeight = FontWeight.Bold,
                                color = if (w.pulled) Molly.Muted else Color.Unspecified,
                                textDecoration = if (w.pulled) androidx.compose.ui.text.style.TextDecoration.LineThrough else null)
                            if (!w.pulled) LoveHeart(w.love, 22.dp)
                        }
                    }
                }
            }
        }
        if (wantView && !selecting) Box(
            Modifier.align(Alignment.BottomEnd).padding(20.dp).size(56.dp).clip(RoundedCornerShape(18.dp)).background(Molly.Pink).clickable { onOpen("wish/edit/0") },
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Outlined.Add, "想要", tint = Molly.OnPink) }
    }

    if (adding) NewCategoryDialog({ adding = false }) { n -> cats = (cats + n).distinct(); WishPrefs.setCategories(ctx, cats); adding = false }
    if (tagging && chosen.isNotEmpty()) WishTagSheet(chosen, shownCats, onDismiss = { tagging = false }, onNew = { n ->
        cats = (cats + n).distinct(); WishPrefs.setCategories(ctx, cats)
    }) { n, add ->
        scope.launch {
            chosen.forEach { w ->
                val l = if (add) (w.categoryList + n).distinct() else w.categoryList - n
                if (l != w.categoryList) repo.save(w.copy(categories = l.joinToString("\n")))
            }
        }
    }
    if (deleting) AlertDialog(onDismissRequest = { deleting = false }, title = { Text("刪除 ${chosen.size} 件？") },
        text = { Text(chosen.joinToString("\n") { "· " + it.name } + "\n\n刪除後不能復原。") },
        confirmButton = { TextButton(onClick = {
            deleting = false
            val gone = chosen
            sel = emptySet()
            scope.launch { gone.forEach { repo.delete(it) } }
        }) { Text("刪除", color = Molly.Error) } },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text("取消") } })
}

private const val TAG_ICON = "M12.586 2.586A2 2 0 0 0 11.172 2H4a2 2 0 0 0-2 2v7.172a2 2 0 0 0 .586 1.414l8.704 8.704a2.426 2.426 0 0 0 3.42 0l6.58-6.58a2.426 2.426 0 0 0 0-3.42z M7.5 7.5h.01"

/** 49h: categories of the selected items. ✓ all have, — some have; a tap adds to all, or takes it off all when all have it. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun WishTagSheet(items: List<WishEntity>, cats: List<String>, onDismiss: () -> Unit, onNew: (String) -> Unit, onSet: (String, Boolean) -> Unit) {
    var adding by remember { mutableStateOf(false) }
    var extra by remember { mutableStateOf(listOf<String>()) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("${items.size} 件的分類", fontWeight = FontWeight.ExtraBold, fontSize = 19.sp)
            Text("✓ 全部都有 · — 其中一些有 · 撳一下：全部加 → 全部拎走", color = Molly.TextDim, fontSize = 12.sp)
            val all = (cats + extra).distinct()
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                all.forEach { n ->
                    val have = items.count { n in it.categoryList }
                    val state = when (have) { 0 -> 0; items.size -> 2; else -> 1 }
                    val sw = catSwatch(n, all)
                    Row(Modifier.height(38.dp).clip(RoundedCornerShape(10.dp)).background(if (state == 0) Color.Transparent else sw.bg)
                        .border(1.dp, if (state == 0) Molly.Outline else sw.fg, RoundedCornerShape(10.dp))
                        .clickable { onSet(n, state != 2) }.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (state == 2) Icon(Icons.Outlined.Check, null, Modifier.size(15.dp), tint = sw.fg)
                        if (state == 1) Text("−", color = sw.fg, fontWeight = FontWeight.Bold)
                        Text(n, color = if (state == 0) Molly.Text else sw.fg, fontSize = 14.sp)
                    }
                }
                Box(Modifier.height(38.dp).clip(RoundedCornerShape(10.dp)).border(1.dp, Molly.Outline, RoundedCornerShape(10.dp)).clickable { adding = true }
                    .padding(horizontal = 12.dp), contentAlignment = Alignment.Center) { Text("＋ 新分類", color = Molly.TextDim, fontSize = 14.sp) }
            }
            Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth().height(50.dp), colors = ButtonDefaults.buttonColors(containerColor = Molly.Pink)) {
                Text("完成", color = Molly.OnPink, fontWeight = FontWeight.Bold)
            }
        }
    }
    if (adding) NewCategoryDialog({ adding = false }) { n -> extra = extra + n; onNew(n); onSet(n, true); adding = false }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WishChip(text: String, on: Boolean, sw: TagColors.Swatch?, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val bg = if (!on) Color.Transparent else sw?.bg ?: Molly.PinkContainer
    val fg = if (!on) Molly.Text else sw?.fg ?: Molly.Pink
    Row(
        Modifier.height(36.dp).clip(RoundedCornerShape(10.dp)).background(bg).border(1.dp, if (on) fg else Molly.Outline, RoundedCornerShape(10.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (on && sw != null) Icon(Icons.Outlined.Check, null, Modifier.size(16.dp), tint = fg)
        Text(text, color = fg, fontSize = 14.sp)
    }
}

// ───────────────────────── 49b 詳情 ─────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WishItemScreen(c: AppContainer, id: Long, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val repo = c.wishes
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val w by repo.dao.observe(id).collectAsState(initial = null)
    var confirmDelete by remember { mutableStateOf(false) }
    var buying by remember { mutableStateOf(false) }
    val cur = w ?: return
    var love by remember(cur.id) { mutableIntStateOf(cur.love) }
    val linked by produceState<app.mollyhub.ledger.LedgerEntryEntity?>(null, cur.ledgerEntryId) { value = cur.ledgerEntryId?.let { c.ledger.dao.get(it) } }

    Column(Modifier.fillMaxSize()) {
        Bar("", onBack) {
            IconButton(onClick = { onOpen("wish/edit/${cur.id}") }) { Icon(Icons.Outlined.Edit, "編輯") }
            IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Outlined.Delete, "刪除") }
        }
        Column(Modifier.weight(1f).background(Molly.Bg).verticalScroll(rememberScrollState()).background(Molly.Bg)) {
            val photos = cur.photoList
            if (photos.isEmpty()) IconCover(cur.icon, cur.color, Modifier.fillMaxWidth().height(240.dp), 80.dp)
            else {
                val pager = rememberPagerState { photos.size }
                // Square frame, whole photo visible (no cropping).
                Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
                    HorizontalPager(pager, Modifier.fillMaxSize()) { p -> WishPhoto(repo.file(photos[p]), Modifier.fillMaxSize(), maxPx = 1600, fit = true) }
                    if (photos.size > 1) {
                        Text("${pager.currentPage + 1} / ${photos.size}", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.align(Alignment.TopEnd).padding(12.dp).clip(RoundedCornerShape(12.dp)).background(Color(0x8C1F1A1D)).padding(horizontal = 9.dp, vertical = 3.dp))
                        Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            photos.indices.forEach { k ->
                                Box(Modifier.height(6.dp).width(if (k == pager.currentPage) 18.dp else 6.dp).clip(RoundedCornerShape(3.dp))
                                    .background(if (k == pager.currentPage) Color.White else Color.White.copy(alpha = 0.6f)))
                            }
                        }
                    }
                }
            }
            Column(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(cur.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    if (cur.categoryList.isNotEmpty()) {
                        val order = remember { WishPrefs.categories(ctx) }
                        Row(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { cur.categoryList.forEach { CatTag(it, order, big = true) } }
                    }
                    Text("${date(cur.createdAt)} 加的 · " + when {
                        cur.bought -> "入手 ${date(cur.boughtAt!!)}"
                        cur.pulled -> "拔草 ${date(cur.pulledAt!!)}"
                        else -> "想要了 ${daysSince(cur.createdAt)} 日"
                    }, color = Molly.Muted, fontSize = 12.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    LoveHeart(love, 64.dp) { v -> love = v }
                    LaunchedEffect(love) { if (love != cur.love) { kotlinx.coroutines.delay(400); repo.save(cur.copy(love = love)) } }
                    Column {
                        Text("想要程度", color = Molly.TextDim, fontSize = 12.sp)
                        Text(WishLove.label(love), color = Molly.PinkText, fontWeight = FontWeight.Bold)
                        Text("在心上上下拉，越滿越想要", color = Molly.Muted, fontSize = 11.sp)
                    }
                }
                Column {
                    InfoRow("大約價錢", (WishMoney.text(cur.price, cur.currency) ?: "—") +
                        (if (cur.currency != "HKD") WishMoney.hkd(cur.price, cur.currency)?.let { "（≈ HK$%,.0f）".format(it) } ?: "" else ""))
                    cur.link?.let { l ->
                        InfoRow("連結", l, Molly.PinkText) { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(l)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
                    }
                    InfoRow("備註", cur.note?.takeIf { it.isNotBlank() } ?: "—")
                    HorizontalDivider(color = Molly.Line)
                }
                if (cur.bought) {
                    Text("已入手 ${date(cur.boughtAt!!)}" + (linked?.let { " · 連到「${it.name}」${app.mollyhub.ui.ledger.money(it.amount, it.currency)}" } ?: ""),
                        color = Molly.TextDim, style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { scope.launch { repo.save(cur.copy(boughtAt = null, ledgerEntryId = null)) } }) { Text("復原，改回想要") }
                } else if (cur.pulled) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        LineIcon(SPROUT, 18.dp, Molly.Green)
                        Text("已拔草 ${date(cur.pulledAt!!)} · 想要過 ${daysBetween(cur.createdAt, cur.pulledAt)} 日", color = Molly.Green, fontWeight = FontWeight.Bold)
                    }
                    TextButton(onClick = { scope.launch { repo.save(cur.copy(pulledAt = null)) } }) { Text("復原，改回想要") }
                } else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { buying = true }, modifier = Modifier.weight(1f).height(52.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Molly.Pink, contentColor = Molly.OnPink),
                    ) { Text("入手了 ✓", fontWeight = FontWeight.Bold) }
                    // 49j: one tap, no confirm (it can be undone from 已拔草).
                    OutlinedButton(
                        onClick = { scope.launch { repo.save(cur.copy(pulledAt = System.currentTimeMillis())) } },
                        modifier = Modifier.height(52.dp), contentPadding = PaddingValues(horizontal = 18.dp),
                    ) {
                        LineIcon(SPROUT, 18.dp, Molly.Green)
                        Spacer(Modifier.width(4.dp))
                        Text("拔草", color = Molly.Green, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    if (buying) {
        val week by produceState(emptyList<app.mollyhub.ledger.LedgerEntryEntity>()) {
            val now = System.currentTimeMillis()
            value = c.ledger.dao.range(now - 7 * 86_400_000L, now + 60_000, 60).filter { it.direction == app.mollyhub.ledger.LedgerEntryEntity.OUT }
        }
        ModalBottomSheet(onDismissRequest = { buying = false }, containerColor = Molly.Surface) {
            Column(Modifier.padding(bottom = 24.dp)) {
                Text("連到哪一筆？（流水賬最近 7 日）", fontWeight = FontWeight.Bold, color = Molly.TextDim, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
                LazyColumn(Modifier.height(320.dp)) {
                    itemsIndexed(week, key = { _, e -> e.id }) { _, e ->
                        Row(Modifier.fillMaxWidth().clickable {
                            buying = false; scope.launch { repo.save(cur.copy(boughtAt = System.currentTimeMillis(), ledgerEntryId = e.id)) }
                        }.padding(horizontal = 20.dp, vertical = 12.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(date(e.at) + (e.category?.let { " · $it" } ?: ""), color = Molly.Muted, fontSize = 12.sp)
                            }
                            Text(app.mollyhub.ui.ledger.money(e.amount, e.currency), fontWeight = FontWeight.Bold)
                        }
                    }
                }
                HorizontalDivider(color = Molly.Line)
                Text("不連，只標記入手", color = Molly.PinkText, fontWeight = FontWeight.Bold,
                    modifier = Modifier.fillMaxWidth().clickable { buying = false; scope.launch { repo.save(cur.copy(boughtAt = System.currentTimeMillis())) } }.padding(horizontal = 20.dp, vertical = 14.dp))
            }
        }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("刪除「${cur.name}」？") }, text = { Text("相片也會一起刪除，不能復原。") },
        confirmButton = { TextButton(onClick = { confirmDelete = false; scope.launch { repo.delete(cur); onBack() } }) { Text("刪除") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
    )
}

@Composable
private fun InfoRow(label: String, value: String, color: Color = Molly.Text, onClick: (() -> Unit)? = null) {
    HorizontalDivider(color = Molly.Line)
    Row(Modifier.fillMaxWidth().let { if (onClick != null) it.clickable(onClick = onClick) else it }.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(label, color = Molly.TextDim, fontSize = 13.sp, modifier = Modifier.width(72.dp))
        Text(value, color = color, modifier = Modifier.weight(1f), maxLines = if (onClick != null) 1 else 20, overflow = TextOverflow.Ellipsis)
    }
}

// ───────────────────────── 49c 新增／編輯 ─────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WishEditScreen(c: AppContainer, id: Long, onBack: () -> Unit, onSaved: (Long) -> Unit) {
    val repo = c.wishes
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var loaded by remember { mutableStateOf(id == 0L) }
    var orig by remember { mutableStateOf<WishEntity?>(null) }
    var name by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var priceText by remember { mutableStateOf("") }
    var currency by remember { mutableStateOf("HKD") }
    var link by remember { mutableStateOf("") }
    var love by remember { mutableIntStateOf(70) }
    var icon by remember { mutableStateOf<String?>(null) }
    var color by remember { mutableStateOf("粉") }
    var photos by remember { mutableStateOf(listOf<String>()) }
    var wcats by remember { mutableStateOf(listOf<String>()) }
    var allCats by remember { mutableStateOf(WishPrefs.categories(ctx)) }
    var addingCat by remember { mutableStateOf(false) }
    var iconSheet by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf(false) }
    var readNote by remember { mutableStateOf<String?>(null) }
    val added = remember { mutableListOf<String>() }
    LaunchedEffect(id) {
        if (id != 0L) repo.dao.get(id)?.let { w ->
            orig = w; name = w.name; note = w.note.orEmpty(); priceText = w.price?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() }.orEmpty()
            currency = w.currency; link = w.link.orEmpty(); love = w.love; icon = w.icon; color = w.color; photos = w.photoList
            wcats = w.categoryList; allCats = (allCats + w.categoryList).distinct()
        }
        loaded = true
    }
    LaunchedEffect(loaded) {
        if (loaded && icon == null && orig == null) icon = withContext(Dispatchers.IO) {
            val all = app.mollyhub.takeover.LucideIcons.all(ctx).associateBy { it.name }
            WishPrefs.recent(ctx).firstNotNullOfOrNull { all[it] }?.path
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(9)) { uris ->
        if (uris.isNotEmpty()) scope.launch { val names = repo.importPhotos(uris); added += names; photos = photos + names }
    }
    if (!loaded) return

    fun leave() { added.forEach(repo::deletePhotoFile); onBack() }
    fun save() = scope.launch {
        val base = orig ?: WishEntity(name = name)
        val removed = orig?.photoList.orEmpty() - photos.toSet()
        removed.forEach(repo::deletePhotoFile)
        val newId = repo.save(base.copy(
            name = name, note = note.trim().ifBlank { null }, price = priceText.replace(",", "").toDoubleOrNull(), currency = currency,
            link = link.trim().ifBlank { null }, love = love, icon = icon, color = color, photos = photos.joinToString("\n"),
            categories = wcats.joinToString("\n"),
        ))
        onSaved(if (base.id != 0L) base.id else newId)
    }

    Column(Modifier.fillMaxSize()) {
        Bar(if (orig == null) "想要" else "編輯", onBack = ::leave, back = Icons.Outlined.Close) {
            TextButton(enabled = name.isNotBlank(), onClick = { save() }) { Text("儲存", fontWeight = FontWeight.Bold) }
        }
        Column(Modifier.weight(1f).imePadding().background(Molly.Bg).verticalScroll(rememberScrollState()).background(Molly.Bg).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Cover + photos.
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                // First cell = the cover icon; tap it (pencil badge) for the icon sheet (49d).
                item {
                    Box(Modifier.size(84.dp).clickable { iconSheet = true }) {
                        IconCover(icon, color, Modifier.fillMaxSize().clip(RoundedCornerShape(18.dp)), 38.dp)
                        Box(Modifier.align(Alignment.BottomEnd).offset(x = 4.dp, y = 4.dp).size(26.dp).clip(CircleShape).background(Molly.Pink),
                            contentAlignment = Alignment.Center) { Icon(Icons.Outlined.Edit, "揀 icon", Modifier.size(14.dp), tint = Molly.OnPink) }
                    }
                }
                itemsIndexed(photos, key = { _, p -> p }) { i, p ->
                    Box(Modifier.size(84.dp)) {
                        WishPhoto(repo.file(p), Modifier.fillMaxSize().clip(RoundedCornerShape(18.dp)), maxPx = 300)
                        Box(Modifier.align(Alignment.TopEnd).padding(4.dp).size(22.dp).clip(CircleShape).background(Color.White)
                            .clickable { photos = photos - p }, contentAlignment = Alignment.Center) { Icon(Icons.Outlined.Close, "移除相片", Modifier.size(14.dp), tint = Color(0xFF4A0F2C)) }
                        if (i == 0) Text("封面", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.align(Alignment.BottomStart).padding(6.dp).clip(RoundedCornerShape(6.dp)).background(Color(0x8C1F1A1D)).padding(horizontal = 5.dp, vertical = 1.dp))
                    }
                }
                item {
                    Column(Modifier.size(84.dp).clip(RoundedCornerShape(18.dp)).border(1.5.dp, Molly.Outline, RoundedCornerShape(18.dp))
                        .clickable { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Text("＋", fontSize = 20.sp, color = Molly.Muted); Text("相片", fontSize = 12.sp, color = Molly.Muted)
                    }
                }
            }
            Text("撳第一格揀 icon；有相片時相片優先", color = Molly.Muted, fontSize = 11.sp)

            Text("顏色", color = Molly.TextDim, style = MaterialTheme.typography.labelLarge)
            // All ten colours on one row: each takes an equal share of the width.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TagColors.swatches.forEach { s ->
                    Box(Modifier.weight(1f).aspectRatio(1f).clip(CircleShape).border(2.dp, if (s.name == color) Molly.Text else Color.Transparent, CircleShape)
                        .clickable { color = s.name }.padding(4.dp).clip(CircleShape).background(s.bg).border(2.dp, s.fg, CircleShape))
                }
            }
            OutlinedTextField(name, { name = it }, label = { Text("名稱 *") }, placeholder = { Text("想要甚麼？") }, singleLine = true, modifier = Modifier.fillMaxWidth())

            // 分類 (49f): the user's own, several allowed.
            Text("分類", color = Molly.TextDim, style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                allCats.forEach { n -> WishChip(n, n in wcats, catSwatch(n, allCats)) { wcats = if (n in wcats) wcats - n else wcats + n } }
                Box(Modifier.height(36.dp).clip(RoundedCornerShape(10.dp)).border(1.dp, Molly.Outline, RoundedCornerShape(10.dp)).clickable { addingCat = true }
                    .padding(horizontal = 12.dp), contentAlignment = Alignment.Center) { Text("＋ 新分類", color = Molly.TextDim, fontSize = 14.sp) }
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                LoveHeart(love, 64.dp) { love = it }
                Column {
                    Text("想要程度", color = Molly.TextDim, fontSize = 12.sp)
                    Text(WishLove.label(love), color = Molly.PinkText, fontWeight = FontWeight.Bold)
                    Text("按住個心上下拉", color = Molly.Muted, fontSize = 11.sp)
                }
            }

            // Price with currency.
            Text("大約價錢", color = Molly.TextDim, style = MaterialTheme.typography.labelLarge)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                var otherOpen by remember { mutableStateOf(false) }
                Row(Modifier.clip(RoundedCornerShape(16.dp)).background(Molly.SurfaceHigh).padding(2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    WishMoney.main.forEach { (code, label) -> Seg(label, currency == code) { currency = code } }
                    Box {
                        val isOther = WishMoney.main.none { it.first == currency }
                        Seg((if (isOther) currency else "其他") + " ▾", isOther) { otherOpen = true }
                        DropdownMenu(otherOpen, { otherOpen = false }) {
                            WishMoney.others.forEach { (code, label) -> DropdownMenuItem(text = { Text("$code $label") }, onClick = { currency = code; otherOpen = false }) }
                        }
                    }
                }
            }
            OutlinedTextField(priceText, { priceText = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                prefix = { Text(WishMoney.label(currency)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                supportingText = {
                    val v = priceText.replace(",", "").toDoubleOrNull()
                    Text(if (currency != "HKD" && v != null) WishMoney.hkd(v, currency)?.let { "≈ HK$%,.0f（大約匯率）".format(it) } ?: "" else "清單顯示原本貨幣，總數換成港幣")
                })

            // Link (淘寶 links can be read: name, price, photos).
            OutlinedTextField(link, { link = it; readNote = null }, label = { Text("連結") }, placeholder = { Text("貼上連結（淘寶、網店、IG…）") },
                singleLine = true, modifier = Modifier.fillMaxWidth(), leadingIcon = { Icon(Icons.Outlined.Link, null) },
                trailingIcon = {
                    if (WishRepository.isTaobao(link.trim())) TextButton(enabled = !reading, onClick = {
                        reading = true; readNote = "讀取中…（10–40 秒）"
                        scope.launch {
                            val r = runCatching { repo.readLink(link.trim()) }.getOrNull()
                            reading = false
                            if (r == null) readNote = "讀不到，可以自己填"
                            else if (r.status != "ok") {
                                r.price?.let { priceText = if (it % 1.0 == 0.0) it.toLong().toString() else it.toString(); currency = r.currency }
                                readNote = (if (r.price != null) "✓ 讀到價錢 RMB ${priceText}；" else "") + (r.note ?: "讀不到") + "，名稱同相片要自己加"
                            } else {
                                if (name.isBlank()) r.title?.let { name = it.take(60) }
                                r.price?.let { priceText = if (it % 1.0 == 0.0) it.toLong().toString() else it.toString(); currency = r.currency }
                                added += r.photos; photos = photos + r.photos
                                readNote = "✓ 淘寶：已讀到" + listOfNotNull(r.title?.let { "名稱" }, r.price?.let { "價錢" }, r.photos.size.takeIf { it > 0 }?.let { "$it 張相片" }).joinToString("、")
                            }
                        }
                    }) { Text("讀取") }
                },
                supportingText = readNote?.let { { Text(it, color = if (it.startsWith("✓")) Molly.OkText else Molly.Muted) } })

            OutlinedTextField(note, { note = it }, label = { Text("備註") }, minLines = 3, modifier = Modifier.fillMaxWidth())

            Spacer(Modifier.height(24.dp))
        }
    }
    if (addingCat) NewCategoryDialog({ addingCat = false }) { n ->
        allCats = (allCats + n).distinct(); WishPrefs.setCategories(ctx, (WishPrefs.categories(ctx) + n).distinct()); wcats = (wcats + n).distinct(); addingCat = false
    }
    if (iconSheet) IconSheet(icon, color, onDismiss = { iconSheet = false }) { icon = it; iconSheet = false }
}

/**
 * 封面 icon sheet (49d/49e): 8 常用 icons, then a search field. Focusing search lists every icon (scrolls), typing filters it.
 * Tap = use it and close. Long-press in the full list = add to 常用 (newest first, the oldest drops off).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun IconSheet(current: String?, color: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val ctx = LocalContext.current
    val sheet = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val all by produceState(emptyList<app.mollyhub.takeover.LucideIcons.Icon>()) { value = withContext(Dispatchers.IO) { app.mollyhub.takeover.LucideIcons.all(ctx) } }
    var recent by remember { mutableStateOf(WishPrefs.recent(ctx)) }
    var q by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(toast) { if (toast != null) { kotlinx.coroutines.delay(1500); toast = null } }
    val byName = remember(all) { all.associateBy { it.name } }
    val found by produceState(emptyList<app.mollyhub.takeover.LucideIcons.Icon>(), q, all) {
        value = if (q.isBlank()) all else withContext(Dispatchers.IO) { app.mollyhub.takeover.LucideIcons.search(ctx, q, limit = 400) }
    }
    val sw = TagColors.swatches.firstOrNull { it.name == color } ?: TagColors.swatches[3]
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = Molly.Surface) {
        Box {
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 20.dp).imePadding(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("封面 icon", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                Text("常用", color = Molly.TextDim, fontSize = 12.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    recent.mapNotNull { byName[it] }.forEach { ic ->
                        Box(Modifier.weight(1f).aspectRatio(1f)) { IconTile(ic.path, ic.path == current, sw, Modifier.fillMaxSize()) { onPick(ic.path) } }
                    }
                }
                OutlinedTextField(q, { q = it }, singleLine = true, modifier = Modifier.fillMaxWidth().onFocusChanged { if (it.isFocused) searching = true },
                    leadingIcon = { Icon(Icons.Outlined.Search, null) },
                    placeholder = { Text(if (searching) "打英文或中文即篩，例如 watch／錶" else "搜尋全部 icon") })
                if (searching) {
                    Text(if (q.isBlank()) "全部 icon，可以上下碌 · 長按一個加入常用" else if (found.isEmpty()) "找不到" else "${found.size} 個 · 長按一個加入常用",
                        color = Molly.TextDim, fontSize = 12.sp)
                    LazyVerticalGrid(GridCells.Fixed(8), Modifier.fillMaxWidth().height(360.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(found.size, key = { found[it].name }) { k ->
                            val ic = found[k]
                            Box(Modifier.aspectRatio(1f)) {
                                IconTile(ic.path, ic.path == current, sw, Modifier.fillMaxSize(), onLongClick = {
                                    recent = WishPrefs.pushRecent(ctx, ic.name); toast = "已加入常用"
                                }) { onPick(ic.path) }
                            }
                        }
                    }
                } else Text("撳一個 icon 即刻用，選單會自動收起。", color = Molly.Muted, fontSize = 11.sp)
            }
            toast?.let {
                Text(it, color = Color.White, fontSize = 13.sp, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp)
                    .clip(RoundedCornerShape(8.dp)).background(Color(0xE61F1A1D)).padding(horizontal = 12.dp, vertical = 6.dp))
            }
        }
    }
}

@Composable
private fun Seg(text: String, selected: Boolean, onClick: () -> Unit) {
    Text(text, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (selected) Molly.OnPinkContainer else Molly.TextDim,
        modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(if (selected) Molly.Surface else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp))
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun IconTile(path: String, selected: Boolean, sw: TagColors.Swatch, modifier: Modifier = Modifier.size(40.dp), onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    Box(
        modifier.clip(RoundedCornerShape(12.dp)).background(if (selected) sw.bg else Molly.Surface)
            .border(if (selected) 2.dp else 1.dp, if (selected) Molly.Pink else Molly.Outline, RoundedCornerShape(12.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        contentAlignment = Alignment.Center,
    ) { LineIcon(path, 20.dp, if (selected) sw.fg else Molly.TextSoft) }
}
