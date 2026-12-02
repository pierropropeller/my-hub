package app.mollyhub

import app.mollyhub.location.DayAnalysis
import app.mollyhub.location.DayAnalysis.P
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DayAnalysisTest {
    private val min = 60_000L
    // ~111 m per 0.001° latitude
    private fun at(m: Long, lat: Double, lng: Double = 114.17, mock: Boolean = false) = P(m * min, lat, lng, 10f, mock)

    @Test fun staysAndWalk() {
        val pts = (0L..20L).map { at(it, 22.300) } +            // home 20 min
            (21L..30L).map { at(it, 22.300 + (it - 20) * 0.0007) } + // walk ~780 m in 10 min
            (31L..60L).map { at(it, 22.3075) }                    // office 30 min
        val d = DayAnalysis.analyze(pts, LongArray(24))
        assertEquals(2, d.stays.size)
        assertEquals(1, d.moves.size)
        assertEquals("walk", d.moves[0].mode)
        assertTrue(d.distanceM in 700.0..1000.0)
        assertTrue(d.segments.all { !it.dashed })
    }

    @Test fun vehicleIsDashed() {
        val pts = (0L..15L).map { at(it, 22.30) } + (16L..20L).map { at(it, 22.30 + (it - 15) * 0.01) } + (21L..40L).map { at(it, 22.35) }
        val d = DayAnalysis.analyze(pts, LongArray(24))
        assertEquals("vehicle", d.moves.single().mode)
        assertTrue(d.segments.any { it.dashed })
    }

    @Test fun mockLeftOut() {
        val pts = (0L..15L).map { at(it, 22.30) } + (16L..40L).map { at(it, 35.66, 139.70, mock = true) } + (41L..60L).map { at(it, 22.30) }
        val d = DayAnalysis.analyze(pts, LongArray(24))
        assertEquals(1, d.mocks.size)
        assertTrue(d.mocks[0].fromRealM!! > 2_000_000)
        assertTrue(d.distanceM < 50)
        assertTrue(d.realPoints.none { it.lat > 30 })
    }

    @Test fun teleportWithoutFlagIsSuspicious() {
        val pts = (0L..15L).map { at(it, 22.30) } + (16L..20L).map { at(it, 35.66, 139.70) } + (21L..40L).map { at(it, 22.30) }
        val d = DayAnalysis.analyze(pts, LongArray(24))
        assertEquals(1, d.mocks.size)
        assertTrue(d.mocks[0].suspicious)
        assertEquals(1, d.stays.size)
    }

    @Test fun stepsHandleReboot() {
        val s = listOf(0L to 1000L, 3_600_000L to 1500L, 7_200_000L to 200L, 7_300_000L to 300L)
        val h = DayAnalysis.stepsByHour(s, 0L) { (it / 3_600_000L).toInt() }
        assertEquals(500L, h[1]); assertEquals(300L, h[2])
    }
}
