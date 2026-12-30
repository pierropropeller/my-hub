package app.mollyhub.ui.screenshots

import android.app.TimePickerDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.mollyhub.AppContainer
import app.mollyhub.data.ScreenshotConfig
import app.mollyhub.screenshots.ScreenshotService
import app.mollyhub.ui.common.AppPickerSheet
import app.mollyhub.ui.common.Hint
import app.mollyhub.ui.common.SectionTitle
import app.mollyhub.ui.common.ToggleRow
import app.mollyhub.ui.common.launchableApps
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ScreenshotRulesScreen(c: AppContainer, onBack: () -> Unit, onSplashWords: () -> Unit = {}, onTextRules: () -> Unit = {}) {
    val textCfg by c.screenTexts.config.cfg.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cfg by c.config.screenshots.collectAsState(initial = ScreenshotConfig())
    val labels = remember { launchableApps(context).associate { it.packageName to it.label } }
    var picking by remember { mutableStateOf<String?>(null) }

    fun save(n: ScreenshotConfig) = scope.launch {
        c.config.setScreenshots(n)
        ScreenshotService.scheduleDaily(context)
        if (n.ocrEnabled) c.screenshots.ocrBacklog()
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("截圖規則", fontWeight = FontWeight.SemiBold) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回") } },
        )
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            ToggleRow("自動截圖", "總開關。銀行等標記為安全畫面的 App 系統不允許截圖，會自動略過。", cfg.enabled) { save(cfg.copy(enabled = it)) }
            ToggleRow("文字辨識（OCR）", "在手機上辨識截圖裡的中英文，不會上傳。模型內建在 App 裡。", cfg.ocrEnabled) { save(cfg.copy(ocrEnabled = it)) }
            ToggleRow("開啟時截到就閃一下", "「開啟時」截圖每拍到一張，畫面上方會閃一下「已截 +0.5s」，看得出有沒有截在刷新前。提示本身不會被截進去。", cfg.flashOnOpen) { save(cfg.copy(flashOnOpen = it)) }

            app.mollyhub.ui.common.NavRow(androidx.compose.material.icons.Icons.Outlined.TextFields, "抓文字（不准截圖的 App）",
                if (textCfg.apps.isEmpty()) "銀行、錢包等截不到圖的，改讀畫面文字" else "${textCfg.apps.size} 個 App", first = true, onClick = onTextRules)

            SectionTitle("開啟 App 時截圖")
            AppChips(cfg.onOpenApps, labels, onAdd = { picking = "open" }) { save(cfg.copy(onOpenApps = cfg.onOpenApps - it)) }
            androidx.compose.material3.TextButton(onClick = onSplashWords, Modifier.padding(horizontal = 8.dp)) {
                Text("開屏廣告偵測字詞（${cfg.splashWords.size} 個通用 · ${cfg.splashWordsByApp.size} 個 App 另設）")
            }

            SectionTitle("在前景時每隔幾分鐘截圖")
            FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0, 1, 3, 5, 10, 15, 30, 60).forEach { m ->
                    FilterChip(selected = cfg.intervalMinutes == m, onClick = { save(cfg.copy(intervalMinutes = m)) },
                        label = { Text(if (m == 0) "關閉" else "$m 分鐘") })
                }
            }
            if (cfg.intervalMinutes > 0) {
                Hint("以下 App 在前景時套用：")
                AppChips(cfg.intervalApps, labels, onAdd = { picking = "interval" }) { save(cfg.copy(intervalApps = cfg.intervalApps - it)) }
            }

            SectionTitle("每天固定時間截圖")
            Hint("到時間時截下當下的畫面；螢幕關著就略過。")
            FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                cfg.dailyTimes.sorted().forEach { t ->
                    InputChip(selected = false, onClick = { save(cfg.copy(dailyTimes = cfg.dailyTimes - t)) }, label = { Text(t) },
                        trailingIcon = { Icon(Icons.Outlined.Close, "移除") })
                }
                AssistChip(onClick = {
                    TimePickerDialog(context, { _, h, m -> save(cfg.copy(dailyTimes = cfg.dailyTimes + "%02d:%02d".format(h, m))) }, 21, 0, true).show()
                }, label = { Text("新增時間") }, leadingIcon = { Icon(Icons.Outlined.Add, null) })
            }
        }
    }

    picking?.let { which ->
        AppPickerSheet(
            title = if (which == "open") "開啟時截圖的 App" else "定時截圖的 App",
            initial = if (which == "open") cfg.onOpenApps else cfg.intervalApps,
            onDismiss = { picking = null },
        ) { set ->
            picking = null
            save(if (which == "open") cfg.copy(onOpenApps = set) else cfg.copy(intervalApps = set))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppChips(pkgs: Set<String>, labels: Map<String, String>, onAdd: () -> Unit, onRemove: (String) -> Unit) {
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        pkgs.sortedBy { labels[it] ?: it }.forEach { p ->
            InputChip(selected = false, onClick = { onRemove(p) }, label = { Text(labels[p] ?: p) },
                trailingIcon = { Icon(Icons.Outlined.Close, "移除") })
        }
        OutlinedButton(onClick = onAdd) {
            Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Outlined.Add, null); Text("選擇 App") }
        }
    }
}
