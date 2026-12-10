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
import app.mollyhub.bili.BiliLoginActivity
import app.mollyhub.bili.BiliSession
import app.mollyhub.bili.Transcriber
import app.mollyhub.claude.ClaudeClient
import app.mollyhub.claude.ClaudeLoginActivity
import app.mollyhub.taobao.TaobaoLoginActivity
import app.mollyhub.taobao.TaobaoSession
import app.mollyhub.ui.theme.Molly
import app.mollyhub.x.XLoginActivity
import app.mollyhub.x.XWebSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 語音轉文字 key for B站 videos with no subtitles (any OpenAI-compatible /audio/transcriptions, Groq by default). */
@Composable
private fun TranscribeCard(tr: Transcriber) {
    var open by remember { mutableStateOf(false) }
    var key by remember { mutableStateOf(tr.apiKey) }
    var base by remember { mutableStateOf(tr.baseUrl) }
    var model by remember { mutableStateOf(tr.model) }
    var saved by remember { mutableStateOf(tr.configured) }
    Surface(shape = RoundedCornerShape(20.dp), color = Molly.SurfaceHigh, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("語音轉文字", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(if (saved) "已設定 · ${tr.model}" else "未設定 · 給沒有字幕的 B站 影片用（Groq 免費 key）",
                        style = MaterialTheme.typography.bodyMedium, color = Molly.TextDim)
                }
                OutlinedButton(onClick = { open = !open }) { Text(if (open) "收起" else "設定") }
            }
            if (open) {
                Spacer(Modifier.height(10.dp))
                Text("到 console.groq.com/keys 免費拿一個 API key 貼下面。也可以填其他 OpenAI 格式的服務。",
                    style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                Spacer(Modifier.height(8.dp))
                androidx.compose.material3.OutlinedTextField(key, { key = it }, label = { Text("API key") }, singleLine = true,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                androidx.compose.material3.OutlinedTextField(base, { base = it }, label = { Text("網址") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                androidx.compose.material3.OutlinedTextField(model, { model = it }, label = { Text("模型") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    if (saved) { OutlinedButton(onClick = { tr.apiKey = ""; key = ""; saved = false }) { Text("清除") }; Spacer(Modifier.width(8.dp)) }
                    Button(onClick = {
                        tr.apiKey = key; tr.baseUrl = base.ifBlank { Transcriber.DEFAULT_BASE }; tr.model = model.ifBlank { Transcriber.DEFAULT_MODEL }
                        base = tr.baseUrl; model = tr.model; saved = tr.configured; open = false
                    }) { Text("儲存") }
                }
            }
        }
    }
}

/** 帳號管理: one card per web login (X, Taobao) with avatar, name, status and 登入 / 登出. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountsScreen(c: AppContainer, onBack: () -> Unit, onOpen: (String) -> Unit = {}) {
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
            app.mollyhub.bili.BiliSession.refreshProfile(context)
            c.claude.refreshProfile()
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
        val key = "${XWebSession.loggedIn()}/${TaobaoSession.loggedIn()}/${BiliSession.loggedIn()}/${ClaudeClient.loggedIn()}"
        val biliMissing = BiliSession.loggedIn() && profiles.get(AccountProfiles.BILI, "name") == null
        val claudeMissing = ClaudeClient.loggedIn() && profiles.get(AccountProfiles.CLAUDE, "name") == null && profiles.get(AccountProfiles.CLAUDE, "email") == null
        val xMissing = (XWebSession.loggedIn() && profiles.avatar(AccountProfiles.X) == null) || biliMissing || claudeMissing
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
            val biliIn = BiliSession.loggedIn()
            AccountCard(
                service = "B站",
                badge = "B", badgeBg = Color(0xFFFB7299), badgeFg = Color.White,
                avatar = if (biliIn) profiles.avatar(AccountProfiles.BILI) else null,
                subtitle = if (!biliIn) "未登入 · 登入後 Claude 看得到 AI 字幕和更高畫質"
                    else (profiles.get(AccountProfiles.BILI, "name") ?: "已登入"),
                loggedIn = biliIn,
                onLogin = { context.startActivity(Intent(context, BiliLoginActivity::class.java)) },
                onLogout = { BiliSession.logout(context) { tick++ } },
            )
            val claudeIn = ClaudeClient.loggedIn()
            AccountCard(
                service = "Claude",
                badge = "C", badgeBg = Color(0xFFD97757), badgeFg = Color.White,
                avatar = null,
                subtitle = if (!claudeIn) "未登入 · 讓 Claude 經 MollyHub 幫你整理 claude.ai 對話標題"
                    else listOfNotNull(profiles.get(AccountProfiles.CLAUDE, "name"), profiles.get(AccountProfiles.CLAUDE, "email")).joinToString(" · ").ifEmpty { "已登入" },
                loggedIn = claudeIn,
                onLogin = { context.startActivity(Intent(context, ClaudeLoginActivity::class.java)) },
                onLogout = { c.claude.logout { tick++ } },
                extra = if (claudeIn) ({ Button(onClick = { onOpen("claude/rename") }) { Text("批量改名") }; Spacer(Modifier.width(8.dp)) }) else null,
            )
            val grokIn = app.mollyhub.grok.GrokClient.loggedIn()
            AccountCard(
                service = "Grok",
                badge = "G", badgeBg = Color(0xFF24323F), badgeFg = Color.White,
                avatar = null,
                subtitle = if (!grokIn) "未登入 · 常駐通知顯示 Grok 用量" else "已登入",
                loggedIn = grokIn,
                onLogin = { context.startActivity(Intent(context, app.mollyhub.grok.GrokLoginActivity::class.java)) },
                onLogout = { app.mollyhub.grok.GrokClient.logout { tick++ } },
            )
            TranscribeCard(c.bili.transcriber)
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
            Text("登入只存在這支手機的 MollyHub 裡（WebView cookie），不會同步或匯出。", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim,
                modifier = Modifier.padding(horizontal = 4.dp))
        } }
    }
}

@Composable
private fun AccountCard(
    service: String, badge: String, badgeBg: Color, badgeFg: Color, avatar: Bitmap?,
    subtitle: String, loggedIn: Boolean, onLogin: () -> Unit, onLogout: () -> Unit,
    extra: (@Composable androidx.compose.foundation.layout.RowScope.() -> Unit)? = null,
) = AccountCardShell(service, badge, badgeBg, badgeFg, avatar, subtitle) {
    extra?.invoke(this)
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
