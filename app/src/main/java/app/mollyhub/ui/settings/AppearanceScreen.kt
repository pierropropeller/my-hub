package app.mollyhub.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mollyhub.ui.common.Divider
import app.mollyhub.ui.common.FootNote
import app.mollyhub.ui.common.Label
import app.mollyhub.ui.common.SubPage
import app.mollyhub.ui.common.SwitchRow
import app.mollyhub.ui.theme.Appearance
import app.mollyhub.ui.theme.Molly

/** 設定 › 外觀 (board 44): 跟隨系統／淺色／深色 + 地圖跟主題. */
@Composable
fun AppearanceScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    SubPage("外觀", onBack) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Preview(dark = true, selected = !Molly.light, modifier = Modifier.weight(1f)) { Appearance.setMode(context, Appearance.DARK) }
            Preview(dark = false, selected = Molly.light, modifier = Modifier.weight(1f)) { Appearance.setMode(context, Appearance.LIGHT) }
        }
        Label("主題")
        listOf(Appearance.SYSTEM to "跟隨系統", Appearance.LIGHT to "淺色", Appearance.DARK to "深色").forEachIndexed { i, (id, name) ->
            Divider(i == 0)
            Row(Modifier.fillMaxWidth().clickable { Appearance.setMode(context, id) }.padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = Appearance.mode == id, onClick = { Appearance.setMode(context, id) })
                Column {
                    Text(name, fontWeight = FontWeight.SemiBold)
                    if (id == Appearance.SYSTEM) Text("手機切換深淺色時一起切換", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        SwitchRow("地圖跟主題", "淺色用淺灰底圖，深色用現在的暗色底圖", Molly.mapFollowsTheme, first = true) { Appearance.setMapFollows(context, it) }
        FootNote("關掉的話，淺色主題下地圖仍然是暗色。")
    }
}

@Composable
private fun Preview(dark: Boolean, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val bg = Color(if (dark) 0xFF0D0B0E else 0xFFFFF8FA)
    val fg = Color(if (dark) 0xFFEDE6EC else 0xFF1F1A1D)
    val dim = Color(if (dark) 0xFFA89BA6 else 0xFF5E5560)
    val banner = Color(if (dark) 0xFF3B1027 else 0xFFFFE1EE)
    val line = Color(if (dark) 0xFF2A2730 else 0xFFEADFE4)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Column(Modifier.fillMaxWidth().height(180.dp).clip(RoundedCornerShape(18.dp)).background(bg)
            .border(if (selected) 2.dp else 1.dp, if (selected) Molly.Pink else Molly.Outline, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick).padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("流水賬", color = fg, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            Box(Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(10.dp)).background(banner))
            listOf("+350" to 0xFF1E7B4A, "−68" to 0, "−100" to 0, "−250" to 0).forEach { (amt, c) ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(14.dp).clip(CircleShape).background(Color(0xFFFFB0D0)))
                    Box(Modifier.width(40.dp).height(5.dp).clip(RoundedCornerShape(3.dp)).background(line))
                    Spacer(Modifier.weight(1f))
                    Text(amt, color = if (c != 0) Color(if (dark) 0xFF6DD58C else 0xFF1E7B4A) else fg, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Text(if (dark) "深色" else "淺色", color = if (selected) Molly.Pink else dim, fontWeight = FontWeight.Bold)
    }
}
