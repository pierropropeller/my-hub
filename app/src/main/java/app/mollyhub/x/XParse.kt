package app.mollyhub.x

import org.json.JSONArray
import org.json.JSONObject

/**
 * A photo, video or GIF on a tweet. [url] is the full-size photo or the best mp4.
 * [local] is the saved copy on the phone (the photo, or the original video file);
 * [localThumb] is the saved poster frame of a video/GIF.
 */
data class XMedia(
    val type: String,
    val url: String,
    val thumbnailUrl: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val local: String? = null,
    val durationSec: Double? = null,
    val localThumb: String? = null,
) {
    val isVideo get() = type != "photo"

    fun toJson(): JSONObject = JSONObject().put("type", type).put("url", url)
        .apply {
            thumbnailUrl?.let { put("thumbnail_url", it) }
            width?.let { put("width", it) }
            height?.let { put("height", it) }
            local?.let { put("local", it) }
            durationSec?.let { put("duration_seconds", it) }
            localThumb?.let { put("local_thumb", it) }
        }

    companion object {
        fun fromJson(o: JSONObject) = XMedia(
            o.optString("type", "photo"), o.optString("url"),
            o.optString("thumbnail_url").ifBlank { null },
            o.optInt("width", 0).takeIf { it > 0 }, o.optInt("height", 0).takeIf { it > 0 },
            o.optString("local").ifBlank { null },
            o.optDouble("duration_seconds").takeIf { !it.isNaN() },
            o.optString("local_thumb").ifBlank { null },
        )

        fun listToJson(l: List<XMedia>) = JSONArray().apply { l.forEach { put(it.toJson()) } }
        fun listFromJson(s: String?): List<XMedia> {
            if (s.isNullOrBlank()) return emptyList()
            val a = runCatching { JSONArray(s) }.getOrNull() ?: return emptyList()
            return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::fromJson) }.filter { it.url.isNotBlank() }
        }
    }
}

data class XProfile(
    val id: String?,
    val handle: String,
    val name: String?,
    val avatarUrl: String?,
    val bannerUrl: String? = null,
    val description: String? = null,
    val location: String? = null,
    val website: String? = null,
    val followers: Long? = null,
    val following: Long? = null,
    val tweets: Long? = null,
    val likes: Long? = null,
    val joined: String? = null,
    val protected: Boolean? = null,
) {
    val url get() = "https://x.com/$handle"

    fun toJson(): JSONObject = JSONObject().put("handle", handle).put("url", url)
        .apply {
            id?.let { put("id", it) }
            name?.let { put("name", it) }
            avatarUrl?.let { put("avatar_url", it) }
            bannerUrl?.let { put("banner_url", it) }
            description?.let { put("bio", it) }
            location?.let { put("location", it) }
            website?.let { put("website", it) }
            followers?.let { put("followers", it) }
            following?.let { put("following", it) }
            tweets?.let { put("tweets", it) }
            likes?.let { put("likes", it) }
            joined?.let { put("joined", it) }
            protected?.let { put("protected", it) }
        }
}

data class XTweet(
    val id: String,
    val author: XProfile,
    val text: String,
    /** Epoch ms. */
    val createdAt: Long?,
    val lang: String? = null,
    val replies: Long? = null,
    val retweets: Long? = null,
    val likes: Long? = null,
    val views: Long? = null,
    val bookmarks: Long? = null,
    val replyingTo: String? = null,
    val replyingToStatus: String? = null,
    val media: List<XMedia> = emptyList(),
    val quote: XTweet? = null,
    val poll: JSONObject? = null,
    /** Which public mirror answered: fxtwitter or vxtwitter. */
    val via: String,
) {
    val url get() = "https://x.com/${author.handle}/status/$id"
}

/** Thrown for every lookup failure. [notFound] = the tweet/user is gone, private, or never existed. */
class XException(message: String, val notFound: Boolean = false) : Exception(message)

object XParse {
    private val mirrorHosts = "(?:www\\.|mobile\\.|m\\.)?(?:x|twitter|fxtwitter|vxtwitter|fixupx|fixvx|twittpr|nitter\\.net|xcancel)\\.com|nitter\\.net|xcancel\\.com"
    private val statusRe = Regex(
        "(?:https?://)?(?<![A-Za-z0-9.-])(?:$mirrorHosts)/(?:([A-Za-z0-9_]{1,15})|i(?:/web)?)/status(?:es)?/(\\d{5,25})",
        RegexOption.IGNORE_CASE,
    )
    private val shortRe = Regex("https?://t\\.co/[A-Za-z0-9]+", RegexOption.IGNORE_CASE)
    private val profileRe = Regex(
        "^(?:https?://)?(?:$mirrorHosts)/@?([A-Za-z0-9_]{1,15})(?:[/?#].*)?$",
        RegexOption.IGNORE_CASE,
    )
    private val reserved = setOf("i", "home", "search", "explore", "settings", "notifications", "messages", "intent", "share", "hashtag", "status")

