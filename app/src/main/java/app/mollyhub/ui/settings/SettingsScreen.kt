package app.mollyhub.ui.settings

import app.mollyhub.ui.theme.dl

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MarkChatUnread
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.ViewWeek
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.mollyhub.AppContainer
import app.mollyhub.BuildConfigInfo
import app.mollyhub.data.ScreenshotConfig
import app.mollyhub.location.TrackerService
import app.mollyhub.mcp.HubService
import app.mollyhub.ui.common.NavRow
import app.mollyhub.ui.common.Permissions
import app.mollyhub.ui.theme.Molly
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val WarnBg get() = Molly.WarnBg
private val WarnLine get() = dl(0xFF4A3B1A, 0xFFF2DDB0)

/** A permission that is off although a feature the user turned on needs it. */
private data class Missing(val name: String, val sub: String, val fix: () -> Unit)

/**
 * 設定 home: a short list of pages. Permissions stay out of sight until one is revoked; each tab's own
 * settings live behind the sliders button on that tab.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(c: AppContainer, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    val shots by c.config.screenshots.collectAsState(initial = ScreenshotConfig())
    val loc by c.settings.location.collectAsState(initial = null)
    val hub by c.config.hub.collectAsState(initial = null)
    val runtime by HubService.status.collectAsState()
    val notion by c.config.notion.collectAsState(initial = null)
    val notionStatus by c.notion.status.collectAsState()
    var tick by remember { mutableStateOf(0) }
    LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose { } }

    val openA11y = app.mollyhub.ui.common.rememberAccessibilityOpener()
    val missing = remember(tick, shots.enabled, loc) { missingPermissions(context, shots.enabled, loc, onOpen, openA11y) }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { app.mollyhub.ui.nav.SourceTitle(app.mollyhub.ui.nav.Source.SETTINGS) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            if (missing.isNotEmpty()) PermissionCard(missing)

            NavRow(Icons.Outlined.Hub, "MCP 伺服器", when {
                runtime.running -> "運作中" + (hub?.publicBaseUrl?.takeIf { it.isNotBlank() }?.let { " · ${it.removePrefix("https://").trimEnd('/')}/mcp" } ?: "")
                runtime.error != null -> "啟動失敗"
                hub?.serverEnabled == true -> "啟動中…"
                else -> "已關閉"
            }, first = true) { onOpen("mcp") }
            NavRow(Icons.Outlined.CloudSync, "同步與備份", buildString {
                val n = notion
                if (n != null && n.enabled && n.token.isNotBlank()) {
                    append("Notion 已連接")
                    notionStatus.lastRunAt?.let { append(" · 上次同步 ").append(SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(it))) }
                } else append("Notion 未連接")
                append(" · 匯出／匯入")
            }) { onOpen("sync") }
            NavRow(Icons.Outlined.PersonOutline, "帳號", "X、淘寶、B站、Claude") { onOpen("accounts") }
            val recipients = remember(tick) { c.butler.recipients() }
            NavRow(Icons.Outlined.Forum, "傳話對象", if (recipients.isEmpty()) "讓 Grok 經 MollyHub 傳話給你的 bot"
                else recipients.joinToString("、") { it.name }) { onOpen("recipients") }
            val unreplied by c.features.unreplied.collectAsState(initial = null)
            NavRow(Icons.Outlined.MarkChatUnread, "未回覆訊息", unreplied?.let { u ->
                listOfNotNull(if (u.idleOn) "等 ${u.idleHours} 小時交俾 bot" else null, if (u.dailyOn) "每日 ${u.dailyTime} 摘要" else null)
                    .joinToString(" · ").ifEmpty { "睇邊啲聊天未回，叫 bot 幫你 draft" }
            }) { onOpen("unreplied") }
            val places by app.mollyhub.remind.PlaceRemind.load(context).collectAsState()
            NavRow(Icons.Outlined.NotificationsActive, "通知", buildString {
                append("常駐通知")
                val n = places.rules.count { it.enabled }
                append(if (n > 0) " · 地點提醒 $n 條" else " · 地點提醒")
                append(" · 出問題時通知我")
            }) { onOpen("notif-hub") }
            NavRow(Icons.Outlined.Palette, "外觀", when (app.mollyhub.ui.theme.Appearance.mode) {
                app.mollyhub.ui.theme.Appearance.LIGHT -> "淺色"; app.mollyhub.ui.theme.Appearance.DARK -> "深色"; else -> "跟隨系統"
            }) { onOpen("appearance") }
            val navSlots by app.mollyhub.ui.nav.NavSlots.slots.collectAsState()
            NavRow(Icons.Outlined.ViewWeek, "底部按鈕", navSlots.joinToString("、") { it.label }) { onOpen("nav-slots") }
            NavRow(Icons.Outlined.Info, "關於", "MollyHub ${BuildConfigInfo.versionName(context)} · 下載新版") {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/pierropropeller/my-hub/releases/latest")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }

            Row(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Outlined.Tune, null, tint = Molly.TextDim, modifier = Modifier.size(16.dp))
                Text("通知、截圖、時間線各自的設定，在該頁右上角的調節按鈕。", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
            }
        }
        Text("MollyHub ${BuildConfigInfo.versionName(context)} · ${context.packageName}", style = MaterialTheme.typography.labelSmall,
            color = Molly.Faint, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp))
    }
}

@Composable
private fun PermissionCard(missing: List<Missing>) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(WarnBg).padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 4.dp)) {
            Icon(Icons.Outlined.WarningAmber, null, tint = Molly.Yellow, modifier = Modifier.size(18.dp))
            Text("${missing.size} 項權限被關閉，相關記錄已暫停", fontWeight = FontWeight.Bold, color = Molly.WarnText, style = MaterialTheme.typography.bodyMedium)
        }
        missing.forEachIndexed { i, m ->
            if (i > 0) HorizontalDivider(color = WarnLine)
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(m.name, fontWeight = FontWeight.SemiBold, color = dl(0xFFFBE9C4, 0xFF5A3A00), style = MaterialTheme.typography.bodyMedium)
                    Text(m.sub, color = dl(0xFFD9C59A, 0xFF7A5A20), style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.size(8.dp))
                Button(onClick = m.fix, modifier = Modifier.height(32.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Molly.Yellow, contentColor = dl(0xFF2A2000, 0xFFFFFFFF)),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp)) { Text("開啟", fontWeight = FontWeight.ExtraBold) }
            }
        }
    }
}

private fun missingPermissions(context: Context, shotsOn: Boolean, loc: app.mollyhub.data.SettingsStore.Location?, onOpen: (String) -> Unit, openA11y: () -> Unit): List<Missing> {
    fun open(intent: Intent) = { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); Unit }
    val appDetails = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
    return buildList {
        if (!Permissions.notificationAccessGranted(context))
            add(Missing("通知存取", "通知記錄已暫停", open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))))
        if (!Permissions.usageAccessGranted(context))
            add(Missing("使用情況存取", "App 使用與鎖屏記錄已暫停", open(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))))
        if (shotsOn && !Permissions.screenshotServiceEnabled(context))
            add(Missing("無障礙服務", "自動截圖已暫停", openA11y))
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            add(Missing("顯示通知", "常駐通知和代發通知出不來", open(appDetails)))
        if (loc?.enabled == true) {
            if (!TrackerService.hasLocation(context)) add(Missing("位置", "位置軌跡已暫停") { onOpen("location-perms") })
            else if (!TrackerService.hasBackgroundLocation(context)) add(Missing("背景位置（一律允許）", "背景時不記錄軌跡") { onOpen("location-perms") })
        }
        if (loc?.steps == true && !TrackerService.hasActivity(context))
            add(Missing("體能活動", "步數已暫停") { onOpen("location-perms") })
    }
}
