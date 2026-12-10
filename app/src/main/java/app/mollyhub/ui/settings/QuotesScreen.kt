package app.mollyhub.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.mollyhub.AppContainer
import app.mollyhub.ui.theme.Molly
import kotlinx.coroutines.launch

private val MINUTE_STEPS = listOf(1, 5, 10, 15, 30, 60, 120, 240, 480, 1440)
private fun minutesLabel(m: Int) = when {
    m >= 1440 -> "每天"
    m >= 60 -> "${m / 60} 小時"
    else -> "$m 分鐘"
}
private fun cleanLines(t: String) = t.lines().map { it.trim() }.filter { it.isNotEmpty() }

/** 設定 › 常駐通知：status or a rotating quote, with the quote list editor. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuotesScreen(c: AppContainer, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val saved by c.settings.quotes.collectAsState(initial = null)
    val current by c.quotes.current.collectAsState()
    var draft by remember { mutableStateOf<String?>(null) }
    var notionDraft by remember { mutableStateOf<String?>(null) }
    var notionNote by remember { mutableStateOf<String?>(null) }
    var pulling by remember { mutableStateOf(false) }
    LaunchedEffect(saved) {
        val s = saved ?: return@LaunchedEffect
        if (draft == null) draft = s.lines.joinToString("\n")
        if (notionDraft == null) notionDraft = s.notionDb
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        val text = runCatching { context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } }.getOrNull()
        if (text != null) draft = (cleanLines(draft.orEmpty()) + cleanLines(text.removePrefix("﻿"))).joinToString("\n")
    }
    val s = saved ?: return
    val d = draft ?: return
    val dirty = cleanLines(d) != s.lines

    Column(Modifier.fillMaxSize().imePadding()) {
        TopAppBar(
            title = { Text("常駐通知", fontWeight = FontWeight.SemiBold) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回") } },
            actions = {
                TextButton(enabled = dirty, onClick = { scope.launch { c.settings.setQuoteLines(d) } }) { Text("儲存") }
            },
        )
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("顯示甚麼：由上往下，第一個符合的就顯示", color = Molly.Pink, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 4.dp, top = 4.dp))
            Card {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("1. 走路中 → 顯示今日步數", fontWeight = FontWeight.SemiBold)
                        Text("前 ${s.walkMinutes} 分鐘內步數增加 ${s.walkThreshold} 步以上就算走路；需要開啟「位置與步數」的計步", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(checked = s.walkSteps, onCheckedChange = { on -> scope.launch { c.settings.setWalkSteps(on) } })
                }
                if (s.walkSteps) {
                    Stepper("時間範圍", "${s.walkMinutes} 分鐘", s.walkMinutes > 1, s.walkMinutes < 10,
                        { scope.launch { c.settings.setWalkMinutes(s.walkMinutes - 1) } }, { scope.launch { c.settings.setWalkMinutes(s.walkMinutes + 1) } })
                    Stepper("步數增加", "${s.walkThreshold} 步", s.walkThreshold > 10, s.walkThreshold < 500,
                        { scope.launch { c.settings.setWalkThreshold(s.walkThreshold - 10) } }, { scope.launch { c.settings.setWalkThreshold(s.walkThreshold + 10) } })
                }
            }
            Text("2. 其他時候", color = Molly.Pink, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 4.dp))
            Card {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("通知顯示摘錄", fontWeight = FontWeight.SemiBold)
                        Text(
                            if (s.on) "運作狀態移到通知頂部的小字" else "目前顯示運作狀態（MCP、位置記錄）",
                            style = MaterialTheme.typography.bodySmall, color = Molly.TextDim,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(checked = s.on, onCheckedChange = { on -> scope.launch { c.settings.setQuotesOn(on) } })
                }
                if (s.on) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("輪換間隔", fontWeight = FontWeight.SemiBold)
                            Text("也可以在通知上點「換一句」", style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
                        }
                        val idx = MINUTE_STEPS.indexOfFirst { it >= s.minutes }.let { if (it < 0) MINUTE_STEPS.lastIndex else it }
                        OutlinedIconButton(onClick = { scope.launch { c.settings.setQuoteMinutes(MINUTE_STEPS[(idx - 1).coerceAtLeast(0)]) } }, enabled = idx > 0) {
                            Icon(Icons.Outlined.Remove, "縮短")
                        }
                        Text(minutesLabel(s.minutes), color = Molly.Pink, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp))
                        OutlinedIconButton(onClick = { scope.launch { c.settings.setQuoteMinutes(MINUTE_STEPS[(idx + 1).coerceAtMost(MINUTE_STEPS.lastIndex)]) } }, enabled = idx < MINUTE_STEPS.lastIndex) {
                            Icon(Icons.Outlined.Add, "延長")
                        }
                    }
                    Row(Modifier.padding(start = 16.dp, end = 8.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            current ?: if (s.pool.isEmpty()) "清單是空的，先加幾句再儲存" else "…",
                            style = MaterialTheme.typography.bodyMedium, color = Molly.TextDim, maxLines = 3,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(enabled = s.pool.size > 1, onClick = { c.quotes.shuffle() }) { Text("換一句") }
                    }
                }
            }

            AiUsageCard()

            Card {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("也從 Notion 資料庫抽", fontWeight = FontWeight.SemiBold)
                    Text(
                        "每頁的標題算一句，每天自動更新一次。資料庫要分享給「Notion 同步」用的那個 Integration。",
                        style = MaterialTheme.typography.bodySmall, color = Molly.TextDim,
                    )
                    OutlinedTextField(
                        notionDraft.orEmpty(), { notionDraft = it }, singleLine = true,
                        label = { Text("資料庫連結（留空即不用）") }, modifier = Modifier.fillMaxWidth(),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(enabled = !pulling, onClick = {
                            val link = notionDraft.orEmpty().trim()
                            scope.launch {
                                c.settings.setQuoteNotionDb(link)
                                if (link.isEmpty()) { c.settings.setQuoteNotionCache(emptyList()); notionNote = "已停用 Notion 來源"; return@launch }
                                pulling = true
                                notionNote = runCatching { c.quotes.pullNotion(link) }
                                    .fold({ "已抽取 $it 句" }, { "抽取失敗：${it.message}" })
                                pulling = false
                            }
                        }) { Text(if (pulling) "抽取中…" else "儲存並抽取") }
                        Spacer(Modifier.width(12.dp))
                        Text(
                            notionNote ?: if (s.notionLines.isNotEmpty()) "目前 ${s.notionLines.size} 句" else "",
                            style = MaterialTheme.typography.bodySmall, color = Molly.TextDim,
                        )
                    }
                }
            }

            Text("摘錄清單", color = Molly.Pink, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 4.dp))
            Text(
                "一行一句，空白行會被忽略。目前 ${cleanLines(d).size} 句。" + if (dirty) "（未儲存）" else "",
                style = MaterialTheme.typography.bodySmall, color = if (dirty) Molly.Warn else Molly.TextDim,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { importer.launch("text/*") }) { Text("從 .txt 匯入（加在後面）") }
                OutlinedButton(onClick = { draft = cleanLines(d).distinct().joinToString("\n") }) { Text("刪除重複") }
            }
            OutlinedTextField(d, { draft = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 280.dp))
        }
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Molly.Surface)) { content() }
}

@Composable
private fun Stepper(title: String, value: String, canDown: Boolean, canUp: Boolean, onDown: () -> Unit, onUp: () -> Unit) {
    Row(Modifier.padding(start = 16.dp, end = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, modifier = Modifier.weight(1f), color = Molly.TextDim)
        OutlinedIconButton(onClick = onDown, enabled = canDown) { Icon(Icons.Outlined.Remove, "減少") }
        Text(value, color = Molly.Pink, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp))
        OutlinedIconButton(onClick = onUp, enabled = canUp) { Icon(Icons.Outlined.Add, "增加") }
    }
}

/** 52a: which AI usage the notification header shows (「C 13% · G 100%」). */
@Composable
private fun AiUsageCard() {
    val context = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose { } }
    Text("AI 用量", color = Molly.Pink, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 4.dp))
    androidx.compose.runtime.key(tick) {
        Card {
            val rows = listOf(
                Triple("claude", "Claude 用量", app.mollyhub.claude.ClaudeClient.loggedIn()),
                Triple("grok", "Grok 用量", app.mollyhub.grok.GrokClient.loggedIn()),
            )
            rows.forEach { (key, name, loggedIn) ->
                val on = if (key == "claude") app.mollyhub.usage.AiUsage.claudeOn(context) else app.mollyhub.usage.AiUsage.grokOn(context)
                Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(name, fontWeight = FontWeight.SemiBold)
                        Text(
                            when {
                                !loggedIn -> if (key == "claude") "要先登入 claude.ai" else "要先登入 grok.com"
                                key == "claude" -> "已登入 · 顯示 5 小時＋本週"
                                else -> "已登入 · 顯示本週"
                            },
                            style = MaterialTheme.typography.bodySmall, color = if (loggedIn) Molly.TextDim else Molly.Warn,
                        )
                    }
                    if (!loggedIn) {
                        TextButton(onClick = {
                            val cls = if (key == "claude") app.mollyhub.claude.ClaudeLoginActivity::class.java else app.mollyhub.grok.GrokLoginActivity::class.java
                            context.startActivity(android.content.Intent(context, cls))
                        }) { Text("登入") }
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(checked = on, onCheckedChange = { app.mollyhub.usage.AiUsage.set(context, key, it); tick++ })
                }
            }
            Text(
                "常駐通知每次刷新（換摘錄、步數、按「刷新用量」）就順手讀一次，最多每 5 分鐘一次。",
                style = MaterialTheme.typography.bodySmall, color = Molly.TextDim,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            )
        }
    }
}
