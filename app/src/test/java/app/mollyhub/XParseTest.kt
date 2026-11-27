package app.mollyhub

import app.mollyhub.x.XException
import app.mollyhub.x.XMedia
import app.mollyhub.x.XParse
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class XParseTest {
    @Test fun findsTweetLinks() {
        assertEquals(XParse.TweetRef("1585341984679469056", "elonmusk"), XParse.findTweet("https://x.com/elonmusk/status/1585341984679469056?s=46&t=abc"))
        assertEquals(XParse.TweetRef("123456789", "Some_One"), XParse.findTweet("看這個 https://twitter.com/Some_One/status/123456789/photo/1 笑死"))
        assertEquals(XParse.TweetRef("123456789", null), XParse.findTweet("https://x.com/i/web/status/123456789"))
        assertEquals(XParse.TweetRef("123456789", "a"), XParse.findTweet("fxtwitter.com/a/status/123456789"))
        assertEquals(XParse.TweetRef("123456789", "a"), XParse.findTweet("https://mobile.twitter.com/a/statuses/123456789"))
        assertEquals(XParse.TweetRef("1585341984679469056", null), XParse.findTweet("1585341984679469056"))
        assertNull(XParse.findTweet("https://x.com/elonmusk"))
        assertNull(XParse.findTweet("https://example.com/a/status/123456789"))
        assertNull(XParse.findTweet("https://fox.com/a/status/123456789"))
        assertEquals("https://t.co/AbC123", XParse.findShortLink("看 https://t.co/AbC123"))
    }

    @Test fun parsesHandles() {
        assertEquals("jack", XParse.parseHandle("@jack"))
        assertEquals("jack", XParse.parseHandle("https://x.com/jack"))
        assertEquals("jack", XParse.parseHandle("twitter.com/jack/media"))
        assertEquals("jack", XParse.parseHandle("https://x.com/jack/status/20"))
        assertNull(XParse.parseHandle("https://x.com/home"))
        assertNull(XParse.parseHandle("not a handle!"))
    }

    private val fx = """
        {"code":200,"message":"OK","tweet":{
          "url":"https://x.com/molly/status/111","id":"111","text":"hello https://example.com",
          "raw_text":{"text":"hello https://example.com","facets":[]},
          "author":{"id":"42","name":"Molly","screen_name":"molly","avatar_url":"https://pbs.twimg.com/profile_images/1/a_normal.jpg",
            "banner_url":"https://pbs.twimg.com/profile_banners/42/1","description":"bio","followers":10,"following":2,"joined":"Wed Oct 05 18:40:30 +0000 2022",
            "website":{"url":"https://molly.example","display_url":"molly.example"}},
          "replies":1,"retweets":2,"likes":3,"views":400,"bookmarks":null,"created_timestamp":1700000000,"lang":"zh",
          "replying_to":null,"replying_to_status":null,
          "media":{"all":[{"type":"photo","url":"https://pbs.twimg.com/media/X.jpg","width":1200,"height":800},
                          {"type":"video","url":"https://video.twimg.com/v.mp4","thumbnail_url":"https://pbs.twimg.com/t.jpg","width":720,"height":1280}]},
          "quote":{"id":"99","text":"quoted","author":{"screen_name":"other","name":"O"},"created_timestamp":1600000000}
        }}
    """.trimIndent()

    @Test fun parsesFxTweet() {
        val t = XParse.fxTweet(fx)
        assertEquals("111", t.id)
        assertEquals("molly", t.author.handle)
        assertEquals("https://pbs.twimg.com/profile_images/1/a_400x400.jpg", t.author.avatarUrl)
        assertEquals("https://pbs.twimg.com/profile_banners/42/1", t.author.bannerUrl)
        assertEquals("https://molly.example", t.author.website)
        assertEquals(1_700_000_000_000L, t.createdAt)
        assertEquals(400L, t.views)
        assertNull(t.bookmarks)
        assertEquals(2, t.media.size)
        assertEquals("https://pbs.twimg.com/t.jpg", t.media[1].thumbnailUrl)
        assertEquals("other", t.quote!!.author.handle)
        assertEquals("https://x.com/molly/status/111", t.url)

        val j = XParse.tweetJson(t) { "T$it" }
        assertEquals("T1700000000000", j.getString("created_at"))
        assertEquals(3, j.getJSONObject("stats").getInt("likes"))
        assertEquals("quoted", j.getJSONObject("quote").getString("text"))
        assertEquals("fxtwitter", j.getString("via"))
    }

    @Test fun fxNotFound() {
        try { XParse.fxTweet("""{"code":404,"message":"NOT_FOUND","tweet":null}"""); fail() } catch (e: XException) { assertTrue(e.notFound) }
        try { XParse.fxTweet("""{"code":500,"message":"API_FAIL"}"""); fail() } catch (e: XException) { assertTrue(!e.notFound) }
    }

    @Test fun parsesFxProfile() {
        val p = XParse.fxProfile("""{"code":200,"message":"OK","user":{"id":"42","screen_name":"molly","name":"Molly","avatar_url":"https://x/a_normal.png","banner_url":"https://x/b","followers":5}}""")
        assertEquals("42", p.id)
        assertEquals("https://x/a_400x400.png", p.avatarUrl)
        assertEquals(5L, p.followers)
        assertEquals("https://x.com/molly", p.toJson().getString("url"))
    }

    @Test fun parsesVxTweet() {
        val t = XParse.vxTweet("""
            {"tweetID":"111","text":"hi","user_name":"Molly","user_screen_name":"molly","user_profile_image_url":"https://x/a_normal.jpg",
             "date_epoch":1700000000,"likes":3,"retweets":2,"replies":1,
             "mediaURLs":["https://pbs.twimg.com/media/X.jpg"],
             "media_extended":[{"type":"image","url":"https://pbs.twimg.com/media/X.jpg","size":{"width":10,"height":20}}],
             "qrt":null}
        """.trimIndent())
        assertEquals("molly", t.author.handle)
        assertEquals("photo", t.media.single().type)
        assertEquals(20, t.media.single().height)
        assertEquals("vxtwitter", t.via)
        try { XParse.vxTweet("""{"error":"Tweet not found"}"""); fail() } catch (e: XException) { assertTrue(e.notFound) }
    }

    @Test fun picksBestMp4() {
        val m = JSONObject("""{"type":"video","url":"https://video.twimg.com/low.mp4","thumbnail_url":"t","duration":12.5,
            "variants":[{"content_type":"application/x-mpegURL","url":"https://video.twimg.com/pl.m3u8"},
                        {"content_type":"video/mp4","bitrate":832000,"url":"https://video.twimg.com/mid.mp4"},
                        {"content_type":"video/mp4","bitrate":2176000,"url":"https://video.twimg.com/hi.mp4"}]}""")
        assertEquals("https://video.twimg.com/hi.mp4", XParse.bestMp4(m))
        val t = XParse.fxTweet("""{"code":200,"tweet":{"id":"1","text":"v","author":{"screen_name":"a"},"media":{"all":[$m]}}}""")
        assertEquals("https://video.twimg.com/hi.mp4", t.media.single().url)
        assertEquals(12.5, t.media.single().durationSec!!, 0.001)
        assertTrue(t.media.single().isVideo)
        assertNull(XParse.bestMp4(JSONObject("""{"url":"x"}""")))
    }

    @Test fun mediaRoundTrip() {
        val l = listOf(XMedia("photo", "u1", local = "/p/1.jpg"), XMedia("video", "u2", "th", 1, 2, "/p/2.mp4", 3.5, "/p/2_thumb.jpg"))
        assertEquals(l, XMedia.listFromJson(XMedia.listToJson(l).toString()))
        assertEquals(emptyList<XMedia>(), XMedia.listFromJson("garbage"))
        assertTrue(JSONObject(XParse.tweetJson(XParse.fxTweet(fx)) { "" }.toString()).has("media"))
    }
}
