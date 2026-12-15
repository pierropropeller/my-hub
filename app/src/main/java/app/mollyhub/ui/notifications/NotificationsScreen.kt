package app.mollyhub.ui.notifications

import androidx.compose.ui.unit.sp
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.focusRequester
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.CalendarMonth
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.mollyhub.data.NotificationEntity
import app.mollyhub.notifications.NotificationDedupe
import app.mollyhub.ui.common.AppIcon
import app.mollyhub.ui.common.EmptyState
import app.mollyhub.ui.common.Permissions
import app.mollyhub.ui.common.WeekStrip
import app.mollyhub.ui.theme.Molly
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val timeFmt = DateTimeFormatter.ofPattern("HH:mm")

private fun NotificationEntity.time(): String =
    Instant.ofEpochMilli(postedAt).atZone(ZoneId.systemDefault()).format(timeFmt)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun NotificationsScreen(
    vm: NotificationsViewModel,
    snackbar: SnackbarHostState,
    onOpenSettings: () -> Unit,
) {
    val s by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var granted by remember { mutableStateOf(Permissions.notificationAccessGranted(context)) }
    LifecycleResumeEffect(Unit) {
        granted = Permissions.notificationAccessGranted(context)
        onPauseOrDispose { }
    }
    var detail by remember { mutableStateOf<NotificationEntity?>(null) }
    var calendar by remember { mutableStateOf(false) }
    if (calendar) {
        val max = (s.monthCounts.values.maxOrNull() ?: 0).toFloat()
        app.mollyhub.ui.common.CalendarSheet(
            month = s.month, selected = s.date, onMonth = vm::showMonth,
            cell = { d -> s.monthCounts[d].let { v -> app.mollyhub.ui.common.CalCell(v?.toString() ?: "", app.mollyhub.ui.common.pinkTint((v ?: 0).toFloat(), max)) } },
            extremes = app.mollyhub.ui.common.extremes(s.monthCounts, "最多", "最少") { "$it 條" },
            note = "格子越粉當日通知越多，今日未完不計。",
            onPick = { vm.selectDate(it); calendar = false }, onDismiss = { calendar = false },
        )
    }
    val selecting = s.selection.isNotEmpty()
    val catName = s.categories.associate { it.id to it.name }

    Column(Modifier.fillMaxSize()) {
        if (selecting) {
            TopAppBar(
                title = { Text("已選 ${s.selection.size} 項") },
                navigationIcon = { IconButton(onClick = vm::clearSelection) { Icon(Icons.Outlined.Close, "取消") } },
                actions = {
                    IconButton(onClick = vm::selectAllVisible) { Icon(Icons.Outlined.SelectAll, "全選") }
                    IconButton(onClick = {
                        vm.deleteSelected { n ->
                            scope.launch {
                                val r = snackbar.showSnackbar("已刪除 $n 則通知", actionLabel = "復原", withDismissAction = true)
                                if (r == SnackbarResult.ActionPerformed) vm.undoDelete()
                            }
                        }
                    }) { Icon(Icons.Outlined.Delete, "刪除", tint = Molly.Pink) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Molly.PinkContainer),
            )
        } else if (s.query != null) {
            val focus = remember { androidx.compose.ui.focus.FocusRequester() }
            LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
            TopAppBar(
                navigationIcon = { IconButton(onClick = vm::closeSearch) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "關閉搜尋") } },
                title = {
                    androidx.compose.material3.TextField(
                        s.query!!, vm::setQuery, singleLine = true, placeholder = { Text("搜尋全部通知") },
                        colors = androidx.compose.material3.TextFieldDefaults.colors(
                            focusedContainerColor = androidx.compose.ui.graphics.Color.Transparent, unfocusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                            focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent, unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                        ),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    )
                },
                actions = { if (s.query!!.isNotEmpty()) IconButton(onClick = { vm.setQuery("") }) { Icon(Icons.Outlined.Close, "清除") } },
            )
        } else {
            TopAppBar(
                title = { app.mollyhub.ui.nav.SourceTitle(app.mollyhub.ui.nav.Source.NOTIF) },
                actions = {
                    IconButton(onClick = vm::openSearch) { Icon(Icons.Outlined.Search, "搜尋") }
                    IconButton(onClick = { vm.showMonth(java.time.YearMonth.from(s.date)); calendar = true }) { Icon(Icons.Outlined.CalendarMonth, "月曆") }
                    IconButton(onClick = onOpenSettings) { Icon(Icons.Outlined.Tune, "通知設定") }
                },
            )
        }

        if (s.query != null && !selecting) {
            val q = s.query!!
            val (pkg, apps) = vm.searchAppState.collectAsState().value
            val pickedLabel = apps.firstOrNull { it.packageName == pkg }?.appLabel ?: pkg
            // Board 51o: App chips (most notifications in 30 days first; the picked one leads).
            Text("揀 App（30 日內最多通知排先；可以唔打字淨係揀 App）", fontSize = 12.sp, color = Molly.Muted,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp))
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(bottom = 6.dp)) {
                val ordered = apps.sortedByDescending { it.packageName == pkg }
                items(ordered, key = { it.packageName }) { a -> SearchAppChip(a, a.packageName == pkg) { vm.pickSearchApp(if (a.packageName == pkg) null else a.packageName) } }
            }
            // Typing an app's name offers it as a filter.
            val typed = q.trim()
            val suggest = if (typed.length >= 2) apps.firstOrNull { it.packageName != pkg && it.appLabel.contains(typed, ignoreCase = true) } else null
            if (suggest != null) {
                Row(Modifier.fillMaxWidth().clickable { vm.pickSearchApp(suggest.packageName); vm.setQuery("") }
                    .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    app.mollyhub.ui.common.AppIcon(suggest.packageName, 24.dp)
                    Text("App：${suggest.appLabel}", fontSize = 15.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium, color = Molly.Pink)
                }
                HorizontalDivider(color = Molly.Line)
            }
            if (q.isBlank() && pkg == null) EmptyState(Icons.Outlined.Search, "搜尋通知", "標題、內容、對話都會找，範圍是全部日期。亦可以揀 App。")
            else if (s.results.isEmpty()) EmptyState(Icons.Outlined.Search, if (q.isBlank()) "$pickedLabel 冇通知" else "找不到「$q」", "換個關鍵字試試。")
            else LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
                item {
                    val where = if (pkg != null) "$pickedLabel 入面" else ""
                    val what = if (q.isNotBlank()) "有「$q」" else "嘅通知"
                    Text("$where$what · ${s.results.size}${if (s.results.size >= 300) "+" else ""} 條（全部日子）", style = MaterialTheme.typography.labelMedium, color = Molly.TextDim, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                }
                items(s.results, key = { it.id }) { n ->
                    NotificationRow(n = n, categoryName = catName[n.categoryId], selected = false, withDate = true, onClick = { detail = n }, onLongClick = {})
                }
            }
            detail?.let { n -> ModalBottomSheet(onDismissRequest = { detail = null }, containerColor = Molly.Surface) { NotificationDetail(n, catName[n.categoryId]) } }
            return@Column
        }

        if (!granted) {
            PermissionBanner {
                context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }

        WeekStrip(s.date, s.dayCounts, onPick = vm::selectDate, onVisible = vm::stripVisible) { d, sel ->
            app.mollyhub.ui.common.StripValue(s.dayCounts[d]?.takeIf { it > 0 }?.let { "$it 條" } ?: "",
                app.mollyhub.ui.common.isWeekMax(s.dayCounts, d), sel, app.mollyhub.ui.common.StripColors.red())
        }

        val total = s.categoryCounts.values.sum()
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(vertical = 6.dp),
        ) {
            // Board 51g: the picked tab takes its category's own tag colour; 「全部」 picked = dark.
            item {
                val on = s.selectedCategory == null
                TagFilterChip("全部 $total", on, Molly.PinkContainer, Molly.Pink, dot = null) { vm.selectCategory(null) }
            }
            items(s.categories.filter { (s.categoryCounts[it.id] ?: 0) > 0 || it.id == s.selectedCategory }
                .sortedByDescending { s.categoryCounts[it.id] ?: 0 }, key = { it.id }) { c ->
                val (bg, fg) = app.mollyhub.ui.common.notifTagColors(c.id)
                val on = s.selectedCategory == c.id
                TagFilterChip("${c.name} ${s.categoryCounts[c.id] ?: 0}", on, bg, fg, dot = fg) { vm.selectCategory(if (on) null else c.id) }
            }
        }

        if (selecting) {
            val first = s.items.firstOrNull { it.id in s.selection }
            if (first != null) {
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(onClick = { vm.selectSameApp(first.packageName) }, label = { Text("選取同一 App") })
                    AssistChip(onClick = { vm.selectSameCategory(first.categoryId) }, label = { Text("選取同一分類") })
                }
            }
        }

        if (s.items.isEmpty()) {
            EmptyState(
                Icons.Outlined.NotificationsNone,
                if (s.date == LocalDate.now()) "今天還沒有通知" else "這天沒有通知記錄",
                if (granted) "有新通知時會自動記錄在這裡。" else "開啟通知存取後，MollyHub 才能開始記錄。安裝之前的通知無法補回。",
            )
        } else {
            LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
                items(s.items, key = { it.id }) { n ->
                    NotificationRow(
                        n = n,
                        categoryName = catName[n.categoryId],
                        selected = n.id in s.selection,
                        onClick = { if (selecting) vm.toggle(n.id) else detail = n },
                        onLongClick = { vm.toggle(n.id) },
                    )
                }
            }
        }
    }

    detail?.let { n ->
        ModalBottomSheet(onDismissRequest = { detail = null }, containerColor = Molly.Surface) {
            NotificationDetail(n, catName[n.categoryId])
        }
    }
}

