package app.mollyhub.ui.timeline

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.mollyhub.timeline.AppSessionEntity
import app.mollyhub.timeline.DeviceEventEntity
import app.mollyhub.timeline.DeviceEventType
import app.mollyhub.timeline.HubGapEntity
import app.mollyhub.timeline.TimelineRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

sealed interface TimelineRow {
    val at: Long
    data class Session(val s: AppSessionEntity) : TimelineRow { override val at get() = s.startAt }
    data class Device(val e: DeviceEventEntity) : TimelineRow { override val at get() = e.at }
    data class Gap(val g: HubGapEntity) : TimelineRow { override val at get() = g.startAt }
    /** A burst of short back-and-forth sessions (e.g. an overlay app and the app under it), newest first. */
    data class Cluster(val items: List<AppSessionEntity>) : TimelineRow {
        override val at get() = items.last().startAt
        val start get() = items.last().startAt
        val end get() = items.first().endAt
        val totalMs get() = items.sumOf { it.endAt - it.startAt }
    }
}

/** Folds runs of 4+ short sessions (each under a minute, gaps under 10 s) into one row. */
fun compact(rows: List<TimelineRow>): List<TimelineRow> {
    val out = mutableListOf<TimelineRow>()
    val run = mutableListOf<AppSessionEntity>()
    fun flush() {
        if (run.size >= 4) out += TimelineRow.Cluster(run.toList())
        else run.forEach { out += TimelineRow.Session(it) }
        run.clear()
    }
    for (r in rows) {
        val s = (r as? TimelineRow.Session)?.s
        val short = s != null && s.endAt - s.startAt < 60_000
        val close = run.isEmpty() || (s != null && run.last().startAt - s.endAt < 10_000)
        if (short && close) { run += s!! } else {
            flush()
            if (short) run += s!! else out += r
        }
    }
    flush()
    return out
}

data class AppTotal(val packageName: String, val label: String, val ms: Long)

data class TimelineUiState(
    val date: LocalDate = LocalDate.now(),
    val week: List<LocalDate> = emptyList(),
    val weekUsage: Map<LocalDate, Long> = emptyMap(),
    val rows: List<TimelineRow> = emptyList(),
    val screenMs: Long = 0,
    val unlocks: Int = 0,
    val topApps: List<AppTotal> = emptyList(),
    val monthMode: Boolean = false,
    val month: YearMonth = YearMonth.now(),
    val monthUsage: Map<LocalDate, Long> = emptyMap(),
    val monthGapDays: Set<LocalDate> = emptySet(),
)

@OptIn(ExperimentalCoroutinesApi::class)
class TimelineViewModel(private val repo: TimelineRepository) : ViewModel() {
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val date = MutableStateFlow(LocalDate.now())
    private val monthMode = MutableStateFlow(false)
    private val month = MutableStateFlow(YearMonth.now())

    private fun startOf(d: LocalDate) = d.atStartOfDay(zone).toInstant().toEpochMilli()
    private fun offset(d: LocalDate) = zone.rules.getOffset(d.atStartOfDay()).totalSeconds * 1000L
    private fun weekOf(d: LocalDate): List<LocalDate> {
        val mon = d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        return (0..6).map { mon.plusDays(it.toLong()) }
    }

    private val day = date.flatMapLatest { d ->
        val from = startOf(d); val to = startOf(d.plusDays(1))
        combine(repo.observeSessions(from, to), repo.observeEvents(from, to), repo.observeGaps(from, to)) { s, e, g ->
            Triple(Triple(s, e, g), from, to)
        }
    }
    private val week = date.flatMapLatest { d ->
        val w = weekOf(d)
        repo.observeDayUsage(startOf(w.first()), startOf(w.last().plusDays(1)), offset(w.first()))
    }
    private val monthData = month.flatMapLatest { m ->
        val first = m.atDay(1); val end = m.plusMonths(1).atDay(1)
        combine(
            repo.observeDayUsage(startOf(first), startOf(end), offset(first)),
            repo.observeGapDays(startOf(first), startOf(end), offset(first)),
        ) { u, g -> u to g }
    }

    val state: StateFlow<TimelineUiState> = combine(
        combine(date, monthMode, month, ::Triple), day, week, monthData,
    ) { (d, mm, m), (lists, from, to), wk, (mu, mg) ->
        val (sessions, events, gaps) = lists
        val rows = buildList<TimelineRow> {
            sessions.forEach { add(TimelineRow.Session(it)) }
            events.forEach { add(TimelineRow.Device(it)) }
            gaps.forEach { add(TimelineRow.Gap(it)) }
        }.sortedByDescending { it.at }.let(::compact)
        fun clipped(s: AppSessionEntity) = (minOf(s.endAt, to) - maxOf(s.startAt, from)).coerceAtLeast(0)
        val top = sessions.groupBy { it.packageName }
            .map { (pkg, list) -> AppTotal(pkg, list.first().label, list.sumOf(::clipped)) }
            .sortedByDescending { it.ms }
        TimelineUiState(
            date = d,
            week = weekOf(d),
            weekUsage = wk.associate { LocalDate.ofEpochDay(it.day) to it.ms },
            rows = rows,
            screenMs = top.sumOf { it.ms },
            unlocks = events.count { it.type == DeviceEventType.UNLOCK },
            topApps = top.take(5),
            monthMode = mm,
            month = m,
            monthUsage = mu.associate { LocalDate.ofEpochDay(it.day) to it.ms },
            monthGapDays = mg.map { LocalDate.ofEpochDay(it) }.toSet(),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), TimelineUiState(week = weekOf(LocalDate.now())))

    fun refresh() = viewModelScope.launch { runCatching { repo.sync(force = true) } }
    fun selectDate(d: LocalDate) { date.value = d; month.value = YearMonth.from(d); monthMode.value = false }
    fun shiftWeek(w: Long) { date.value = date.value.plusWeeks(w); month.value = YearMonth.from(date.value) }
    fun toggleMonth() { monthMode.value = !monthMode.value; month.value = YearMonth.from(date.value) }
    fun shiftMonth(n: Long) { month.value = month.value.plusMonths(n) }
}