    /** A tweet reference found in text: its id and, when the link had it, the author's handle. */
    data class TweetRef(val id: String, val handle: String?)

    /** Finds the first tweet link in [text] (a URL, shared text with a URL inside, or a bare tweet id). */
    fun findTweet(text: String): TweetRef? {
        val s = text.trim()
        statusRe.find(s)?.let { m -> return TweetRef(m.groupValues[2], m.groupValues[1].ifBlank { null }?.takeUnless { it.lowercase() in reserved }) }
        if (Regex("^\\d{5,25}$").matches(s)) return TweetRef(s, null)
        return null
    }

    /** The first t.co short link in [text], for callers that can follow redirects. */
    fun findShortLink(text: String): String? = shortRe.find(text)?.value

    /** `x.com/<handle>`, `@handle` or `handle` → handle. Tweet links give their author. */
    fun parseHandle(input: String): String? {
        var s = input.trim()
        if (s.isEmpty()) return null
        findTweet(s)?.handle?.let { return it }
        profileRe.find(s)?.let { m ->
            val h = m.groupValues[1]
            return if (h.lowercase() in reserved) null else h
        }
        if (s.startsWith("@")) s = s.substring(1)
        return if (Regex("^[A-Za-z0-9_]{1,15}$").matches(s)) s else null
    }

    private fun JSONObject.str(k: String): String? = optString(k, "").takeIf { has(k) && !isNull(k) && it.isNotBlank() }
    private fun JSONObject.long(k: String): Long? = if (has(k) && !isNull(k)) optLong(k, Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE } else null
    private fun JSONObject.int(k: String): Int? = if (has(k) && !isNull(k)) optInt(k, 0).takeIf { it > 0 } else null

    /** 48px `_normal` avatars → 400×400. */
    fun bigAvatar(url: String?): String? = url?.replace(Regex("_normal(\\.[A-Za-z]+)$"), "_400x400$1")

    private fun fxUser(u: JSONObject) = XProfile(
        id = u.str("id"),
        handle = u.str("screen_name") ?: throw XException("no screen_name"),
        name = u.str("name"),
        avatarUrl = bigAvatar(u.str("avatar_url")),
        bannerUrl = u.str("banner_url"),
        description = u.str("description"),
        location = u.str("location"),
        website = u.optJSONObject("website")?.str("url") ?: u.str("website"),
        followers = u.long("followers"),
        following = u.long("following"),
        tweets = u.long("tweets"),
        likes = u.long("likes"),
        joined = u.str("joined"),
        protected = if (u.has("protected")) u.optBoolean("protected") else null,
    )

    private fun checkCode(j: JSONObject) {
        val code = j.optInt("code", 200)
        if (code == 404 || code == 401) throw XException(j.optString("message", "not found"), notFound = true)
        if (code >= 400) throw XException("${code} ${j.optString("message")}")
    }

    /** `api.fxtwitter.com/<handle>` → profile. */
    fun fxProfile(body: String): XProfile {
        val j = runCatching { JSONObject(body) }.getOrElse { throw XException("bad json") }
        checkCode(j)
        return fxUser(j.optJSONObject("user") ?: throw XException("no user", notFound = true))
    }

    /** `api.fxtwitter.com/status/<id>` → tweet. */
    fun fxTweet(body: String): XTweet {
        val j = runCatching { JSONObject(body) }.getOrElse { throw XException("bad json") }
        checkCode(j)
        return fxTweetObj(j.optJSONObject("tweet") ?: throw XException("no tweet", notFound = true))
    }

