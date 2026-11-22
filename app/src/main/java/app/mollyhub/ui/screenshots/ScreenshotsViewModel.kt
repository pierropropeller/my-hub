package app.mollyhub.ui.screenshots

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.mollyhub.AppContainer
import app.mollyhub.screenshots.ScreenshotEntity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId

data class ShotsState(
    val date: LocalDate = LocalDate.now(),
    val week: List<LocalDate> = emptyList(),
    val dayCounts: Map<LocalDate, Int> = emptyMap(),
    val items: List<ScreenshotEntity> = emptyList(),
    val selection: Set<Long> = emptySet(),
)

@OptIn(ExperimentalCoroutinesApi::class)
class ScreenshotsViewModel(private val c: AppContainer) : ViewModel() {
    private val zone = ZoneId.systemDefault()
    private val date = MutableStateFlow(LocalDate.now())
    private val selection = MutableStateFlow<Set<Long>>(emptySet())
    private fun startOf(d: LocalDate) = d.atStartOfDay(zone).toInstant().toEpochMilli()
    private fun weekOf(d: LocalDate) = d.with(DayOfWeek.MONDAY).let { m -> (0L..6L).map { m.plusDays(it) } }

    val state = date.flatMapLatest { d ->
        val week = weekOf(d)
        val offset = zone.rules.getOffset(java.time.Instant.now()).totalSeconds * 1000L
        combine(
            c.screenshots.dao.observeRange(startOf(d), startOf(d.plusDays(1))),
            c.screenshots.dao.observeDayCounts(startOf(week.first()), startOf(week.last().plusDays(1)), offset),
            selection,
        ) { items, counts, sel ->
            ShotsState(d, week, counts.associate { LocalDate.ofEpochDay(it.day) to it.count }, items, sel)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ShotsState(week = weekOf(LocalDate.now())))

    fun selectDate(d: LocalDate) { date.value = d; selection.value = emptySet() }
    fun shiftWeek(w: Long) = selectDate(date.value.plusWeeks(w))
    fun toggle(id: Long) = selection.update { if (id in it) it - id else it + id }
    fun clearSelection() { selection.value = emptySet() }
    fun selectAll() = selection.update { it + state.value.items.map { s -> s.id } }

    fun delete(everywhere: Boolean, onDone: (Int) -> Unit) {
        val ids = selection.value.toList()
        viewModelScope.launch {
            if (everywhere) c.screenshots.deleteEverywhere(ids) { c.notion.deleteBlock(it) }
            else c.screenshots.deleteFromPhone(ids)
            selection.value = emptySet()
            onDone(ids.size)
        }
    }
}
