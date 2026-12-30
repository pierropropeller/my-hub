package app.mollyhub.screenshots

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/** Reads the text on screen from the accessibility tree (recovered from the 0.25.9 APK). */
object TextGrab {
    private data class Piece(val top: Int, val bottom: Int, val left: Int, val text: String)

    /** Visible text, top to bottom; pieces on the same row are joined. */
    fun lines(root: AccessibilityNodeInfo?): List<String> {
        root ?: return emptyList()
        val pieces = ArrayList<Piece>()
        val seen = HashSet<String>()
        val stack = ArrayDeque<AccessibilityNodeInfo>().apply { add(root) }
        val rect = Rect()
        var visited = 0
        while (stack.isNotEmpty() && visited < 5000) {
            val n = stack.removeLast()
            visited++
            if (n.isVisibleToUser && !n.isPassword) {
                var s = n.text?.toString()?.trim().orEmpty()
                if (s.isEmpty() && n.childCount == 0) s = n.contentDescription?.toString()?.trim().orEmpty()
                if (s.isNotEmpty()) {
                    n.getBoundsInScreen(rect)
                    if (rect.height() > 0 && seen.add("$s@${rect.left},${rect.top}")) {
                        pieces.add(Piece(rect.top, rect.bottom, rect.left, s.replace('\n', ' ')))
                    }
                }
            }
            for (i in n.childCount - 1 downTo 0) n.getChild(i)?.let { stack.add(it) }
        }
        val rows = ArrayList<MutableList<Piece>>()
        for (p in pieces.sortedWith(compareBy<Piece> { it.top }.thenBy { it.left })) {
            val row = rows.lastOrNull()
            val first = row?.first()
            if (first != null && abs((first.top + first.bottom) / 2 - (p.top + p.bottom) / 2) <=
                minOf(first.bottom - first.top, p.bottom - p.top) / 2
            ) row.add(p) else rows.add(mutableListOf(p))
        }
        return rows.map { r -> r.sortedBy { it.left }.joinToString("  ") { it.text } }.filter { it.isNotBlank() }
    }

    /** Joins the screens of one scroll: fixed headers kept once, footers dropped, overlaps removed. */
    fun merge(screens: List<List<String>>): List<String> {
        val all = screens.filter { it.isNotEmpty() }
        if (all.size <= 1) return all.firstOrNull().orEmpty()
        val shortest = all.minOf { it.size }
        var head = 0
        while (head < minOf(shortest - 1, 4) && all.all { it[head] == all[0][head] }) head++
        val rest = all.map { it.drop(head) }
        val restShortest = rest.minOf { it.size }
        var tail = 0
        while (tail < restShortest - 1 && rest.all { it[it.size - 1 - tail] == rest[0][rest[0].size - 1 - tail] }) tail++
        tail = minOf(tail, 4)
        val mids = all.map { it.subList(head, it.size - tail) }
        val out = ArrayList(all[0].subList(0, head))
        out.addAll(mids[0])
        var last = mids[0]
        for (next in mids.drop(1)) {
            if (next == last) continue
            var skip = 0
            for (start in 0..minOf(next.size - 1, 6)) {
                var n = minOf(out.size, next.size - start)
                while (n > 0 && out.subList(out.size - n, out.size) != next.subList(start, start + n)) n--
                if ((n >= 2 || (n == 1 && next[start].length >= 8)) && n + start > skip) skip = n + start
            }
            out.addAll(next.drop(skip))
            last = next
        }
        return out
    }

    /** One swipe up, about a third of the screen. */
    suspend fun swipe(svc: AccessibilityService) = withContext(Dispatchers.Main) {
        val m = svc.resources.displayMetrics
        val x = m.widthPixels * 0.5f
        val path = Path().apply { moveTo(x, m.heightPixels * 0.68f); lineTo(x, m.heightPixels * 0.32f) }
        val gesture = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0L, 650L)).build()
        suspendCancellableCoroutine { c ->
            val cb = object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) { if (c.isActive) c.resume(Unit) }
                override fun onCancelled(g: GestureDescription?) { if (c.isActive) c.resume(Unit) }
            }
            if (!svc.dispatchGesture(gesture, cb, null) && c.isActive) c.resume(Unit)
        }
    }
}
