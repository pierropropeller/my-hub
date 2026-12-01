package app.mollyhub

import app.mollyhub.screenshots.FrameCompare
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameCompareTest {
    private val n = FrameCompare.W * FrameCompare.H

    @Test fun blankFrameIsFlat() {
        assertTrue(FrameCompare.isFlat(IntArray(n) { 250 }))
        assertFalse(FrameCompare.isFlat(IntArray(n) { if (it % 2 == 0) 20 else 230 }))
    }

    @Test fun refreshedFeedIsNotTheSame() {
        val feed = IntArray(n) { (it * 37) % 255 }
        val almost = IntArray(n) { feed[it] + if (it == 3) 10 else 0 }
        val refreshed = IntArray(n) { (it * 53 + 90) % 255 }
        assertTrue(FrameCompare.sameAs(feed, almost))
        assertFalse(FrameCompare.sameAs(feed, refreshed))
    }

    @Test fun splashClasses() {
        listOf("com.xingin.xhs.index.v2.SplashActivity", "com.foo.AdActivity", "LaunchActivity", "com.x.WelcomeActivity")
            .forEach { assertTrue(it, FrameCompare.isSplashClass(it)) }
        listOf("com.xingin.xhs.index.v2.IndexActivityV2", "com.twitter.app.main.MainActivity", "android.widget.FrameLayout",
            "com.foo.AddressActivity", "com.foo.ReadActivity", null).forEach { assertFalse(it, FrameCompare.isSplashClass(it)) }
    }

    private val words = app.mollyhub.data.ScreenshotConfig.DEFAULT_SPLASH_WORDS

    @Test fun skipLabels() {
        listOf("跳过", "跳過 3", "3 跳过", "跳过 5s", "Skip", "Skip ad", "skip 3", "跳过广告", "5秒 跳过", "跳过 >", "跳過 | 3")
            .forEach { assertTrue(it, FrameCompare.isSkipLabel(it, words)) }
        listOf("跳过这一段的讨论我觉得很有意思", "Skip to content of the page now please", "广告", "关注", "Skipped")
            .forEach { assertFalse(it, FrameCompare.isSkipLabel(it, words)) }
        assertTrue(FrameCompare.isSkipLabel("关闭 3", words + "关闭"))
        assertFalse(FrameCompare.isSkipLabel("跳过", emptyList()))
    }

    @Test fun logoIsNotContent() {
        assertFalse(FrameCompare.isContent(1, false)) // logo splash
        assertFalse(FrameCompare.isContent(12, false)) // text but no list yet
        assertFalse(FrameCompare.isContent(2, true)) // empty list
        assertTrue(FrameCompare.isContent(8, true)) // feed
    }
}
