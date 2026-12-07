package app.mollyhub.ui.ledger

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mollyhub.AppContainer
import app.mollyhub.data.LedgerConfig
import app.mollyhub.ui.common.FootNote
import app.mollyhub.ui.common.Label
import app.mollyhub.ui.common.SubPage
import app.mollyhub.ui.theme.Molly
import app.mollyhub.ui.theme.TagColors
import kotlinx.coroutines.launch

/** 分類與標籤 (board 41b): every tag in one place; tap one to pick its colour. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LedgerCategoriesScreen(c: AppContainer, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cfg by c.features.ledger.collectAsState(initial = LedgerConfig())
    val items by c.food.dao.observeItems().collectAsState(initial = emptyList())
    val use by produceState(emptyMap<String, Int>()) { value = c.ledger.dao.categoryUse().associate { it.name to it.n } }
    val foodTypes = items.mapNotNull { it.type?.substringBefore("、") }.groupingBy { it }.eachCount()
    var sel by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf("") }
    var notionMsg by remember { mutableStateOf<String?>(null) }

    @Composable
    fun Chip(key: String, label: String, colors: Pair<Color, Color>, dot: Boolean = false) {
        val on = sel == key
        Row(Modifier.height(30.dp).clip(RoundedCornerShape(8.dp)).background(if (dot) Color.Transparent else colors.first)
            .border(2.dp, if (on) Molly.Text else if (dot) Molly.Line else Color.Transparent, RoundedCornerShape(8.dp))
            .clickable { sel = key }.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (dot) Box(Modifier.size(9.dp).clip(CircleShape).background(colors.second))
            Text(label, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (dot) Molly.Text else colors.second)
        }
    }

    SubPage("分類與標籤", onBack) {
        Label("收付款分類", "點一下改顏色")
        FlowRow(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            cfg.categories.forEach { Chip(it, it, LedgerColors.category(it)) }
        }
        Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(adding, { adding = it }, singleLine = true, placeholder = { Text("新增分類") }, modifier = Modifier.weight(1f))
            TextButton(enabled = adding.isNotBlank(), onClick = {
                val n = adding.trim()
                scope.launch { c.features.updateLedger { it.copy(categories = (it.categories + n).distinct()) } }
                adding = ""
            }) { Text("加") }
        }
        TextButton(onClick = {
            scope.launch {
                notionMsg = runCatching { c.notion.ledgerOptions() }.getOrNull()?.let { (kinds, _) ->
                    if (kinds.isEmpty()) "Notion 資料庫沒有分類欄（Kind）"
                    else { c.features.updateLedger { it.copy(categories = (it.categories + kinds).distinct()) }; "已從 Notion 加入 ${kinds.size} 個分類" }
                } ?: "讀不到 Notion 流水賬資料庫"
            }
        }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("從 Notion 讀取", color = Molly.Pink) }
        notionMsg?.let { FootNote(it) }

        if (foodTypes.isNotEmpty()) {
            Label("飲食類別", "來自 Notion Food List")
            FlowRow(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                foodTypes.keys.sorted().forEach { Chip("食:$it", it, LedgerColors.foodType(it)) }
            }
        }
        Label("健康程度", "食物前的小圓點")
        Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("健:健康", "健康", Color.Transparent to LedgerColors.Healthy, dot = true)
            Chip("健:垃圾", "垃圾", Color.Transparent to LedgerColors.Junk, dot = true)
        }

        val key = sel
        if (key != null) {
            val name = key.substringAfter(":")
            val isMoney = ':' !in key
            HorizontalDivider(color = Molly.Line, modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp))
            Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val (bg, fg) = when {
                    key.startsWith("食:") -> LedgerColors.foodType(name)
                    key.startsWith("健:") -> Molly.SurfaceHigh to (if (name == "健康") LedgerColors.Healthy else LedgerColors.Junk)
                    else -> LedgerColors.category(name)
                }
                Text(name, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = fg,
                    modifier = Modifier.clip(RoundedCornerShape(9.dp)).background(bg).padding(horizontal = 14.dp, vertical = 6.dp))
                Text(when {
                    isMoney -> "用在 ${use[name] ?: 0} 筆"
                    key.startsWith("食:") -> "用在 ${foodTypes[name] ?: 0} 樣食物"
                    else -> "食物前的圓點和月曆色階"
                }, fontSize = 12.sp, color = Molly.TextSoft, modifier = Modifier.weight(1f))
                if (isMoney) OutlinedButton(onClick = {
                    scope.launch { c.features.updateLedger { it.copy(categories = it.categories - name) } }; sel = null
                }) { Text("移除", color = Molly.Error) }
            }
            Text("顏色", fontSize = 12.sp, color = Molly.Muted, modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 8.dp))
            val cur = TagColors.of(key)?.name
            FlowRow(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp), maxItemsInEachRow = 5) {
                TagColors.swatches.forEach { w ->
                    Box(Modifier.size(44.dp).clip(CircleShape).background(w.bg)
                        .border(if (cur == w.name) 3.dp else 0.dp, if (cur == w.name) Molly.Text else Color.Transparent, CircleShape)
                        .clickable { TagColors.set(context, key, w.name) }, contentAlignment = Alignment.Center) {
                        Box(Modifier.size(18.dp).clip(CircleShape).background(w.fg))
                    }
                }
            }
            FootNote("改了之後，流水賬列表、支出分佈、月曆都會跟著變。淺色模式會自動換成同色系的淺色版。移除分類不會改已記的流水賬。")
        }
        Spacer(Modifier.width(1.dp))
    }
}
