package app.mollyhub.ui.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mollyhub.AppContainer
import app.mollyhub.screenshots.ScreenTextEntity
import app.mollyhub.ui.theme.Molly
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val timeFormat = DateTimeFormatter.ofPattern("M/d HH:mm")
private fun stamp(at: Long) = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(timeFormat)

/** 截圖 › 文字: what 抓文字 has read in the last 30 days, newest first. Tap a row for the full text. */
@Composable
fun TextCapturesScreen(c: AppContainer, onBack: () -> Unit) {
    var open by remember { mutableStateOf<Long?>(null) }
    val rows by produceState<List<ScreenTextEntity>?>(null) {
        value = c.db.screenTexts().range(0, Long.MAX_VALUE, 200)
    }
    Column(Modifier.fillMaxSize().background(Molly.Bg)) {
        TextButton(onClick = onBack) { Text("‹ 返回") }
        Text("抓到的文字", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 16.dp))
        if (rows?.isEmpty() == true) Text("還沒有。用快捷開關「抓文字」抓一屏，長按抓整頁。", color = Molly.TextDim, modifier = Modifier.padding(16.dp))
        LazyColumn(Modifier.fillMaxSize()) {
            items(rows.orEmpty(), key = { it.id }) { r ->
                Column(Modifier.fillMaxWidth().clickable { open = if (open == r.id) null else r.id }.padding(16.dp, 10.dp)) {
                    Text("${r.appLabel ?: r.packageName ?: "?"} · ${stamp(r.takenAt)} · ${r.lineCount} 行", color = Molly.Muted, style = MaterialTheme.typography.labelMedium)
                    if (open == r.id) SelectionContainer { Text(r.text) }
                    else Text(r.text, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
                HorizontalDivider(color = Molly.Line)
            }
        }
    }
}
