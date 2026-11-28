package app.mollyhub

import app.mollyhub.x.XReplyParse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class XReplyParseTest {
    private fun tweet(id: String, handle: String, text: String, replyTo: String?, likes: Int, extra: String = "", typename: String = "Tweet", newUser: Boolean = false): String {
        val user = if (newUser) """{"core":{"screen_name":"$handle","name":"N $handle"},"legacy":{}}"""
        else """{"legacy":{"screen_name":"$handle","name":"N $handle"}}"""
        val t = """{"__typename":"Tweet","rest_id":"$id","core":{"user_results":{"result":$user}},
            "views":{"count":"1234","state":"EnabledWithCount"},
            "legacy":{"full_text":"$text","created_at":"Wed Oct 10 20:19:24 +0000 2018","favorite_count":$likes,"reply_count":1,
              "retweet_count":0,"quote_count":0,"lang":"zh",${replyTo?.let { "\"in_reply_to_status_id_str\":\"$it\"," } ?: ""}
              "display_text_range":[${if (text.startsWith("@")) text.indexOf(' ') + 1 else 0},${text.length}]$extra}}"""
        return if (typename == "TweetWithVisibilityResults") """{"__typename":"TweetWithVisibilityResults","tweet":$t}""" else t
    }

    private fun item(t: String) = """{"itemContent":{"itemType":"TimelineTweet","tweet_results":{"result":$t}}}"""

    private val body = """
      {"data":{"threaded_conversation_with_injections_v2":{"instructions":[
        {"type":"TimelineAddEntries","entries":[
          {"entryId":"tweet-100","content":{"entryType":"TimelineTimelineItem","itemContent":{"itemType":"TimelineTweet","tweet_results":{"result":${tweet("100", "parent", "ancestor", null, 1)}}}}},
          {"entryId":"tweet-200","content":{"entryType":"TimelineTimelineItem","itemContent":{"itemType":"TimelineTweet","tweet_results":{"result":${tweet("200", "molly", "focal", "100", 50,
              ",\"quoted_status_result\":{\"result\":" + tweet("150", "q", "quoted", null, 0) + "}")}}}}},
          {"entryId":"conversationthread-300","content":{"entryType":"TimelineTimelineModule","items":[
             {"entryId":"conversationthread-300-tweet-300","item":${item(tweet("300", "a", "@molly 好可愛", "200", 9))}},
             {"entryId":"conversationthread-300-tweet-301","item":${item(tweet("301", "b", "@a 同意", "300", 2, typename = "TweetWithVisibilityResults", newUser = true))}},
             {"entryId":"conversationthread-300-cursor-showmore-1","item":{"itemContent":{"itemType":"TimelineTimelineCursor","value":"X","cursorType":"ShowMore"}}}
          ]}},
          {"entryId":"conversationthread-400","content":{"entryType":"TimelineTimelineModule","items":[
             {"entryId":"conversationthread-400-tweet-400","item":${item("""{"__typename":"TweetTombstone"}""")}}
          ]}},
          {"entryId":"cursor-bottom-1","content":{"entryType":"TimelineTimelineItem","itemContent":{"itemType":"TimelineTimelineCursor","value":"Y","cursorType":"Bottom"}}}
        ]}
      ]}}}
    """.trimIndent()

    @Test fun readsRepliesOnly() {
        val r = XReplyParse.parse(body, "200")
        assertEquals(listOf("300", "301"), r.map { it.id })
        assertEquals("好可愛", r[0].text)
        assertEquals("a", r[0].authorHandle)
        assertEquals(9L, r[0].likes)
        assertEquals(1234L, r[0].views)
        assertEquals("200", r[0].inReplyToId)
        assertEquals(1539202764000L, r[0].createdAt)
        assertEquals("b", r[1].authorHandle)
        assertEquals("N b", r[1].authorName)
        assertEquals("同意", r[1].text)
    }

    @Test fun mediaAndErrors() {
        val media = ",\"extended_entities\":{\"media\":[{\"type\":\"video\",\"media_url_https\":\"https://pbs.twimg.com/t.jpg\",\"video_info\":{\"variants\":[" +
            "{\"content_type\":\"video/mp4\",\"bitrate\":100,\"url\":\"https://v/lo.mp4\"},{\"content_type\":\"video/mp4\",\"bitrate\":900,\"url\":\"https://v/hi.mp4\"}]}}," +
            "{\"type\":\"photo\",\"media_url_https\":\"https://pbs.twimg.com/p.jpg\"}]}"
        val b = """{"data":{"x":[${item(tweet("900", "c", "pic", "200", 0, media))}]}}"""
        val m = XReplyParse.parse(b, "200").single().media
        assertEquals("https://v/hi.mp4", m[0].url)
        assertEquals("https://pbs.twimg.com/t.jpg", m[0].thumbnailUrl)
        assertEquals("photo", m[1].type)
        assertEquals(listOf("Rate limit exceeded"), XReplyParse.errors("""{"errors":[{"message":"Rate limit exceeded","code":88}]}"""))
        assertTrue(XReplyParse.parse("not json", "1").isEmpty())
        assertNull(XReplyParse.tweet(org.json.JSONObject("""{"__typename":"TweetUnavailable"}""")))
    }
}
