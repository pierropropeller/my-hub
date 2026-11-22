package app.mollyhub.ui.notifications

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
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
import app.mollyhub.ui.theme.Molly
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val timeFmt = DateTimeFormatter.ofPattern("HH:mm")
private val weekdays = listOf("一", "二", "三", "四", "五", "六", "日")

private fun NotificationEntity.time(): String =
    Instant.ofEpochMilli(postedAt).atZone(ZoneId.systemDefault()).format(timeFmt)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun NotificationsScreen(
    vm: NotificationsViewModel,
    snackbar: SnackbarHostState,
    onOpenCategories: () -> Unit,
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
        } else {
            TopAppBar(
                title = { Text("通知記錄", fontWeight = FontWeight.SemiBold) },
                actions = {
                    IconButton(onClick = onOpenCategories) { Icon(Icons.AutoMirrored.Outlined.Label, "通知分類") }
                },
            )
        }

        if (!granted) {
            PermissionBanner {
                context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }

        WeekStrip(s.date, s.week, s.dayCounts, onPick = vm::selectDate, onShift = vm::shiftWeek)

        val total = s.categoryCounts.values.sum()
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(vertical = 6.dp),
        ) {
            item {
                FilterChip(selected = s.selectedCategory == null, onClick = { vm.selectCategory(null) }, label = { Text("全部 $total") })
            }
            items(s.categories.filter { (s.categoryCounts[it.id] ?: 0) > 0 || it.id == s.selectedCategory }, key = { it.id }) { c ->
                FilterChip(
                    selected = s.selectedCategory == c.id,
                    onClick = { vm.selectCategory(if (s.selectedCategory == c.id) null else c.id) },
                    label = { Text("${c.name} ${s.categoryCounts[c.id] ?: 0}") },
                )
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

@Composable
private fun WeekStrip(
    selected: LocalDate,
    week: List<LocalDate>,
    counts: Map<LocalDate, Int>,
    onPick: (LocalDate) -> Unit,
    onShift: (Long) -> Unit,
) {
    val today = LocalDate.now()
    Column(Modifier.padding(horizontal = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { onShift(-1) }) { Icon(Icons.Outlined.ChevronLeft, "上一週") }
            Text(
                "${selected.year} 年 ${selected.monthValue} 月",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            if (selected != today) {
                Text("回到今天", color = Molly.Pink, modifier = Modifier.clickable { onPick(today) }.padding(8.dp))
            }
            IconButton(onClick = { onShift(1) }, enabled = week.last() < today) { Icon(Icons.Outlined.ChevronRight, "下一週") }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            week.forEachIndexed { i, d ->
                val isSel = d == selected
                val future = d > today
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (isSel) Molly.PinkContainer else Molly.Bg)
                        .clickable(enabled = !future) { onPick(d) }
                        .padding(vertical = 8.dp),
                ) {
                    Text(weekdays[i], style = MaterialTheme.typography.labelSmall, color = Molly.TextDim)
                    Text(
                        "${d.dayOfMonth}",
                        style = MaterialTheme.typography.titleMedium,
                        color = when { isSel -> Molly.OnPinkContainer; future -> Molly.Outline; d == today -> Molly.Pink; else -> Molly.Text },
                    )
                    Box(
                        Modifier.padding(top = 3.dp).size(5.dp).clip(CircleShape)
                            .background(if ((counts[d] ?: 0) > 0) Molly.Pink else Molly.Bg)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NotificationRow(
    n: NotificationEntity,
    categoryName: String?,
    selected: Boolean,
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
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(n.appLabel, style = MaterialTheme.typography.labelMedium, color = Molly.TextDim, modifier = Modifier.weight(1f), maxLines = 1)
                Text(n.time(), style = MaterialTheme.typography.labelMedium, color = Molly.TextDim)
            }
            val heading = n.conversationTitle ?: n.title
            if (!heading.isNullOrBlank()) {
                Text(heading, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val body = n.text ?: n.bigText
            if (!body.isNullOrBlank()) {
                Text(body, style = MaterialTheme.typography.bodyMedium, color = Molly.TextDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (categoryName != null) {
                Text(categoryName, style = MaterialTheme.typography.labelSmall, color = Molly.Pink, modifier = Modifier.padding(top = 2.dp))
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
    }
}
