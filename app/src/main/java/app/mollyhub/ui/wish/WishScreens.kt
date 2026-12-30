package app.mollyhub.ui.wish

import android.content.Intent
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

/** Lucide names offered first in the cover icon grid (board 49c). */
private val PRESET_ICONS = listOf(
    "umbrella", "shopping-bag", "gift", "shirt", "gem", "flower-2", "lamp", "watch", "heart",
    "star", "book-open", "coffee", "sofa", "headphones", "camera", "palette", "glasses", "cake",
)

private val day = DateTimeFormatter.ofPattern("M/d")
private fun date(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(day)
private fun daysSince(ms: Long) = ((System.currentTimeMillis() - ms) / 86_400_000L).coerceAtLeast(0)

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

// ───────────────────────── 49a 清單 ─────────────────────────

@Composable
fun WishListScreen(c: AppContainer, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val repo = c.wishes
    val all by repo.dao.observeAll().collectAsState(initial = null)
    var tab by remember { mutableStateOf("want") }
    var byLove by remember { mutableStateOf(true) }
    val want = all.orEmpty().filter { !it.bought && !it.pulled }
    val dropped = all.orEmpty().filter { it.pulled }
    val got = all.orEmpty().filter { it.bought }
    val list = if (tab == "want") (if (byLove) want.sortedWith(compareByDescending<WishEntity> { it.love }.thenBy { it.createdAt }) else want)
        else if (tab == "got") got.sortedByDescending { it.boughtAt } else dropped.sortedByDescending { it.pulledAt }

    Column(Modifier.fillMaxSize()) {
        Bar("物慾清單", onBack) { TextButton(onClick = { onOpen("wish/edit/0") }) { Text("＋ 想要", fontWeight = FontWeight.Bold) } }
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(tab == "want", { tab = "want" }, label = { Text("想要 ${want.size}") })
            FilterChip(tab == "got", { tab = "got" }, label = { Text("已入手 ${got.size}") })
            FilterChip(tab == "pulled", { tab = "pulled" }, label = { Text("拔草 ${dropped.size}") })
            Spacer(Modifier.weight(1f))
            if (tab == "want") TextButton(onClick = { byLove = !byLove }) { Text((if (byLove) "最想要" else "最近加") + " ⇅", color = Molly.TextDim) }
        }
        val total = (if (tab == "want") want else got).sumOf { WishMoney.hkd(it.price, it.currency) ?: 0.0 }
        Text(
            if (tab == "want") (if (want.isEmpty()) "想要但不急的東西，慢慢寫進來" else "加起來大約 HK$%,.0f · 不急，慢慢來".format(total))
            else if (tab == "got") "入手了 ${got.size} 件 · 大約 HK$%,.0f".format(total) else "拔草了 ${dropped.size} 件",
            color = Molly.Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
        )
        LazyColumn(Modifier.background(Molly.Bg), contentPadding = PaddingValues(bottom = 24.dp)) {
            itemsIndexed(list, key = { _, w -> w.id }) { i, w ->
                if (i > 0) HorizontalDivider(color = Molly.Line, modifier = Modifier.padding(horizontal = 16.dp))
                Row(
                    Modifier.fillMaxWidth().clickable { onOpen("wish/${w.id}") }.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(Modifier.let { if (w.bought) it else it }) { WishCover(repo, w, 56.dp, 14.dp) }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(w.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(w.note?.takeIf { it.isNotBlank() } ?: "（沒有備註）", color = Molly.TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (w.bought) "入手 ${date(w.boughtAt!!)}" + (if (w.ledgerEntryId != null) " · 連到流水賬" else "") else if (w.pulled) "拔草 ${date(w.pulledAt!!)}" else "想要了 ${daysSince(w.createdAt)} 日",
                            color = Molly.Muted, fontSize = 11.sp)
                    }
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(WishMoney.text(w.price, w.currency) ?: "—", fontWeight = FontWeight.Bold)
                        LoveHeart(w.love, 22.dp)
                    }
                }
            }
        }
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
                    Text("${date(cur.createdAt)} 加的 · " + if (cur.bought) "入手 ${date(cur.boughtAt!!)}" else if (cur.pulled) "拔草 ${date(cur.pulledAt!!)}" else "想要了 ${daysSince(cur.createdAt)} 日", color = Molly.Muted, fontSize = 12.sp)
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
                if (!cur.bought) TextButton(onClick = { scope.launch { repo.save(cur.copy(pulledAt = if (cur.pulled) null else System.currentTimeMillis())) } }) {
                    Text(if (cur.pulled) "改回想要" else "拔草（不想要了）")
                }
                if (cur.categoryList.isNotEmpty()) Text(cur.categoryList.joinToString(" · "), color = Molly.TextDim, fontSize = 12.sp)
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
                } else Button(
                    onClick = { buying = true }, modifier = Modifier.fillMaxWidth().height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Molly.Pink, contentColor = Molly.OnPink),
                ) { Text("入手了 ✓", fontWeight = FontWeight.Bold) }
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
    var reading by remember { mutableStateOf(false) }
    var readNote by remember { mutableStateOf<String?>(null) }
    val added = remember { mutableListOf<String>() }
    LaunchedEffect(id) {
        if (id != 0L) repo.dao.get(id)?.let { w ->
            orig = w; name = w.name; note = w.note.orEmpty(); priceText = w.price?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() }.orEmpty()
            currency = w.currency; link = w.link.orEmpty(); love = w.love; icon = w.icon; color = w.color; photos = w.photoList
        }
        loaded = true
    }
    val presets by produceState(emptyList<app.mollyhub.takeover.LucideIcons.Icon>()) {
        value = withContext(Dispatchers.IO) {
            val all = app.mollyhub.takeover.LucideIcons.all(ctx).associateBy { it.name }
            PRESET_ICONS.mapNotNull { all[it] }
        }
    }
    LaunchedEffect(presets) { if (icon == null && orig == null) presets.firstOrNull()?.let { icon = it.path } }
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
                if (photos.isEmpty()) item { IconCover(icon, color, Modifier.size(84.dp).clip(RoundedCornerShape(18.dp)), 38.dp) }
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
            Text(if (photos.isEmpty()) "未有看得上的款？用 icon＋顏色做封面；加了相片就相片優先" else "第一張做封面；相片在詳情頁可以左右掃",
                color = Molly.Muted, fontSize = 11.sp)

            // Cover icon + colour, laid out like 通知「編輯分類」.
            Text("封面 icon（未有相片時用）", color = Molly.TextDim, style = MaterialTheme.typography.labelLarge)
            val sw = TagColors.swatches.firstOrNull { it.name == color } ?: TagColors.swatches[3]
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                presets.forEach { ic -> IconTile(ic.path, ic.path == icon, sw) { icon = ic.path } }
            }
            var lq by remember { mutableStateOf("") }
            val found by produceState(emptyList<app.mollyhub.takeover.LucideIcons.Icon>(), lq) {
                value = withContext(Dispatchers.IO) { app.mollyhub.takeover.LucideIcons.search(ctx, lq) }
            }
            OutlinedTextField(lq, { lq = it }, label = { Text("搜尋更多 icon（Lucide）") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("例如 umbrella、ring、雨傘") },
                supportingText = { Text(if (lq.isBlank()) "英文名或標籤最準，也認得一些中文字" else if (found.isEmpty()) "找不到" else "${found.size} 個結果") })
            if (lq.isNotBlank() && found.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                found.forEach { ic -> IconTile(ic.path, ic.path == icon, sw) { icon = ic.path } }
            }
            Text("顏色", color = Molly.TextDim, style = MaterialTheme.typography.labelLarge)
            // All ten colours on one row: each takes an equal share of the width.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TagColors.swatches.forEach { s ->
                    Box(Modifier.weight(1f).aspectRatio(1f).clip(CircleShape).border(2.dp, if (s.name == color) Molly.Text else Color.Transparent, CircleShape)
                        .clickable { color = s.name }.padding(4.dp).clip(CircleShape).background(s.bg).border(2.dp, s.fg, CircleShape))
                }
            }
            OutlinedTextField(name, { name = it }, label = { Text("名稱 *") }, placeholder = { Text("想要甚麼？") }, singleLine = true, modifier = Modifier.fillMaxWidth())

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
}

@Composable
private fun Seg(text: String, selected: Boolean, onClick: () -> Unit) {
    Text(text, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (selected) Molly.OnPinkContainer else Molly.TextDim,
        modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(if (selected) Molly.Surface else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp))
}

@Composable
private fun IconTile(path: String, selected: Boolean, sw: TagColors.Swatch, onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(if (selected) sw.bg else Molly.Surface)
            .border(if (selected) 2.dp else 1.dp, if (selected) Molly.Pink else Molly.Outline, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { LineIcon(path, 20.dp, if (selected) sw.fg else Molly.TextSoft) }
}
