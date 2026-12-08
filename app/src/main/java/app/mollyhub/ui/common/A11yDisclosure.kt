package app.mollyhub.ui.common

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.mollyhub.ui.theme.Molly

/**
 * Prominent disclosure for the accessibility service (Google Play policy): before MollyHub sends
 * the user to the system 無障礙 page, it says what the service reads and does and gets an explicit yes.
 * The yes is remembered, so later "去設定" buttons go straight to the settings page.
 */
object A11yDisclosure {
    private fun prefs(c: Context) = c.getSharedPreferences("disclosure", Context.MODE_PRIVATE)
    fun accepted(c: Context) = prefs(c).getBoolean("a11y", false)
    fun accept(c: Context) = prefs(c).edit().putBoolean("a11y", true).apply()
    fun settingsIntent(): Intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    const val TITLE = "MollyHub 會用到無障礙服務"
    val POINTS = listOf(
        "讀取前景 App 的名稱和畫面上的文字，用來判斷甚麼時候截圖、略過開屏廣告，並把文字存成可搜尋的記錄。",
        "依你設定的規則截取螢幕畫面：開啟指定 App 時、前景每隔幾分鐘、每天固定時間，以及你按下的輔助截圖。",
        "輔助截圖時代你捲動畫面，並顯示一個小浮窗提示進度。",
    )
    const val PRIVACY = "截圖和畫面文字只存在這部手機上。只有你自己開啟 Notion 同步，或用你自己的 MCP 連線讀取時才會傳出去；MollyHub 不會拿來做廣告，也不會分享給其他人。隨時可以在系統「無障礙」設定裡關掉。"
}

/** Returns a click handler: shows the disclosure the first time, then opens the system 無障礙 settings. */
@Composable
fun rememberAccessibilityOpener(): () -> Unit {
    val context = LocalContext.current
    var show by remember { mutableStateOf(false) }
    if (show) AlertDialog(
        onDismissRequest = { show = false },
        title = { Text(A11yDisclosure.TITLE) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("開啟「MollyHub 自動截圖」無障礙服務後，MollyHub 會：", fontWeight = FontWeight.SemiBold)
                A11yDisclosure.POINTS.forEach { Text("・$it", style = MaterialTheme.typography.bodyMedium) }
                Text(A11yDisclosure.PRIVACY, style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                show = false
                A11yDisclosure.accept(context)
                context.startActivity(A11yDisclosure.settingsIntent())
            }) { Text("同意，前往設定") }
        },
        dismissButton = { TextButton(onClick = { show = false }) { Text("不要") } },
    )
    return {
        if (A11yDisclosure.accepted(context)) context.startActivity(A11yDisclosure.settingsIntent()) else show = true
    }
}
