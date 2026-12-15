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
import kotlinx.coroutines.flow.mapLatest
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
    /** Somewhere you stayed 10+ minutes. */
    data class Place(val p: app.mollyhub.location.NamedStay, val stillThere: Boolean) : TimelineRow { override val at get() = p.stay.start }
    /** Walking or riding between two places. */
    data class Move(val m: app.mollyhub.location.DayAnalysis.Move) : TimelineRow { override val at get() = m.start }
    /** A 打卡點 checked in that day. */
    data class Checkin(val s: app.mollyhub.checkin.CheckinSpot) : TimelineRow { override val at get() = s.checkedAt ?: 0L }
    /** A stretch of fake GPS, left out of the track. */
    data class Mock(val m: app.mollyhub.location.DayAnalysis.MockSpan, val address: String?) : TimelineRow { override val at get() = m.start }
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
    val location: app.mollyhub.location.DayLocation? = null,
    val weekSteps: Map<LocalDate, Long> = emptyMap(),
    val monthSteps: Map<LocalDate, Long> = emptyMap(),
    val period: PeriodView = PeriodView(),
)

/** 生理期 marks for the strip and calendar; empty when hidden in 時間線設定. */
data class PeriodView(
    val show: Boolean = false,
    val ovulation: Boolean = false,
    val marks: Map<LocalDate, app.mollyhub.period.DayMark> = emptyMap(),
    val status: app.mollyhub.period.PeriodCalc.Status? = null,
    val hasData: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
class TimelineViewModel(
    private val repo: TimelineRepository,
    val loc: app.mollyhub.location.LocationRepository,
    private val period: app.mollyhub.period.PeriodRepository? = null,
    private val checkins: app.mollyhub.checkin.CheckinRepository? = null,
) : ViewModel() {
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val date = app.mollyhub.ui.common.GlobalDay.date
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
    private val span = MutableStateFlow(app.mollyhub.ui.common.StripSpan.around(app.mollyhub.ui.common.GlobalDay.date.value))
    private val week = span.flatMapLatest { sp -> repo.observeDayUsage(startOf(sp.from), startOf(sp.to), offset(sp.from)) }
    private val locDay = date.flatMapLatest { d -> loc.observeDay(startOf(d), startOf(d.plusDays(1))) }
    private val monthData = month.flatMapLatest { m ->
        val first = m.atDay(1); val end = m.plusMonths(1).atDay(1)
        combine(
            repo.observeDayUsage(startOf(first), startOf(end), offset(first)),
            repo.observeGapDays(startOf(first), startOf(end), offset(first)),
        ) { u, g -> u to g }
    }

    private val weekSteps = span.mapLatest { sp -> runCatching { loc.stepsByDay(sp.days) }.getOrDefault(emptyMap()) }
    private val monthSteps = month.mapLatest { m -> runCatching { loc.stepsByDay((1..m.lengthOfMonth()).map { m.atDay(it) }) }.getOrDefault(emptyMap()) }

    private val periodView = if (period == null) kotlinx.coroutines.flow.flowOf(PeriodView()) else
        combine(period.entries, period.settings) { e, st ->
            if (!st.show) PeriodView() else {
                val today = LocalDate.now()
                PeriodView(true, st.ovulation,
                    app.mollyhub.period.PeriodCalc.marks(e, st, today.minusYears(3).withDayOfMonth(1), today.plusMonths(4).withDayOfMonth(1)),
                    app.mollyhub.period.PeriodCalc.status(e, st, today), e.any { !it.deleted })
            }
        }

    init { period?.let { p -> viewModelScope.launch { p.syncIfStale() } } }

    val state: StateFlow<TimelineUiState> = combine(
        combine(date, monthMode, month, ::Triple), day, week, combine(monthData, weekSteps, monthSteps, ::Triple), combine(locDay, periodView, checkins?.spots ?: kotlinx.coroutines.flow.flowOf(emptyList()), ::Triple),
    ) { (d, mm, m), (lists, from, to), wk, (md, ws, ms), (ld, pv, ck) ->
        val (mu, mg) = md
        val today = LocalDate.now()
        // Today's count comes from the live day view so the strip matches the banner.
        fun live(map: Map<LocalDate, Long>) = if (d == today && ld.day.totalSteps > 0) map + (today to ld.day.totalSteps) else map
        val (sessions, events, gaps) = lists
        val rows = buildList<TimelineRow> {
            sessions.forEach { add(TimelineRow.Session(it)) }
            events.forEach { add(TimelineRow.Device(it)) }
            gaps.forEach { add(TimelineRow.Gap(it)) }
            ld.stays.forEachIndexed { i, st -> add(TimelineRow.Place(st, ld.stillThere && i == ld.stays.lastIndex)) }
            ld.day.moves.forEach { add(TimelineRow.Move(it)) }
            ld.day.mocks.forEachIndexed { i, mk -> add(TimelineRow.Mock(mk, ld.mockAddresses.getOrNull(i))) }
            ck.filter { it.checkedAt != null && it.checkedAt in from until to }.forEach { add(TimelineRow.Checkin(it)) }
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
            location = ld,
            weekSteps = live(ws),
            monthSteps = live(ms),
            period = pv,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), TimelineUiState(week = weekOf(LocalDate.now())))

    fun nameStay(stay: app.mollyhub.location.DayAnalysis.Stay, name: String) = viewModelScope.launch { loc.nameStay(stay, name) }
    fun refresh() = viewModelScope.launch { runCatching { repo.sync(force = true) }; period?.syncIfStale() }
    fun selectDate(d: LocalDate) { date.value = d; month.value = YearMonth.from(d); monthMode.value = false }
    fun stripVisible(from: LocalDate, to: LocalDate) { span.value = app.mollyhub.ui.common.StripSpan.next(span.value, from, to) }
    fun toggleMonth() { monthMode.value = !monthMode.value; month.value = YearMonth.from(date.value) }
    fun shiftMonth(n: Long) { month.value = month.value.plusMonths(n) }
}
