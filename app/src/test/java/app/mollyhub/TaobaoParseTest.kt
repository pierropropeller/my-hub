package app.mollyhub

import app.mollyhub.taobao.TaobaoParse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaobaoParseTest {
    @Test fun links() {
        assertTrue(TaobaoParse.isTaobaoUrl("https://e.tb.cn/h.jKnjBbOcOkIztVl?tk=S8uK68VG0b8"))
        assertTrue(TaobaoParse.isTaobaoUrl("https://m.intl.taobao.com/detail/detail.html?id=1091008356612"))
        assertTrue(TaobaoParse.isTaobaoUrl("https://detail.tmall.com/item.htm?id=1"))
        assertFalse(TaobaoParse.isTaobaoUrl("https://x.com/a/status/1"))
        assertFalse(TaobaoParse.isTaobaoUrl("https://nottaobao.com.evil.io/"))
        val u = "https://m.intl.taobao.com/detail/detail.html?id=1091008356612&price=20.9&sourceType=item&un=4ae8"
        assertEquals("1091008356612", TaobaoParse.itemId(u))
        assertEquals("20.9", TaobaoParse.priceFromLink(u))
        assertEquals("123456789", TaobaoParse.itemId("https://a.m.taobao.com/i123456789.htm"))
        assertNotNull(TaobaoParse.afterLoadJsFor(u))
        assertNull(TaobaoParse.afterLoadJsFor("https://example.com/?id=1234567"))
    }

    @Test fun nick() {
        assertEquals("tb123", TaobaoParse.decodeNick("tb123"))
        assertEquals("王小明", TaobaoParse.decodeNick("%5Cu738b%5Cu5c0f%5Cu660e"))
        assertNull(TaobaoParse.decodeNick(""))
    }

    @Test fun detail() {
        val stack = """{"price":{"price":{"priceText":"20.90"},"extraPrices":[{"priceText":"39.00"}]},"item":{"sellCount":"200+"}}"""
        val body = """mtopjsonp3({"api":"mtop.taobao.detail.data.get","ret":["SUCCESS::调用成功"],"data":{
            "item":{"itemId":"1091008356612","title":"測試商品","images":["//img.alicdn.com/a.jpg","//img.alicdn.com/b.jpg"]},
            "seller":{"shopName":"小店","sellerNick":"賣家"},
            "skuBase":{"props":[{"name":"顏色","values":[{"name":"紅"},{"name":"藍"}]}]},
            "props":{"groupProps":[{"基本信息":[{"品牌":"無"},{"材質":"棉"}]}]},
            "apiStack":[{"value":${org.json.JSONObject.quote(stack)}}]}})"""
        val it = TaobaoParse.item(body)!!
        assertEquals("測試商品", it.title)
        assertEquals("20.90", it.priceText)
        assertEquals("39.00", it.originalPriceText)
        assertEquals("小店", it.shopName)
        assertEquals("200+", it.sales)
        assertEquals(listOf("https://img.alicdn.com/a.jpg", "https://img.alicdn.com/b.jpg"), it.images)
        assertEquals("顏色" to listOf("紅", "藍"), it.skuProps[0])
        assertEquals("品牌" to "無", it.props[0])
        assertTrue(TaobaoParse.needsLogin("""{"ret":["FAIL_SYS_SESSION_EXPIRED::Session过期"]}"""))
        assertNull(TaobaoParse.item("""{"ret":["FAIL_SYS_SESSION_EXPIRED::Session过期"],"data":{}}"""))
    }
}
