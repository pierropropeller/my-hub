package app.mollyhub.location

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Pure functions that turn a day of location fixes and step readings into places, moves and a track. */
object DayAnalysis {
    const val STAY_RADIUS_M = 120.0
    const val STAY_MIN_MS = 10 * 60_000L
    const val MAX_ACCURACY_M = 150f
    /** Faster than this (≈300 km/h) between two fixes far apart counts as a teleport. */
    const val TELEPORT_MPS = 83.0
    const val TELEPORT_MIN_M = 2_000.0
    /** Average speed above this (≈8 km/h) makes a move "vehicle" rather than "walk". */
    const val WALK_MAX_MPS = 2.2

    data class P(val at: Long, val lat: Double, val lng: Double, val accuracy: Float = 10f, val mock: Boolean = false)

    data class Stay(val start: Long, val end: Long, val lat: Double, val lng: Double, val points: Int)
    data class Move(val start: Long, val end: Long, val distanceM: Double, val mode: String, val steps: Long)
    /** A stretch of fake (or teleporting) locations. [fromRealM] = how far the fake spot is from the last real fix. */
    data class MockSpan(val start: Long, val end: Long, val lat: Double, val lng: Double, val fromRealM: Double?, val suspicious: Boolean)
    /** A piece of the drawn track. Dashed = a car/train or no-signal stretch where the line between fixes is a guess. */
    data class Segment(val points: List<P>, val dashed: Boolean)

    data class Day(
        val stays: List<Stay>,
        val moves: List<Move>,
        val mocks: List<MockSpan>,
        val segments: List<Segment>,
        val mockSegments: List<List<P>>,
        val distanceM: Double,
        val stepsByHour: LongArray,
        val totalSteps: Long,
        val realPoints: List<P>,
    )

