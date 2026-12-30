package app.mollyhub.ui.takeover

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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mollyhub.AppContainer
import app.mollyhub.data.SettingsStore
import app.mollyhub.takeover.TakeoverIcons
import app.mollyhub.ui.common.FootNote
import app.mollyhub.ui.common.Label
import app.mollyhub.ui.common.SubPage
import app.mollyhub.ui.theme.Molly
import kotlinx.coroutines.launch

private data class Sample(val chan: String, val app: String, val time: String, val title: String, val text: String, val tint: Long, val appBg: Long, val letter: String, val icon: String)

/** 代發通知的樣子: four tappable styles with fake notifications showing the current one. */
@Composable
fun TakeoverIconScreen(c: AppContainer, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val cfg by c.settings.takeover.collectAsState(initial = null)
    val channels by c.db.takeover().observeChannels().collectAsState(initial = emptyList())
    val kind = cfg?.iconKind ?: SettingsStore.ICON_CATEGORY
    val side = cfg?.iconSide ?: SettingsStore.SIDE_LEFT
    // Use the user's own channel icons and colours where they exist.
    val samples = remember(channels) {
        fun ch(key: String) = channels.firstOrNull { it.key == key }
        listOf(
            Sample(ch("pay")?.name ?: "收付款", "PayMe", "剛剛", "你已收到 HK$350.00", "來自 陳大文：晚餐 AA",
                ch("pay")?.color ?: 0xFF7A2E52, 0xFFFF8A80, "P", ch("pay")?.iconPath ?: TakeoverIcons.named("錢包")),
            Sample(ch("parcel")?.name ?: "物流", "順豐速運", "1 小時前", "你的快件已放入智能櫃", "取件碼 ●●●●●● · 太古城中心",
                ch("parcel")?.color ?: 0xFF5A4A1A, 0xFFF2C94C, "順", ch("parcel")?.iconPath ?: TakeoverIcons.named("包裹")),
        )
    }

    SubPage("代發通知的樣子", onBack) {
        Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Molly.Card).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("通知欄預覽", style = MaterialTheme.typography.labelMedium, color = Molly.TextDim, modifier = Modifier.padding(start = 4.dp))
            samples.forEach { FakeNotification(it, kind, side) }
        }
        Label("點一下換樣式")
        val opts = listOf(
            Triple(SettingsStore.ICON_CATEGORY, SettingsStore.SIDE_LEFT, "對話樣式，圖示較大"),
            Triple(SettingsStore.ICON_CATEGORY, SettingsStore.SIDE_RIGHT, "一般通知樣式"),
            Triple(SettingsStore.ICON_APP, SettingsStore.SIDE_LEFT, "右下角加分類小徽章"),
            Triple(SettingsStore.ICON_APP, SettingsStore.SIDE_RIGHT, "一般通知樣式"),
        )
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            opts.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { (k, s, sub) ->
                        val on = k == kind && s == side
                        Row(
                            Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
                                .background(if (on) Molly.PinkTint else Molly.Card)
                                .border(2.dp, if (on) Molly.Pink else Molly.Line, RoundedCornerShape(16.dp))
                                .clickable { scope.launch { c.settings.setIconKind(k); c.settings.setIconSide(s) } }
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            MiniLayout(k, s, samples.first())
                            Column(Modifier.weight(1f)) {
                                Text(app.mollyhub.ui.notifications.styleLabel(k, s).replace(" · 放", " · "), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
                                Text(sub, color = Molly.TextDim, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
        Label("通知欄分組")
        val group = cfg?.groupMode ?: SettingsStore.GROUP_ALL
        Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Molly.Card)) {
            listOf(
                SettingsStore.GROUP_ALL to ("全部收成一組" to "所有代發通知疊在一起，在標題列一滑就全部清走"),
                SettingsStore.GROUP_CATEGORY to ("按分類分組" to "每個分類一組，可以只清走某一類"),
                SettingsStore.GROUP_NONE to ("不分組" to "每則通知獨立顯示，要逐條滑走"),
            ).forEach { (key, t) ->
                Row(
                    Modifier.fillMaxWidth().clickable { scope.launch { c.settings.setGroupMode(key) } }.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    RadioButton(selected = group == key, onClick = { scope.launch { c.settings.setGroupMode(key) } })
                    Column(Modifier.weight(1f)) {
                        Text(t.first, fontWeight = FontWeight.Bold)
                        Text(t.second, color = Molly.TextDim, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        FootNote("頂部那個白色小圖示由系統固定，只能是分類圖示。點代發的通知會跳到原 app 的對應頁面。分組設定只影響之後新來的通知。")
    }
}

@Composable
private fun BigIcon(s: Sample, kind: String, size: Dp) {
    if (kind == SettingsStore.ICON_APP) {
        Box(Modifier.size(size).clip(CircleShape).background(Color(s.appBg)), contentAlignment = Alignment.Center) {
            Text(s.letter, color = Color(0xFF1A1A1A), fontWeight = FontWeight.ExtraBold, fontSize = (size.value * 0.42f).sp)
        }
    } else {
        Box(Modifier.size(size).clip(CircleShape).background(Color(s.tint)), contentAlignment = Alignment.Center) { LineIcon(s.icon, size / 2) }
    }
}

@Composable
private fun FakeNotification(s: Sample, kind: String, side: String) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Molly.Card).padding(12.dp), verticalAlignment = Alignment.Top) {
        if (side == SettingsStore.SIDE_LEFT) {
            Box {
                BigIcon(s, kind, 40.dp)
                if (kind == SettingsStore.ICON_APP) Box(Modifier.offset(26.dp, 26.dp).size(18.dp).clip(CircleShape).background(Color(s.tint)), contentAlignment = Alignment.Center) {
                    LineIcon(s.icon, 11.dp)
                }
            }
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (side == SettingsStore.SIDE_RIGHT) {
                    Box(Modifier.size(16.dp).clip(CircleShape).background(Color(s.tint)), contentAlignment = Alignment.Center) { LineIcon(s.icon, 10.dp) }
                    Spacer(Modifier.width(6.dp))
                }
                Text("MollyHub · ${s.chan} · ${s.app} · ${s.time}", style = MaterialTheme.typography.labelSmall, color = Molly.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(s.title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
            Text(s.text, color = Molly.TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 1)
        }
        if (side == SettingsStore.SIDE_RIGHT) { Spacer(Modifier.width(10.dp)); BigIcon(s, kind, 40.dp) }
    }
}

/** The small two-line sketch inside each option tile. */
@Composable
private fun MiniLayout(kind: String, side: String, s: Sample) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (side == SettingsStore.SIDE_LEFT) BigIcon(s, kind, 22.dp)
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Box(Modifier.size(22.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Molly.Muted))
            Box(Modifier.size(14.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Molly.Faint))
        }
        if (side == SettingsStore.SIDE_RIGHT) BigIcon(s, kind, 22.dp)
    }
}
