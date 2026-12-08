package app.mollyhub

import app.mollyhub.bili.BiliParse
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BiliParseTest {
    @Test fun ids() {
        // Pair seen live on 2026-12-08 (view API answered both).
        assertEquals("BV1iDGK61E54", BiliParse.av2bv(117015327017657L))
        assertEquals(117015327017657L, BiliParse.bv2av("BV1iDGK61E54"))
        assertEquals("BV17x411w7KC", BiliParse.av2bv(170001L))
        assertEquals(170001L, BiliParse.bv2av("BV17x411w7KC"))
    }

    @Test fun links() {
        val long = "https://m.bilibili.com/video/BV1iDGK61E54?-Arouter=story&buvid=XUC89&p=1&share_source=COPY&unique_k=XCBTYmb"
        assertEquals(BiliParse.VideoRef("BV1iDGK61E54", 1), BiliParse.parse(long))
        assertEquals("BV1iDGK61E54", BiliParse.parse("【夜班接到急诊科电话】 https://www.bilibili.com/video/BV1iDGK61E54/?p=3")?.bvid)
        assertEquals(3, BiliParse.parse("https://www.bilibili.com/video/BV1iDGK61E54/?p=3")?.page)
        assertEquals("BV17x411w7KC", BiliParse.parse("https://www.bilibili.com/video/av170001")?.bvid)
        assertEquals("BV1iDGK61E54", BiliParse.parse("BV1iDGK61E54")?.bvid)
        assertNull(BiliParse.parse("https://bili2233.cn/XCBTYmb"))
        assertTrue(BiliParse.isShortLink("https://bili2233.cn/XCBTYmb"))
        assertTrue(BiliParse.isShortLink("https://b23.tv/abc"))
        assertFalse(BiliParse.isShortLink("https://www.bilibili.com/video/BV1iDGK61E54"))
        assertEquals("https://b23.tv/XCBTYmb", BiliParse.firstUrl("【标题】 https://b23.tv/XCBTYmb 复制"))
        assertEquals("番劇／電影", BiliParse.unsupportedKind("https://www.bilibili.com/bangumi/play/ep12345"))
        assertNull(BiliParse.unsupportedKind("https://www.bilibili.com/video/BV1iDGK61E54"))
    }

    @Test fun wbi() {
        // Reference values from the public bilibili-API-collect WBI example.
        val mixin = BiliParse.mixinKey("7cd084941338484aae1ad9425b84077c", "4932caff0ff746eab6f01bf08b70ac45")
        assertEquals("ea1db124af3c7062474693fa704f4ff8", mixin)
        val q = BiliParse.signWbi(mapOf("foo" to "114", "bar" to "514", "zab" to "1919810"), mixin, 1702204169)
        assertEquals("bar=514&foo=114&wts=1702204169&zab=1919810&w_rid=8f6f2b5b3d485fe1886cec6a0be8c5d4", q)
        assertEquals("7cd084941338484aae1ad9425b84077c", BiliParse.wbiKey("https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png"))
    }

    @Test fun subtitles() {
        val lines = BiliParse.subtitleLines("""{"body":[{"from":0.5,"to":2,"content":"大家好"},{"from":65,"to":67,"content":" 第二句 "},{"from":70,"to":71,"content":""}]}""")
        assertEquals(2, lines.size)
        assertEquals("[00:00] 大家好\n[01:05] 第二句", BiliParse.linesText(lines))
        val data = JSONObject("""{"subtitle":{"subtitles":[{"lan":"ai-zh","lan_doc":"中文（自动生成）","subtitle_url":"//aisubtitle.hdslb.com/x.json","type":1},{"lan":"en-US","lan_doc":"English","subtitle_url":"https://s/en.json"}]}}""")
        val tracks = BiliParse.tracks(data)
        assertEquals("https://aisubtitle.hdslb.com/x.json", tracks[0].url)
        assertTrue(tracks[0].ai)
        assertEquals("en-US", BiliParse.pickTrack(tracks, null)?.lan)  // a human track beats AI
        assertEquals("ai-zh", BiliParse.pickTrack(tracks, "ai-zh")?.lan)
        assertEquals("1:01:01", BiliParse.clock(3661.0))
    }

    @Test fun danmaku() {
        val xml = """<?xml version="1.0"?><i><d p="12.5,1,25,16777215,1700000000,0,abc,1">哈哈哈哈哈</d>""" +
            """<d p="3.0,1,25,16777215,1700000001,0,abd,2">前排</d><d p="13,1,25,16777215,1700000002,0,abe,3">哈哈哈</d>""" +
            """<d p="14,5,25,16777215,1700000003,0,abf,4">&lt;3 好看</d></i>"""
        val list = BiliParse.danmaku(xml)
        assertEquals(4, list.size)
        assertEquals("前排", list[0].text)
        assertEquals("<3 好看", list[3].text)
        val sum = BiliParse.danmakuSummary(list, 60.0, 100)
        assertEquals(4, sum.getInt("total"))
        assertEquals(2, sum.getJSONArray("most_repeated").getJSONObject(0).getInt("count"))
        assertEquals("[00:14] <3 好看 (頂部)", sum.getJSONArray("lines").getString(3))
        assertEquals(1, BiliParse.danmakuSummary(list, 60.0, 100, from = 13.5).getInt("total"))
    }

    @Test fun transcript() {
        val l = BiliParse.transcriptLines("""{"text":"x","segments":[{"start":1.0,"end":2.0,"text":" 你好"}]}""", 480.0)
        assertEquals(481.0, l[0].from, 0.001)
        assertEquals("你好", l[0].text)
        assertEquals("全文", BiliParse.transcriptLines("""{"text":"全文"}""", 0.0)[0].text)
    }
}