    private fun fxTweetObj(t: JSONObject): XTweet {
        val media = mutableListOf<XMedia>()
        val all = t.optJSONObject("media")?.optJSONArray("all")
        if (all != null) for (i in 0 until all.length()) {
            val m = all.optJSONObject(i) ?: continue
            val url = m.str("url") ?: continue
            val type = m.str("type") ?: "photo"
            val best = if (type == "photo") url else bestMp4(m) ?: url
            media += XMedia(type, best, m.str("thumbnail_url"), m.int("width"), m.int("height"),
                durationSec = m.optDouble("duration").takeIf { !it.isNaN() && it > 0 })
        }
        val created = t.long("created_timestamp")?.let { it * 1000 }
        return XTweet(
            id = t.str("id") ?: throw XException("no id"),
            author = fxUser(t.optJSONObject("author") ?: throw XException("no author")),
            text = t.optJSONObject("raw_text")?.str("text") ?: t.optString("text"),
            createdAt = created,
            lang = t.str("lang"),
            replies = t.long("replies"), retweets = t.long("retweets"), likes = t.long("likes"),
            views = t.long("views"), bookmarks = t.long("bookmarks"),
            replyingTo = t.str("replying_to"), replyingToStatus = t.str("replying_to_status"),
            media = media,
            quote = t.optJSONObject("quote")?.let { runCatching { fxTweetObj(it) }.getOrNull() },
            poll = t.optJSONObject("poll"),
            via = "fxtwitter",
        )
    }

    /** Highest-bitrate mp4 among fxtwitter's `variants`/`formats`, when it lists them. */
    fun bestMp4(m: JSONObject): String? {
        var best: String? = null
        var rate = -1L
        for (key in listOf("variants", "formats")) {
            val a = m.optJSONArray(key) ?: continue
            for (i in 0 until a.length()) {
                val v = a.optJSONObject(i) ?: continue
                val u = v.str("url") ?: continue
                val mp4 = (v.str("container") ?: v.str("content_type") ?: u).contains("mp4", true) && !u.contains(".m3u8")
                val r = v.long("bitrate") ?: 0L
                if (mp4 && r > rate) { best = u; rate = r }
            }
        }
        return best
    }

    /** `api.vxtwitter.com/i/status/<id>` → tweet (fallback when fxtwitter is down). */
    fun vxTweet(body: String): XTweet {
        val j = runCatching { JSONObject(body) }.getOrElse { throw XException("bad json") }
        if (j.has("error")) throw XException(j.optString("error"), notFound = true)
        return vxTweetObj(j)
    }

    private fun vxTweetObj(j: JSONObject): XTweet {
        val media = mutableListOf<XMedia>()
        val ext = j.optJSONArray("media_extended")
        if (ext != null) for (i in 0 until ext.length()) {
            val m = ext.optJSONObject(i) ?: continue
            val url = m.str("url") ?: continue
            val size = m.optJSONObject("size")
            val type = when (m.str("type")) { "image" -> "photo"; null -> "photo"; else -> m.str("type")!! }
            media += XMedia(type, url, m.str("thumbnail_url"), size?.int("width"), size?.int("height"))
        } else j.optJSONArray("mediaURLs")?.let { a -> for (i in 0 until a.length()) a.optString(i).ifBlank { null }?.let { media += XMedia("photo", it) } }
        return XTweet(
            id = j.str("tweetID") ?: throw XException("no id"),
            author = XProfile(id = j.str("user_id"), handle = j.str("user_screen_name") ?: throw XException("no author"),
                name = j.str("user_name"), avatarUrl = bigAvatar(j.str("user_profile_image_url"))),
            text = j.optString("text"),
            createdAt = j.long("date_epoch")?.let { it * 1000 },
            lang = j.str("lang"),
            replies = j.long("replies"), retweets = j.long("retweets"), likes = j.long("likes"),
            replyingTo = j.str("replyingTo"), replyingToStatus = j.str("replyingToID"),
            media = media,
            quote = j.optJSONObject("qrt")?.let { runCatching { vxTweetObj(it) }.getOrNull() },
            via = "vxtwitter",
        )
    }

    /** Compact JSON of a tweet, for storage of quotes and for MCP replies. */
    fun tweetJson(t: XTweet, fmtTime: (Long) -> String): JSONObject = JSONObject()
        .put("id", t.id).put("url", t.url).put("author", t.author.toJson()).put("text", t.text)
        .apply {
            t.createdAt?.let { put("created_at", fmtTime(it)) }
            t.lang?.let { put("lang", it) }
            JSONObject().apply {
                t.replies?.let { put("replies", it) }; t.retweets?.let { put("retweets", it) }; t.likes?.let { put("likes", it) }
                t.views?.let { put("views", it) }; t.bookmarks?.let { put("bookmarks", it) }
            }.takeIf { it.length() > 0 }?.let { put("stats", it) }
            t.replyingTo?.let { put("replying_to", it) }
            t.replyingToStatus?.let { put("replying_to_status", it) }
            if (t.media.isNotEmpty()) put("media", XMedia.listToJson(t.media))
            t.quote?.let { put("quote", tweetJson(it, fmtTime)) }
            t.poll?.let { put("poll", it) }
            put("via", t.via)
        }
}
