package app.mollyhub.ui.hub

import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.mollyhub.AppContainer
import app.mollyhub.data.ConfigStore
import app.mollyhub.data.HubConfig
import app.mollyhub.data.OtherMcp
import app.mollyhub.mcp.HubService
import app.mollyhub.mcp.McpProbe
import app.mollyhub.ui.common.Hint
import app.mollyhub.ui.common.SectionTitle
import app.mollyhub.ui.theme.Molly
import kotlinx.coroutines.launch

@SuppressLint("BatteryLife")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HubScreen(c: AppContainer, snackbar: SnackbarHostState, onBack: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val saved by c.config.hub.collectAsState(initial = null)
    val runtime by HubService.status.collectAsState()
    val tunnelState by app.mollyhub.mcp.TunnelRunner.state.collectAsState()
    val others by c.config.otherMcps.collectAsState(initial = emptyList())
    var draft by remember { mutableStateOf<HubConfig?>(null) }
    LaunchedEffect(Unit) { c.config.ensureHubSecrets() }
    LaunchedEffect(saved) { if (draft == null && saved != null && saved!!.hubToken.isNotEmpty()) draft = saved }

    val pm = context.getSystemService(PowerManager::class.java)
    var batteryOk by remember { mutableStateOf(pm.isIgnoringBatteryOptimizations(context.packageName)) }
    var notifOk by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) }
    LifecycleResumeEffect(Unit) {
        batteryOk = pm.isIgnoringBatteryOptimizations(context.packageName)
        onPauseOrDispose { }
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notifOk = it }

    fun copy(label: String, value: String) {
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, value))
        scope.launch { snackbar.showSnackbar("已複製$label") }
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("MCP 伺服器", fontWeight = FontWeight.SemiBold) },
            navigationIcon = { androidx.compose.material3.IconButton(onClick = onBack) { androidx.compose.material3.Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回") } },
        )
        val d = draft ?: return@Column
        val s = saved ?: return@Column
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Card(colors = CardDefaults.cardColors(containerColor = Molly.SurfaceHigh), modifier = Modifier.fillMaxWidth().padding(16.dp, 8.dp)) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("MollyHub MCP 伺服器", fontWeight = FontWeight.SemiBold)
                        Text(
                            when {
                                runtime.running -> "運作中 · 127.0.0.1:${runtime.port}"
                                runtime.error != null -> "啟動失敗：${runtime.error}"
                                s.serverEnabled -> "啟動中…"
                                else -> "已關閉"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (runtime.running) Molly.Ok else if (runtime.error != null) Molly.Warn else Molly.TextDim,
                        )
                    }
                    Switch(checked = s.serverEnabled, onCheckedChange = { on ->
                        scope.launch {
                            c.config.updateHub { it.copy(serverEnabled = on) }
                            if (on) HubService.start(context) else { HubService.stop(context); HubService.status.value = app.mollyhub.mcp.HubRuntime() }
                        }
                    })
                }
            }
            if (!notifOk) Warn("允許 MollyHub 顯示通知", "伺服器常駐時需要一則常駐通知，否則系統容易把它關掉。") {
                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            if (!batteryOk) Warn("不要限制電池用量", "讓伺服器在背景時不被省電機制停掉。") {
                context.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")))
            }

            SectionTitle("Cloudflare 通道")
            Hint("MollyHub 內建 Cloudflare 通道，不需要 Termux。在 Cloudflare 建立通道後，把它給的金鑰（或整行安裝指令）貼進來，公開網址填你在 Cloudflare 設定的網址（服務指向 http://localhost:${d.port}）。")
            Secret("通道金鑰", d.tunnelToken, { draft = d.copy(tunnelToken = it) }, { copy("通道金鑰", d.tunnelToken) }, showRegenerate = false) {}
            if (s.tunnelToken.isNotBlank()) {
                val (label, color) = when (tunnelState.state) {
                    "connected" -> "通道：已連上" to Molly.Ok
                    "connecting" -> "通道：連線中…" to Molly.TextDim
                    "error" -> "通道：${tunnelState.detail ?: "出錯了"}" to Molly.Warn
                    else -> (if (s.serverEnabled) "通道：等待伺服器啟動" else "通道：伺服器關閉中") to Molly.TextDim
                }
                Text(label, style = MaterialTheme.typography.bodySmall, color = color, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
                if (tunnelState.log.isNotEmpty()) {
                    var showLog by remember { mutableStateOf(false) }
                    TextButton(onClick = { showLog = !showLog }, modifier = Modifier.padding(horizontal = 8.dp)) { Text(if (showLog) "收起記錄" else "看通道記錄") }
                    if (showLog) Text(tunnelState.log.takeLast(15).joinToString("\n"), fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.labelSmall, color = Molly.TextDim, modifier = Modifier.padding(horizontal = 16.dp))
                }
            }
            Field("公開網址", d.publicBaseUrl, "https://hub.example.com") { draft = d.copy(publicBaseUrl = it) }
            if (d.publicBaseUrl.isNotBlank()) {
                val connector = d.publicBaseUrl.trim().trimEnd('/') + "/mcp"
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("連接器網址", style = MaterialTheme.typography.labelSmall, color = Molly.TextDim)
                        Text(connector, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    }
                    IconButton(onClick = { copy("連接器網址", connector) }) { Icon(Icons.Outlined.ContentCopy, "複製") }
                }
            }

            SectionTitle("claude.ai / Grok 連接器")
            Hint("在 claude.ai 或 Grok 新增自訂連接器時，貼上上面的連接器網址，再填這裡的 Client ID 和 Client Secret。授權頁要的連線密碼就是存取金鑰。")
            Field("連接埠", d.port.toString(), "8787", KeyboardType.Number) { v -> v.toIntOrNull()?.let { draft = d.copy(port = it.coerceIn(1024, 65535)) } }
            Secret("存取金鑰（連線密碼）", d.hubToken, { draft = d.copy(hubToken = it) }, { copy("存取金鑰", d.hubToken) }) { draft = d.copy(hubToken = ConfigStore.randomSecret(24)) }
            Secret("OAuth Client ID", d.clientId, { draft = d.copy(clientId = it) }, { copy("Client ID", d.clientId) }, secret = false) { draft = d.copy(clientId = "mollyhub-" + ConfigStore.randomSecret(6)) }
            Secret("OAuth Client Secret", d.clientSecret, { draft = d.copy(clientSecret = it) }, { copy("Client Secret", d.clientSecret) }) { draft = d.copy(clientSecret = ConfigStore.randomSecret(32)) }
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Button(enabled = d != s.copy(serverEnabled = d.serverEnabled), onClick = {
                    scope.launch {
                        c.config.updateHub { d.copy(serverEnabled = it.serverEnabled) }
                        snackbar.showSnackbar("已儲存")
                    }
                }) { Text("儲存") }
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = { draft = s }) { Text("還原") }
            }

            SectionTitle("其他 MCP 伺服器")
            Hint("記下你自架的其他 MCP，並測試能否連上。這裡只檢查連線，不會轉接它們的工具。")
            OtherMcps(others, onSave = { scope.launch { c.config.setOtherMcps(it) } })
        }
    }
}

