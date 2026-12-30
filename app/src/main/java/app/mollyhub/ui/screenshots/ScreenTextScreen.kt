package app.mollyhub.ui.screenshots

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mollyhub.AppContainer
import app.mollyhub.ledger.LedgerEntryEntity
import app.mollyhub.screenshots.ScreenTextEntity
import app.mollyhub.ui.theme.Molly
import app.mollyhub.ui.theme.dl
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

/** Board 53a: one text capture, top to bottom, with amounts marked and the lines that were booked. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScreenTextScreen(c: AppContainer, id: Long, onBack: () -> Unit, onOpen: (String) -> Unit, onReplace: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repo = c.screenTexts
    val st by remember(id) { repo.dao.observe(id) }.collectAsState(initial = null)
    val booked by remember(id) { c.ledger.dao.observeByScreenText(id) }.collectAsState(initial = emptyList())
    val t = st
    val siblings by produceState(emptyList<ScreenTextEntity>(), t?.packageName, t?.openedAt) {
        val s = t ?: return@produceState
        value = if (s.packageName != null && s.openedAt != null) repo.dao.sameOpen(s.packageName, s.openedAt) else listOf(s)
    }
    val bookedLines by produceState(emptySet<Int>(), t?.id, booked.size) {
        val s = t ?: return@produceState
        val r = repo.review(s)
        // a line counts as booked when an entry from this text has the same amount and name
        value = r.rows.filter { row -> booked.any { it.amount == row.txn.amount && it.name == row.txn.name } }.map { it.txn.line }.toSet()
    }
    var showBooked by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Column {
                    Text(if (t == null) "抓文字" else "${t.appLabel ?: t.packageName ?: "?"} · ${SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(t.takenAt))}",
                        fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    if (t != null) {
                        val i = siblings.indexOfFirst { it.id == t.id }
                        val pos = if (siblings.size > 1 && i >= 0) " · 第 ${i + 1} / ${siblings.size} 屏" else ""
                        Text("${textTriggerLabel(t.trigger, t.screens)}$pos · ${t.text.length} 字", fontSize = 12.sp, color = Molly.TextDim)
                    }
                }
            },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回") } },
            actions = {
                if (t != null && siblings.size > 1) {
                    val i = siblings.indexOfFirst { it.id == t.id }
                    IconButton(onClick = { siblings.getOrNull(i - 1)?.let { onReplace("shots/text/${it.id}") } }, enabled = i > 0) {
                        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "上一屏")
                    }
                    IconButton(onClick = { siblings.getOrNull(i + 1)?.let { onReplace("shots/text/${it.id}") } }, enabled = i < siblings.size - 1) {
                        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "下一屏")
                    }
                }
            },
        )
        if (t == null) return@Column
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).clip(RoundedCornerShape(12.dp)).background(dl(0xFF15233A, 0xFFE3EAFB)).padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Outlined.Info, null, tint = dl(0xFFAFC8FF, 0xFF2F4FA0), modifier = Modifier.padding(top = 2.dp))
                Text("這個 App 不准截圖，這裡是畫面上讀到的文字。遮住的欄位（例如餘額）讀不到。", fontSize = 13.sp, color = dl(0xFFAFC8FF, 0xFF2F4FA0))
            }
            t.lines.forEachIndexed { i, line ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
                    Text("${i + 1}", fontSize = 11.sp, color = Molly.Faint, modifier = Modifier.width(28.dp).padding(top = 2.dp))
                    Text(moneyLine(line), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    if (i in bookedLines) Text("✓ 已記", fontSize = 11.sp, color = Molly.OkText, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 6.dp, top = 2.dp))
                }
            }
            HorizontalDivider(color = Molly.Line, modifier = Modifier.padding(vertical = 10.dp))
            Text(when {
                booked.isNotEmpty() -> "已自動記賬 ${booked.size} 筆" + if (t.inboxId != null) "，其餘交給管家" else ""
                t.inboxId != null -> "格式不認得，已放進截圖收件匣等管家讀取"
                else -> "未記賬"
            }, fontSize = 13.sp, color = Molly.TextDim)
        }
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = {
                (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("抓文字", t.text))
                Toast.makeText(context, "已複製", Toast.LENGTH_SHORT).show()
            }, Modifier.weight(1f)) { Text("複製全文") }
            when {
                booked.isNotEmpty() -> Button(onClick = { showBooked = true }, Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Molly.Pink, contentColor = Molly.OnPink)) { Text("查看這 ${booked.size} 筆") }
                t.inboxId == null -> Button(onClick = { onOpen("shots/text-review/${t.id}") }, Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Molly.Pink, contentColor = Molly.OnPink)) { Text("解析記賬") }
                else -> {}
            }
        }
    }
    if (showBooked) ModalBottomSheet(onDismissRequest = { showBooked = false }, containerColor = Molly.Surface) {
        Text("從這段文字記的", fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        booked.forEach { e -> BookedRow(e) { showBooked = false; onOpen("ledger/entry/${e.id}") } }
        Text(" ", Modifier.padding(12.dp))
    }
}

@Composable
private fun BookedRow(e: LedgerEntryEntity, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(e.name, fontWeight = FontWeight.SemiBold)
            Text(SimpleDateFormat("M月d日 HH:mm", Locale.getDefault()).format(Date(e.at)) + (e.category?.let { " · $it" } ?: ""), fontSize = 12.sp, color = Molly.TextDim)
        }
        Text((if (e.direction == LedgerEntryEntity.IN) "+" else "−") + moneyText(e.amount, e.currency), fontWeight = FontWeight.Bold,
            color = if (e.direction == LedgerEntryEntity.IN) Molly.OkText else Molly.Text)
    }
}

fun moneyText(v: Double, cur: String): String {
    val sym = when (cur) { "HKD" -> "HK$"; "CNY" -> "RMB "; "USD" -> "US$"; "JPY" -> "¥"; else -> "$cur " }
    return sym + String.format(Locale.US, "%,.2f", v)
}
