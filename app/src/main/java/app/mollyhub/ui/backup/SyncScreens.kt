package app.mollyhub.ui.backup

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mollyhub.AppContainer
import app.mollyhub.MollyHubApp
import app.mollyhub.data.NotionConfig
import app.mollyhub.ui.common.Divider
import app.mollyhub.ui.common.FootNote
import app.mollyhub.ui.common.Label
import app.mollyhub.ui.common.NavRow
import app.mollyhub.ui.common.SubPage
import app.mollyhub.ui.theme.Molly
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun shortId(link: String): String {
    val id = app.mollyhub.notion.NotionClient.parseId(link) ?: return link
    return if (id.length > 8) "${id.take(4)}…${id.takeLast(3)}" else id
}

/** 設定 › 同步與備份: Notion mirror, .mhub export/import, and pulling records back from Notion. */
@Composable
fun SyncBackupScreen(c: AppContainer, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val saved by c.config.notion.collectAsState(initial = null)
    val status by c.notion.status.collectAsState()
    var testResult by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<String?>(null) }
    val n = saved
    val connected = n != null && n.token.isNotBlank()

    SubPage("同步與備份", onBack, actions = {
        if (connected) TextButton(onClick = { testResult = "測試中…"; scope.launch { testResult = c.notion.test(n!!) } }) { Text("測試連線") }
    }) {
        Label("Notion", if (connected) null else "未連接")
        if (n == null) return@SubPage
        if (connected) {
            app.mollyhub.ui.common.SwitchRow("同步到 Notion", "約每 15 分鐘，有新資料後 1 分鐘", n.enabled, first = true) { on ->
                scope.launch { c.config.setNotion(n.copy(enabled = on)); if (on) { c.notion.schedule(); c.notion.kick() } }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    val at = status.lastRunAt?.let { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(it)) }
                    Text(when {
                        at == null -> "還沒同步過"
                        status.lastError != null -> "上次同步 $at 失敗"
                        else -> "上次同步 $at · 送出 ${status.pushed} 筆"
                    }, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                    status.lastError?.let { Text(it, color = Molly.Warn, style = MaterialTheme.typography.bodySmall) }
                }
                OutlinedButton(onClick = { scope.launch { c.notion.runOnce() } }, enabled = n.enabled) { Text("立即同步") }
            }
            testResult?.let { FootNote(it) }
            NotionField("Integration token", "ntn_••••••••" + n.token.takeLast(4), "更換", mono = true) { editing = "token" }
            NotionField("通知資料庫", if (n.notificationsDb.isBlank()) "未設定" else "手機通知 · ${shortId(n.notificationsDb)}", "更改") { editing = "notif" }
            NotionField("每日截圖資料庫", if (n.screenshotsDb.isBlank()) "未設定" else "每日截圖 · ${shortId(n.screenshotsDb)}", "更改") { editing = "shots" }
            NotionField("流水賬資料庫", if (n.ledgerDb.isBlank()) "未設定（不同步流水賬）" else "流水賬 · ${shortId(n.ledgerDb)}", "更改") { editing = "ledger" }
            NotionField("飲食資料庫", if (n.foodDb.isBlank()) "未設定（流水賬不顯示飲食）" else "Food Log · ${shortId(n.foodDb)} · 只讀取", "更改") { editing = "food" }
            NotionField("物慾資料庫", if (n.wishDb.isBlank()) "未設定（不同步物慾清單）" else "物慾 · ${shortId(n.wishDb)}", "更改") { editing = "wish" }
            val period by c.period.settings.collectAsState()
            NotionField("生理期資料庫", if (period.notionDb.isBlank()) "未設定（不同步生理期）" else "Period/Log · ${shortId(period.notionDb)}", "更改") { editing = "period" }
        } else {
            NotionSetup(c, n)
        }

        Label("備份與還原")
        NavRow(Icons.Outlined.FileDownload, "匯出資料", if (connected) "打包成 .mhub 檔，Notion 已有的可以不打包" else "打包成 .mhub 檔，換手機或重裝用", first = true) { onOpen("export") }
        NavRow(Icons.Outlined.FileUpload, "從備份檔匯入", "選之前匯出的 .mhub 檔") { onOpen("import") }
        if (connected) NavRow(Icons.Outlined.CloudDownload, "從 Notion 取回", "把 Notion 有、手機沒有的記錄下載回來") { onOpen("notion-restore") }
        FootNote("手機上的資料是正本，Notion 是副本，全部只由手機推上去。Notion 有、手機冇嘅用「從 Notion 取回」。已同步到 Notion 的通知和截圖都可以不放進備份檔。")
    }

    val e = editing
    if (e != null && n != null) {
        var v by remember(e) { mutableStateOf(when (e) { "token" -> ""; "period" -> c.period.settings.value.notionDb; "notif" -> n.notificationsDb; "ledger" -> n.ledgerDb; "food" -> n.foodDb; "wish" -> n.wishDb; else -> n.screenshotsDb }) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(when (e) { "token" -> "更換 Integration token"; "period" -> "生理期資料庫（Period/Log）連結"; "notif" -> "通知資料庫連結"; "ledger" -> "流水賬資料庫連結"; "food" -> "飲食資料庫（Food Log）連結"; "wish" -> "物慾資料庫連結"; else -> "每日截圖資料庫連結" }) },
            text = {
                OutlinedTextField(v, { v = it }, singleLine = true,
                    visualTransformation = if (e == "token") PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                    placeholder = { Text(if (e == "token") "ntn_ 開頭" else "貼上資料庫連結") }, modifier = Modifier.fillMaxWidth())
            },
            confirmButton = {
                TextButton(enabled = v.isNotBlank() || e != "token", onClick = {
                    if (e == "period") {
                        c.period.updateSettings { it.copy(notionDb = v.trim()) }
                        scope.launch { runCatching { c.period.sync() } }
                        editing = null
                        return@TextButton
                    }
                    val next = when (e) { "token" -> n.copy(token = v.trim()); "notif" -> n.copy(notificationsDb = v.trim()); "ledger" -> n.copy(ledgerDb = v.trim()); "food" -> n.copy(foodDb = v.trim()); "wish" -> n.copy(wishDb = v.trim()); else -> n.copy(screenshotsDb = v.trim()) }
                    scope.launch { c.config.setNotion(next); if (next.enabled) c.notion.kick(); if (e == "food") runCatching { c.food.pull() } }
                    editing = null
                }) { Text("儲存") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun NotionField(k: String, v: String, action: String, mono: Boolean = false, onClick: () -> Unit) {
    Divider(false)
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 20.dp, end = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(k, style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
            Text(v, fontWeight = FontWeight.SemiBold, fontFamily = if (mono) FontFamily.Monospace else null, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        OutlinedButton(onClick = onClick) { Text(action) }
    }
}

/** Not connected yet: three steps and the three fields. */
@Composable
private fun NotionSetup(c: AppContainer, saved: NotionConfig) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var d by remember { mutableStateOf(saved) }
    var result by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    FootNote("連上後，通知和截圖會自動複製一份到你的 Notion。不連也可以，資料一直存在手機上。")
    @Composable
    fun Step(n: Int, text: String, content: @Composable () -> Unit) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(24.dp).border(1.5.dp, Molly.ChipBorder, CircleShape), contentAlignment = Alignment.Center) {
                Text("$n", color = Molly.Pink, fontWeight = FontWeight.ExtraBold, style = MaterialTheme.typography.labelMedium)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                content()
            }
        }
    }
    Step(1, "在 Notion 建立一個 Internal Integration，複製它的 token") {
        TextButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.notion.so/profile/integrations")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
            contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text("開啟 Notion 整合設定 ↗", fontWeight = FontWeight.Bold) }
        OutlinedTextField(d.token, { d = d.copy(token = it) }, singleLine = true, label = { Text("Integration token（ntn_ 開頭）") },
            visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
    }
    Step(2, "建立兩個資料庫，在「連接」裡加入剛才的 integration") {}
    Step(3, "貼上兩個資料庫的連結，缺的欄位會自動補上") {
        OutlinedTextField(d.notificationsDb, { d = d.copy(notificationsDb = it) }, singleLine = true, label = { Text("通知資料庫連結") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(d.screenshotsDb, { d = d.copy(screenshotsDb = it) }, singleLine = true, label = { Text("每日截圖資料庫連結") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(d.ledgerDb, { d = d.copy(ledgerDb = it) }, singleLine = true, label = { Text("流水賬資料庫連結（可留空）") }, modifier = Modifier.fillMaxWidth())
    }
    Button(
        enabled = d.token.isNotBlank() && !busy,
        onClick = {
            busy = true; result = "測試中…"
            scope.launch {
                val r = c.notion.test(d.copy(token = d.token.trim()))
                result = r
                if ("可以存取" in r) {
                    c.config.setNotion(d.copy(token = d.token.trim(), enabled = true))
                    c.notion.schedule(); c.notion.kick()
                }
                busy = false
            }
        },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).height(44.dp),
    ) { Text("連接並測試", fontWeight = FontWeight.Bold) }
    result?.let { FootNote(it) }
}

/** 從 Notion 取回: compare, then download what the phone is missing. */
@Composable
fun NotionRestoreScreen(c: AppContainer, onBack: () -> Unit) {
    val appScope = (LocalContext.current.applicationContext as MollyHubApp).appScope
    val st by c.notionNotifRestore.state.collectAsState()
    val shots by c.notionRestore.status.collectAsState()
    val lst by c.notionLedgerRestore.state.collectAsState()
    val hasLedger by produceState(false) { value = c.config.notionNow().ledgerDb.isNotBlank() }
    val hasWish by produceState(false) { value = c.config.notionNow().wishDb.isNotBlank() }
    val hasPeriod = remember { app.mollyhub.notion.NotionClient.parseId(c.period.settings.value.notionDb) != null }
    val wst by c.wishNotion.state.collectAsState()
    var wantWish by remember { mutableStateOf(true) }
    var wantPeriod by remember { mutableStateOf(true) }
    var pst by remember { mutableStateOf(app.mollyhub.backup.NotifRestoreState()) }
    var wantLedger by remember { mutableStateOf(true) }
    var range by remember { mutableStateOf(st.range ?: "all") }
    var missingShots by remember { mutableStateOf<List<Long>?>(null) }
    var wantNotifs by remember { mutableStateOf(true) }
    var wantShots by remember { mutableStateOf(true) }
    var queuedShots by remember { mutableStateOf(0) }
    // Screenshots are checked on the phone alone (each one remembers its Notion block); notifications need
    // reading the whole Notion database, so that only runs when asked.
    LaunchedEffect(Unit) { missingShots = c.notionNotifRestore.missingShotIds() }
    fun compare() {
        val since = when (range) { "m1" -> 30L; "m3" -> 91L; else -> null }?.let { System.currentTimeMillis() - it * 86_400_000L }
        appScope.launch { c.notionNotifRestore.scan(since, range) }
        if (hasLedger) appScope.launch { c.notionLedgerRestore.scan(since, range) }
        if (hasWish) appScope.launch { c.wishNotion.scan(range) }
        if (hasPeriod) appScope.launch {
            pst = app.mollyhub.backup.NotifRestoreState(running = true, range = range)
            pst = runCatching { c.period.restoreScan() }.fold(
                { (sc, miss) -> app.mollyhub.backup.NotifRestoreState(scanned = sc, missing = miss, checkedAt = System.currentTimeMillis(), range = range) },
                { app.mollyhub.backup.NotifRestoreState(error = it.message ?: it.toString(), range = range) })
        }
    }
    val wishCompared = wst.range == range && (wst.checkedAt != null || wst.running || wst.error != null || wst.added >= 0)
    val periodCompared = pst.range == range && (pst.checkedAt != null || pst.running || pst.error != null || pst.added >= 0)
    val busy = st.running || lst.running || wst.running || pst.running
    val ledgerCompared = lst.range == range && (lst.checkedAt != null || lst.running || lst.error != null || lst.added >= 0)
    val compared = st.range == range && (st.checkedAt != null || st.running || st.error != null || st.added >= 0)

    SubPage("從 Notion 取回", onBack) {
        FootNote("把 Notion 裡有、手機上沒有的記錄下載回來。已經有的會自動略過，不會重複。")
        Label("範圍")
        Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("all" to "全部", "m3" to "近 3 個月", "m1" to "近 1 個月").forEach { (k, label) ->
                FilterChip(selected = range == k, onClick = { if (!busy) { range = k; c.notionNotifRestore.reset(); c.notionLedgerRestore.reset(); c.wishNotion.reset(); pst = app.mollyhub.backup.NotifRestoreState() } }, label = { Text(label) })
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { Label("比對結果") }
            TextButton(enabled = !busy, onClick = { compare() }, modifier = Modifier.padding(end = 8.dp)) {
                Text(if (compared) "重新比對" else "比對 Notion")
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = wantNotifs, onCheckedChange = { wantNotifs = it })
            Column(Modifier.weight(1f)) {
                Text("通知記錄", fontWeight = FontWeight.Bold)
                Text(when {
                    !compared -> "要讀一遍 Notion 才知道，按右上「比對 Notion」"
                    st.error != null -> "讀不到：${st.error}"
                    st.running -> "比對中… 已看過 ${"%,d".format(st.scanned)} 條"
                    st.added >= 0 -> "已取回 ${"%,d".format(st.added)} 條"
                    else -> "Notion ${"%,d".format(st.scanned)} 條 · 手機已有 ${"%,d".format(st.scanned - st.missing)} 條" +
                        (st.checkedAt?.let { " · " + java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).toLocalTime().toString().take(5) + " 比對" } ?: "")
                }, style = MaterialTheme.typography.bodySmall, color = if (st.error != null) Molly.Warn else Molly.TextDim)
            }
            Text(if (compared) "+${"%,d".format(st.missing)}" else "—", color = Molly.Pink, fontWeight = FontWeight.ExtraBold)
        }
        if (st.running) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp))
        Divider(false)
        val ms = missingShots?.size ?: 0
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = wantShots, onCheckedChange = { wantShots = it })
            Column(Modifier.weight(1f)) {
                Text("每日截圖", fontWeight = FontWeight.Bold)
                Text(when {
                    shots.pending > 0 -> "背景下載中 ${shots.done} / ${shots.total}"
                    queuedShots > 0 -> "已排入背景下載"
                    ms == 0 -> "都在手機上"
                    else -> "$ms 張只剩 Notion 有"
                }, style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
            }
            Text("+$ms", color = Molly.Pink, fontWeight = FontWeight.ExtraBold)
        }
        if (hasLedger) {
            Divider(false)
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = wantLedger, onCheckedChange = { wantLedger = it })
                Column(Modifier.weight(1f)) {
                    Text("流水賬", fontWeight = FontWeight.Bold)
                    Text(when {
                        !ledgerCompared -> "按「比對 Notion」後顯示"
                        lst.error != null -> "讀不到：${lst.error}"
                        lst.running -> "比對中… 已看過 ${"%,d".format(lst.scanned)} 筆"
                        lst.added >= 0 -> "已取回 ${"%,d".format(lst.added)} 筆"
                        else -> "Notion ${"%,d".format(lst.scanned)} 筆 · 手機已有 ${"%,d".format(lst.scanned - lst.missing)} 筆"
                    }, style = MaterialTheme.typography.bodySmall, color = if (lst.error != null) Molly.Warn else Molly.TextDim)
                }
                Text(if (ledgerCompared) "+${"%,d".format(lst.missing)}" else "—", color = Molly.Pink, fontWeight = FontWeight.ExtraBold)
            }
            if (lst.running) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp))
        }
        if (hasWish) {
            Divider(false)
            RestoreRow("物慾清單", "件", wantWish, { wantWish = it }, wishCompared, wst)
        }
        if (hasPeriod) {
            Divider(false)
            RestoreRow("生理期", "次", wantPeriod, { wantPeriod = it }, periodCompared, pst)
        }
        FootNote("取回的通知會按現在的分類規則重新歸類。Notion 沒有存 package 名，會用 App 名稱對回；對不上的放進「未分類」。")
        val ledgerN = if (hasLedger && wantLedger && ledgerCompared) lst.missing else 0
        val wishN = if (hasWish && wantWish && wishCompared) wst.missing.coerceAtLeast(0) else 0
        val periodN = if (hasPeriod && wantPeriod && periodCompared) pst.missing.coerceAtLeast(0) else 0
        val total = ledgerN + wishN + periodN + (if (wantNotifs && compared) st.missing else 0) + (if (wantShots) ms else 0)
        Spacer(Modifier.height(8.dp))
        Button(
            enabled = !busy && total > 0,
            onClick = {
                appScope.launch {
                    if (wantShots && ms > 0) { c.notionRestore.enqueue(missingShots!!); queuedShots = ms; missingShots = emptyList() }
                    if (wantNotifs && st.missing > 0) c.notionNotifRestore.apply()
                    if (ledgerN > 0) c.notionLedgerRestore.apply()
                    if (wishN > 0) c.wishNotion.apply()
                    if (periodN > 0) { val k = c.period.restoreApply(); pst = pst.copy(added = k, missing = 0); runCatching { c.period.sync() } }
                }
            },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(52.dp),
        ) { Text(if (total > 0) "取回 ${"%,d".format(total)} 筆" else "沒有要取回的", fontWeight = FontWeight.ExtraBold) }
        Text("期間可以離開此頁", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim, modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
private fun RestoreRow(title: String, unit: String, want: Boolean, onWant: (Boolean) -> Unit, compared: Boolean, s: app.mollyhub.backup.NotifRestoreState) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = want, onCheckedChange = onWant)
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold)
            Text(when {
                !compared -> "按「比對 Notion」後顯示"
                s.error != null -> "讀不到：${s.error}"
                s.running -> "比對中…"
                s.added >= 0 -> "已取回 ${s.added} $unit"
                else -> "Notion ${s.scanned} $unit · 手機已有 ${s.scanned - s.missing} $unit"
            }, style = MaterialTheme.typography.bodySmall, color = if (s.error != null) Molly.Warn else Molly.TextDim)
        }
        Text(if (compared) "+${s.missing.coerceAtLeast(0)}" else "—", color = Molly.Pink, fontWeight = FontWeight.ExtraBold)
    }
    if (s.running) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp))
}
