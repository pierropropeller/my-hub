package app.mollyhub.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.mollyhub.AppContainer
import app.mollyhub.butler.Butler
import app.mollyhub.butler.Recipient
import app.mollyhub.ui.common.Divider
import app.mollyhub.ui.common.FootNote
import app.mollyhub.ui.common.Label
import app.mollyhub.ui.common.Rows
import app.mollyhub.ui.common.SubPage
import app.mollyhub.ui.theme.Molly
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 傳話對象: bots (Cursor automation webhooks) that MCP clients like Grok can message through butler_send. */
@Composable
fun RecipientsScreen(c: AppContainer, onBack: () -> Unit) {
    val b = c.butler
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<Recipient?>(null) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Recipient?>(null) }
    val testing = remember { mutableStateMapOf<String, String>() }

    SubPage("傳話對象", onBack, actions = { IconButton(onClick = { adding = true }) { Icon(Icons.Outlined.Add, "新增") } }) {
        key(tick) {
            val list = b.recipients()
            val history = b.history()
            Label("對象", "${list.size} 個")
            if (list.isEmpty()) FootNote("還沒有對象。按右上角 + 新增，貼上 Cursor 自動化給你的 curl 指令。")
            list.forEachIndexed { i, r ->
                Divider(i == 0)
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Box(Modifier.size(40.dp).clip(CircleShape).background(Rows.IconBg), contentAlignment = Alignment.Center) {
                            Text(r.name.take(1), color = Rows.IconFg, fontWeight = FontWeight.Bold)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(r.name, fontWeight = FontWeight.Bold)
                            val bad = remember(r) { r.keyProblem }
                            Text(if (!r.configured) "未設定好：缺網址或密鑰" else if (bad != null) "密鑰格式唔啱，撳「修改」重新貼" else r.url.removePrefix("https://").substringBefore('/') + " · 密鑰 ••••" + (r.keyHint ?: "????"),
                                style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                            val last = history.firstOrNull { it.to == r.name }
                            val line = testing[r.id] ?: last?.let {
                                "最近 " + SimpleDateFormat("M/d HH:mm", Locale.getDefault()).format(Date(it.at)) + (if (it.ok) " ✓ ${it.status}" else " ✗ ${it.status ?: it.error ?: "失敗"}")
                            }
                            line?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Molly.TextDim, maxLines = 2) }
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                        OutlinedButton(enabled = r.configured && testing[r.id] != "傳送中…", onClick = {
                            testing[r.id] = "傳送中…"
                            scope.launch {
                                val s = b.send(r, "MollyHub 測試訊息：${r.name}收到請回覆老大 (・ω・)ノ", "app")
                                testing[r.id] = if (s.ok) "測試成功（HTTP ${s.status}）" else (s.error ?: "失敗")
                            }
                        }) { Text("測試") }
                        OutlinedButton(onClick = { editing = r }) { Text("修改") }
                        OutlinedButton(onClick = { deleting = r }) { Text("刪除") }
                    }
                }
            }
            FootNote("Grok 等 AI 經 MCP 工具 butler_send 傳話，用名稱指定對象（例如「郭波」）。密鑰用手機金鑰庫加密保存，不會匯出，也不會經 MCP 顯示。")
        }
    }

    if (adding || editing != null) RecipientDialog(b, editing, onDismiss = { adding = false; editing = null }) {
        adding = false; editing = null; testing.clear(); tick++
    }
    deleting?.let { r ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("刪除「${r.name}」？") },
            text = { Text("網址和密鑰會從手機刪除，傳話記錄保留。") },
            confirmButton = { TextButton(onClick = { b.delete(r.id); deleting = null; tick++ }) { Text("刪除", color = Color(0xFFFF8A80)) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } })
    }
}

@Composable
private fun RecipientDialog(b: Butler, existing: Recipient?, onDismiss: () -> Unit, onSaved: () -> Unit) {
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var url by remember { mutableStateOf(existing?.url ?: "") }
    var key by remember { mutableStateOf("") }
    val hasKey = existing?.hasKey == true
    val taken = b.recipients().any { it.name == name.trim() && it.id != existing?.id }
    val keyErr = Butler.keyProblem(key, url)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "新增傳話對象" else "修改「${existing.name}」") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("名稱（例如 郭波）") }, singleLine = true,
                    isError = taken, supportingText = { if (taken) Text("已有同名對象") }, modifier = Modifier.fillMaxWidth())
                Text("貼上 Cursor 給你的整段 curl 指令，會自動拆出網址和密鑰。", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                OutlinedTextField(url, { v ->
                    val (u, k) = Butler.parsePaste(v)
                    url = u ?: v.trim()
                    if (k != null) key = k
                }, label = { Text("Webhook 網址 / curl") }, singleLine = true, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp))
                OutlinedTextField(key, { v ->
                    val (u, k) = Butler.parsePaste(v)
                    if (u != null && !url.startsWith("https://")) url = u
                    key = k ?: v.trim()
                }, label = { Text("密鑰（Bearer）") }, singleLine = true,
                    isError = keyErr != null, supportingText = { Text(keyErr ?: "喺 Cursor 自動化設定頁複製，唔係網址入面嗰串 id") },
                    placeholder = { if (hasKey) Text("已保存 ••••${existing?.keyHint ?: ""}，留空不變") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && !taken && url.startsWith("https://") && (key.isNotBlank() || hasKey) && keyErr == null,
                onClick = { b.save(existing?.id, name, url, key); onSaved() }) { Text("儲存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