@Composable
private fun PermissionBanner(onGrant: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Molly.PinkContainer),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.NotificationsOff, null, tint = Molly.OnPinkContainer)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("尚未開啟通知存取", color = Molly.OnPinkContainer, fontWeight = FontWeight.SemiBold)
                Text("在系統設定中允許「MollyHub 通知記錄」。", color = Molly.OnPinkContainer, style = MaterialTheme.typography.bodySmall)
            }
            Button(onClick = onGrant) { Text("前往開啟") }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NotificationRow(
    n: NotificationEntity,
    categoryName: String?,
    selected: Boolean,
    categoryId: Long? = n.categoryId,
    withDate: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (selected) Molly.PinkContainer.copy(alpha = 0.55f) else Molly.Bg)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        AppIcon(n.packageName)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            // Board 44c: title + time on the right / body / tag + app on the last line.
            val heading = (n.conversationTitle ?: n.title)?.takeIf { it.isNotBlank() } ?: n.appLabel
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(heading, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(if (withDate) Instant.ofEpochMilli(n.postedAt).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("M/d HH:mm")) else n.time(),
                    style = MaterialTheme.typography.labelMedium, color = Molly.TextDim, modifier = Modifier.padding(start = 8.dp))
            }
            val body = n.text ?: n.bigText
            if (!body.isNullOrBlank()) {
                Text(body, style = MaterialTheme.typography.bodyMedium, color = Molly.TextDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 2.dp)) {
                if (categoryName != null) {
                    val (tbg, tfg) = app.mollyhub.ui.common.notifTagColors(categoryId)
                    Text(categoryName, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = tfg,
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(tbg).padding(horizontal = 6.dp, vertical = 1.dp))
                }
                Text(n.appLabel, fontSize = 12.sp, color = Molly.Muted, maxLines = 1)
            }
        }
    }
}

