package app.mollyhub.ui.screenshots

import app.mollyhub.ui.common.GlobalDay
import app.mollyhub.ui.common.StripSpan
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.mollyhub.AppContainer
import app.mollyhub.screenshots.ScreenshotEntity
import app.mollyhub.data.DayCount
import kotlinx.coroutines.flow.Flow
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
    /** Apps with shots that day, most shots first. */
    val apps: List<Triple<String, String, Int>> = emptyList(),
    val app: String? = null,
    val month: java.time.YearMonth = java.time.YearMonth.now(),
    val monthCounts: Map<LocalDate, Int> = emptyMap(),
    /** 抓文字 records that day (after the app filter). */
    val texts: List<app.mollyhub.screenshots.ScreenTextEntity> = emptyList(),
    /** img or text; only matters when the day has both. */
    val mode: String = "img",
) {
    val showToggle get() = items.isNotEmpty() && texts.isNotEmpty()
    val showText get() = texts.isNotEmpty() && (items.isEmpty() || mode == "text")
}

@OptIn(ExperimentalCoroutinesApi::class)
class ScreenshotsViewModel(private val c: AppContainer) : ViewModel() {
    private val zone = ZoneId.systemDefault()
    private val date = GlobalDay.date
    private val selection = MutableStateFlow<Set<Long>>(emptySet())
    private val app = MutableStateFlow<String?>(null)
    private val month = MutableStateFlow(java.time.YearMonth.now())
    private fun startOf(d: LocalDate) = d.atStartOfDay(zone).toInstant().toEpochMilli()
    private fun weekOf(d: LocalDate) = d.with(DayOfWeek.MONDAY).let { m -> (0L..6L).map { m.plusDays(it) } }

    private val offset get() = zone.rules.getOffset(java.time.Instant.now()).totalSeconds * 1000L
    private val mode = MutableStateFlow("img")
    private fun both(from: Long, to: Long): Flow<List<DayCount>> = combine(c.screenshots.dao.observeDayCounts(from, to, offset), c.screenTexts.dao.observeDayCounts(from, to, offset)) { a: List<DayCount>, b: List<DayCount> ->
        (a + b).groupBy { it.day }.map { (d, l) -> DayCount(d, l.sumOf { it.count }) }
    }
    private val monthCounts = month.flatMapLatest { m -> both(startOf(m.atDay(1)), startOf(m.atEndOfMonth().plusDays(1))) }

    private val span = MutableStateFlow(StripSpan.around(GlobalDay.date.value))
    private val stripCounts = span.flatMapLatest { sp -> both(startOf(sp.from), startOf(sp.to)) }
    private val dayTexts = date.flatMapLatest { d -> c.screenTexts.dao.observeRange(startOf(d), startOf(d.plusDays(1))) }

    val state = combine(date, month) { d, m -> d to m }.flatMapLatest { (d, m) ->
        val week = weekOf(d)
        combine(
            combine(c.screenshots.dao.observeRange(startOf(d), startOf(d.plusDays(1))), dayTexts, mode) { i, t, md -> Triple(i, t, md) },
            stripCounts,
            selection, app, monthCounts,
        ) { (items, texts, md), counts, sel, a, mc ->
            val apps = (items.mapNotNull { s -> s.packageName?.let { it to s.appLabel } } + texts.mapNotNull { t -> t.packageName?.let { it to t.appLabel } })
                .groupBy { it.first }
                .map { (p, l) -> Triple(p, l.firstNotNullOfOrNull { it.second } ?: p, l.size) }.sortedByDescending { it.third }
            val pick = a?.takeIf { p -> apps.any { it.first == p } }
            ShotsState(d, week, counts.associate { LocalDate.ofEpochDay(it.day) to it.count },
                if (pick == null) items else items.filter { it.packageName == pick }, sel, apps, pick, m,
                mc.associate { LocalDate.ofEpochDay(it.day) to it.count },
                if (pick == null) texts else texts.filter { it.packageName == pick }, md)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ShotsState(week = weekOf(LocalDate.now())))

    fun selectDate(d: LocalDate) { date.value = d; selection.value = emptySet() }
    fun stripVisible(from: LocalDate, to: LocalDate) { span.value = StripSpan.next(span.value, from, to) }
    fun pickApp(p: String?) { app.value = if (app.value == p) null else p; selection.value = emptySet() }
    fun setMode(m: String) { mode.value = m; selection.value = emptySet() }
    fun showMonth(m: java.time.YearMonth) { month.value = m }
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
