package app.mollyhub.ui.wish

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DragIndicator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mollyhub.AppContainer
import app.mollyhub.ui.common.SwatchPicker
import app.mollyhub.ui.theme.Molly
import app.mollyhub.ui.theme.TagColors
import app.mollyhub.wish.WishPrefs
import kotlinx.coroutines.launch

/** 49i 物慾分類: tap to rename / recolour / delete, drag ⋮⋮ to reorder (the list's chip row follows). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WishCategoriesScreen(c: AppContainer, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val repo = c.wishes
    val all by repo.dao.observeAll().collectAsState(initial = null)
    var cats by remember { mutableStateOf(WishPrefs.categories(ctx)) }
    // Categories that only live on items (MCP, older items) join the saved order once.
    LaunchedEffect(all) {
        val used = all.orEmpty().flatMap { it.categoryList }
        val merged = (cats + used).distinct()
        if (merged != cats) { cats = merged; WishPrefs.setCategories(ctx, merged) }
    }
    var open by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<String?>(null) }
    var dragging by remember { mutableStateOf<String?>(null) }
    var dragY by remember { mutableFloatStateOf(0f) }
    val rowPx = with(LocalDensity.current) { 56.dp.toPx() }
    val curCats by rememberUpdatedState(cats)

    fun rename(old: String, new: String) {
        val n = new.trim()
        if (n.isBlank() || n == old) return
        cats = cats.map { if (it == old) n else it }.distinct(); WishPrefs.setCategories(ctx, cats)
        TagColors.of(WISH_COLOR + old)?.let { TagColors.set(ctx, WISH_COLOR + n, it.name) }
        scope.launch {
            all.orEmpty().filter { old in it.categoryList }.forEach { w ->
                repo.save(w.copy(categories = w.categoryList.map { if (it == old) n else it }.distinct().joinToString("\n")))
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("物慾分類", fontWeight = FontWeight.Bold) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回") } },
            actions = { IconButton(onClick = { adding = true }) { Icon(Icons.Outlined.Add, "新分類") } },
        )
        Column(Modifier.weight(1f).imePadding().verticalScroll(rememberScrollState(), enabled = dragging == null)) {
            if (cats.isEmpty()) Text("還沒有分類，撳右上 ＋ 加一個。", color = Molly.Muted, fontSize = 13.sp, modifier = Modifier.padding(20.dp))
            cats.forEach { n ->
                key(n) {
                    val isDrag = dragging == n
                    val count = all.orEmpty().count { n in it.categoryList }
                    Column(Modifier.fillMaxWidth()
                        .graphicsLayer { translationY = if (isDrag) dragY else 0f }
                        .then(if (isDrag) Modifier.shadow(8.dp) else Modifier)
                        .background(if (open == n) Molly.PinkContainer.copy(alpha = 0.35f) else Molly.Bg)) {
                        Row(Modifier.fillMaxWidth().height(56.dp).clickable { open = if (open == n) null else n }.padding(start = 16.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            CatTag(n, cats, big = true)
                            Spacer(Modifier.weight(1f))
                            Text("$count 件", color = Molly.TextDim, fontSize = 12.sp)
                            Icon(Icons.Outlined.DragIndicator, "拖動排序", tint = Molly.Faint, modifier = Modifier.padding(start = 4.dp).size(48.dp).padding(12.dp)
                                .pointerInput(Unit) {
                                    detectDragGestures(
                                        onDragStart = { open = null; dragging = n; dragY = 0f },
                                        onDragEnd = { dragging = null; dragY = 0f; WishPrefs.setCategories(ctx, curCats) },
                                        onDragCancel = { dragging = null; dragY = 0f; WishPrefs.setCategories(ctx, curCats) },
                                    ) { change, d ->
                                        change.consume()
                                        dragY += d.y
                                        val l = curCats
                                        val i = l.indexOf(n)
                                        if (dragY > rowPx / 2 && i < l.lastIndex) {
                                            cats = l.toMutableList().apply { add(i + 1, removeAt(i)) }; dragY -= rowPx
                                        } else if (dragY < -rowPx / 2 && i > 0) {
                                            cats = l.toMutableList().apply { add(i - 1, removeAt(i)) }; dragY += rowPx
                                        }
                                    }
                                })
                        }
                        if (open == n) {
                            var name by remember(n) { mutableStateOf(n) }
                            Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("名稱", color = Molly.TextDim, fontSize = 12.sp)
                                OutlinedTextField(name, { name = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                Text("顏色", color = Molly.TextDim, fontSize = 12.sp)
                                SwatchPicker(WISH_COLOR + n, size = 40.dp)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    TextButton(onClick = { deleting = n }) { Text("刪除分類", color = Molly.Error, fontWeight = FontWeight.Bold) }
                                    Spacer(Modifier.weight(1f))
                                    TextButton(onClick = { rename(n, name); open = null }) { Text("完成", color = Molly.PinkText, fontWeight = FontWeight.Bold) }
                                }
                            }
                        }
                        HorizontalDivider(color = Molly.Line)
                    }
                }
            }
            Text("撳一個分類展開改名同顏色；按住右邊 ⋮⋮ 上下拖排序，清單頂 chip 跟住呢個次序。刪除分類唔會刪東西。",
                color = Molly.Muted, fontSize = 12.sp, modifier = Modifier.padding(20.dp))
        }
    }

    if (adding) NewCategoryDialog({ adding = false }) { n -> cats = (cats + n).distinct(); WishPrefs.setCategories(ctx, cats); adding = false; open = n }
    deleting?.let { n ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("刪除分類「$n」？") }, text = { Text("東西本身不會刪，只是不再屬於這個分類。") },
            confirmButton = { TextButton(onClick = {
                deleting = null; open = null
                cats = cats - n; WishPrefs.setCategories(ctx, cats)
                scope.launch { all.orEmpty().filter { n in it.categoryList }.forEach { w -> repo.save(w.copy(categories = (w.categoryList - n).joinToString("\n"))) } }
            }) { Text("刪除", color = Molly.Error) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } })
    }
}
