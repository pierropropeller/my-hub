package app.mollyhub.ui.notifications

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Style
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import app.mollyhub.AppContainer
import app.mollyhub.data.SettingsStore
import app.mollyhub.takeover.TakeoverRules
import app.mollyhub.ui.common.Label
import app.mollyhub.ui.common.NavRow
import app.mollyhub.ui.common.SubPage
import app.mollyhub.ui.common.SwitchRow
import app.mollyhub.ui.theme.Molly
import kotlinx.coroutines.launch

/** 通知 tab › sliders: everything about recording and re-posting notifications. */
@Composable
fun NotifSettingsScreen(c: AppContainer, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val cats by c.notifications.observeCategories().collectAsState(initial = emptyList())
    val tk by c.settings.takeover.collectAsState(initial = null)
    val recordUnc by c.settings.recordUncategorized.collectAsState(initial = true)
    val skipOngoing by c.settings.skipOngoing.collectAsState(initial = true)

    SubPage("通知設定", onBack) {
        NavRow(Icons.AutoMirrored.Outlined.Label, "通知分類", "${cats.size} 個分類", first = true) { onOpen("notif/categories") }
        val t = tk
        NavRow(Icons.Outlined.Inbox, "通知託管",
            when {
                t == null -> null
                !t.enabled -> "未開啟"
                t.mode == TakeoverRules.MODE_WHITELIST -> "● 託管中 · 白名單 · ${t.nativeApps.size} 個 app 原生放行"
                else -> "● 託管中 · ${t.managedApps.size} 個 app 交給 MollyHub"
            },
            subColor = if (t?.enabled == true) Molly.Pink else Molly.TextDim,
        ) { onOpen("notif/takeover") }
        NavRow(Icons.Outlined.Style, "代發通知的樣子", t?.let { styleLabel(it.iconKind, it.iconSide) }) { onOpen("notif/icon-style") }
        val ac by c.features.autoClear.collectAsState(initial = null)
        val context = androidx.compose.ui.platform.LocalContext.current
        val chatCount by androidx.compose.runtime.produceState(0, ac) { value = app.mollyhub.notifications.AutoClear.chatApps(context).size }
        NavRow(Icons.Outlined.CleaningServices, "定時清除", ac?.let { autoClearSummary(it, chatCount) }) { onOpen("notif/auto-clear") }

        Label("記錄")
        SwitchRow("記錄未分類的通知", "關閉後，未分類 app 的通知不儲存也不同步", recordUnc, first = true) { scope.launch { c.settings.setRecordUncategorized(it) } }
        SwitchRow("略過常駐通知", "音樂播放、下載進度、前景服務這類不停更新的通知", skipOngoing) { scope.launch { c.settings.setSkipOngoing(it) } }
    }
}

fun styleLabel(kind: String, side: String): String =
    (if (kind == SettingsStore.ICON_APP) "原 app 圖示" else "分類圖示") + " · " + (if (side == SettingsStore.SIDE_LEFT) "放左邊" else "放右邊")