@Composable
private fun NotificationDetail(n: NotificationEntity, categoryName: String?) {
    val msgs = NotificationDedupe.fromJson(n.messagesJson)
    val dateFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 20.dp), contentPadding = PaddingValues(bottom = 32.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(n.packageName, size = 40.dp)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(n.appLabel, style = MaterialTheme.typography.titleMedium)
                    Text(
                        Instant.ofEpochMilli(n.postedAt).atZone(ZoneId.systemDefault()).format(dateFmt) +
                            (categoryName?.let { " · $it" } ?: ""),
                        style = MaterialTheme.typography.bodySmall, color = Molly.TextDim,
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            (n.conversationTitle ?: n.title)?.let {
                Text(it, style = MaterialTheme.typography.titleLarge)
                if (n.isGroupConversation) Text("群組對話", style = MaterialTheme.typography.labelSmall, color = Molly.Pink)
                Spacer(Modifier.height(8.dp))
            }
        }
        if (msgs.isNotEmpty()) {
            items(msgs) { m ->
                Column(Modifier.padding(vertical = 6.dp)) {
                    Row {
                        Text(m.sender ?: "我", style = MaterialTheme.typography.labelLarge, color = Molly.Pink, modifier = Modifier.weight(1f))
                        Text(Instant.ofEpochMilli(m.time).atZone(ZoneId.systemDefault()).format(timeFmt), style = MaterialTheme.typography.labelSmall, color = Molly.TextDim)
                    }
                    Text(m.text, style = MaterialTheme.typography.bodyLarge)
                }
                HorizontalDivider(color = Molly.Outline)
            }
        } else {
            item {
                Text(n.bigText ?: n.text ?: "（沒有內文）", style = MaterialTheme.typography.bodyLarge)
                n.subText?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Molly.TextDim, modifier = Modifier.padding(top = 8.dp)) }
            }
        }
        item {
            Spacer(Modifier.height(16.dp))
            Text(
                "套件：${n.packageName}\n頻道：${n.channelId ?: "—"}　系統分類：${n.androidCategory ?: "—"}",
                style = MaterialTheme.typography.bodySmall, color = Molly.TextDim,
            )
        }
        item { AutoClearTag(n.packageName, n.appLabel) }
    }
}

