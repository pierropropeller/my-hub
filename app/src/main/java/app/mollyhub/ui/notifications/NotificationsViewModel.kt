package app.mollyhub.ui.notifications

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.mollyhub.data.CategoryEntity
import app.mollyhub.data.NotificationEntity
import app.mollyhub.data.NotificationRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

data class NotificationsUiState(
    val date: LocalDate = LocalDate.now(),
    val week: List<LocalDate> = emptyList(),
    val dayCounts: Map<LocalDate, Int> = emptyMap(),
    val categories: List<CategoryEntity> = emptyList(),
    val categoryCounts: Map<Long, Int> = emptyMap(),
    val selectedCategory: Long? = null,
    val items: List<NotificationEntity> = emptyList(),
    val selection: Set<Long> = emptySet(),
    /** Non-null while the search box is open. */
    val query: String? = null,
    val results: List<NotificationEntity> = emptyList(),
    val month: java.time.YearMonth = java.time.YearMonth.now(),
    val monthCounts: Map<LocalDate, Int> = emptyMap(),
)

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationsViewModel(private val repo: NotificationRepository) : ViewModel() {
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val date = app.mollyhub.ui.common.GlobalDay.date
    private val category = MutableStateFlow<Long?>(null)
    private val selection = MutableStateFlow<Set<Long>>(emptySet())
    private val query = MutableStateFlow<String?>(null)
    @OptIn(kotlinx.coroutines.FlowPreview::class)
    /** Board 51o: search can be narrowed to one app (package name), with or without text. */
    private val searchPkg = MutableStateFlow<String?>(null)
    private val searchApps = MutableStateFlow<List<app.mollyhub.data.AppCount>>(emptyList())
    /** (picked app, apps by count in the last 30 days) for the chips under the search field. */
    val searchAppState: StateFlow<Pair<String?, List<app.mollyhub.data.AppCount>>> =
        combine(searchPkg, searchApps, ::Pair).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null to emptyList())
    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private val results = combine(query, searchPkg, ::Pair).debounce(250).flatMapLatest { (q, pkg) ->
        kotlinx.coroutines.flow.flow {
            emit(if (q.isNullOrBlank() && pkg == null) emptyList() else repo.searchAll(q?.trim(), pkg))
        }
    }

    private fun startOf(d: LocalDate) = d.atStartOfDay(zone).toInstant().toEpochMilli()
    private fun weekOf(d: LocalDate): List<LocalDate> {
        val mon = d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        return (0..6).map { mon.plusDays(it.toLong()) }
    }

    private val dayItems = date.flatMapLatest { d -> repo.observeRange(startOf(d), startOf(d.plusDays(1))) }
    private val dayCatCounts = date.flatMapLatest { d -> repo.observeCategoryCounts(startOf(d), startOf(d.plusDays(1))) }
    private val span = MutableStateFlow(app.mollyhub.ui.common.StripSpan.around(app.mollyhub.ui.common.GlobalDay.date.value))
    private val weekCounts = span.flatMapLatest { sp ->
        val offset = zone.rules.getOffset(sp.from.atStartOfDay()).totalSeconds * 1000L
        repo.observeDayCounts(startOf(sp.from), startOf(sp.to), offset)
    }

    private val month = MutableStateFlow(java.time.YearMonth.now())
    private val monthCounts = month.flatMapLatest { m ->
        val first = m.atDay(1)
        val offset = zone.rules.getOffset(first.atStartOfDay()).totalSeconds * 1000L
        repo.observeDayCounts(startOf(first), startOf(m.plusMonths(1).atDay(1)), offset)
    }
    private val monthPart = combine(month, monthCounts) { m, c -> m to c.associate { LocalDate.ofEpochDay(it.day) to it.count } }

    val state: StateFlow<NotificationsUiState> = combine(
        combine(date, category, selection, ::Triple),
        dayItems, dayCatCounts, weekCounts, combine(repo.observeCategories(), query, results, ::Triple),
    ) { (d, cat, sel), items, catCounts, wCounts, (cats, q, found) ->
        Triple(d, cat, sel) to listOf(items, catCounts, wCounts, cats, q, found)
    }.combine(monthPart) { (tri, rest), (m, mc) ->
        val (d, cat, sel) = tri
        @Suppress("UNCHECKED_CAST") val items = rest[0] as List<NotificationEntity>
        @Suppress("UNCHECKED_CAST") val catCounts = rest[1] as List<app.mollyhub.data.CategoryCount>
        @Suppress("UNCHECKED_CAST") val wCounts = rest[2] as List<app.mollyhub.data.DayCount>
        @Suppress("UNCHECKED_CAST") val cats = rest[3] as List<CategoryEntity>
        val q = rest[4] as String?
        @Suppress("UNCHECKED_CAST") val found = rest[5] as List<NotificationEntity>
        NotificationsUiState(
            date = d,
            week = weekOf(d),
            dayCounts = wCounts.associate { LocalDate.ofEpochDay(it.day) to it.count },
            categories = cats,
            categoryCounts = catCounts.associate { it.categoryId to it.count },
            selectedCategory = cat,
            items = if (cat == null) items else items.filter { it.categoryId == cat },
            selection = sel,
            query = q,
            results = found,
            month = m,
            monthCounts = mc,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), NotificationsUiState(week = weekOf(LocalDate.now())))

    fun openSearch() {
        query.value = ""
        viewModelScope.launch { searchApps.value = repo.appCounts(System.currentTimeMillis() - 30L * 86_400_000L) }
    }
    fun setQuery(q: String) { query.value = q }
    fun closeSearch() { query.value = null; searchPkg.value = null }
    fun pickSearchApp(pkg: String?) { searchPkg.value = pkg }

    fun showMonth(m: java.time.YearMonth) { month.value = m }
    fun selectDate(d: LocalDate) { date.value = d; selection.value = emptySet() }
    fun stripVisible(from: LocalDate, to: LocalDate) { span.value = app.mollyhub.ui.common.StripSpan.next(span.value, from, to) }
    fun selectCategory(id: Long?) { category.value = id }

    fun toggle(id: Long) = selection.update { if (id in it) it - id else it + id }
    fun clearSelection() { selection.value = emptySet() }

    /** Add every visible notification from the same app as the given one. */
    fun selectSameApp(pkg: String) = selection.update { it + state.value.items.filter { n -> n.packageName == pkg }.map { n -> n.id } }
    fun selectSameCategory(categoryId: Long) = selection.update { it + state.value.items.filter { n -> n.categoryId == categoryId }.map { n -> n.id } }
    fun selectAllVisible() = selection.update { it + state.value.items.map { n -> n.id } }

    private var lastDeleted: List<NotificationEntity> = emptyList()

    fun deleteSelected(onDone: (Int) -> Unit) {
        val ids = selection.value.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            lastDeleted = repo.delete(ids)
            selection.value = emptySet()
            onDone(lastDeleted.size)
        }
    }

    fun undoDelete() {
        val rows = lastDeleted
        lastDeleted = emptyList()
        if (rows.isNotEmpty()) viewModelScope.launch { repo.restore(rows) }
    }
}
