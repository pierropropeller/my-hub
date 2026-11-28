package app.mollyhub

import app.mollyhub.web.WebTrim
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebTrimTest {
    @Test fun noiseUrls() {
        assertTrue(WebTrim.isNoiseUrl("https://www.google-analytics.com/g/collect?v=2"))
        assertTrue(WebTrim.isNoiseUrl("https://o123.ingest.sentry.io/api/1/envelope/"))
        assertFalse(WebTrim.isNoiseUrl("https://api.pinme.com/v1/menu/items?shop=1"))
    }

    @Test fun findsUrlInSharedText() {
        assertEquals("https://buzz.fnbees.com/q/abc123", WebTrim.findUrl("看看這個 https://buzz.fnbees.com/q/abc123 。"))
        assertNull(WebTrim.findUrl("no link here"))
    }

    @Test fun jsonPayloadHandlesPrefixes() {
        assertEquals("{\"a\":1}", WebTrim.jsonPayload(")]}'\n{\"a\":1}"))
        assertNull(WebTrim.jsonPayload("<html></html>"))
        assertNull(WebTrim.jsonPayload("{broken"))
    }

    @Test fun shrinkDropsNoise() {
        val body = """{"items":[{"name":"叉燒飯","price":48,"img":"https://cdn.x.com/a/b.jpg?w=200","desc":"","tags":[],"note":null,
            "thumb":"data:image/png;base64,AAAA","blob":"${"A".repeat(400)}"}],"empty":{}}"""
        val o = JSONObject(WebTrim.shrinkJson(body, trim = true)!!)
        val item = o.getJSONArray("items").getJSONObject(0)
        assertEquals("叉燒飯", item.getString("name"))
        assertEquals(48, item.getInt("price"))
        assertEquals(setOf("name", "price"), item.keys().asSequence().toSet())
        assertFalse(o.has("empty"))
        val kept = JSONObject(WebTrim.shrinkJson(body, trim = true, keepImages = true)!!)
        assertTrue(kept.getJSONArray("items").getJSONObject(0).has("img"))
    }

    @Test fun htmlAndTextTidy() {
        assertEquals("A\nB", WebTrim.tidyText(WebTrim.htmlToText("<div>A</div><script>x()</script><p>B</p>")))
        assertEquals("a\nb", WebTrim.tidyText("a\n\n  a \nb\n"))
    }
}
