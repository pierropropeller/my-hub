package app.mollyhub

import app.mollyhub.claude.ClaudeTitles
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId

class ClaudeTitlesTest {
    private val hk = ZoneId.of("Asia/Hong_Kong")

    @Test fun format() {
        // 2026-12-08 17:30 UTC is already Dec 9 in Hong Kong.
        assertEquals("2026 Dec 9", ClaudeTitles.datePrefix("2026-12-08T17:30:04.302247Z", hk))
        assertEquals("2026 Dec 8", ClaudeTitles.datePrefix("2026-12-08T11:19:04.302247+00:00", hk))
        assertEquals("2026 Dec 8 (1)日本國際工時收入", ClaudeTitles.build("2026 Dec 8", 1, "日本國際工時收入"))
        assertEquals("2026 Dec 8 日本", ClaudeTitles.build("2026 Dec 8", null, "日本"))
        assertEquals("(3)日本", ClaudeTitles.build(null, 3, "日本"))
        assertEquals("2026 Dec 8 (12)", ClaudeTitles.prefix("2026 Dec 8", 12))
    }

    @Test fun strip() {
        assertEquals("日本國際工時收入", ClaudeTitles.stripPrefix("2026 Dec 8 (1)日本國際工時收入"))
        assertEquals("日本", ClaudeTitles.stripPrefix("2026 Dec 8 日本"))
        assertEquals("對職涯選擇的恐懼", ClaudeTitles.stripPrefix("對職涯選擇的恐懼"))
        assertEquals("2026 預算", ClaudeTitles.stripPrefix("2026 預算"))
    }

    @Test fun humans() {
        val c = JSONObject("""{"chat_messages":[
            {"index":0,"sender":"human","text":"","content":[{"type":"text","text":"你好"}]},
            {"index":1,"sender":"assistant","text":"hi"},
            {"index":2,"sender":"human","text":"再問"}]}""")
        assertEquals(listOf("你好", "再問"), ClaudeTitles.humanMessages(c))
    }
}