/** 「定時清除」for this app: pick which times clear its notifications from the shade. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun AutoClearTag(pkg: String, label: String) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val c = (ctx.applicationContext as app.mollyhub.MollyHubApp).container
    androidx.compose.runtime.LaunchedEffect(Unit) { app.mollyhub.notifications.AutoClear.migrate(ctx) }
    val cfg by c.features.autoClear.collectAsState(initial = null)
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val rules = cfg?.rules.orEmpty().filter { it.scope != app.mollyhub.data.AutoClearRule.SCOPE_ALL }.sortedWith(compareBy({ it.isWifi }, { it.time }))
    Spacer(Modifier.height(12.dp))
    HorizontalDivider(color = Molly.Outline)
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("定時清除", fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
        Text(if (rules.isEmpty()) "在 通知設定 › 定時清除 加一個「自選 app」的規則，就可以在這裡勾 $label"
            else "勾選的規則會把 $label 的通知從通知欄清走，記錄保留",
            style = MaterialTheme.typography.bodySmall, color = Molly.TextDim)
        if (rules.isNotEmpty()) androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            rules.forEach { r ->
                val on = pkg in r.apps
                androidx.compose.material3.FilterChip(selected = on, onClick = {
                    scope.launch {
                        c.features.updateAutoClear { cur -> cur.copy(rules = cur.rules.map {
                            if (it.id != r.id) it else it.copy(scope = app.mollyhub.data.AutoClearRule.SCOPE_APPS, apps = if (on) it.apps - pkg else it.apps + pkg)
                        }) }
                        app.mollyhub.notifications.AutoClear.schedule(ctx)
                    }
                }, label = { Text((if (r.isWifi) "離開 ${r.ssid.ifBlank { "Wi-Fi" }}" else r.time) + if (r.enabled) "" else "（關）") })
            }
        }
    }
}

/** Category tab under the week strip: same padding on both sides (FilterChip's leading icon left it lopsided). */
@Composable
private fun TagFilterChip(text: String, on: Boolean, onBg: androidx.compose.ui.graphics.Color, onFg: androidx.compose.ui.graphics.Color,
                          dot: androidx.compose.ui.graphics.Color?, onClick: () -> Unit) {
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp)
    Row(
        Modifier.height(32.dp).clip(shape)
            .then(if (on) Modifier.background(onBg) else Modifier.border(1.dp, Molly.Line, shape))
            .clickable(onClick = onClick).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (dot != null) Box(Modifier.size(8.dp).clip(androidx.compose.foundation.shape.CircleShape).background(dot))
        Text(text, fontSize = 14.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium, color = if (on) onFg else Molly.Text)
    }
}

@Composable
private fun SearchAppChip(a: app.mollyhub.data.AppCount, on: Boolean, onClick: () -> Unit) {
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp)
    Row(
        Modifier.height(32.dp).clip(shape)
            .then(if (on) Modifier.background(Molly.PinkContainer) else Modifier.border(1.dp, Molly.Line, shape))
            .clickable(onClick = onClick).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        app.mollyhub.ui.common.AppIcon(a.packageName, 18.dp)
        Text(a.appLabel, fontSize = 14.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium, color = if (on) Molly.Pink else Molly.Text)
        Text("${a.count}", fontSize = 13.sp, color = Molly.Muted)
        if (on) Icon(Icons.Outlined.Close, "取消", tint = Molly.Pink, modifier = Modifier.size(14.dp))
    }
}
