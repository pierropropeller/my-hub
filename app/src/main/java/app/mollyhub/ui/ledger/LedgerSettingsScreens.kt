package app.mollyhub.ui.ledger

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.border
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.automirrored.outlined.Rule
import androidx.compose.material.icons.outlined.ShowChart
import androidx.compose.material.icons.outlined.Sell
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mollyhub.AppContainer
import app.mollyhub.data.LedgerAccount
import app.mollyhub.data.LedgerConfig
import app.mollyhub.ledger.LedgerEntryEntity
import app.mollyhub.ledger.LedgerException
import app.mollyhub.ledger.LedgerParse
import app.mollyhub.ledger.LedgerRuleEntity
import app.mollyhub.ui.common.AppIcon
import app.mollyhub.ui.common.AppPickerSheet
import app.mollyhub.ui.common.Divider
import app.mollyhub.ui.common.FootNote
import app.mollyhub.ui.common.Label
import app.mollyhub.ui.common.NavRow
import app.mollyhub.ui.common.SubPage
import app.mollyhub.ui.theme.Molly
import kotlinx.coroutines.launch

/** 流水賬設定: source apps, rules, categories, accounts, ticker. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LedgerSettingsScreen(c: AppContainer, onBack: () -> Unit, onOpen: (String) -> Unit, page: String = "main") {
    val scope = rememberCoroutineScope()
    val cfg by c.features.ledger.collectAsState(initial = null)
    val apps by c.notifications.observeApps().collectAsState(initial = emptyList())
    val rules by c.ledger.dao.observeRules().collectAsState(initial = emptyList())
    val cats by c.notifications.observeCategories().collectAsState(initial = emptyList())
    var picking by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<String?>(null) }
    var notionMsg by remember { mutableStateOf<String?>(null) }
    var backfilling by remember { mutableStateOf(false) }
    var backfillMsg by remember { mutableStateOf<String?>(null) }
    val s = cfg ?: return
    fun update(f: (LedgerConfig) -> LedgerConfig) { scope.launch { c.features.updateLedger(f) } }
    val finance = cats.firstOrNull { it.systemKey == "finance" }
    val financeApps = apps.filter { (it.manualCategoryId ?: it.autoCategoryId) == finance?.id }.map { it.packageName }
    val labels = apps.associate { it.packageName to it.label }
    val context = androidx.compose.ui.platform.LocalContext.current
    val listed = (financeApps + s.extraApps).distinct()
    val butlerWeek = rules.count { it.createdBy == LedgerEntryEntity.BY_BUTLER && System.currentTimeMillis() - it.createdAt < 7 * 86_400_000L }

    if (page == "sources") SubPage("記賬來源", onBack) {
        FootNote("收到這些 app 的通知就記一筆")
        listed.forEachIndexed { i, p ->
            Divider(i == 0)
            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AppIcon(p, 36.dp)
                Column(Modifier.weight(1f)) {
                    Text(labels[p] ?: app.mollyhub.ui.common.appLabel(context, p), fontWeight = FontWeight.SemiBold)
                    val n = rules.count { it.packageName == p }
                    Text((if (p in financeApps) "通知分類：${finance?.name ?: "帳單與金融"}" else "自己加入") + " · 規則 $n 條",
                        style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                }
                if (p !in financeApps) Icon(Icons.Outlined.Close, "移除", tint = Molly.TextDim, modifier = Modifier.size(20.dp).clickable { update { it.copy(extraApps = it.extraApps - p, offApps = it.offApps - p) } })
                Switch(p !in s.offApps, { on -> update { it.copy(offApps = if (on) it.offApps - p else it.offApps + p) } })
            }
        }
        Divider(listed.isEmpty())
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("託管分類：收付款", fontWeight = FontWeight.SemiBold)
                Text("其他 app 被分到這類的通知也送來記賬 · 沒規則的交給管家", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
            }
            Switch(s.takeoverPay, { v -> update { it.copy(takeoverPay = v) } })
        }
        Divider(false)
        Row(Modifier.fillMaxWidth().clickable { picking = true }.padding(horizontal = 20.dp, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Add, null, tint = Molly.Pink, modifier = Modifier.size(18.dp)); Text("加入 app", color = Molly.Pink, fontWeight = FontWeight.Bold)
        }

        Divider(false)
        Row(Modifier.fillMaxWidth().clickable { backfilling = true }.padding(horizontal = 20.dp, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.History, null, tint = Molly.Pink, modifier = Modifier.size(18.dp))
            Column {
                Text("從過去的通知補記", color = Molly.Pink, fontWeight = FontWeight.Bold)
                Text(backfillMsg ?: "把手機上已有的收付款通知跑一次規則，已記過的不會重複", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
            }
        }
    } else SubPage("流水賬設定", onBack) {
        val srcNames = listed.filter { it !in s.offApps }.map { labels[it] ?: app.mollyhub.ui.common.appLabel(context, it) }
        NavRow(Icons.Outlined.AccountBalanceWallet, "記賬來源",
            (srcNames.take(4).joinToString("、") + if (srcNames.size > 4) "… ${srcNames.size} 個" else "").ifEmpty { "未有" } + if (s.takeoverPay) " · 收付款分類" else "",
            first = true) { onOpen("ledger/sources") }
        NavRow(Icons.AutoMirrored.Outlined.Rule, "記賬規則", "${rules.size} 條" + if (butlerWeek > 0) " · 管家這週新增 $butlerWeek 條" else "") { onOpen("ledger/rules") }
        NavRow(Icons.Outlined.Sell, "分類與標籤", s.categories.take(6).joinToString("、") + if (s.categories.size > 6) "… ${s.categories.size} 個" else "") { onOpen("ledger/categories") }
        NavRow(Icons.Outlined.CreditCard, "我的帳戶", s.accounts.filter { it.mine }.joinToString("、") { it.name } + " · 自己帳戶之間轉帳記為內部轉帳") { editing = "accounts" }
        NavRow(Icons.Outlined.ShowChart, "行情代號", s.tickers.joinToString("、").ifEmpty { "不顯示" } + " · 顯示在流水賬上方") { editing = "tickers" }
        FootNote("非港幣支出先記為「待結算」，等銀行出港幣金額後由管家或你補上。Notion 流水賬資料庫在「設定 › 同步與備份」，只會由手機寫過去，不會讀回來；分類要是 Notion「Kind」已有的選項才會寫過去，Notion 新增的 Kind 會自動加進這裡的分類。")
        notionMsg?.let { FootNote(it) }
    }

    if (picking) AppPickerSheet("加入記賬來源", s.extraApps, onDismiss = { picking = false }) { set -> update { it.copy(extraApps = set) }; picking = false }

    if (backfilling) {
        var days by remember { mutableStateOf(30) }
        var running by remember { mutableStateOf(false) }
        AlertDialog(onDismissRequest = { if (!running) backfilling = false }, title = { Text("從過去的通知補記") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("用現在的記賬規則重新讀一次手機上的舊通知。對上規則的記成流水賬，像收付款但沒規則的放進「未分類收付款」。",
                    style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                PickChips(listOf(7 to "近 7 天", 30 to "近 1 個月", 90 to "近 3 個月", 0 to "全部"), days) { days = it }
                if (running) Text("補記中…", color = Molly.Pink)
            }
        }, confirmButton = {
            TextButton(enabled = !running, onClick = {
                running = true
                scope.launch {
                    val from = if (days == 0) 0L else System.currentTimeMillis() - days * 86_400_000L
                    val r = c.ledger.backfill(from)
                    backfillMsg = "看了 ${r.seen} 條通知：記了 ${r.added} 筆，${r.pending} 條放進未分類"
                    running = false; backfilling = false
                }
            }) { Text("開始") }
        }, dismissButton = { TextButton(enabled = !running, onClick = { backfilling = false }) { Text("取消") } })
    }

    when (editing) {
        "cats" -> ListEditor("分類", s.categories, onDismiss = { editing = null }, onNotion = {
            scope.launch {
                notionMsg = runCatching { c.notion.ledgerOptions() }.getOrNull()?.let { (kinds, _) ->
                    if (kinds.isEmpty()) "Notion 資料庫沒有分類欄（Kind）" else { update { it.copy(categories = (it.categories + kinds).distinct()) }; "已從 Notion 加入 ${kinds.size} 個分類" }
                } ?: "讀不到 Notion 流水賬資料庫，先在同步與備份設定"
            }
        }) { list -> update { it.copy(categories = list) }; editing = null }
        "tickers" -> ListEditor("行情代號", s.tickers, hint = "例：ANT、NVDA、0700.HK", onDismiss = { editing = null }) { list ->
            update { it.copy(tickers = list.map { t -> t.uppercase() }) }; editing = null
            scope.launch { c.ticker.refresh(list.map { it.uppercase() }, force = true) }
        }
        "accounts" -> AccountsEditor(s.accounts, onDismiss = { editing = null }, onNotion = {
            scope.launch {
                notionMsg = runCatching { c.notion.ledgerOptions() }.getOrNull()?.let { (_, methods) ->
                    update { cur -> cur.copy(accounts = cur.accounts + methods.filter { m -> cur.accounts.none { it.name == m } }.map { LedgerAccount(it, false) }) }
                    "已從 Notion 讀取 ${methods.size} 個帳戶"
                } ?: "讀不到 Notion 流水賬資料庫，先在同步與備份設定"
            }
        }) { list -> update { it.copy(accounts = list) }; editing = null }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ListEditor(title: String, initial: List<String>, hint: String = "新增", onDismiss: () -> Unit, onNotion: (() -> Unit)? = null, onSave: (List<String>) -> Unit) {
    var list by remember { mutableStateOf(initial) }
    var add by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                list.forEach { x ->
                    Row(Modifier.clip(RoundedCornerShape(14.dp)).background(Molly.SurfaceHigh).padding(start = 10.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(x, style = MaterialTheme.typography.bodySmall)
                        Icon(Icons.Outlined.Close, "移除", modifier = Modifier.size(16.dp).clickable { list = list - x }, tint = Molly.TextDim)
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(add, { add = it }, singleLine = true, placeholder = { Text(hint) }, modifier = Modifier.weight(1f))
                TextButton(enabled = add.isNotBlank(), onClick = { list = (list + add.trim()).distinct(); add = "" }) { Text("加") }
            }
            onNotion?.let { TextButton(onClick = it) { Text("從 Notion 讀取") } }
        }
    }, confirmButton = { TextButton(onClick = { onSave(if (add.isNotBlank()) (list + add.trim()).distinct() else list) }) { Text("儲存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } })
}

@Composable
private fun AccountsEditor(initial: List<LedgerAccount>, onDismiss: () -> Unit, onNotion: () -> Unit, onSave: (List<LedgerAccount>) -> Unit) {
    var list by remember { mutableStateOf(initial) }
    var add by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("我的帳戶") }, text = {
        Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("勾選 = 自己的帳戶：對手是這些帳戶時記為內部轉帳。別名用逗號分隔，用來認出通知裡的寫法。", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
            list.forEachIndexed { i, a ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(a.mine, { v -> list = list.toMutableList().also { it[i] = a.copy(mine = v) } })
                    Column(Modifier.weight(1f)) {
                        Text(a.name, fontWeight = FontWeight.SemiBold)
                        androidx.compose.foundation.text.BasicTextField(a.aliases.joinToString(", "), { v ->
                            list = list.toMutableList().also { it[i] = a.copy(aliases = v.split(',', '，').map { s -> s.trim() }.filter { s -> s.isNotEmpty() }) }
                        }, textStyle = MaterialTheme.typography.bodySmall.copy(color = Molly.TextDim), decorationBox = { inner ->
                            if (a.aliases.isEmpty()) Text("別名", style = MaterialTheme.typography.bodySmall, color = Molly.Outline)
                            inner()
                        })
                    }
                    Icon(Icons.Outlined.Close, "移除", modifier = Modifier.size(18.dp).clickable { list = list.filterIndexed { j, _ -> j != i } }, tint = Molly.TextDim)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(add, { add = it }, singleLine = true, placeholder = { Text("新增帳戶") }, modifier = Modifier.weight(1f))
                TextButton(enabled = add.isNotBlank(), onClick = { list = list + LedgerAccount(add.trim(), false); add = "" }) { Text("加") }
            }
            TextButton(onClick = onNotion) { Text("從 Notion 讀取 Payment Method") }
        }
    }, confirmButton = { TextButton(onClick = { onSave(list) }) { Text("儲存") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } })
}

/** 記賬規則 list. */
/** 記賬規則庫 (board 47a): ① 記一筆 ② 不是收付款 ③ 都不中 → 未分類, with source filters and 7-day hits. */
@Composable
fun LedgerRulesScreen(c: AppContainer, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val rules by c.ledger.dao.observeRules().collectAsState(initial = emptyList())
    val apps by c.notifications.observeApps().collectAsState(initial = emptyList())
    val todo by c.ledger.dao.observeTodo().collectAsState(initial = emptyList())
    val hits by remember { c.ledger.dao.observeHitsSince(System.currentTimeMillis() - 7 * 86_400_000L) }.collectAsState(initial = emptyList())
    val hitOf = hits.associate { it.ruleId to it.n }
    val labels = apps.associate { it.packageName to it.label }
    val context = androidx.compose.ui.platform.LocalContext.current
    var src by rememberSaveable { mutableStateOf("all") }
    val sources = listOf(LedgerEntryEntity.BY_ME to "我加的", LedgerEntryEntity.BY_BUTLER to "管家", LedgerRuleEntity.BY_FIX to "誤判修正")
        .sortedByDescending { (k, _) -> rules.count { it.createdBy == k } }
    val shown = rules.filter { src == "all" || it.createdBy == src }
    SubPage("記賬規則", onBack, actions = { TextButton(onClick = { onOpen("ledger/rule/0") }) { Text("＋ 規則") } }) {
        Tabs(listOf("all" to "全部 ${rules.size}") + sources.map { (k, n) -> k to "$n ${rules.count { it.createdBy == k }}" }, src) { src = it }
        listOf(
            Triple("① 記一筆（由上至下，先中先得）", Molly.PinkText, shown.filter { !it.isSkip }),
            Triple("② 不是收付款（略過，不記賬）", Molly.TextDim, shown.filter { it.isSkip }),
        ).forEach { (title, color, list) ->
            Text(title, color = color, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 2.dp))
            if (list.isEmpty()) Text("沒有規則", color = Molly.Faint, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
            list.forEachIndexed { i, r ->
                Divider(i == 0)
                Row(Modifier.fillMaxWidth().clickable { onOpen("ledger/rule/${r.id}") }.padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(r.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            color = if (r.enabled) Molly.Text else Molly.TextDim, style = MaterialTheme.typography.bodyMedium)
                        val pat = listOfNotNull(r.channel?.let { "channel = $it" }, r.pattern.takeIf { it.isNotBlank() }).joinToString("  ").ifBlank { "（整個 app）" }
                        Text(pat, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Molly.TextDim, maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            SourceTag(r.createdBy)
                            Text((r.packageName?.let { labels[it] ?: app.mollyhub.ui.common.appLabel(context, it) } ?: "所有記賬 app") + if (!r.enabled) " · 已停用" else "",
                                fontSize = 11.sp, color = Molly.Muted)
                        }
                    }
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (r.isSkip) Text("略過", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Molly.Muted,
                            modifier = Modifier.border(1.dp, Molly.Faint, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 2.dp))
                        else r.category?.let { cat ->
                            val (bg, fg) = LedgerColors.category(cat)
                            Text(cat, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = fg,
                                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(bg).padding(horizontal = 8.dp, vertical = 2.dp))
                        }
                        Text("7 日 ${hitOf[r.id] ?: 0}", fontSize = 11.sp, color = Molly.Muted)
                    }
                }
            }
        }
        HorizontalDivider(color = LedgerColors.Line, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        Text("③ 都不中 → 未分類收付款", color = Molly.WarnText, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 20.dp))
        Text(if (todo.isEmpty()) "現在沒有待處理" else "現在 ${todo.size} 筆待處理 ›", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim,
            modifier = Modifier.clickable(enabled = todo.isNotEmpty()) { onOpen("ledger/pending") }.padding(horizontal = 20.dp, vertical = 4.dp))
        FootNote("管家和誤判修正建的規則跟你加的一樣，點進去可以改、停用或刪除。")
    }
}