@Composable
private fun Warn(title: String, sub: String, onClick: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = Molly.Surface), modifier = Modifier.fillMaxWidth().padding(16.dp, 4.dp)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, color = Molly.Warn)
                Text(sub, style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
            }
            TextButton(onClick = onClick) { Text("前往") }
        }
    }
}

@Composable
private fun Field(label: String, value: String, placeholder: String, type: KeyboardType = KeyboardType.Uri, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, singleLine = true, label = { Text(label) }, placeholder = { Text(placeholder) },
        keyboardOptions = KeyboardOptions(keyboardType = type),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
}

@Composable
private fun Secret(label: String, value: String, onChange: (String) -> Unit, onCopy: () -> Unit, secret: Boolean = true, showRegenerate: Boolean = true, onRegenerate: () -> Unit) {
    var show by remember { mutableStateOf(!secret) }
    OutlinedTextField(
        value, onChange, singleLine = true, label = { Text(label) },
        visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            Row {
                if (secret) IconButton(onClick = { show = !show }) { Icon(if (show) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, "顯示") }
                IconButton(onClick = onCopy) { Icon(Icons.Outlined.ContentCopy, "複製") }
                if (showRegenerate) IconButton(onClick = onRegenerate) { Icon(Icons.Outlined.Refresh, "重新產生") }
            }
        },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    )
}

@Composable
private fun OtherMcps(list: List<OtherMcp>, onSave: (List<OtherMcp>) -> Unit) {
    val scope = rememberCoroutineScope()
    val results = remember { mutableStateMapOf<String, String>() }
    var editing by remember { mutableStateOf<Pair<Int, OtherMcp>?>(null) }
    list.forEachIndexed { i, m ->
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(m.name.ifBlank { "未命名" })
                Text(m.url, style = MaterialTheme.typography.bodySmall, color = Molly.TextDim, maxLines = 1)
                results[m.url]?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = if (it.startsWith("已連線")) Molly.Ok else Molly.Warn) }
            }
            TextButton(onClick = { results[m.url] = "測試中…"; scope.launch { results[m.url] = McpProbe.test(m.url, m.token) } }) { Text("測試") }
            TextButton(onClick = { editing = i to m }) { Text("編輯") }
            IconButton(onClick = { onSave(list.filterIndexed { j, _ -> j != i }) }) { Icon(Icons.Outlined.Delete, "刪除") }
        }
        HorizontalDivider(color = Molly.Outline, modifier = Modifier.padding(start = 16.dp))
    }
    OutlinedButton(onClick = { editing = -1 to OtherMcp("", "", "") }, modifier = Modifier.padding(16.dp, 8.dp)) {
        Icon(Icons.Outlined.Add, null); Spacer(Modifier.width(4.dp)); Text("新增 MCP 伺服器")
    }
    editing?.let { (idx, m) ->
        var name by remember(idx) { mutableStateOf(m.name) }
        var url by remember(idx) { mutableStateOf(m.url) }
        var token by remember(idx) { mutableStateOf(m.token) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(if (idx < 0) "新增 MCP 伺服器" else "編輯 MCP 伺服器") },
            text = {
                Column {
                    OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("名稱") })
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(url, { url = it }, singleLine = true, label = { Text("網址（…/mcp）") })
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(token, { token = it }, singleLine = true, label = { Text("存取金鑰（選填）") },
                        visualTransformation = PasswordVisualTransformation())
                }
            },
            confirmButton = {
                TextButton(enabled = url.startsWith("http"), onClick = {
                    val n = OtherMcp(name.trim(), url.trim(), token.trim())
                    onSave(if (idx < 0) list + n else list.mapIndexed { j, o -> if (j == idx) n else o })
                    editing = null
                }) { Text("儲存") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("取消") } },
        )
    }
}
