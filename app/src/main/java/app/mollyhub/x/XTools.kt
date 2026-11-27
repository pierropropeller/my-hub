package app.mollyhub.x

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import app.mollyhub.AppContainer
import app.mollyhub.mcp.Tool
import app.mollyhub.mcp.ToolResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File

/** MCP tools for tweets (public, login-free lookups) and things shared into MollyHub. */
class XTools(
    private val context: Context,
    private val c: AppContainer,
    private val parseTime: (String?, Long) -> Long,
    private val schema: (Array<out Pair<String, JSONObject>>, List<String>) -> JSONObject,
) {
    private val x get() = c.x
    private fun str(desc: String) = JSONObject().put("type", "string").put("description", desc)
    private fun int(desc: String) = JSONObject().put("type", "integer").put("description", desc)
    private fun bool(desc: String) = JSONObject().put("type", "boolean").put("description", desc)
    private fun s(vararg p: Pair<String, JSONObject>, required: List<String> = emptyList()) = schema(p, required)

    /** Downscaled JPEG image block; null when the bytes aren't a decodable image. */
    private fun image(bmp: Bitmap?, maxSide: Int, maxBytes: Int): JSONObject? {
        bmp ?: return null
        val scale = minOf(1f, maxSide.toFloat() / maxOf(bmp.width, bmp.height))
        val out = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(1), (bmp.height * scale).toInt().coerceAtLeast(1), true) else bmp
        var q = 80
        var bytes: ByteArray
        do {
            bytes = ByteArrayOutputStream().also { out.compress(Bitmap.CompressFormat.JPEG, q, it) }.toByteArray()
            q -= 15
        } while (bytes.size > maxBytes && q >= 35)
        return JSONObject().put("type", "image").put("mimeType", "image/jpeg").put("data", Base64.encodeToString(bytes, Base64.NO_WRAP))
    }

    private fun imageFromFile(path: String, maxSide: Int, maxBytes: Int) =
        if (File(path).exists()) image(BitmapFactory.decodeFile(path), maxSide, maxBytes) else null

    private fun imageFromUrl(url: String, maxSide: Int, maxBytes: Int) =
        runCatching { x.client.download(url) }.getOrNull()?.let { image(BitmapFactory.decodeByteArray(it, 0, it.size), maxSide, maxBytes) }

    private fun text(o: JSONObject) = JSONObject().put("type", "text").put("text", o.toString())

    /** Photos (and video/GIF poster frames) of a tweet: the saved copy when there is one, else downloaded now. */
    private fun mediaImages(media: List<XMedia>): List<JSONObject> = media.take(4).mapNotNull { m ->
        (if (m.isVideo) m.localThumb else m.local)?.let { imageFromFile(it, 900, 180_000) }
            ?: (if (m.isVideo) m.thumbnailUrl else m.url)?.let { imageFromUrl(it, 900, 180_000) }
    }

    private fun isVideoFile(p: String) = p.substringAfterLast('.').lowercase() in setOf("mp4", "webm", "mov", "3gp", "mkv", "m4v")

    /** [count] frames spread evenly over a video file, as image blocks, with their timestamps. */
    private fun frames(path: String, count: Int, maxSide: Int, perFrame: Int): Pair<Double?, List<Pair<Double, JSONObject>>> {
        val r = android.media.MediaMetadataRetriever()
        try {
            r.setDataSource(path)
            val durMs = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            val n = count.coerceIn(1, 12)
            val times = if (durMs == null || durMs <= 0) listOf(0L) else (0 until n).map { k -> durMs * (2 * k + 1) / (2 * n) }
            val out = times.mapNotNull { ms ->
                val bmp = r.getScaledFrameAtTime(ms * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, maxSide, maxSide)
                    ?: r.getFrameAtTime(ms * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                image(bmp, maxSide, perFrame)?.let { ms / 1000.0 to it }
            }
            return durMs?.let { it / 1000.0 } to out
        } finally { runCatching { r.release() } }
    }

    val tools: List<Tool> = listOf(
        Tool("x_tweet_fetch", "Fetch a tweet",
            "Fetches a public tweet (X/Twitter) live by link or id, without login, and saves it in MollyHub. Returns author (name, handle, avatar, banner), text, time, stats, " +
                "photos/videos (video url = best-quality mp4; save_media=true keeps the originals on the phone, x_video_frames shows what's in a video), quoted tweet and poll. Works for x.com, twitter.com, fxtwitter/vxtwitter/fixupx links, t.co short links, or shared text containing a link. " +
                "Locked accounts, deleted tweets and anything that needs login can't be read. If the live fetch fails, the saved copy is returned with stale=true.",
            s("url" to str("推文連結、含連結的分享文字，或推文 id"),
                "images" to bool("同時回傳推文的圖片（最多 4 張，影片給封面）。預設 false"),
                "save_media" to bool("把原圖、原影片（mp4，最高畫質）和封面存到手機，推文被刪也還在。預設 false（分享進來的推文一律會存）"),
                "save" to bool("存進 MollyHub。預設 true"),
                "refresh" to bool("false = 有存過就直接用存的，不連網。預設 true"),
                required = listOf("url"))) { a ->
            val input = a.getString("url")
            val ref = x.resolve(input) ?: return@Tool ToolResult.error("看不出這是哪則推文：$input")
            val stored = c.db.x().tweet(ref.id)
            val wantImages = a.optBoolean("images", false)
            val (json, media) = if (!a.optBoolean("refresh", true) && stored != null) {
                x.storedJson(stored) to XMedia.listFromJson(stored.mediaJson)
            } else try {
                val (tw, e) = x.fetch(ref, save = a.optBoolean("save", true) || a.optBoolean("save_media", false), saveMedia = a.optBoolean("save_media", false), source = "mcp")
                (e?.let { x.storedJson(it) } ?: XParse.tweetJson(tw, x::t)) to tw.media
            } catch (ex: XException) {
                // Deleted or locked since: the saved copy is exactly what's worth having.
                if (stored == null) return@Tool ToolResult.error(ex.message ?: "查不到")
                x.storedJson(stored).put("stale", true).put("fetch_error", ex.message) to XMedia.listFromJson(stored.mediaJson)
            }
            val content = JSONArray().put(text(json))
            if (wantImages) withContext(Dispatchers.IO) { mediaImages(media) }.forEach { content.put(it) }
            ToolResult(content)
        },

        Tool("x_video_frames", "See a tweet video",
            "Frames from a video or GIF on a saved tweet, spread evenly over its length, so you can see what happens in it. " +
                "Uses the original video saved on the phone (saving it first if needed), so it keeps working after the tweet is deleted. No audio.",
            s("url" to str("推文連結或 id"),
                "index" to int("推文裡第幾個媒體，從 0 開始。預設：第一個影片"),
                "frames" to int("幾張畫面，預設 6，上限 12"),
                "max_side" to int("每張長邊像素上限，預設 640"),
                required = listOf("url"))) { a ->
            val input = a.getString("url")
            val ref = x.resolve(input) ?: return@Tool ToolResult.error("看不出這是哪則推文：$input")
            withContext(Dispatchers.IO) {
                var stored = c.db.x().tweet(ref.id)
                fun pick(e: TweetEntity?): Pair<Int, XMedia>? {
                    val l = XMedia.listFromJson(e?.mediaJson)
                    val i = if (a.has("index")) a.getInt("index") else l.indexOfFirst { it.isVideo }
                    return l.getOrNull(i)?.takeIf { it.isVideo }?.let { i to it }
                }
                if (pick(stored)?.second?.local?.takeIf { isVideoFile(it) && File(it).exists() } == null) {
                    stored = try { x.fetch(ref, save = true, saveMedia = true, source = stored?.source ?: "mcp").second } catch (e: XException) {
                        if (stored == null) return@withContext ToolResult.error(e.message ?: "查不到")
                        stored
                    }
                }
                val (i, m) = pick(stored) ?: return@withContext ToolResult.error("這則推文沒有影片" + if (a.has("index")) "（第 ${a.getInt("index")} 個不是影片）" else "")
                val path = m.local?.takeIf { isVideoFile(it) && File(it).exists() } ?: return@withContext ToolResult.error("影片下載不下來（可能太大或已被刪），網址：${m.url}")
                val n = a.optInt("frames", 6).coerceIn(1, 12)
                val (dur, shots) = runCatching { frames(path, n, a.optInt("max_side", 640).coerceIn(160, 1280), (600_000 / n).coerceAtMost(120_000)) }
                    .getOrElse { return@withContext ToolResult.error("讀不了影片：${it.message}") }
                val content = JSONArray().put(JSONObject().put("type", "text").put("text", JSONObject()
                    .put("tweet", ref.id).put("index", i).put("type", m.type).put("duration_seconds", dur ?: JSONObject.NULL)
                    .put("video_mb", Math.round(File(path).length() / 1e5) / 10.0)
                    .put("frames_at_seconds", JSONArray(shots.map { Math.round(it.first * 10) / 10.0 })).toString()))
                shots.forEach { content.put(it.second) }
                ToolResult(content)
            }
        },

        Tool("x_profile_fetch", "Fetch an X profile",
            "Public profile of an X/Twitter account by handle or profile link, without login: id, name, bio, avatar and banner URLs, follower counts, join date.",
            s("handle" to str("帳號（@可省略）、個人頁連結，或該帳號的推文連結"),
                "images" to bool("同時回傳頭像與 banner 圖。預設 false"),
                required = listOf("handle"))) { a ->
            val h = XParse.parseHandle(a.getString("handle")) ?: return@Tool ToolResult.error("看不出帳號：${a.getString("handle")}")
            val p = try { withContext(Dispatchers.IO) { x.client.profile(h) } } catch (e: XException) {
                return@Tool ToolResult.error(e.message ?: "查不到")
            }
            val json = p.toJson()
            val content = JSONArray().put(text(json))
            if (a.optBoolean("images", false)) {
                withContext(Dispatchers.IO) {
                    listOfNotNull(p.avatarUrl?.let { imageFromUrl(it, 400, 80_000) }, p.bannerUrl?.let { imageFromUrl(it, 1000, 180_000) })
                }.forEach { content.put(it) }
            }
            ToolResult(content)
        },

        Tool("x_tweets_search", "Search saved tweets",
            "Tweets saved in MollyHub (fetched by x_tweet_fetch or shared into the app), newest saved first. Filter by text, author, and when they were saved.",
            s("text" to str("在推文內文（含引用推文）中搜尋"),
                "author" to str("作者帳號或名稱"),
                "since" to str("存入時間起（含）。預設：全部"),
                "until" to str("存入時間止（不含）。預設：現在"),
                "limit" to int("最多幾則，預設 30，上限 200"))) { a ->
            val now = System.currentTimeMillis()
            val rows = c.db.x().searchTweets(
                parseTime(a.optString("since"), 0L), parseTime(a.optString("until"), now + 1),
                a.optString("author").removePrefix("@").ifBlank { null },
                a.optString("text").ifBlank { null }?.let { "%$it%" },
                a.optInt("limit", 30).coerceIn(1, 200))
            ToolResult.json(JSONObject().put("count", rows.size).put("tweets", JSONArray().apply { rows.forEach { put(x.storedJson(it)) } }))
        },

        Tool("shares_list", "Things shared into MollyHub",
            "What the user shared into MollyHub from other apps (Android share → 存入 MollyHub): text/links, images, and the tweet when the link was one. Newest first. " +
                "Fetch an image with share_image_get.",
            s("since" to str("開始時間（含）。預設：7 天前"),
                "until" to str("結束時間（不含）。預設：現在"),
                "limit" to int("最多幾筆，預設 30，上限 200"))) { a ->
            val now = System.currentTimeMillis()
            val rows = c.db.x().shares(parseTime(a.optString("since"), now - 7 * 86_400_000L), parseTime(a.optString("until"), now + 1), a.optInt("limit", 30).coerceIn(1, 200))
            val pm = context.packageManager
            ToolResult.json(JSONObject().put("count", rows.size).put("shares", JSONArray().apply {
                rows.forEach { s ->
                    val imgs = x.shareImages(s)
                    put(JSONObject().put("id", s.id).put("time", x.t(s.sharedAt))
                        .put("text", s.text ?: JSONObject.NULL)
                        .put("images", imgs.size)
                        .apply {
                            s.fromPackage?.let { pkg ->
                                put("from_app", runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg))
                            }
                            s.tweetId?.let { id -> c.db.x().tweet(id)?.let { put("tweet", x.storedJson(it)) } ?: put("tweet_id", id) }
                            s.error?.let { put("tweet_error", it) }
                        })
                }
            }))
        },

        Tool("share_image_get", "Get a shared image", "One image the user shared into MollyHub, downscaled.",
            s("share_id" to int("分享 id（從 shares_list 取得）"),
                "index" to int("第幾張，從 0 開始。預設 0"),
                "max_side" to int("長邊像素上限，預設 1000"),
                required = listOf("share_id"))) { a ->
            val s = c.db.x().share(a.getLong("share_id")) ?: return@Tool ToolResult.error("沒有這筆分享")
            val imgs = x.shareImages(s)
            val i = a.optInt("index", 0)
            val path = imgs.getOrNull(i) ?: return@Tool ToolResult.error("這筆分享有 ${imgs.size} 張圖，沒有第 $i 張")
            val max = a.optInt("max_side", 1000).coerceIn(256, 2400)
            val img = withContext(Dispatchers.IO) {
                if (isVideoFile(path)) runCatching { frames(path, 1, max, 250_000).second.firstOrNull()?.second }.getOrNull()
                else imageFromFile(path, max, 250_000)
            }
                ?: return@Tool ToolResult.error("讀不到圖片檔（可能已刪除或不是圖片）")
            ToolResult(JSONArray().put(JSONObject().put("type", "text").put("text", "${x.t(s.sharedAt)} · 第 ${i + 1}/${imgs.size} 張" + (s.text?.let { "\n$it" } ?: ""))).put(img))
        },
    )
}