    fun distance(aLat: Double, aLng: Double, bLat: Double, bLng: Double): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(bLat - aLat)
        val dLng = Math.toRadians(bLng - aLng)
        val h = sin(dLat / 2).pow(2) + cos(Math.toRadians(aLat)) * cos(Math.toRadians(bLat)) * sin(dLng / 2).pow(2)
        return 2 * r * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }
    fun distance(a: P, b: P) = distance(a.lat, a.lng, b.lat, b.lng)

    /**
     * Step counter readings → steps per hour of the day. The counter is cumulative since boot,
     * so a reading lower than the one before means the phone restarted: count from zero again.
     */
    fun stepsByHour(samples: List<Pair<Long, Long>>, dayStart: Long, hourOf: (Long) -> Int): LongArray {
        val out = LongArray(24)
        val sorted = samples.sortedBy { it.first }
        for (i in 1 until sorted.size) {
            val (at, total) = sorted[i]
            val prev = sorted[i - 1].second
            val delta = if (total >= prev) total - prev else total
            if (at < dayStart || delta <= 0) continue
            val h = hourOf(at)
            if (h in 0..23) out[h] += delta
        }
        return out
    }

    /**
     * Marks fixes that are fake: flagged by Android, or a "teleport" run — a jump far away faster
     * than 300 km/h that later jumps back near where it started (rooted fake-GPS tools hide the flag).
     */
    fun markSuspicious(points: List<P>): BooleanArray {
        val sus = BooleanArray(points.size)
        val real = points.indices.filter { !points[it].mock && points[it].accuracy <= MAX_ACCURACY_M }
        fun jump(i: Int, j: Int): Boolean {
            val a = points[i]; val b = points[j]
            val d = distance(a, b)
            val dt = ((b.at - a.at) / 1000.0).coerceAtLeast(1.0)
            return d > TELEPORT_MIN_M && d / dt > TELEPORT_MPS
        }
        var k = 1
        while (k < real.size) {
            if (jump(real[k - 1], real[k])) {
                val origin = points[real[k - 1]]
                // Look for the jump back near the origin within the next fixes.
                var back = -1
                for (m in k + 1 until real.size) {
                    if (jump(real[m - 1], real[m]) && distance(points[real[m]], origin) < 1_000.0) { back = m; break }
                }
                if (back > 0) {
                    for (m in k until back) sus[real[m]] = true
                    k = back + 1
                    continue
                }
            }
            k++
        }
        return sus
    }

    fun analyze(
        all: List<P>,
        steps: LongArray,
        stepSamples: List<Pair<Long, Long>> = emptyList(),
        intervalMs: Long = 60_000L,
    ): Day {
        val sorted = all.sortedBy { it.at }
        val sus = markSuspicious(sorted)
        val real = sorted.filterIndexed { i, p -> !p.mock && !sus[i] && p.accuracy <= MAX_ACCURACY_M }
        val fake = sorted.filterIndexed { i, p -> p.mock || sus[i] }

        // Stays: runs of fixes within STAY_RADIUS_M of their running centre for at least STAY_MIN_MS.
        val stays = mutableListOf<Stay>()
        val stayIdx = mutableListOf<IntRange>()
        var i = 0
        while (i < real.size) {
            var lat = real[i].lat; var lng = real[i].lng; var n = 1
            var j = i + 1
            while (j < real.size && distance(lat, lng, real[j].lat, real[j].lng) <= STAY_RADIUS_M) {
                n++
                lat += (real[j].lat - lat) / n
                lng += (real[j].lng - lng) / n
                j++
            }
            val end = real[j - 1].at
            if (end - real[i].at >= STAY_MIN_MS) {
                stays += Stay(real[i].at, end, lat, lng, n)
                stayIdx += i until j
                i = j
            } else i++
        }

        fun stepsBetween(from: Long, to: Long): Long {
            if (stepSamples.size < 2) return 0
            var s = 0L
            val sorted2 = stepSamples.sortedBy { it.first }
            for (x in 1 until sorted2.size) {
                val (at, total) = sorted2[x]
                if (at <= from || at > to) continue
                val prev = sorted2[x - 1].second
                s += if (total >= prev) total - prev else total
            }
            return s
        }

        // Moves: whatever lies between two stays (or before the first / after the last one).
        val moves = mutableListOf<Move>()
        val bounds = buildList {
            var prevEnd = -1
            stayIdx.forEach { r -> add((prevEnd + 1) to r.first); prevEnd = r.last }
            add((prevEnd + 1) to real.size)
        }
        for ((a, b) in bounds) {
            // Include the stay fixes on both sides so the move starts where you left and ends where you arrived.
            val from = (a - 1).coerceAtLeast(0)
            val to = b.coerceAtMost(real.size - 1)
            if (to <= from) continue
            val seg = real.subList(from, to + 1)
            val d = seg.zipWithNext { p, q -> distance(p, q) }.sum()
            val dur = seg.last().at - seg.first().at
            if (d < 200.0 || dur <= 0) continue
            val speed = d / (dur / 1000.0)
            moves += Move(seg.first().at, seg.last().at, d, if (speed <= WALK_MAX_MPS) "walk" else "vehicle", stepsBetween(seg.first().at, seg.last().at))
        }

        // Track pieces: solid while fixes come in steadily at walking speed, dashed across gaps or fast legs.
        val segments = mutableListOf<Segment>()
        var cur = mutableListOf<P>()
        var curDashed = false
        val gapMs = maxOf(3 * intervalMs, 5 * 60_000L)
        for (k in real.indices) {
            val p = real[k]
            if (cur.isEmpty()) { cur += p; continue }
            val q = cur.last()
            val d = distance(q, p)
            val dt = (p.at - q.at).coerceAtLeast(1)
            val dashed = (dt > gapMs && d > 200) || d / (dt / 1000.0) > 6.0
            if (cur.size == 1) curDashed = dashed
            if (dashed != curDashed) {
                segments += Segment(cur.toList(), curDashed)
                cur = mutableListOf(q, p)
                curDashed = dashed
            } else cur += p
        }
        if (cur.size >= 2) segments += Segment(cur, curDashed)

        // Fake stretches: consecutive fake fixes less than 30 min apart.
        val mocks = mutableListOf<MockSpan>()
        val mockSegments = mutableListOf<List<P>>()
        var run = mutableListOf<P>()
        fun flush() {
            if (run.isEmpty()) return
            val first = run.first()
            val lastReal = real.lastOrNull { it.at <= first.at } ?: real.firstOrNull { it.at >= run.last().at }
            mocks += MockSpan(first.at, run.last().at, first.lat, first.lng,
                lastReal?.let { distance(it, first) }, suspicious = run.none { it.mock })
            mockSegments += run.toList()
            run = mutableListOf()
        }
        fake.forEach { p -> if (run.isNotEmpty() && p.at - run.last().at > 30 * 60_000L) flush(); run += p }
        flush()

        val dist = real.zipWithNext { p, q -> distance(p, q) }.filterIndexed { k, d ->
            // Ignore jitter while sitting still.
            d > 15 || real[k + 1].accuracy < 15
        }.sum()

        return Day(stays, moves, mocks, segments, mockSegments, dist, steps, steps.sum(), real)
    }

    /** Thins a track to at most [max] points, keeping first and last. */
    fun thin(points: List<P>, max: Int): List<P> {
        if (points.size <= max || max < 2) return points
        val step = (points.size - 1).toDouble() / (max - 1)
        return (0 until max).map { points[(it * step).toInt().coerceAtMost(points.size - 1)] }
    }
}