@Composable
private fun SourceTag(by: String) {
    val (label, bg, fg) = when (by) {
        LedgerEntryEntity.BY_BUTLER -> Triple("管家", app.mollyhub.ui.theme.dl(0xFF1C2E4A, 0xFFE3EAFB), app.mollyhub.ui.theme.dl(0xFFAFC8FF, 0xFF2F4FA0))
        LedgerRuleEntity.BY_FIX -> Triple("誤判修正", app.mollyhub.ui.theme.dl(0xFF4A3A12, 0xFFFFEBC7), app.mollyhub.ui.theme.dl(0xFFFFD58A, 0xFF8A5A00))
        else -> Triple("我加的", Molly.SurfaceHigh, Molly.TextSoft)
    }
    Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = fg,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(bg).padding(horizontal = 6.dp, vertical = 1.dp))
}

@Composable
private fun Badge(text: String) {
    Text(text, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Molly.OnPinkContainer,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Molly.PinkContainer).padding(horizontal = 6.dp, vertical = 1.dp))
}

private fun highlight(text: String, ranges: List<IntRange>): AnnotatedString = buildAnnotatedString {
    append(text)
    ranges.forEach { r -> addStyle(SpanStyle(background = Molly.PinkContainer, color = Molly.OnPinkContainer, fontWeight = FontWeight.Bold), r.first, r.last + 1) }
}

