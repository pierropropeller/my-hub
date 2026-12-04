package app.mollyhub.screenshots

import kotlin.math.abs

/**
 * Joins scrolled screenshots into one long picture. Each frame is reduced to per-row signatures
 * ([BANDS] grey averages per row); between two frames we find the fixed header and footer (rows
 * that didn't change) and the scroll distance in between (the shift where the rows line up).
 */
object Stitch {
    const val BANDS = 16
    /** Average grey difference per band below which two rows count as the same. */
    private const val ROW_TOL = 5
    /** Largest output piece, in pixels. */
    const val MAX_PIECE = 4096

    /** Row signatures of an ARGB pixel array: [h] rows × [BANDS] values. The right 4% (scrollbar) is ignored. */
    fun rowSigs(px: IntArray, w: Int, h: Int): IntArray {
        val usable = (w * 0.96).toInt().coerceAtLeast(BANDS)
        val bandW = usable / BANDS
        val out = IntArray(h * BANDS)
        for (y in 0 until h) {
            val row = y * w
            for (b in 0 until BANDS) {
                var sum = 0; var n = 0
                var x = b * bandW
                val end = x + bandW
                while (x < end) {
                    val c = px[row + x]
                    sum += ((c shr 16 and 255) * 30 + (c shr 8 and 255) * 59 + (c and 255) * 11) / 100
                    n++; x += 3
                }
                out[y * BANDS + b] = if (n == 0) 0 else sum / n
            }
        }
        return out
    }

    fun rowDiff(a: IntArray, ra: Int, b: IntArray, rb: Int): Int {
        var d = 0
        val oa = ra * BANDS; val ob = rb * BANDS
        for (i in 0 until BANDS) d += abs(a[oa + i] - b[ob + i])
        return d / BANDS
    }

    /** How [b] continues [a]: rows [header] and [footer] are fixed; content moved up by [shift]. */
    data class Match(val header: Int, val footer: Int, val shift: Int)

    /** Null if the frames don't line up (not a scroll of the same page) or nothing moved. */
    fun match(a: IntArray, b: IntArray, h: Int): Match? {
        val cap = h / 4
        var header = 0
        while (header < cap && rowDiff(a, header, b, header) <= ROW_TOL) header++
        var footer = 0
        while (footer < cap && rowDiff(a, h - 1 - footer, b, h - 1 - footer) <= ROW_TOL) footer++
        val top = header; val bottom = h - footer
        val mid = bottom - top
        if (mid < 60) return null
        val minOverlap = maxOf(40, mid / 10)
        var best = -1; var bestErr = Int.MAX_VALUE
        // Rows of b at r show what a had at r + shift.
        for (shift in 1..(mid - minOverlap)) {
            val rows = mid - shift
            val step = if (rows > 600) 3 else 1
            var err = 0L; var n = 0
            var r = top
            while (r < bottom - shift) {
                err += rowDiff(b, r, a, r + shift); n++
                if (n % 64 == 0 && err / n > bestErr) break
                r += step
            }
            val e = (err / maxOf(n, 1)).toInt()
            if (e < bestErr) { bestErr = e; best = shift }
        }
        if (best <= 0 || bestErr > 3) return null
        // A page that's mostly one colour lines up anywhere; require some detail in the overlap.
        if (detail(b, top, bottom - best) < 2) return null
        return Match(header, footer, best)
    }

    private fun detail(s: IntArray, from: Int, to: Int): Int {
        if (to - from < 2) return 0
        var d = 0L; var n = 0
        for (r in from until to - 1) { d += rowDiff(s, r, s, r + 1); n++ }
        return (d * 10 / maxOf(n, 1)).toInt()
    }

    /** A strip of rows [from, to) of frame [frame]. */
    data class Strip(val frame: Int, val from: Int, val to: Int) { val height get() = to - from }

    /**
     * Strips to copy, as groups: one group per stitched picture (a new group starts where two
     * frames don't line up). [matches] has one entry per pair (frame i to i+1).
     */
    fun plan(h: Int, matches: List<Match?>): List<List<Strip>> {
        val groups = mutableListOf<MutableList<Strip>>()
        var cur = mutableListOf<Strip>()
        var openEnd: Int // where the current frame's content ends (before its footer)
        val first = matches.firstOrNull()
        openEnd = h - (first?.footer ?: 0)
        cur += Strip(0, 0, openEnd)
        for (i in matches.indices) {
            val m = matches[i]
            val next = i + 1
            if (m == null) {
                cur += Strip(i, openEnd, h) // close with this frame's own bottom
                groups += cur; cur = mutableListOf()
                val nm = matches.getOrNull(next)
                openEnd = h - (nm?.footer ?: 0)
                cur += Strip(next, 0, openEnd)
            } else {
                val end = h - m.footer
                val from = maxOf(m.header, end - m.shift)
                if (end > from) cur += Strip(next, from, end)
                openEnd = end
            }
        }
        val lastFrame = matches.size
        cur += Strip(lastFrame, openEnd, h)
        groups += cur
        return groups.map { g -> g.filter { it.height > 0 } }
    }

    /** Splits a group's strips into output pieces of at most [max] rows. */
    fun pieces(group: List<Strip>, max: Int = MAX_PIECE): List<List<Strip>> {
        val out = mutableListOf<MutableList<Strip>>()
        var cur = mutableListOf<Strip>(); var used = 0
        for (s in group) {
            var from = s.from
            while (from < s.to) {
                if (used == max) { out += cur; cur = mutableListOf(); used = 0 }
                val take = minOf(s.to - from, max - used)
                cur += Strip(s.frame, from, from + take)
                used += take; from += take
            }
        }
        if (cur.isNotEmpty()) out += cur
        return out
    }
}
