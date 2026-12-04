package app.mollyhub.ui.settings

import android.content.Intent
import android.graphics.Bitmap
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.mollyhub.AppContainer
import app.mollyhub.accounts.AccountProfiles
import app.mollyhub.taobao.TaobaoLoginActivity
import app.mollyhub.taobao.TaobaoSession
import app.mollyhub.ui.theme.Molly
import app.mollyhub.x.XLoginActivity
import app.mollyhub.x.XWebSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 帳號管理: one card per web login (X, Taobao) with avatar, name, status and 登入 / 登出. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountsScreen(c: AppContainer, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val profiles = remember { AccountProfiles(context) }
    var tick by remember { mutableIntStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }
    var overlay by remember { mutableStateOf(Settings.canDrawOverlays(context)) }

    fun refresh() {
        if (refreshing) return
        refreshing = true
        scope.launch {
            XWebSession.refreshProfile(context, c.x.client)
            withContext(Dispatchers.IO) {
                if (TaobaoSession.loggedIn()) {
                    TaobaoSession.nick()?.let { profiles.put(AccountProfiles.TAOBAO, "nick" to it) }
                    profiles.get(AccountProfiles.TAOBAO, "avatar_pending")?.let { u ->
                        if (profiles.saveAvatar(AccountProfiles.TAOBAO, u)) profiles.put(AccountProfiles.TAOBAO, "avatar_pending" to null)
                    }
                }
            }
            refreshing = false; tick++
        }
    }

    LifecycleResumeEffect(Unit) {
        overlay = Settings.canDrawOverlays(context)
        tick++
        onPauseOrDispose { }
    }
    // First visit after a login: fill in what the card is missing.
    var autoKey by remember { mutableStateOf("") }
    LaunchedEffect(tick) {
        val key = "${XWebSession.loggedIn()}/${TaobaoSession.loggedIn()}"
        val xMissing = XWebSession.loggedIn() && profiles.avatar(AccountProfiles.X) == null
        val tbMissing = TaobaoSession.loggedIn() && profiles.get(AccountProfiles.TAOBAO, "avatar_pending") != null
        if ((xMissing || tbMissing) && !refreshing && key != autoKey) { autoKey = key; refresh() }
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("帳號管理", fontWeight = FontWeight.SemiBold) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回") } },
            actions = { IconButton(onClick = { refresh() }, enabled = !refreshing) { Icon(Icons.Outlined.Refresh, "重新整理") } },
        )
        key(tick) { Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            val xIn = XWebSession.loggedIn()
            val xHandle = profiles.get(AccountProfiles.X, "handle")
            AccountCard(
                service = "X",
                badge = "𝕏", badgeBg = Color.Black, badgeFg = Color.White,
                avatar = if (xIn) profiles.avatar(AccountProfiles.X) else null,
                subtitle = when {
                    !xIn -> "未登入 · 用來抓推文底下的留言（建議用小號）"
                    xHandle != null -> listOfNotNull(profiles.get(AccountProfiles.X, "name"), "@$xHandle").joinToString(" · ")
                    else -> "已登入" + (XWebSession.userId()?.let { " · id $it" } ?: "")
                },
                loggedIn = xIn,
                onLogin = { context.startActivity(Intent(context, XLoginActivity::class.java)) },
                onLogout = { XWebSession.logout(context) { tick++ } },
            )
            val tbIn = TaobaoSession.loggedIn()
            AccountCard(
                service = "淘寶",
                badge = "淘", badgeBg = Color(0xFFFF5000), badgeFg = Color.White,
                avatar = if (tbIn) profiles.avatar(AccountProfiles.TAOBAO) else null,
                subtitle = if (!tbIn) "未登入 · 讓 Claude 讀淘寶 / 天貓商品連結"
                    else (profiles.get(AccountProfiles.TAOBAO, "nick") ?: TaobaoSession.nick() ?: "已登入"),
                loggedIn = tbIn,
                onLogin = { context.startActivity(Intent(context, TaobaoLoginActivity::class.java)) },
                onLogout = { TaobaoSession.logout(context) { tick++ } },
            )
            ButlerCard(c)
            Surface(shape = RoundedCornerShape(20.dp), color = Molly.SurfaceHigh, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("顯示在其他應用程式上層")
                        Text("Claude 抓留言、讀網頁時在背景跑，不用你點通知（畫面看不到）", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                    }
                    Switch(checked = overlay, onCheckedChange = {
                        context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    })
                }
            }
            Text("登入只存在這支手機的 MollyHub 裡（WebView cookie），不會同步或匯出。管家 Bot 的密鑰用手機金鑰庫加密保存，同樣不會匯出，也不會經 MCP 顯示。", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim,
                modifier = Modifier.padding(horizontal = 4.dp))
        } }
    }
}

