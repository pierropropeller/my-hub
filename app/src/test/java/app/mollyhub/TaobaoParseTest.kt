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

    @Test fun shareRedirect() {
        val html = """<script>var url = 'https://m.intl.taobao.com/detail/detail.html?id=1091008356612&price=20.9&sourceType=item';</script>"""
        val u = TaobaoParse.redirectInPage(html)!!
        assertEquals("1091008356612", TaobaoParse.itemId(u))
        assertEquals("20.9", TaobaoParse.priceFromLink(u))
        val intent = "intent://m.taobao.com/tbopen/index.html?h5Url=https%3A%2F%2Fm.intl.taobao.com%2Fdetail%2Fdetail.html%3Fid%3D1091008356612%26price%3D20.9#Intent;scheme=tbopen;end"
        assertEquals("1091008356612", TaobaoParse.itemId(intent))
        assertEquals("20.9", TaobaoParse.priceFromLink(intent))
        assertNull(TaobaoParse.itemId("https://x.com/?suid=1234567890"))
    }

    @Test fun sign() {
        assertEquals("dfd1a9d6ad5b0b0c5d4a1c4ca1e0c6d5".length, TaobaoParse.sign("tk", "1", "12574478", "{}").length)
        assertEquals(TaobaoParse.sign("a", "1", "k", "{}"), TaobaoParse.sign("a", "1", "k", "{}"))
    }

    @Test fun verify() {
        val body = """{"api":"mtop.taobao.detail.data.get","data":{"url":"https://h5api.m.taobao.com:443/h5/mtop.taobao.detail.data.get/1.0/_____tmd_____/punish?x5secdata=abc"},"ret":["FAIL_SYS_USER_VALIDATE::哎哟喂,被挤爆啦,请稍后重试"]}"""
        assertTrue(TaobaoParse.needsVerify(body))
        assertEquals("https://h5api.m.taobao.com:443/h5/mtop.taobao.detail.data.get/1.0/_____tmd_____/punish?x5secdata=abc", TaobaoParse.verifyUrl(body))
        assertFalse(TaobaoParse.needsVerify("""{"ret":["SUCCESS::调用成功"],"data":{"item":{"title":"x"}}}"""))
        assertEquals("https://x.taobao.com/_____tmd_____/punish?a=1", TaobaoParse.verifyUrl("""<script>var u="https:\/\/x.taobao.com\/_____tmd_____\/punish?a=1";</script>"""))
    }

    @Test fun genericDetail() {
        val body = """{"ret":["SUCCESS::调用成功"],"data":{"componentsVO":{"titleVO":{"title":"新版商品標題好長"},"priceVO":{"price":{"priceText":"19.90"}},"headImageVO":{"images":["//img.alicdn.com/x.jpg"]},"storeCardVO":{"shopName":"新店"}},"item":{"itemId":"123456789"}}}"""
        val it = TaobaoParse.item(body)!!
        assertEquals("新版商品標題好長", it.title)
        assertEquals("19.90", it.priceText)
        assertEquals("新店", it.shopName)
        assertEquals(listOf("https://img.alicdn.com/x.jpg"), it.images)
        assertTrue(TaobaoParse.isVerifyPage("https://h5api.m.taobao.com/_____tmd_____/punish?x=1"))
        assertFalse(TaobaoParse.isVerifyPage("https://main.m.taobao.com/detail/index.html?id=1"))
    }
}
