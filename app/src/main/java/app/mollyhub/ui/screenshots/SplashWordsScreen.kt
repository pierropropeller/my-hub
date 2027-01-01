package app.mollyhub.ui.screenshots

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.mollyhub.AppContainer
import app.mollyhub.data.ScreenshotConfig
import app.mollyhub.ui.common.AppPickerSheet
import app.mollyhub.ui.common.Hint
import app.mollyhub.ui.common.SectionTitle
import app.mollyhub.ui.common.launchableApps
import kotlinx.coroutines.launch

/** The button labels that mark a launch ad (跳過, Skip…), for all apps and per app. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SplashWordsScreen(c: AppContainer, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cfg by c.config.screenshots.collectAsState(initial = ScreenshotConfig())
    val labels = remember { launchableApps(context).associate { it.packageName to it.label } }
    var picking by remember { mutableStateOf(false) }
    // Apps just picked that have no words yet (the store drops empty lists).
    var fresh by remember { mutableStateOf(emptySet<String>()) }

    fun save(n: ScreenshotConfig) = scope.launch { c.config.setScreenshots(n) }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("開屏廣告偵測", fontWeight = FontWeight.SemiBold) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回") } },
        )
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Hint("一開 App 時，畫面上如果有按鈕的字剛好是下面其中一個（倒數秒數不算，例如「跳過 3」也算「跳過」），就當成開屏廣告，等它消失才開始截。SplashActivity 這類啟動頁也會自動略過。")

            SectionTitle("所有 App 通用")
            WordChips(cfg.splashWords,
                onRemove = { w -> save(cfg.copy(splashWords = cfg.splashWords - w)) },
                onAdd = { w -> save(cfg.copy(splashWords = cfg.splashWords + w)) })
            if (cfg.splashWords != ScreenshotConfig.DEFAULT_SPLASH_WORDS) {
                TextButton(onClick = { save(cfg.copy(splashWords = ScreenshotConfig.DEFAULT_SPLASH_WORDS)) }, Modifier.padding(horizontal = 8.dp)) {
                    Text("恢復預設")
                }
            }

            SectionTitle("個別 App 額外加的")
            Hint("只對那個 App 生效，和上面的一起用。")
            val apps = (cfg.splashWordsByApp.keys + fresh).sortedBy { labels[it] ?: it }
            apps.forEach { pkg ->
                val words = cfg.splashWordsByApp[pkg].orEmpty()
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(labels[pkg] ?: pkg, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    IconButton(onClick = {
                        fresh = fresh - pkg
                        save(cfg.copy(splashWordsByApp = cfg.splashWordsByApp - pkg))
                    }) { Icon(Icons.Outlined.Close, "移除這個 App") }
                }
                WordChips(words,
                    onRemove = { w -> save(cfg.copy(splashWordsByApp = cfg.splashWordsByApp + (pkg to words - w))) },
                    onAdd = { w -> save(cfg.copy(splashWordsByApp = cfg.splashWordsByApp + (pkg to words + w))) })
            }
            OutlinedButton(onClick = { picking = true }, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Outlined.Add, null); Text("加 App") }
            }
        }
    }

    if (picking) {
        val current = cfg.splashWordsByApp.keys + fresh
        AppPickerSheet(title = "要額外設定的 App", initial = current, onDismiss = { picking = false }) { set ->
            picking = false
            fresh = set - cfg.splashWordsByApp.keys
            val removed = current - set
            if (removed.isNotEmpty()) save(cfg.copy(splashWordsByApp = cfg.splashWordsByApp - removed))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WordChips(words: List<String>, onRemove: (String) -> Unit, onAdd: (String) -> Unit) {
    var input by remember { mutableStateOf("") }
    fun add() {
        val w = input.trim()
        if (w.isNotEmpty() && w !in words) onAdd(w)
        input = ""
    }
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        words.forEach { w ->
            InputChip(selected = false, onClick = { onRemove(w) }, label = { Text(w) },
                trailingIcon = { Icon(Icons.Outlined.Close, "移除") })
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(input, { input = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("新增，例如 跳過") },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { add() }))
        IconButton(onClick = { add() }) { Icon(Icons.Outlined.Add, "新增") }
    }
}
