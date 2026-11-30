package app.mollyhub.screenshots

import android.graphics.Bitmap
import android.view.accessibility.AccessibilityNodeInfo

/** Cheap "is this the same picture?" check for burst shots: a 12×24 grey thumbnail per frame. */
object FrameCompare {
    const val W = 12
    const val H = 24

    fun signature(b: Bitmap): IntArray {
        val small = Bitmap.createScaledBitmap(b, W, H, true)
        val px = IntArray(W * H)
        small.getPixels(px, 0, W, 0, 0, W, H)
        if (small !== b) small.recycle()
        return IntArray(px.size) { i -> val c = px[i]; ((c shr 16 and 255) * 30 + (c shr 8 and 255) * 59 + (c and 255) * 11) / 100 }
    }

    /** Mean absolute grey difference, 0–255. */
    fun diff(a: IntArray, b: IntArray): Int = if (a.size != b.size) 255 else a.indices.sumOf { kotlin.math.abs(a[it] - b[it]) } / a.size

    /** Almost one colour: a blank or splash frame. */
    fun isFlat(s: IntArray): Boolean {
        val mean = s.average()
        return s.sumOf { kotlin.math.abs(it - mean) } / s.size < 6
    }

    fun sameAs(a: IntArray, b: IntArray) = diff(a, b) < 4

    /** Visible text and descriptions on screen, top to bottom, de-duplicated. */
    fun screenText(root: AccessibilityNodeInfo?, maxChars: Int = 12_000): String? {
        root ?: return null
        val out = LinkedHashSet<String>()
        var total = 0
        val stack = ArrayDeque<AccessibilityNodeInfo>().apply { add(root) }
        var visited = 0
        while (stack.isNotEmpty() && visited < 3000 && total < maxChars) {
            val n = stack.removeLast(); visited++
            if (n.isVisibleToUser) {
                listOfNotNull(n.text?.toString(), n.contentDescription?.toString()).map { it.trim() }.filter { it.length > 1 }.forEach {
                    if (out.add(it)) total += it.length + 1
                }
            }
            for (i in n.childCount - 1 downTo 0) n.getChild(i)?.let { stack.add(it) }
        }
        return out.joinToString("\n").take(maxChars).ifBlank { null }
    }
}
