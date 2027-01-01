package app.mollyhub.ui.screenshots

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mollyhub.AppContainer
import app.mollyhub.ledger.LedgerEntryEntity
import app.mollyhub.screenshots.ScreenTextEntity
import app.mollyhub.screenshots.ScreenTextRepository
import app.mollyhub.ui.common.Label
import app.mollyhub.ui.theme.Molly
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

/** Board 53d 「解析結果」: what a long text capture read, checked by the user before anything is booked. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TextReviewScreen(c: AppContainer, id: Long, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repo = c.screenTexts
    var st by remember { mutableStateOf<ScreenTextEntity?>(null) }
    val rows = remember { mutableStateListOf<ScreenTextRepository.Row>() }
    val ticked = remember { mutableStateListOf<Boolean>() }
    var unreadable by remember { mutableStateOf(emptyList<String>()) }
    var editing by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(id) {
        val s = repo.dao.get(id) ?: return@LaunchedEffect
        st = s
        val r = repo.review(s)
        rows.clear(); rows += r.rows
        ticked.clear(); ticked += r.rows.map { it.dupOf == null }
        unreadable = r.unreadable
    }

    val s = st
    val nBook = ticked.count { it }
    val nDup = rows.count { it.dupOf != null }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Column {
                    Text("解析結果", fontWeight = FontWeight.Bold)
                    if (s != null) Text("${s.appLabel ?: ""} · ${s.screens} 屏 · ${s.lineCount} 行", fontSize = 12.sp, color = Molly.TextDim)
                }
            },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回") } },
            actions = { if (s != null) TextButton(onClick = { onOpen("shots/text/${s.id}") }) { Text("原文", color = Molly.PinkText) } },
        )
        if (s == null) return@Column
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SummaryCell("要記", "${rows.size - nDup}", Molly.PinkText, Modifier.weight(1f))
                SummaryCell("已有略過", "$nDup", Molly.TextDim, Modifier.weight(1f))
                SummaryCell("認不出", "${unreadable.size}", Molly.WarnText, Modifier.weight(1f))
            }
            if (rows.isEmpty() && unreadable.isEmpty()) Text("沒有讀到交易。文字已存在 截圖 › 文字。", color = Molly.TextDim, modifier = Modifier.padding(20.dp))
            var lastDate: java.time.LocalDate? = null
            rows.forEachIndexed { i, r ->
                if (r.txn.date != lastDate) {
                    lastDate = r.txn.date
                    Label(r.txn.date.format(DateTimeFormatter.ofPattern("M 月 d 日")))
                }
                ReviewRow(r, ticked[i], onTick = { ticked[i] = it }, onEdit = { editing = i })
                HorizontalDivider(color = Molly.Line, modifier = Modifier.padding(horizontal = 16.dp))
            }
            if (unreadable.isNotEmpty()) {
                Label("認不出 · 交給管家")
                unreadable.forEach { l ->
                    Text(moneyLine(l), fontSize = 13.sp, color = Molly.TextSoft, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    repo.toButler(s)
                    Toast.makeText(context, "已放進截圖收件匣，等管家讀取", Toast.LENGTH_SHORT).show()
                    onBack()
                }
            }, modifier = Modifier.weight(1f)) { Text("全部交給管家") }
            Button(enabled = !busy && (nBook > 0 || unreadable.isNotEmpty()), onClick = {
                busy = true
                scope.launch {
                    val n = repo.book(s, rows.filterIndexed { i, _ -> ticked[i] })
                    if (unreadable.isNotEmpty() && repo.config.cfg.value.toButler) repo.toButler(s, unreadable)
                    Toast.makeText(context, "已記 $n 筆" + if (unreadable.isNotEmpty()) "，${unreadable.size} 行交給管家" else "", Toast.LENGTH_SHORT).show()
                    onBack()
                }
            }, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Molly.Pink, contentColor = Molly.OnPink)) {
                Text(if (nBook > 0) "記入 $nBook 筆" else "交出認不出的")
            }
        }
    }

    editing?.let { i ->
        val r = rows[i]
        var name by remember(i) { mutableStateOf(r.txn.name) }
        var amount by remember(i) { mutableStateOf(String.format(java.util.Locale.US, "%.2f", r.txn.amount)) }
        var income by remember(i) { mutableStateOf(r.txn.direction == LedgerEntryEntity.IN) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("改這一筆") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text("名稱") }, singleLine = true)
                    OutlinedTextField(amount, { amount = it }, label = { Text("金額（${r.txn.currency}）") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(income, { income = it }); Text("收入")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val v = amount.replace(",", "").toDoubleOrNull()
                    if (v != null && name.isNotBlank()) {
                        rows[i] = r.copy(txn = r.txn.copy(name = name.trim(), amount = v, direction = if (income) LedgerEntryEntity.IN else LedgerEntryEntity.OUT))
                        ticked[i] = true
                    }
                    editing = null
                }) { Text("好") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun SummaryCell(label: String, value: String, color: androidx.compose.ui.graphics.Color, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(Molly.PinkTint).padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = color)
        Text(label, fontSize = 12.sp, color = Molly.TextDim)
    }
}

@Composable
private fun ReviewRow(r: ScreenTextRepository.Row, checked: Boolean, onTick: (Boolean) -> Unit, onEdit: () -> Unit) {
    val dup = r.dupOf
    val alpha = if (dup != null && !checked) 0.5f else 1f
    Row(Modifier.fillMaxWidth().clickable(onClick = onEdit).padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onTick)
        Column(Modifier.weight(1f)) {
            Text(r.txn.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Molly.Text.copy(alpha = alpha))
            val sub = buildString {
                r.txn.time?.let { append(it.format(DateTimeFormatter.ofPattern("HH:mm"))) }
                if (dup != null) { if (isNotEmpty()) append(" · "); append("通知已記：${dup.name}") }
            }
            if (sub.isNotEmpty()) Text(sub, fontSize = 12.sp, color = if (dup != null) Molly.Muted else Molly.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        val inc = r.txn.direction == LedgerEntryEntity.IN
        Text((if (inc) "+" else "−") + moneyText(r.txn.amount, r.txn.currency), fontWeight = FontWeight.Bold,
            color = (if (inc) Molly.OkText else Molly.Text).copy(alpha = alpha))
    }
}
