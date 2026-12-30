package app.mollyhub.ui.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mollyhub.screenshots.ScreenTextEntity
import app.mollyhub.screenshots.TextParse
import app.mollyhub.ui.common.AppIcon
import app.mollyhub.ui.theme.Molly
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun textTriggerLabel(t: String, screens: Int = 1) = when (t) {
    "open" -> "開啟時"; "change" -> "畫面變化"; "manual" -> "快捷開關"; "page" -> "整頁 · $screens 屏"
    "long" -> "長截圖改抓文字 · $screens 屏"; "frames" -> "連續改抓文字 · $screens 屏"; "secure" -> "截不到圖，改存文字"; else -> t
}

/** The line with its amounts marked: spending pink, income green. */
fun moneyLine(line: String): AnnotatedString = buildAnnotatedString {
    append(line)
    TextParse.amounts(line).forEach { a ->
        val income = a.sign > 0
        addStyle(SpanStyle(fontWeight = FontWeight.Bold, color = if (income) Molly.OkText else Molly.PinkText,
            background = if (income) Molly.OkBg else Molly.PinkTint), a.range.first, a.range.last + 1)
    }
}

/** 圖片 N | 文字 N — shown only on days that have both. */
@Composable
fun ShotTextToggle(mode: String, images: Int, texts: Int, onPick: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).height(36.dp).clip(RoundedCornerShape(18.dp))
        .border(1.dp, Molly.Faint, RoundedCornerShape(18.dp))) {
        listOf(Triple("img", "圖片 $images", Icons.Outlined.Image), Triple("text", "文字 $texts", Icons.Outlined.TextFields)).forEach { (k, label, icon) ->
            val on = mode == k
            Row(Modifier.weight(1f).fillMaxWidth().background(if (on) Molly.PinkContainer else Color.Transparent).clickable { onPick(k) }
                .padding(vertical = 8.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, Modifier.size(16.dp), tint = if (on) Molly.OnPinkContainer else Molly.TextDim)
                Spacer(Modifier.width(6.dp))
                Text(label, fontSize = 13.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.SemiBold, color = if (on) Molly.OnPinkContainer else Molly.TextDim)
            }
        }
    }
}

@Composable
fun TextTag(text: String, bg: Color, fg: Color) {
    Text(text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = fg,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(bg).padding(horizontal = 6.dp, vertical = 1.dp))
}

private val hm = SimpleDateFormat("HH:mm", Locale.getDefault())

@Composable
fun ScreenTextList(texts: List<ScreenTextEntity>, onOpen: (Long) -> Unit) {
    LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
        items(texts, key = { it.id }) { t ->
            Row(Modifier.fillMaxWidth().clickable { onOpen(t.id) }.padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (t.packageName != null) AppIcon(t.packageName, 36.dp) else Spacer(Modifier.size(36.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(t.appLabel ?: t.packageName ?: "?", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(hm.format(Date(t.takenAt)), style = MaterialTheme.typography.labelMedium, color = Molly.TextDim)
                    }
                    val preview = t.lines.take(3)
                    Text(buildAnnotatedString { preview.forEachIndexed { i, l -> if (i > 0) append("\n"); append(moneyLine(l)) } },
                        style = MaterialTheme.typography.bodySmall, color = Molly.TextSoft, maxLines = 3, overflow = TextOverflow.Ellipsis, lineHeight = 18.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        when {
                            t.booked > 0 -> TextTag("自動記賬 ${t.booked} 筆", Molly.OkBg, Molly.OkOnBg)
                            t.inboxId != null -> TextTag("格式不認得 · 交給管家", Molly.WarnBg, Molly.WarnText)
                        }
                        Text(textTriggerLabel(t.trigger, t.screens), fontSize = 12.sp, color = Molly.Muted)
                    }
                }
            }
            HorizontalDivider(color = Molly.Line)
        }
    }
}
