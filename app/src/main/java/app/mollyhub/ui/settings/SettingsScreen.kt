package app.mollyhub.ui.settings

import android.content.Intent
import android.provider.Settings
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
import app.mollyhub.data.SettingsStore
import app.mollyhub.ui.common.Permissions
import app.mollyhub.ui.theme.Molly
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(settings: SettingsStore) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var notifGranted by remember { mutableStateOf(Permissions.notificationAccessGranted(context)) }
    var usageGranted by remember { mutableStateOf(Permissions.usageAccessGranted(context)) }
    LifecycleResumeEffect(Unit) {
        notifGranted = Permissions.notificationAccessGranted(context)
        usageGranted = Permissions.usageAccessGranted(context)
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
            PermissionRow(Icons.Outlined.BarChart, "使用情況存取", "App 時間線、鎖屏與解鎖記錄", usageGranted, enabled = true) {
                context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PermissionRow(Icons.Outlined.AccessibilityNew, "無障礙服務", "自動截圖（第三階段）", null, enabled = false) {}

            Section("通知記錄")
            Toggle("記錄未分類的通知", "關閉後，未分類 App 的通知不儲存也不同步", recordUnc) { scope.launch { settings.setRecordUncategorized(it) } }
            Toggle("略過常駐通知", "音樂播放、下載進度、前景服務這類會不停更新的通知", skipOngoing) { scope.launch { settings.setSkipOngoing(it) } }

            Section("Notion 同步")
            Text(
                "第四階段接上：填入 Internal Integration Token，再貼上通知資料庫與每日截圖資料庫的連結。",
                style = MaterialTheme.typography.bodySmall, color = Molly.TextDim,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            OutlinedTextField("", {}, enabled = false, label = { Text("Integration Token") }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
            OutlinedTextField("", {}, enabled = false, label = { Text("通知資料庫連結") }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
            OutlinedTextField("", {}, enabled = false, label = { Text("每日截圖資料庫連結") }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))

            Section("關於")
            Text("MollyHub ${BuildConfigInfo.versionName(context)}", color = Molly.TextDim, modifier = Modifier.padding(horizontal = 16.dp))
        }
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
