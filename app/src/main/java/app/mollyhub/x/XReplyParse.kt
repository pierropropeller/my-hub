package app.mollyhub.x

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigInteger
import java.text.SimpleDateFormat
import java.util.Locale

/** One reply as read from X's own web client responses (TweetDetail). */
data class XReply(
    val id: String,
    val inReplyToId: String?,
    val inReplyToHandle: String?,
    val authorHandle: String,
    val authorName: String?,
    val text: String,
    val createdAt: Long?,
    val likes: Long?,
    val replies: Long?,
    val retweets: Long?,
    val quotes: Long?,
    val views: Long?,
    val lang: String?,
    val media: List<XMedia>,
)

/**
 * Reads replies out of a TweetDetail GraphQL response body. It walks the whole JSON for
 * `tweet_results` (not `quoted_status_result`, so quoted tweets aren't counted as replies),
 * which survives X reshuffling its timeline instructions.
 */
object XReplyParse {
    private val twitterDate = ThreadLocal.withInitial { SimpleDateFormat("EEE MMM dd HH:mm:ss Z yyyy", Locale.US) }

    /** All tweets in the body that came after [focalId] (snowflake ids grow with time, so ancestors drop out). */
    fun parse(body: String, focalId: String): List<XReply> {
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return emptyList()
        val found = LinkedHashMap<String, XReply>()
        walk(root) { r -> tweet(r)?.let { found.putIfAbsent(it.id, it) } }
        val focal = focalId.toBigIntegerOrNull() ?: return found.values.filter { it.id != focalId }
        return found.values.filter { it.id.toBigIntegerOrNull()?.let { id -> id > focal } == true }
    }

    /** Error messages X put in the body (`errors[].message`), e.g. rate limits. */
    fun errors(body: String): List<String> = runCatching {
        val a = JSONObject(body).optJSONArray("errors") ?: return emptyList()
        (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("message")?.ifBlank { null } }
    }.getOrDefault(emptyList())

    private fun walk(v: Any?, onTweet: (JSONObject) -> Unit) {
        when (v) {
            is JSONObject -> {
                val keys = v.keys().asSequence().toList()
                for (k in keys) {
                    if (k == "quoted_status_result" || k == "retweeted_status_result") continue
                    val child = v.opt(k)
                    if (k == "tweet_results" && child is JSONObject) child.optJSONObject("result")?.let(onTweet)
                    else walk(child, onTweet)
                }
            }
            is JSONArray -> for (i in 0 until v.length()) walk(v.opt(i), onTweet)
        }
    }

    private fun JSONObject.s(k: String): String? = if (has(k) && !isNull(k)) optString(k).ifBlank { null } else null
    private fun JSONObject.l(k: String): Long? = if (has(k) && !isNull(k)) optString(k).toLongOrNull() else null

    fun tweet(result: JSONObject): XReply? {
        val t = when (result.optString("__typename")) {
            "TweetWithVisibilityResults" -> result.optJSONObject("tweet") ?: return null
            "Tweet", "" -> result
            else -> return null // TweetTombstone, TweetUnavailable…
        }
        val id = t.s("rest_id") ?: return null
        val legacy = t.optJSONObject("legacy") ?: return null
        val user = t.optJSONObject("core")?.optJSONObject("user_results")?.optJSONObject("result")
        val handle = user?.optJSONObject("core")?.s("screen_name") ?: user?.optJSONObject("legacy")?.s("screen_name") ?: return null
        val name = user?.optJSONObject("core")?.s("name") ?: user?.optJSONObject("legacy")?.s("name")
        val full = t.optJSONObject("note_tweet")?.optJSONObject("note_tweet_results")?.optJSONObject("result")?.s("text")
            ?: legacy.optString("full_text")
        return XReply(
            id = id,
            inReplyToId = legacy.s("in_reply_to_status_id_str"),
            inReplyToHandle = legacy.s("in_reply_to_screen_name"),
            authorHandle = handle,
            authorName = name,
            text = stripLeadingMentions(full, legacy.optJSONArray("display_text_range")),
            createdAt = legacy.s("created_at")?.let { runCatching { twitterDate.get()!!.parse(it)?.time }.getOrNull() },
            likes = legacy.l("favorite_count"), replies = legacy.l("reply_count"),
            retweets = legacy.l("retweet_count"), quotes = legacy.l("quote_count"),
            views = t.optJSONObject("views")?.l("count"),
            lang = legacy.s("lang"),
            media = media(legacy),
        )
    }

    /** X keeps "@a @b " at the start of replies outside display_text_range; drop it when the range says so. */
    private fun stripLeadingMentions(text: String, range: JSONArray?): String {
        val start = range?.optInt(0, 0) ?: 0
        if (start <= 0) return text
        val cps = text.codePointCount(0, text.length)
        if (start >= cps) return text
        return text.substring(text.offsetByCodePoints(0, start)).trimStart()
    }

    private fun media(legacy: JSONObject): List<XMedia> {
        val a = (legacy.optJSONObject("extended_entities") ?: legacy.optJSONObject("entities"))?.optJSONArray("media") ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val m = a.optJSONObject(i) ?: return@mapNotNull null
            val thumb = m.s("media_url_https") ?: return@mapNotNull null
            when (val type = m.s("type")) {
                "video", "animated_gif" -> {
                    val variants = m.optJSONObject("video_info")?.optJSONArray("variants")
                    val best = variants?.let { XParse.bestMp4(JSONObject().put("variants", it)) } ?: thumb
                    XMedia(if (type == "animated_gif") "gif" else "video", best, thumb)
                }
                else -> XMedia("photo", thumb)
            }
        }
    }

    private fun String.toBigIntegerOrNull() = runCatching { BigInteger(this) }.getOrNull()
}
