package app.mollyhub.ui.screenshots

import android.app.StatusBarManager
import android.content.ComponentName
import android.graphics.drawable.Icon as GIcon
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mollyhub.AppContainer
import app.mollyhub.R
import app.mollyhub.screenshots.TextGrabTile
import app.mollyhub.ui.common.AppIcon
import app.mollyhub.ui.common.AppPickerSheet
import app.mollyhub.ui.common.Divider
import app.mollyhub.ui.common.FootNote
import app.mollyhub.ui.common.Label
import app.mollyhub.ui.common.SubPage
import app.mollyhub.ui.common.SwitchRow
import app.mollyhub.ui.common.appLabel
import app.mollyhub.ui.theme.Molly

/** Board 53b: 截圖規則 › 抓文字. */
@Composable
fun TextRulesScreen(c: AppContainer, onBack: () -> Unit) {
    val context = LocalContext.current
    val store = c.screenTexts.config
    val cfg by store.cfg.collectAsState()
    val refused by store.refused.collectAsState()
    var picking by remember { mutableStateOf(false) }
    val suggest = refused.filterKeys { it !in cfg.apps && it !in cfg.dismissed }

    SubPage("抓文字", onBack) {
        FootNote("有些 App（銀行、錢包）不准截圖。加進這裡的 App 改為讀畫面上的文字，存進 截圖 › 文字。")
        Label("App")
        cfg.apps.sortedBy { appLabel(context, it) }.forEachIndexed { i, pkg ->
            Divider(i == 0)
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AppIcon(pkg, 32.dp)
                Text(appLabel(context, pkg), fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Switch(checked = true, onCheckedChange = { store.update { s -> s.copy(apps = s.apps - pkg) } })
            }
        }
        suggest.forEach { (pkg, n) ->
            Divider(cfg.apps.isEmpty() && pkg == suggest.keys.first())
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AppIcon(pkg, 32.dp)
                Column(Modifier.weight(1f)) {
                    Text(appLabel(context, pkg), fontWeight = FontWeight.SemiBold)
                    Text("開啟時截不到圖（這週 $n 次）", fontSize = 12.sp, color = Molly.WarnText)
                }
                TextButton(onClick = { store.update { s -> s.copy(dismissed = s.dismissed + pkg) } }) { Text("不用", color = Molly.TextDim) }
                TextButton(onClick = { store.update { s -> s.copy(apps = s.apps + pkg) } }) { Text("加入", color = Molly.PinkText, fontWeight = FontWeight.Bold) }
            }
        }
        Divider(cfg.apps.isEmpty() && suggest.isEmpty())
        Row(Modifier.fillMaxWidth().clickable { picking = true }.padding(horizontal = 20.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Outlined.Add, null, tint = Molly.PinkText)
            Text("加入 App", color = Molly.PinkText, fontWeight = FontWeight.SemiBold)
        }

        Label("甚麼時候抓")
        SwitchRow("開啟時", "打開 App 就讀一次", cfg.onOpen, first = true) { v -> store.update { it.copy(onOpen = v) } }
        SwitchRow("畫面變化", "捲動或換頁後再讀，最多每 2 秒一次，一樣的不重複存", cfg.onChange) { v -> store.update { it.copy(onChange = v) } }
        Divider(false)
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text("快捷開關「抓文字」", fontWeight = FontWeight.SemiBold)
                Text("通知欄按一下抓這一屏；長按自動往下捲，抓整頁", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
            }
            TextButton(onClick = { addTile(context) }) { Text("加入", color = Molly.PinkText, fontWeight = FontWeight.Bold) }
        }

        Label("記賬")
        SwitchRow("認得出的交易直接記賬", "有日期和金額的行按規則記進流水賬，和通知已記的不重複", cfg.autoBook, first = true) { v -> store.update { it.copy(autoBook = v) } }
        SwitchRow("認不出的交給管家", "有金額但讀不出是哪一筆的，放進截圖收件匣等管家讀取", cfg.toButler) { v -> store.update { it.copy(toButler = v) } }
        FootNote("文字只存在手機上。沒有記賬、也沒交給管家的，30 日後自動刪除。")
    }
    if (picking) AppPickerSheet("抓文字的 App", cfg.apps, onDismiss = { picking = false }) { set ->
        store.update { it.copy(apps = set) }; picking = false
    }
}

private fun addTile(context: android.content.Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val sbm = context.getSystemService(StatusBarManager::class.java)
        sbm.requestAddTileService(ComponentName(context, TextGrabTile::class.java), "抓文字",
            GIcon.createWithResource(context, R.drawable.ic_tile_text), context.mainExecutor) { r ->
            if (r == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) Toast.makeText(context, "已經加入了", Toast.LENGTH_SHORT).show()
        }
    } else Toast.makeText(context, "拉下通知欄 › 編輯，把「抓文字」拖進去", Toast.LENGTH_LONG).show()
}
