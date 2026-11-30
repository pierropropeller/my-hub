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
}
