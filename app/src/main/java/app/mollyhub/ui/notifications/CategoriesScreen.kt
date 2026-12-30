package app.mollyhub.ui.notifications

import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.heightIn
import app.mollyhub.data.AppEntity
import app.mollyhub.data.CategoryEntity
import app.mollyhub.data.DefaultCategories
import app.mollyhub.data.NotificationRepository
import app.mollyhub.data.SettingsStore
import app.mollyhub.ui.common.AppIcon
import app.mollyhub.ui.theme.Molly
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoriesScreen(repo: NotificationRepository, settings: SettingsStore, onBack: () -> Unit) {
    val categories by repo.observeCategories().collectAsState(initial = emptyList())
    val apps by repo.observeApps().collectAsState(initial = emptyList())
    val recordUnc by settings.recordUncategorized.collectAsState(initial = true)
    val scope = rememberCoroutineScope()

    var expanded by remember { mutableStateOf<Long?>(null) }
    var renaming by remember { mutableStateOf<CategoryEntity?>(null) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<CategoryEntity?>(null) }
    var moving by remember { mutableStateOf<AppEntity?>(null) }

    val appsByCat = apps.groupBy { it.manualCategoryId ?: it.autoCategoryId }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("通知分類") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回") } },
            actions = { IconButton(onClick = { adding = true }) { Icon(Icons.Outlined.Add, "新增分類") } },
        )
        LazyColumn(Modifier.imePadding(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Text(
                    "分類順序：你手動指定的 App → 通知本身的系統分類 → App 在商店的分類 → 未分類。把 App 移到別的分類時，它過去的通知也會一起移過去。",
                    style = MaterialTheme.typography.bodySmall, color = Molly.TextDim,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            items(categories, key = { it.id }) { c ->
                val list = appsByCat[c.id].orEmpty()
                val isUnc = c.systemKey == DefaultCategories.UNCATEGORIZED
                Column {
                    Row(
                        Modifier.fillMaxWidth().clickable { expanded = if (expanded == c.id) null else c.id }
                            .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            val (tbg, tfg) = app.mollyhub.ui.common.notifTagColors(c.id)
                            Text(c.name, style = MaterialTheme.typography.titleSmall, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = tfg,
                                modifier = Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).background(tbg).padding(horizontal = 10.dp, vertical = 3.dp))
                            Text("${list.size} 個 App", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                        }
                        IconButton(onClick = { renaming = c }) { Icon(Icons.Outlined.Edit, "重新命名", tint = Molly.TextDim) }
                        if (!isUnc) IconButton(onClick = { deleting = c }) { Icon(Icons.Outlined.Delete, "刪除分類", tint = Molly.TextDim) }
                        Icon(if (expanded == c.id) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, tint = Molly.TextDim)
                    }
                    if (expanded == c.id) {
                        Text("標籤顏色", style = MaterialTheme.typography.labelMedium, color = Molly.Muted, modifier = Modifier.padding(start = 32.dp, top = 4.dp, bottom = 8.dp))
                        app.mollyhub.ui.common.SwatchPicker("通:${c.id}", Modifier.padding(start = 32.dp, end = 16.dp, bottom = 8.dp), size = 36.dp)
                        ToggleRow("同步到 Notion", "接上 Notion 後生效", c.syncToNotion) { v ->
                            scope.launch { repo.updateCategory(c.copy(syncToNotion = v)) }
                        }
                        if (isUnc) {
                            ToggleRow("記錄未分類的通知", "關閉後，未分類 App 的通知不會儲存，但 App 仍會列在這裡，方便你分類", recordUnc) { v ->
                                scope.launch { settings.setRecordUncategorized(v) }
                            }
                        }
                        if (list.isEmpty()) {
                            Text("還沒有 App", color = Molly.TextDim, modifier = Modifier.padding(start = 32.dp, top = 4.dp, bottom = 8.dp))
                        }
                        list.forEach { a ->
                            Row(
                                Modifier.fillMaxWidth().clickable { moving = a }.padding(start = 32.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AppIcon(a.packageName, size = 28.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(a.label)
                                    Text(
                                        (if (a.manualCategoryId != null) "手動指定" else "自動判斷") + " · ${a.notificationCount} 則",
                                        style = MaterialTheme.typography.bodySmall, color = Molly.TextDim,
                                    )
                                }
                                Text("移動", color = Molly.Pink)
                            }
                        }
                    }
                    HorizontalDivider(color = Molly.Outline)
                }
            }
        }
    }

    if (adding || renaming != null) {
        var name by remember(renaming) { mutableStateOf(renaming?.name ?: "") }
        AlertDialog(
            onDismissRequest = { adding = false; renaming = null },
            title = { Text(if (adding) "新增分類" else "重新命名") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("名稱") }) },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    val r = renaming
                    scope.launch { if (r != null) repo.updateCategory(r.copy(name = name.trim())) else repo.addCategory(name.trim()) }
                    adding = false; renaming = null
                }) { Text("儲存") }
            },
            dismissButton = { TextButton(onClick = { adding = false; renaming = null }) { Text("取消") } },
        )
    }

    deleting?.let { c ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("刪除「${c.name}」？") },
            text = { Text("裡面的 App 和通知會移到「未分類」，通知本身不會被刪除。") },
            confirmButton = { TextButton(onClick = { scope.launch { repo.deleteCategory(c) }; deleting = null }) { Text("刪除", color = Molly.Pink) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } },
        )
    }

    moving?.let { a ->
        AlertDialog(
            onDismissRequest = { moving = null },
            title = { Text("把「${a.label}」移到…") },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    val auto = categories.firstOrNull { it.id == a.autoCategoryId }?.name ?: "未分類"
                    PickRow("自動判斷（目前是 $auto）", a.manualCategoryId == null) {
                        scope.launch { repo.setAppCategory(a.packageName, null) }; moving = null
                    }
                    categories.forEach { c ->
                        PickRow(c.name, a.manualCategoryId == c.id) {
                            scope.launch { repo.setAppCategory(a.packageName, c.id) }; moving = null
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { moving = null }) { Text("關閉") } },
        )
    }
}

@Composable
private fun ToggleRow(title: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 32.dp, end = 16.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun PickRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onClick)
        Text(label)
    }
}
