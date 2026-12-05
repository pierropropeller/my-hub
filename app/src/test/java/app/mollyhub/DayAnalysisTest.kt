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

    /** 2026-12-03 morning at home: drifting fixes and a frozen cached fix ~230 m away, then the walk to work. */
    @Test fun homeDriftIsOneStay() {
        fun t(h: Int, m: Int) = (h * 60L + m) * min
        val home = listOf(
            P(t(0, 1), 22.2974581, 114.1743808), P(t(0, 15), 22.2973131, 114.1746764),
            P(t(0, 19), 22.2972216, 114.1758939), // drift ~140 m
            P(t(0, 25), 22.2973453, 114.1747162), P(t(1, 0), 22.2974766, 114.1745), P(t(3, 0), 22.2976, 114.1748),
            P(t(5, 0), 22.2982362, 114.1749833), // drift ~80 m
            P(t(5, 5), 22.2973319, 114.1747954), P(t(6, 22), 22.2975649, 114.1748891),
            P(t(6, 27), 22.2978266, 114.1725055), P(t(6, 37), 22.2978266, 114.1725055), // cached fix, repeated
            P(t(6, 50), 22.2973281, 114.1746529), P(t(8, 25), 22.2970077, 114.1746637),
        )
        val walk = listOf(
            P(t(8, 33), 22.2968264, 114.1730028), P(t(8, 36), 22.2982035, 114.1718292), P(t(8, 40), 22.2980469, 114.1712267),
            P(t(8, 43), 22.2979727, 114.1690994), P(t(8, 45), 22.2983016, 114.1681328),
        )
        val work = (47..70).map { P(t(8, it), 22.29870 + (it % 3) * 0.00001, 114.16780) }
        // Steps: none overnight, ~1,500 on the walk.
        val steps = listOf(0L to 5000L, t(8, 26) to 5010L, t(8, 46) to 6500L)
        val d = DayAnalysis.analyze(home + walk + work, LongArray(24), steps)
        assertEquals(2, d.stays.size)
        assertEquals(t(0, 1), d.stays[0].start)
        assertTrue(d.stays[0].end >= t(8, 25))
        assertTrue("distance ${d.distanceM}", d.distanceM < 1_500)
        // Same result without step data.
        assertEquals(2, DayAnalysis.analyze(home + walk + work, LongArray(24)).stays.size)
    }

    @Test fun realErrandIsKept() {
        // Home, a 15-minute walk to a shop 300 m away and back with steps, home again.
        val pts = (0L..20L).map { at(it, 22.300) } + listOf(at(25, 22.3027), at(30, 22.3027), at(35, 22.3027)) + (40L..60L).map { at(it, 22.300) }
        val steps = listOf(0L to 0L, 40 * min to 900L)
        val d = DayAnalysis.analyze(pts, LongArray(24), steps)
        assertTrue(d.realPoints.any { it.lat > 22.302 })
    }

    @Test fun longTripByTrainIsKept() {
        // Home all morning, a few fixes across the harbour hours apart (MTR, few steps), then home again.
        fun t(h: Int, m: Int) = (h * 60L + m) * min
        val home = (0..56).map { P(t(2, 29) + it * 7 * min, 22.2975, 114.1745) }
        val trip = listOf(P(t(11, 51), 22.27828, 114.22669), P(t(12, 45), 22.28808, 114.20890), P(t(13, 3), 22.2817, 114.1588))
        val back = (0..20).map { P(t(13, 13) + it * 3 * min, 22.2975, 114.1745) }
        val steps = listOf(0L to 0L, t(14, 30) to 7000L)
        val d = DayAnalysis.analyze(home + trip + back, LongArray(24), steps)
        assertTrue(d.realPoints.any { it.lng > 114.2 })
        assertTrue("distance ${d.distanceM}", d.distanceM > 5_000)
        assertTrue(d.stays.size >= 2)
    }
}