/** 記賬規則詳情: pattern with live test against a recent notification, what to write, exceptions. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LedgerRuleScreen(c: AppContainer, id: Long, pendingId: Long?, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val cfg by c.features.ledger.collectAsState(initial = LedgerConfig())
    val apps by c.notifications.observeApps().collectAsState(initial = emptyList())
    var r by remember { mutableStateOf<LedgerRuleEntity?>(null) }
    var sample by remember { mutableStateOf("") }
    var sampleLabel by remember { mutableStateOf("") }
    var editingEx by remember { mutableStateOf<Int?>(null) } // index, or -1 for new
    var pickApp by remember { mutableStateOf(false) }
    LaunchedEffect(id, pendingId) {
        val p = pendingId?.let { c.ledger.dao.pending(it) }
        r = if (id != 0L) c.ledger.dao.rule(id) else LedgerRuleEntity(
            name = p?.let { "${it.appLabel} 收付款" } ?: "新規則", packageName = p?.packageName,
            pattern = "", account = p?.let { cfg.accountFor(it.packageName) }, exceptionsJson = LedgerException.listToJson(LedgerException.DEFAULTS),
            createdBy = if (p != null) LedgerRuleEntity.BY_FIX else LedgerEntryEntity.BY_ME,
        )
        if (p != null) { sample = p.text; sampleLabel = "${p.appLabel} · ${timeOf(p.at).toLocalTime().withNano(0).toString().take(5)}" }
    }
    val rule = r ?: return
    LaunchedEffect(rule.packageName) {
        if (sample.isNotBlank() || rule.packageName == null) return@LaunchedEffect
        c.db.notifications().recentForPackage(rule.packageName, 0).firstOrNull()?.let { n ->
            sample = listOfNotNull(n.title, n.bigText ?: n.text).joinToString("\n")
            sampleLabel = "${n.appLabel} · ${timeOf(n.postedAt).toLocalTime().withNano(0).toString().take(5)}"
        }
    }
    val mine = cfg.accounts.filter { it.mine }
    val err = rule.pattern.takeIf { it.isNotBlank() }?.let { LedgerParse.compileError(it) }
    val skip = rule.isSkip
    val x = if (!skip && err == null && rule.pattern.isNotBlank() && sample.isNotBlank()) LedgerParse.apply(rule, sample) { p -> mine.any { it.matches(p) } } else null
    val exceptions = LedgerException.listFromJson(rule.exceptionsJson)

    SubPage(rule.name.ifBlank { "規則" }, onBack, actions = {
        if (rule.createdBy == LedgerEntryEntity.BY_BUTLER) Badge("管家建立")
        TextButton(enabled = err == null && (skip || rule.pattern.isNotBlank()) && rule.name.isNotBlank(), onClick = {
            scope.launch {
                if (rule.id == 0L) c.ledger.dao.insertRule(rule) else c.ledger.dao.updateRule(rule)
                c.ledger.rerunPending()
                onBack()
            }
        }) { Text("儲存") }
    }) {
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PickChips(listOf(LedgerRuleEntity.RECORD to "① 記一筆", LedgerRuleEntity.SKIP to "② 不是收付款（略過）"), rule.action) { r = rule.copy(action = it) }
            OutlinedTextField(rule.name, { r = rule.copy(name = it) }, label = { Text("規則名") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Molly.Surface).clickable { pickApp = true }.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                rule.packageName?.let { AppIcon(it, 28.dp) }
                Text(rule.packageName?.let { p -> apps.firstOrNull { it.packageName == p }?.label ?: p } ?: "任何來源 app", modifier = Modifier.weight(1f))
                Text("更改", color = Molly.Pink, fontWeight = FontWeight.Bold)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("測試通知", color = Molly.PinkText, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text(if (sampleLabel.isNotBlank()) "用 $sampleLabel" else "貼一條通知來試", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
            }
            Text(highlight(sample.ifBlank { "（這個 app 還沒有通知）" }, x?.ranges ?: emptyList()), style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Molly.Surface).padding(12.dp))
            OutlinedTextField(sample, { sample = it; sampleLabel = "" }, label = { Text("測試文字") }, modifier = Modifier.fillMaxWidth(), maxLines = 4)
            OutlinedTextField(rule.channel ?: "", { r = rule.copy(channel = it.trim().ifBlank { null }) }, label = { Text("Channel（可留空）") },
                supportingText = { Text("只對這個通知 channel；留空 = 任何 channel") }, singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(rule.pattern, { r = rule.copy(pattern = it) }, label = { Text(if (skip) "Regex（可留空 = 全部略過）" else "Regex") }, isError = err != null,
                supportingText = { Text(err ?: if (skip) "對中的通知不記賬，也不會進未分類" else "命名群組：(?<對手>…) (?<幣種>…) (?<金額>…)，可選 (?<方向>…)") },
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace), modifier = Modifier.fillMaxWidth())
            if (skip) {
                val hitSkip = sample.isNotBlank() && (rule.pattern.isBlank() || (err == null && runCatching { Regex(rule.pattern).containsMatchIn(sample) }.getOrDefault(false)))
                Text(if (hitSkip) "測試通知：會略過" else "測試通知：不會略過", color = if (hitSkip) Molly.OkText else Molly.TextDim, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (!skip) Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("擷取結果", color = Molly.PinkText, fontWeight = FontWeight.Bold)
            if (x == null) Text(if (rule.pattern.isBlank()) "先寫 regex" else "這條通知對不上", color = Molly.TextDim, style = MaterialTheme.typography.bodySmall)
            else FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("方向" to if (x.direction == "in") "收入" else "支出", "對手" to (x.party ?: "—"), "幣種" to x.currency, "金額" to LedgerParse.fmtAmount(x.amount),
                    "結果" to listOfNotNull(x.name, if (x.internal) "內部轉帳" else null, if (x.pending) "待結算" else null, x.category).joinToString(" · ")).forEach { (k, v) ->
                    Text("$k $v", style = MaterialTheme.typography.bodySmall, modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(Molly.SurfaceHigh).padding(horizontal = 8.dp, vertical = 4.dp))
                }
            }
            Text("寫入流水賬", color = Molly.PinkText, fontWeight = FontWeight.Bold)
            Text("方向", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
            PickChips(listOf("out" to "支出", "in" to "收入", "auto" to "看 方向 群組"), rule.direction) { r = rule.copy(direction = it) }
            OutlinedTextField(rule.nameTemplate ?: "", { r = rule.copy(nameTemplate = it.ifBlank { null }) }, label = { Text("名稱") },
                placeholder = { Text("留空 = 對手；可用 {對手}") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Text("分類", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
            PickChips(listOf<Pair<String?, String>>(null to "不分") + cfg.categories.map { it to it }, rule.category) { r = rule.copy(category = it) }
            Text("帳戶", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
            PickChips(listOf<Pair<String?, String>>(null to "不填") + cfg.accounts.map { it.name to it.name }, rule.account) { r = rule.copy(account = it) }
            Text("沒有 幣種 群組時", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
            PickChips(listOf("HKD" to "HKD", "CNY" to "RMB", "JPY" to "JPY", "USD" to "USD"), rule.currency) { r = rule.copy(currency = it) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("例外", color = Molly.PinkText, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text("由上往下，第一個符合的生效", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
            }
        }
        if (!skip) {
        exceptions.forEachIndexed { i, e ->
            Divider(i == 0)
            Row(Modifier.fillMaxWidth().clickable { editingEx = i }.padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(e.describeWhen(), fontWeight = FontWeight.SemiBold)
                    Text("→ " + e.describeThen(), style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                }
                Icon(Icons.Outlined.Close, "移除", tint = Molly.TextDim, modifier = Modifier.size(20.dp).clickable {
                    r = rule.copy(exceptionsJson = LedgerException.listToJson(exceptions.filterIndexed { j, _ -> j != i }))
                })
            }
        }
        Divider(exceptions.isEmpty())
        Row(Modifier.fillMaxWidth().clickable { editingEx = -1 }.padding(horizontal = 20.dp, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Outlined.Add, null, tint = Molly.Pink, modifier = Modifier.size(18.dp)); Text("新增例外", color = Molly.Pink, fontWeight = FontWeight.Bold)
        }
        }
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = { r = rule.copy(enabled = !rule.enabled) }, modifier = Modifier.weight(1f)) { Text(if (rule.enabled) "停用" else "啟用") }
            if (rule.id != 0L) OutlinedButton(onClick = { scope.launch { c.ledger.dao.deleteRule(rule.id); onBack() } }, modifier = Modifier.weight(1f)) {
                Text("刪除規則", color = Molly.Error)
            }
        }
        if (!rule.enabled) FootNote("已停用：儲存後這條規則不會再用。")
    }

    if (pickApp) AppPickerSheet("規則用在哪個 app（選一個，不選 = 任何來源）", setOfNotNull(rule.packageName), onDismiss = { pickApp = false }) { set ->
        r = rule.copy(packageName = (set - setOfNotNull(rule.packageName)).firstOrNull() ?: set.firstOrNull()); pickApp = false
    }

    editingEx?.let { idx ->
        val cur = exceptions.getOrNull(idx) ?: LedgerException()
        ExceptionDialog(cur, cfg.categories, onDismiss = { editingEx = null }) { e ->
            val list = exceptions.toMutableList().apply { if (idx in indices) this[idx] = e else add(e) }
            r = rule.copy(exceptionsJson = LedgerException.listToJson(list)); editingEx = null
        }
    }
}

@Composable
private fun ExceptionDialog(initial: LedgerException, categories: List<String>, onDismiss: () -> Unit, onSave: (LedgerException) -> Unit) {
    var e by remember { mutableStateOf(initial) }
    var amt by remember { mutableStateOf(initial.amountEq?.let { LedgerParse.fmtAmount(it).replace(",", "") } ?: "") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("例外") }, text = {
        Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("當（全部符合）", fontWeight = FontWeight.Bold)
            CheckRow("對手是「我的帳戶」", e.myAccount) { e = e.copy(myAccount = it) }
            CheckRow("幣種不是 HKD／RMB", e.foreign) { e = e.copy(foreign = it) }
            OutlinedTextField(amt, { amt = it; e = e.copy(amountEq = LedgerParse.amount(it)) }, label = { Text("金額等於（可留空）") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal))
            OutlinedTextField(e.partyContains ?: "", { e = e.copy(partyContains = it.ifBlank { null }) }, label = { Text("對手包含（可留空）") }, singleLine = true)
            Text("就", fontWeight = FontWeight.Bold)
            CheckRow("內部轉帳，不計入收支", e.internal) { e = e.copy(internal = it) }
            CheckRow("待結算，等銀行出港幣金額", e.pending) { e = e.copy(pending = it) }
            OutlinedTextField(e.name ?: "", { e = e.copy(name = it.ifBlank { null }) }, label = { Text("改名稱（可留空）") }, singleLine = true)
            Text("改分類", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
            PickChips(listOf<Pair<String?, String>>(null to "不改") + categories.map { it to it }, e.category) { e = e.copy(category = it) }
        }
    }, confirmButton = { TextButton(onClick = { onSave(e) }) { Text("確定") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } })
}

@Composable
private fun CheckRow(text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onChange); Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

