package app.mollyhub.ui.settings

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AccessibilityNew
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.mollyhub.BuildConfigInfo
import app.mollyhub.AppContainer
import app.mollyhub.data.NotionConfig
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.text.input.PasswordVisualTransformation
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import app.mollyhub.ui.common.Permissions
import app.mollyhub.ui.theme.Molly
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(c: AppContainer, onExport: () -> Unit = {}, onImport: () -> Unit = {}, onSplashWords: () -> Unit = {}, onLocation: () -> Unit = {}, onQuotes: () -> Unit = {}) {
    val settings = c.settings
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var notifGranted by remember { mutableStateOf(Permissions.notificationAccessGranted(context)) }
    var usageGranted by remember { mutableStateOf(Permissions.usageAccessGranted(context)) }
    var a11yGranted by remember { mutableStateOf(Permissions.screenshotServiceEnabled(context)) }
    LifecycleResumeEffect(Unit) {
        notifGranted = Permissions.notificationAccessGranted(context)
        usageGranted = Permissions.usageAccessGranted(context)
        a11yGranted = Permissions.screenshotServiceEnabled(context)
        onPauseOrDispose { }
    }
    val recordUnc by settings.recordUncategorized.collectAsState(initial = true)
    val skipOngoing by settings.skipOngoing.collectAsState(initial = true)

    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("設定", fontWeight = FontWeight.SemiBold) })
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Section("系統權限")
            PermissionRow(Icons.Outlined.Notifications, "通知存取", "記錄所有 App 的通知", notifGranted, enabled = true) {
                context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PermissionRow(Icons.Outlined.BarChart, "使用情況存取", "時間線的 App 使用、鎖屏與解鎖記錄", usageGranted, enabled = true) {
                context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PermissionRow(Icons.Outlined.AccessibilityNew, "無障礙服務", "自動截圖", a11yGranted, enabled = true) {
                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }

            Section("通知記錄")
            Toggle("記錄未分類的通知", "關閉後，未分類 App 的通知不儲存也不同步", recordUnc) { scope.launch { settings.setRecordUncategorized(it) } }
            Toggle("略過常駐通知", "音樂播放、下載進度、前景服務這類會不停更新的通知", skipOngoing) { scope.launch { settings.setSkipOngoing(it) } }

            Section("時間線")
            LinkRow("位置與步數", "當日軌跡、停留地點、計步、模擬定位", onLocation)

            Section("常駐通知")
            LinkRow("通知內容", "顯示狀態，或隨機輪換你的摘錄", onQuotes)

            Section("截圖")
            LinkRow("開屏廣告偵測", "按鈕字詞（跳過、Skip…），通用或個別 App", onSplashWords)

            Section("X 帳號（抓推文留言）")
            XSection()

            Section("Notion 同步")
            NotionSection(c)

            Section("資料")
            LinkRow("匯出資料", "打包成一個檔案，搬到新版 MollyHub", onExport)
            LinkRow("從舊版匯入", "選舊版匯出的 .mhub 檔", onImport)

            Section("關於")
            Text("MollyHub ${BuildConfigInfo.versionName(context)}", color = Molly.TextDim, modifier = Modifier.padding(horizontal = 16.dp))
        }
    }
}

@Composable
private fun LinkRow(title: String, sub: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
        }
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = Molly.TextDim)
    }
}

@Composable
private fun Section(title: String) {
    Text(title, color = Molly.Pink, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 6.dp))
}

@Composable
private fun PermissionRow(icon: ImageVector, title: String, sub: String, granted: Boolean?, enabled: Boolean, onOpen: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = if (enabled) Molly.Text else Molly.Outline)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) Molly.Text else Molly.TextDim)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
        }
        when (granted) {
            true -> Icon(Icons.Outlined.CheckCircle, "已允許", tint = Molly.Ok)
            false -> TextButton(onClick = onOpen) {
                Icon(Icons.Outlined.ErrorOutline, null, tint = Molly.Warn)
                Spacer(Modifier.width(4.dp))
                Text("前往開啟")
            }
            null -> Text("未開放", style = MaterialTheme.typography.labelSmall, color = Molly.Outline)
        }
    }
    HorizontalDivider(color = Molly.Outline, modifier = Modifier.padding(start = 54.dp))
}

