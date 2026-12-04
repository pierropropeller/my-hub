package app.mollyhub.ui.ledger

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mollyhub.AppContainer
import app.mollyhub.data.LedgerConfig
import app.mollyhub.ledger.LedgerEntryEntity
import app.mollyhub.ledger.LedgerParse
import app.mollyhub.ui.common.DatePickButton
import app.mollyhub.ui.common.SubPage
import app.mollyhub.ui.common.SwitchRow
import app.mollyhub.ui.theme.Molly
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val CURRENCIES = listOf("HKD", "CNY", "JPY", "USD", "TWD", "EUR")

/** 記錄詳情 (view, edit, delete). [id] 0 = new; [pendingId] prefills from an 未分類 notification. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LedgerEntryScreen(c: AppContainer, id: Long, pendingId: Long?, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val cfg by c.features.ledger.collectAsState(initial = LedgerConfig())
    val saved by remember(id) { c.ledger.dao.observe(id) }.collectAsState(initial = null)
    var editing by remember { mutableStateOf(id == 0L) }
    var draft by remember { mutableStateOf<LedgerEntryEntity?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    LaunchedEffect(id, pendingId) {
        if (id != 0L) return@LaunchedEffect
        val p = pendingId?.let { c.ledger.dao.pending(it) }
        val guess = p?.let { LedgerParse.guess(it.text) }
        val cfgNow = c.features.ledgerNow()
        draft = LedgerEntryEntity(
            at = p?.at ?: System.currentTimeMillis(), name = "", amount = guess?.second ?: 0.0, currency = guess?.first ?: "HKD",
            account = p?.let { cfgNow.accountFor(it.packageName) }, source = if (p != null) LedgerEntryEntity.SRC_NOTIF else LedgerEntryEntity.SRC_MANUAL,
            notificationId = p?.notificationId,
        )
    }

    val e = if (editing) draft else saved
    SubPage(if (id == 0L) "記一筆" else "記錄詳情", onBack, actions = {
        if (id != 0L && !editing && saved != null) OutlinedButton(onClick = { draft = saved; editing = true }, modifier = Modifier.padding(end = 8.dp)) { Text("編輯") }
    }) {
        if (e == null) return@SubPage
        if (editing) EditForm(e, cfg, onChange = { draft = it }, onCancel = { if (id == 0L) onBack() else editing = false }) { final ->
            scope.launch {
                val x = if (final.currency == "HKD") final.copy(hkd = final.amount) else final
                if (id == 0L) {
                    c.ledger.add(x)
                    pendingId?.let { c.ledger.resolvePending(it, "recorded", "你：已記一筆（${x.category ?: x.name}）", LedgerEntryEntity.BY_ME) }
                    onBack()
                } else { c.ledger.update(x); editing = false }
            }
        } else View(c, e, onOpen) { confirmDelete = true }
    }

    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false }, title = { Text("刪除這筆？") },
        text = { Text("Notion 上對應的一行也會在下次同步時刪除。") },
        confirmButton = { TextButton(onClick = { confirmDelete = false; scope.launch { c.ledger.delete(id); onBack() } }) { Text("刪除", color = Color(0xFFFFB4AB)) } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } })
}

@Composable
private fun InfoRow(k: String, first: Boolean = false, content: @Composable () -> Unit) {
    if (!first) HorizontalDivider(color = LedgerColors.Line, modifier = Modifier.padding(horizontal = 20.dp))
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(k, color = Molly.TextDim, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(64.dp))
        Box(Modifier.weight(1f)) { content() }
    }
}

@Composable
private fun View(c: AppContainer, e: LedgerEntryEntity, onOpen: (String) -> Unit, onDelete: () -> Unit) {
    val dtf = DateTimeFormatter.ofPattern("M 月 d 日（E）HH:mm", java.util.Locale.TRADITIONAL_CHINESE)
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 14.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        LetterAvatar(e.account ?: e.name, e.account ?: e.name, 48.dp)
        Text(e.name, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Text(signedMoney(e), fontWeight = FontWeight.ExtraBold, fontSize = 32.sp, color = if (e.direction == LedgerEntryEntity.IN && !e.internal) LedgerColors.Green else Molly.Text)
        Text((e.hkd?.takeIf { e.currency != "HKD" }?.let { "≈ ${money(it)} · " } ?: if (e.pending) "待結算港幣 · " else "") + timeOf(e.at).format(dtf),
            color = Molly.TextDim, style = MaterialTheme.typography.bodyMedium)
    }
    InfoRow("分類", first = true) { if (e.internal) CategoryChip("內部轉帳") else e.category?.let { CategoryChip(it) } ?: Text("未分", color = LedgerColors.Muted) }
    InfoRow("帳戶") { Text(e.account ?: "—", fontWeight = FontWeight.SemiBold) }
    InfoRow("幣種") {
        Text(when (e.currency) {
            "HKD" -> "HKD · 寫入 Notion「HKD」欄"
            "CNY" -> "RMB · 寫入 Notion「RMB」欄"
            else -> "${e.currency} · Notion 名稱後面加原幣金額"
        }, fontWeight = FontWeight.SemiBold)
    }
    InfoRow("備註") { Text(e.note ?: "無", color = if (e.note == null) LedgerColors.Muted else Molly.Text, fontWeight = FontWeight.SemiBold) }

    Text("來源", color = Color(0xFFFFB0D0), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 4.dp))
    val notif by produceState<app.mollyhub.data.NotificationEntity?>(null, e.notificationId) {
        value = e.notificationId?.let { c.db.notifications().byIds(listOf(it)).firstOrNull() }
    }
    val inbox by produceState<app.mollyhub.ledger.LedgerInboxEntity?>(null, e.inboxId) { value = e.inboxId?.let { c.ledger.dao.inbox(it) } }
    when {
        notif != null -> Column(Modifier.padding(horizontal = 20.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val n = notif!!
            Text("通知：${n.appLabel} · ${timeOf(n.postedAt).format(DateTimeFormatter.ofPattern("M/d HH:mm"))}", fontWeight = FontWeight.Bold)
            Text(listOfNotNull(n.title, n.bigText ?: n.text).joinToString("\n"), style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
        }
        inbox != null -> Row(Modifier.fillMaxWidth().clickable { onOpen("ledger/inbox") }.padding(horizontal = 20.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            val i = inbox!!
            Box(Modifier.size(44.dp, 64.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFF16201A)).border(1.dp, Color(0xFF3A3540), RoundedCornerShape(6.dp)))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("截圖：${i.title}", fontWeight = FontWeight.Bold)
                Text(timeOf(i.createdAt).format(DateTimeFormatter.ofPattern("M/d HH:mm")) + " " + kindLabel(i.kind) + (i.result?.let { "\n$it" } ?: ""),
                    style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                Text(if (i.pathsJson == "[]") "圖已刪除，記錄保留" else "圖會在處理後 30 天刪除，記錄會保留", fontSize = 11.sp, color = LedgerColors.Muted)
            }
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = LedgerColors.Muted)
        }
        else -> Text(if (e.source == LedgerEntryEntity.SRC_MCP) "管家直接寫入" else "手動記錄", color = Molly.TextDim, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
    }
    val at = DateTimeFormatter.ofPattern("M/d HH:mm")
    InfoRow("寫入", first = true) {
        Text(when (e.createdBy) { LedgerEntryEntity.BY_RULE -> "規則"; LedgerEntryEntity.BY_BUTLER -> "管家"; else -> "你" } + " · " + timeOf(e.createdAt).format(at), fontWeight = FontWeight.SemiBold)
    }
    InfoRow("Notion") {
        Text(when {
            e.notionSyncedAt != null && e.updatedAt <= e.notionSyncedAt -> "已同步 " + timeOf(e.notionSyncedAt).format(at)
            e.notionSyncedAt != null -> "有改動，等下次同步"
            else -> "等同步"
        }, color = if (e.notionSyncedAt != null && e.updatedAt <= e.notionSyncedAt) Color(0xFF9FE3B4) else Molly.TextDim, fontWeight = FontWeight.SemiBold)
    }
    OutlinedButton(onClick = onDelete, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 20.dp).height(48.dp)) {
        Text("刪除這筆", color = Color(0xFFFFB4AB), fontWeight = FontWeight.Bold)
    }
}

internal fun kindLabel(k: String) = when (k) { "long" -> "長截圖"; "frames" -> "連續截圖"; else -> "上載" }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditForm(e: LedgerEntryEntity, cfg: LedgerConfig, onChange: (LedgerEntryEntity) -> Unit, onCancel: () -> Unit, onSave: (LedgerEntryEntity) -> Unit) {
    var amountText by remember(e.id) { mutableStateOf(if (e.amount > 0) LedgerParse.fmtAmount(e.amount).replace(",", "") else "") }
    var hkdText by remember(e.id) { mutableStateOf(e.hkd?.takeIf { e.currency != "HKD" }?.let { LedgerParse.fmtAmount(it).replace(",", "") } ?: "") }
    var otherCur by remember { mutableStateOf(e.currency.takeIf { it !in CURRENCIES } ?: "") }
    var pickTime by remember { mutableStateOf(false) }
    val local = timeOf(e.at).toLocalDateTime()
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        PickChips(listOf(LedgerEntryEntity.OUT to "支出", LedgerEntryEntity.IN to "收入"), e.direction) { onChange(e.copy(direction = it)) }
        OutlinedTextField(e.name, { onChange(e.copy(name = it)) }, label = { Text("名稱") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(amountText, { v -> amountText = v; LedgerParse.amount(v)?.let { onChange(e.copy(amount = kotlin.math.abs(it))) } },
                label = { Text("金額") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
            if (e.currency != "HKD") OutlinedTextField(hkdText, { v -> hkdText = v; onChange(e.copy(hkd = LedgerParse.amount(v)?.let { kotlin.math.abs(it) })) },
                label = { Text("港幣金額") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
        }
        Text("幣種", color = Molly.TextDim, style = MaterialTheme.typography.bodySmall)
        PickChips(CURRENCIES.map { it to if (it == "CNY") "RMB" else it }, e.currency.takeIf { it in CURRENCIES }) {
            onChange(e.copy(currency = it, pending = if (it == "HKD" || it == "CNY") false else e.hkd == null))
        }
        OutlinedTextField(otherCur, { v -> otherCur = v.uppercase().take(3); if (otherCur.length == 3) onChange(e.copy(currency = otherCur, pending = e.hkd == null)) },
            label = { Text("其他幣種（三個字母）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Text("分類", color = Molly.TextDim, style = MaterialTheme.typography.bodySmall)
        PickChips(listOf<Pair<String?, String>>(null to "不分") + cfg.categories.map { it to it }, e.category) { onChange(e.copy(category = it)) }
        Text("帳戶", color = Molly.TextDim, style = MaterialTheme.typography.bodySmall)
        PickChips(listOf<Pair<String?, String>>(null to "不填") + cfg.accounts.map { it.name to it.name }, e.account) { onChange(e.copy(account = it)) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("時間", color = Molly.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            Text(local.format(DateTimeFormatter.ofPattern("yyyy-MM-dd")), fontWeight = FontWeight.SemiBold)
            DatePickButton(local.toLocalDate()) { d -> onChange(e.copy(at = LocalDateTime.of(d, local.toLocalTime()).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())) }
            TextButton(onClick = { pickTime = true }) { Text(local.format(DateTimeFormatter.ofPattern("HH:mm"))) }
        }
        OutlinedTextField(e.note ?: "", { onChange(e.copy(note = it.ifBlank { null })) }, label = { Text("備註") }, modifier = Modifier.fillMaxWidth())
    }
    SwitchRow("內部轉帳", "自己帳戶之間轉帳：照樣記，但不計入收支", e.internal, first = true) { onChange(e.copy(internal = it)) }
    if (e.currency != "HKD" && e.currency != "CNY") SwitchRow("待結算", "外幣支出，等銀行出港幣金額後再補", e.pending) { onChange(e.copy(pending = it)) }
    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f).height(48.dp)) { Text("取消") }
        Button(onClick = { onSave(e) }, enabled = e.name.isNotBlank() && e.amount > 0, modifier = Modifier.weight(1f).height(48.dp)) { Text("儲存", fontWeight = FontWeight.Bold) }
    }

    if (pickTime) {
        val st = rememberTimePickerState(local.hour, local.minute, is24Hour = true)
        AlertDialog(onDismissRequest = { pickTime = false }, text = { TimePicker(st) },
            confirmButton = {
                TextButton(onClick = {
                    onChange(e.copy(at = local.withHour(st.hour).withMinute(st.minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()))
                    pickTime = false
                }) { Text("確定") }
            },
            dismissButton = { TextButton(onClick = { pickTime = false }) { Text("取消") } })
    }
}
