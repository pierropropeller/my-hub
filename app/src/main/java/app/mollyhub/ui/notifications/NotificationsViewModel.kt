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
)

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationsViewModel(private val repo: NotificationRepository) : ViewModel() {
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val date = MutableStateFlow(LocalDate.now())
    private val category = MutableStateFlow<Long?>(null)
    private val selection = MutableStateFlow<Set<Long>>(emptySet())
    private val query = MutableStateFlow<String?>(null)
    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private val results = query.debounce(250).flatMapLatest { q ->
        kotlinx.coroutines.flow.flow { emit(if (q.isNullOrBlank()) emptyList() else repo.searchAll(q.trim())) }
    }

    private fun startOf(d: LocalDate) = d.atStartOfDay(zone).toInstant().toEpochMilli()
    private fun weekOf(d: LocalDate): List<LocalDate> {
        val mon = d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        return (0..6).map { mon.plusDays(it.toLong()) }
    }

    private val dayItems = date.flatMapLatest { d -> repo.observeRange(startOf(d), startOf(d.plusDays(1))) }
    private val dayCatCounts = date.flatMapLatest { d -> repo.observeCategoryCounts(startOf(d), startOf(d.plusDays(1))) }
    private val weekCounts = date.flatMapLatest { d ->
        val w = weekOf(d)
        val offset = zone.rules.getOffset(w.first().atStartOfDay()).totalSeconds * 1000L
        repo.observeDayCounts(startOf(w.first()), startOf(w.last().plusDays(1)), offset)
    }

    val state: StateFlow<NotificationsUiState> = combine(
        combine(date, category, selection, ::Triple),
        dayItems, dayCatCounts, weekCounts, combine(repo.observeCategories(), query, results, ::Triple),
    ) { (d, cat, sel), items, catCounts, wCounts, (cats, q, found) ->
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
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), NotificationsUiState(week = weekOf(LocalDate.now())))

    fun openSearch() { query.value = "" }
    fun setQuery(q: String) { query.value = q }
    fun closeSearch() { query.value = null }

    fun selectDate(d: LocalDate) { date.value = d; selection.value = emptySet() }
    fun shiftWeek(weeks: Long) = selectDate(date.value.plusWeeks(weeks))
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