@Composable
private fun Toggle(title: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun NotionSection(c: AppContainer) {
    val scope = rememberCoroutineScope()
    val saved by c.config.notion.collectAsState(initial = null)
    val status by c.notion.status.collectAsState()
    var draft by remember { mutableStateOf<NotionConfig?>(null) }
    var testResult by remember { mutableStateOf<String?>(null) }
    androidx.compose.runtime.LaunchedEffect(saved) { if (draft == null && saved != null) draft = saved }
    val d = draft ?: return
    Text(
        "手機上的資料是主體，Notion 是副本。建立一個 Internal Integration，把兩個資料庫分享給它，再貼上金鑰和資料庫連結。通知資料庫缺的欄位會自動補上；截圖會依日期每天一頁。",
        style = MaterialTheme.typography.bodySmall, color = Molly.TextDim,
        modifier = Modifier.padding(horizontal = 16.dp),
    )
    Toggle("同步到 Notion", "大約每 15 分鐘，以及有新資料後一分鐘", d.enabled) { on ->
        draft = d.copy(enabled = on)
        scope.launch { c.config.setNotion(d.copy(enabled = on)); if (on) { c.notion.schedule(); c.notion.kick() } }
    }
    OutlinedTextField(d.token, { draft = d.copy(token = it) }, singleLine = true, label = { Text("Integration Token") },
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
    OutlinedTextField(d.notificationsDb, { draft = d.copy(notificationsDb = it) }, singleLine = true, label = { Text("通知資料庫連結") },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
    OutlinedTextField(d.screenshotsDb, { draft = d.copy(screenshotsDb = it) }, singleLine = true, label = { Text("每日截圖資料庫連結") },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
    Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
        Button(enabled = d != saved, onClick = { scope.launch { c.config.setNotion(d); if (d.enabled) c.notion.kick() } }) { Text("儲存") }
        Spacer(Modifier.width(8.dp))
        OutlinedButton(enabled = d.token.isNotBlank(), onClick = { testResult = "測試中…"; scope.launch { testResult = c.notion.test(d) } }) { Text("測試") }
        Spacer(Modifier.width(8.dp))
        TextButton(enabled = saved?.enabled == true, onClick = { scope.launch { c.notion.runOnce() } }) { Text("立即同步") }
    }
    testResult?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp)) }
    status.lastRunAt?.let { at ->
        val t = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(at))
        Text(
            if (status.lastError == null) "上次同步 $t，送出 ${status.pushed} 筆" else "上次同步 $t 失敗：${status.lastError}",
            style = MaterialTheme.typography.bodySmall, color = if (status.lastError == null) Molly.TextDim else Molly.Warn,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun XSection() {
    val context = LocalContext.current
    var loggedIn by remember { mutableStateOf(app.mollyhub.x.XWebSession.loggedIn()) }
    var overlay by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    LifecycleResumeEffect(Unit) {
        loggedIn = app.mollyhub.x.XWebSession.loggedIn()
        overlay = Settings.canDrawOverlays(context)
        onPauseOrDispose { }
    }
    Text(
        "讓 Claude 抓推文底下的全部留言。登入只存在這支手機的 MollyHub 裡。X 不喜歡自動化，建議用小號，主帳號被限流就不好了。",
        style = MaterialTheme.typography.bodySmall, color = Molly.TextDim,
        modifier = Modifier.padding(horizontal = 16.dp),
    )
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(if (loggedIn) "已登入" else "未登入")
            app.mollyhub.x.XWebSession.userId()?.takeIf { loggedIn }?.let {
                Text("帳號 id $it", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
            }
        }
        if (loggedIn) OutlinedButton(onClick = { app.mollyhub.x.XWebSession.logout { loggedIn = false } }) { Text("登出") }
        else Button(onClick = { context.startActivity(Intent(context, app.mollyhub.x.XLoginActivity::class.java)) }) { Text("登入 X") }
    }
    PermissionRow(Icons.Outlined.AccessibilityNew, "顯示在其他應用程式上層", "讓 Claude 抓留言時不用你點通知（畫面看不到）", overlay, enabled = true) {
        context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
