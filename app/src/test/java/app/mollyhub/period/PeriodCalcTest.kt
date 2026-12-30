package app.mollyhub.period

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class PeriodCalcTest {
    private fun e(s: String, end: String? = null) = PeriodEntry(LocalDate.parse(s), end?.let(LocalDate::parse))
    private val s = PeriodSettings()

    @Test fun usesCycleThatJustFinished() {
        val l = listOf(e("2026-09-12"), e("2026-10-15"), e("2026-11-16"))
        val st = PeriodCalc.status(l, s, LocalDate.parse("2026-12-15"))
        assertEquals(32, st.cycle)
        assertEquals(LocalDate.parse("2026-12-18"), st.nextStart)
        assertEquals(LocalDate.parse("2026-12-04"), st.ovulation)
    }

    @Test fun abnormalCycleFallsBackToMedian() {
        // 4/17 → 6/9 is 53 days: dropped, median of 35, 36, 29 = 35.
        val l = listOf(e("2026-01-07"), e("2026-02-05"), e("2026-03-13"), e("2026-04-17"), e("2026-06-09"))
        assertEquals(35, PeriodCalc.cycleFor(l, 32))
        assertEquals(32, PeriodCalc.cycleFor(listOf(e("2026-01-01")), 32))
    }

    @Test fun marksAndCycles() {
        val l = listOf(e("2026-10-15", "2026-10-19"), e("2026-11-16", "2026-11-20"))
        val m = PeriodCalc.marks(l, s, LocalDate.parse("2026-10-01"), LocalDate.parse("2027-01-01"))
        assertEquals(DayMark.PERIOD, m[LocalDate.parse("2026-11-20")])
        assertEquals(null, m[LocalDate.parse("2026-11-21")])
        assertEquals(DayMark.WINDOW, m[LocalDate.parse("2026-11-29")])
        assertEquals(DayMark.OVULATION, m[LocalDate.parse("2026-12-04")])
        assertEquals(DayMark.PREDICTED, m[LocalDate.parse("2026-12-18")])
        // Past cycle: window from the real next start (11/16 − 14 = 11/2).
        assertEquals(DayMark.OVULATION, m[LocalDate.parse("2026-11-02")])
        val filled = PeriodCalc.fillCycles(l)
        assertEquals(32, filled.first().cycle)
        assertEquals(null, filled.last().cycle)
    }
}