@Composable
private fun AccountCard(
    service: String, badge: String, badgeBg: Color, badgeFg: Color, avatar: Bitmap?,
    subtitle: String, loggedIn: Boolean, onLogin: () -> Unit, onLogout: () -> Unit,
) = AccountCardShell(service, badge, badgeBg, badgeFg, avatar, subtitle) {
    if (loggedIn) {
        OutlinedButton(onClick = onLogin) { Text("重新登入") }
        Spacer(Modifier.width(8.dp))
        OutlinedButton(onClick = onLogout) { Text("登出") }
    } else Button(onClick = onLogin) { Text("登入") }
}

@Composable
private fun AccountCardShell(
    service: String, badge: String, badgeBg: Color, badgeFg: Color, avatar: Bitmap?,
    subtitle: String, buttons: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    Surface(shape = RoundedCornerShape(20.dp), color = Molly.SurfaceHigh, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (avatar != null) {
                    Image(avatar.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.size(52.dp).clip(CircleShape))
                } else {
                    Box(Modifier.size(52.dp).clip(CircleShape).background(badgeBg), contentAlignment = Alignment.Center) {
                        Text(badge, color = badgeFg, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(service, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(2.dp))
                    Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = Molly.TextDim)
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically, content = buttons)
        }
    }
}

/** 管家 Bot (Cursor automation webhook) that MCP clients can message through butler_send. */
@Composable
private fun ButlerCard(c: AppContainer) {
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }
    val b = c.butler
    key(tick) {
        val configured = b.configured
        val last = b.history().firstOrNull()
        AccountCardShell(
            service = "管家 Bot", badge = "管", badgeBg = Color(0xFF3B2A5C), badgeFg = Color(0xFFE6D6FF), avatar = null,
            subtitle = if (!configured) "未設定 · 讓 Grok 等 AI 經 MollyHub 傳話給管家（Cursor 自動化）"
                else buildString {
                    append(b.url.removePrefix("https://").substringBefore('/'))
                    append(" · 密鑰 ••••").append(b.keyHint ?: "????")
                    last?.let { append("\n最近一次 ").append(java.text.SimpleDateFormat("M/d HH:mm", java.util.Locale.getDefault()).format(java.util.Date(it.at)))
                        .append(if (it.ok) " ✓ ${it.status}" else " ✗ ${it.status ?: "失敗"}") }
                },
        ) {
            testResult?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Molly.TextDim, modifier = Modifier.weight(1f).padding(end = 8.dp)) }
            if (configured) {
                OutlinedButton(enabled = !testing, onClick = {
                    testing = true; testResult = "傳送中…"
                    scope.launch {
                        val r = b.send("MollyHub 測試訊息：管家收到請回覆老大 (・ω・)ノ", "app")
                        testResult = if (r.ok) "成功（HTTP ${r.status}）" else (r.error ?: "失敗")
                        testing = false; tick++
                    }
                }) { Text("測試") }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { editing = true }) { Text("修改") }
            } else Button(onClick = { editing = true }) { Text("設定") }
        }
    }
    if (editing) ButlerDialog(b, onDismiss = { editing = false }, onSaved = { editing = false; testResult = null; tick++ })
}

@Composable
private fun ButlerDialog(b: app.mollyhub.butler.Butler, onDismiss: () -> Unit, onSaved: () -> Unit) {
    var url by remember { mutableStateOf(b.url) }
    var key by remember { mutableStateOf("") }
    val hasKey = b.hasKey
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("管家 Bot") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("貼上 Cursor 給你的 webhook 網址（整段 curl 指令也可以，會自動拆出網址和密鑰）。", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                androidx.compose.material3.OutlinedTextField(url, { v ->
                    val (u, k) = app.mollyhub.butler.Butler.parsePaste(v)
                    url = u ?: v.trim()
                    if (k != null) key = k
                }, label = { Text("Webhook 網址") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                androidx.compose.material3.OutlinedTextField(key, { v -> key = app.mollyhub.butler.Butler.parsePaste(v).second ?: v.trim() },
                    label = { Text("密鑰（Bearer）") }, singleLine = true,
                    placeholder = { if (hasKey) Text("已保存 ••••${b.keyHint ?: ""}，留空不變") },
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth())
                if (hasKey || b.url.isNotBlank()) androidx.compose.material3.TextButton(onClick = { b.clear(); onSaved() }) { Text("清除設定") }
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(enabled = url.startsWith("https://") && (key.isNotBlank() || hasKey),
                onClick = { b.save(url, key); onSaved() }) { Text("儲存") }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
