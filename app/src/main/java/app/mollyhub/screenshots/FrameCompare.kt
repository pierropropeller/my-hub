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

    private val SPLASH_WORDS = listOf("splash", "launch", "welcome", "advert", "startup", "kaiping", "openscreen", "coldstart")
    private val AD_PREFIX = Regex("^Ads?([A-Z_]|$)|Ads?Activity")

    /** An activity/window class that is a splash or launch-ad screen, e.g. SplashActivity, AdActivity. */
    fun isSplashClass(className: String?): Boolean {
        val simple = className?.substringAfterLast('.')?.takeIf { it.isNotBlank() } ?: return false
        val lower = simple.lowercase()
        return SPLASH_WORDS.any { it in lower } || AD_PREFIX.containsMatchIn(simple)
    }

    private val COUNTDOWN = Regex("\\d+\\s*(s|秒)?|[\\s>›》|｜·:：]")

    /** Lower-cased, without countdown numbers ("5s", "3秒"), spaces or arrows: "跳过 5s >" → "跳过". */
    fun normalizeLabel(text: String): String = COUNTDOWN.replace(text.lowercase(), "")

    /** A launch-ad button: its whole label is one of [words], give or take a countdown, e.g. "跳過 3" for 跳過. */
    fun isSkipLabel(text: String, words: List<String>): Boolean {
        if (text.length > 20) return false
        val n = normalizeLabel(text)
        return n.isNotEmpty() && words.any { normalizeLabel(it) == n }
    }

    /** True while a launch ad is up: a visible skip button anywhere in the window. */
    fun hasSkipButton(root: AccessibilityNodeInfo?, words: List<String>): Boolean {
        if (root == null || words.isEmpty()) return false
        val stack = ArrayDeque<AccessibilityNodeInfo>().apply { add(root) }
        var visited = 0
        while (stack.isNotEmpty() && visited < 1500) {
            val n = stack.removeLast(); visited++
            if (n.isVisibleToUser && listOfNotNull(n.text?.toString(), n.contentDescription?.toString()).any { isSkipLabel(it, words) }) return true
            for (i in n.childCount - 1 downTo 0) n.getChild(i)?.let { stack.add(it) }
        }
        return false
    }

    /** Enough to call a screen "content" rather than a logo or splash. */
    const val READY_TEXTS = 5

    fun isContent(textNodes: Int, hasScrollable: Boolean) = hasScrollable && textNodes >= READY_TEXTS

    /** The app's own window shows a scrollable list with several pieces of text (a feed, not a logo). */
    fun contentReady(root: AccessibilityNodeInfo?, pkg: String): Boolean {
        if (root == null || root.packageName?.toString() != pkg) return false
        var texts = 0
        var scrollable = false
        val stack = ArrayDeque<AccessibilityNodeInfo>().apply { add(root) }
        var visited = 0
        while (stack.isNotEmpty() && visited < 1500) {
            val n = stack.removeLast(); visited++
            if (!n.isVisibleToUser) continue
            if (n.isScrollable) scrollable = true
            if ((n.text?.trim()?.length ?: 0) > 1 || (n.contentDescription?.trim()?.length ?: 0) > 1) texts++
            if (isContent(texts, scrollable)) return true
            for (i in n.childCount - 1 downTo 0) n.getChild(i)?.let { stack.add(it) }
        }
        return false
    }
}
