package app.mollyhub.bili

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.util.Base64
import app.mollyhub.mcp.Tool
import app.mollyhub.mcp.ToolResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection

/** MCP tools that let Claude "watch" a Bilibili video: info, subtitles / transcript, danmaku, frames, and saving the original. */
class BiliTools(
    private val bili: BiliRepository,
    private val t: (Long) -> String,
    private val schema: (Array<out Pair<String, JSONObject>>, List<String>) -> JSONObject,
) {
    private fun str(desc: String) = JSONObject().put("type", "string").put("description", desc)
    private fun int(desc: String) = JSONObject().put("type", "integer").put("description", desc)
    private fun num(desc: String) = JSONObject().put("type", "number").put("description", desc)
    private fun bool(desc: String) = JSONObject().put("type", "boolean").put("description", desc)
    private fun s(vararg p: Pair<String, JSONObject>, required: List<String> = emptyList()) = schema(p, required)
    private fun text(o: JSONObject) = JSONObject().put("type", "text").put("text", o.toString())

    private val urlArg = "url" to str("B站連結（b23.tv / bili2233.cn 短連結、分享文字都可以）、BV 號或 av 號")
    private val pageArg = "page" to int("分 P 影片的第幾 P，從 1 開始。預設：連結裡的 p，否則 1")

    private suspend fun page(a: JSONObject) = bili.page(a.getString("url"), if (a.has("page")) a.getInt("page") else null)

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

    private fun imageFromUrl(url: String, maxSide: Int, maxBytes: Int): JSONObject? = runCatching {
        val c = BiliClient.open(if (url.startsWith("//")) "https:$url" else url) as HttpURLConnection
        val b = try { c.inputStream.use { it.readNBytes(8_000_000) } } finally { c.disconnect() }
        image(BitmapFactory.decodeByteArray(b, 0, b.size), maxSide, maxBytes)
    }.getOrNull()

    private fun pageJson(p: BiliRepository.Page): JSONObject {
        val v = p.view
        val st = v.optJSONObject("stat") ?: JSONObject()
        val pages = v.optJSONArray("pages") ?: JSONArray()
        return JSONObject()
            .put("bvid", p.bvid).put("aid", p.aid).put("link", "https://www.bilibili.com/video/${p.bvid}" + if (p.page > 1) "?p=${p.page}" else "")
            .put("title", v.optString("title"))
            .put("up", JSONObject().put("name", v.optJSONObject("owner")?.optString("name")).put("mid", v.optJSONObject("owner")?.optLong("mid")))
            .put("published", t(v.optLong("pubdate") * 1000))
            .put("duration", BiliParse.clock(p.duration)).put("duration_seconds", p.duration)
            .put("category", v.optString("tname").ifBlank { JSONObject.NULL })
            .put("desc", v.optString("desc"))
            .put("stats", JSONObject().put("views", st.optLong("view")).put("danmaku", st.optLong("danmaku")).put("comments", st.optLong("reply"))
                .put("likes", st.optLong("like")).put("coins", st.optLong("coin")).put("favorites", st.optLong("favorite")).put("shares", st.optLong("share")))
            .apply {
                v.optJSONObject("dimension")?.let { d -> put("vertical", d.optInt("height") > d.optInt("width") != (d.optInt("rotate") == 1)) }
                if (pages.length() > 1) {
                    put("page", p.page).put("page_title", p.part)
                    put("pages", JSONArray((0 until pages.length()).map { i -> pages.getJSONObject(i).let { "P${it.optInt("page")} ${it.optString("part")} (${BiliParse.clock(it.optDouble("duration"))})" } }))
                }
                v.optJSONObject("ugc_season")?.optString("title")?.ifBlank { null }?.let { put("collection", it) }
            }
    }

    private fun frames(path: String, count: Int, maxSide: Int, perFrame: Int, from: Double?, to: Double?): Pair<Double?, List<Pair<Double, JSONObject>>> {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(path)
            val durMs = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            val n = count.coerceIn(1, 16)
            val a = ((from ?: 0.0) * 1000).toLong().coerceAtLeast(0)
            val b = ((to?.times(1000))?.toLong() ?: durMs ?: 0L).let { if (durMs != null) it.coerceAtMost(durMs) else it }
            val times = if (b <= a) listOf(a) else (0 until n).map { k -> a + (b - a) * (2 * k + 1) / (2 * n) }
            val out = times.mapNotNull { ms ->
                val bmp = r.getScaledFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST, maxSide, maxSide)
                    ?: r.getFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                image(bmp, maxSide, perFrame)?.let { ms / 1000.0 to it }
            }
            return durMs?.let { it / 1000.0 } to out
        } finally { runCatching { r.release() } }
    }

    private fun linesPage(lines: List<BiliParse.Line>, a: JSONObject, out: JSONObject): JSONObject {
        val from = if (a.has("from")) a.getDouble("from") else null
        val to = if (a.has("to")) a.getDouble("to") else null
        val sel = lines.filter { (from == null || it.to >= from) && (to == null || it.from < to) }
        val full = BiliParse.linesText(sel)
        val off = a.optInt("offset", 0).coerceAtLeast(0)
        val max = a.optInt("max_chars", 30_000).coerceIn(1000, 100_000)
        val chunk = if (off >= full.length) "" else full.substring(off, minOf(full.length, off + max))
        out.put("lines", sel.size).put("text", chunk)
        if (off + max < full.length) out.put("next_offset", off + max).put("total_chars", full.length)
        return out
    }

    private fun waitingJson(key: String, label: String) = JSONObject().put("status", "running")
        .put("progress", bili.status(key) ?: label).put("hint", "還在背景跑，等 20–60 秒再用同樣參數叫一次就有結果")

    val tools: List<Tool> = listOf(
        Tool("bili_video_fetch", "Look up a Bilibili video",
            "Reads a Bilibili (B站) video from a share link (b23.tv / bili2233.cn short links, text copied from the app, BV or av id): title, UP主, publish time, " +
                "length, description, stats, tags, parts (分P), plus what's available to 'watch' it: subtitles (human or B站 AI), saved original, transcript. " +
                "Then use bili_subtitles for what is said, bili_danmaku for viewers' bullet comments, bili_video_frames to see it.",
            s(urlArg, pageArg, "cover" to bool("附上封面圖，預設 false"), required = listOf("url"))) { a ->
            withContext(Dispatchers.IO) {
                val p = try { page(a) } catch (e: BiliException) { return@withContext ToolResult.error(e.message ?: "讀不到") }
                val o = pageJson(p).put("tags", JSONArray(bili.tags(p.bvid)))
                val data = bili.player(p)
                val tracks = BiliParse.tracks(data)
                o.put("subtitles", JSONArray(tracks.map { "${it.lan} ${it.name}" + if (it.ai) "（AI）" else "" }))
                if (data?.optBoolean("need_login_subtitle") == true && !BiliClient.loggedIn()) o.put("subtitle_note", "B站 AI 字幕要登入才看得到：請使用者到 MollyHub › 設定 › 帳號管理 登入 B站")
                data?.optString("asr_language")?.ifBlank { null }?.let { o.put("speech_language", it) }
                o.put("logged_in", BiliClient.loggedIn())
                bili.savedMeta(p)?.let { m -> o.put("saved_original", JSONObject().put("quality", m.optString("quality")).put("resolution", m.optString("resolution")).put("mb", Math.round((bili.savedFile(p)?.length() ?: 0) / 1e5) / 10.0)) }
                bili.cachedTranscript(p)?.let { o.put("transcript", "有（${it.optString("model")}）") }
                val content = JSONArray().put(text(o))
                if (a.optBoolean("cover", false)) p.view.optString("pic").ifBlank { null }?.let { imageFromUrl(it, 900, 180_000) }?.let { content.put(it) }
                ToolResult(content)
            }
        },

        Tool("bili_subtitles", "What's said in a Bilibili video",
            "Timed text of a Bilibili video, as \"[mm:ss] line\". Order: human subtitles, then B站 AI subtitles (need the user's B站 login in MollyHub), " +
                "then — when transcribe is true and a speech-to-text key is set up in MollyHub — a Whisper transcript of the audio (made once, then cached; " +
                "may take a minute: if status is running, call again later). source tells which one you got.",
            s(urlArg, pageArg,
                "lang" to str("想要的字幕語言代碼，例如 zh-CN、ai-zh、en-US。預設：中文優先"),
                "transcribe" to bool("沒字幕時用語音轉文字，預設 true（要先在 MollyHub 設定 API key）"),
                "language" to str("轉錄時的語言提示（zh、en、ja…），預設自動偵測"),
                "from" to num("只看這秒數之後"), "to" to num("只看這秒數之前"),
                "offset" to int("文字從第幾個字元開始（翻頁用）"), "max_chars" to int("最多回傳幾個字元，預設 30000"),
                "wait_seconds" to int("轉錄時最多等幾秒，預設 50，上限 80"),
                required = listOf("url"))) { a ->
            withContext(Dispatchers.IO) {
                val p = try { page(a) } catch (e: BiliException) { return@withContext ToolResult.error(e.message ?: "讀不到") }
                val base = JSONObject().put("bvid", p.bvid).put("title", p.view.optString("title")).put("duration", BiliParse.clock(p.duration))
                val subs = runCatching { bili.subtitles(p, a.optString("lang").ifBlank { null }) }.getOrNull()
                if (subs?.track != null && subs.lines.isNotEmpty()) {
                    base.put("source", if (subs.track.ai) "bilibili_ai" else "subtitle").put("lang", subs.track.lan).put("track", subs.track.name)
                    if (subs.all.size > 1) base.put("other_tracks", JSONArray(subs.all.filter { it != subs.track }.map { it.lan }))
                    return@withContext ToolResult.json(linesPage(subs.lines, a, base))
                }
                bili.cachedTranscript(p)?.let { return@withContext ToolResult.json(linesPage(bili.transcriptLines(it), a, base.put("source", "transcript").put("model", it.optString("model")))) }
                if (subs?.needLogin == true) base.put("login_hint", "這條有 B站 AI 字幕但要登入：請使用者到 MollyHub › 設定 › 帳號管理 登入 B站")
                if (!a.optBoolean("transcribe", true) || !bili.transcriber.configured) {
                    return@withContext ToolResult.json(base.put("source", "none").put("status", "no_subtitles")
                        .put("hint", if (!bili.transcriber.configured) "沒有字幕。要聽聲音的話，請使用者到 MollyHub › 設定 › 帳號管理 › 語音轉文字 填 API key（Groq 免費）" else "沒有字幕"))
                }
                val key = "asr:${p.bvid}_${p.cid}"
                val d = bili.transcribe(p, a.optString("language").ifBlank { null })
                val f = try { bili.await(d, a.optInt("wait_seconds", 50).coerceIn(0, 80)) } catch (e: Exception) {
                    return@withContext ToolResult.json(base.put("source", "none").put("status", "error").put("error", e.message ?: e.javaClass.simpleName))
                } ?: return@withContext ToolResult.json(base.put("source", "transcript").put("status", "running").put("progress", bili.status(key) ?: "轉錄中")
                    .put("hint", "語音轉文字在背景跑，等 20–60 秒再用同樣參數叫一次"))
                val o = JSONObject(f.readText())
                ToolResult.json(linesPage(bili.transcriptLines(o), a, base.put("source", "transcript").put("model", o.optString("model"))))
            }
        },

        Tool("bili_danmaku", "Bilibili danmaku (bullet comments)",
            "Viewers' bullet comments (彈幕) on a Bilibili video, tied to the second they appear: total, count per time bucket, the busiest moments with their top lines, " +
                "the most repeated lines, and a time-ordered sample. Bilibili serves at most a few thousand per video. Use from/to to read every comment of one stretch.",
            s(urlArg, pageArg,
                "limit" to int("抽樣幾條（依時間平均），預設 150，上限 1000"),
                "from" to num("只看這秒數之後"), "to" to num("只看這秒數之前"),
                "text" to str("只看包含這段文字的彈幕"),
                required = listOf("url"))) { a ->
            withContext(Dispatchers.IO) {
                val p = try { page(a) } catch (e: BiliException) { return@withContext ToolResult.error(e.message ?: "讀不到") }
                val list = try { BiliParse.danmaku(BiliClient.danmakuXml(p.cid)) } catch (e: Exception) { return@withContext ToolResult.error("讀不到彈幕：${e.message}") }
                ToolResult.json(BiliParse.danmakuSummary(list, p.duration, a.optInt("limit", 150).coerceIn(10, 1000), a.optString("text").ifBlank { null },
                    if (a.has("from")) a.getDouble("from") else null, if (a.has("to")) a.getDouble("to") else null)
                    .put("bvid", p.bvid).put("title", p.view.optString("title")).put("duration", BiliParse.clock(p.duration)))
            }
        },

        Tool("bili_video_frames", "See a Bilibili video",
            "Frames from a Bilibili video spread evenly over it (or over from–to seconds), as images with their timestamps, so you can see what happens. " +
                "Uses the saved original when there is one (bili_video_save), otherwise downloads a small 360p copy to the phone first (kept for the last few videos). " +
                "If status is running, the download is still going: call again shortly. No audio: use bili_subtitles for speech.",
            s(urlArg, pageArg,
                "frames" to int("幾張畫面，預設 6，上限 16"),
                "from" to num("從第幾秒開始"), "to" to num("到第幾秒"),
                "max_side" to int("每張長邊像素上限，預設 640"),
                "wait_seconds" to int("下載最多等幾秒，預設 50，上限 80"),
                required = listOf("url"))) { a ->
            withContext(Dispatchers.IO) {
                val p = try { page(a) } catch (e: BiliException) { return@withContext ToolResult.error(e.message ?: "讀不到") }
                val d = bili.anyVideo(p)
                val f = try { bili.await(d, a.optInt("wait_seconds", 50).coerceIn(0, 80)) } catch (e: Exception) {
                    return@withContext ToolResult.error("影片下載失敗：${e.message}")
                } ?: return@withContext ToolResult.json(waitingJson("low:${p.bvid}_${p.cid}", "下載中").put("bvid", p.bvid))
                val n = a.optInt("frames", 6).coerceIn(1, 16)
                val (dur, shots) = runCatching {
                    frames(f.path, n, a.optInt("max_side", 640).coerceIn(160, 1280), (640_000 / n).coerceAtMost(120_000),
                        if (a.has("from")) a.getDouble("from") else null, if (a.has("to")) a.getDouble("to") else null)
                }.getOrElse { return@withContext ToolResult.error("讀不了影片：${it.message}") }
                val content = JSONArray().put(text(JSONObject().put("bvid", p.bvid).put("title", p.view.optString("title"))
                    .put("source", if (f.parentFile?.name == "saved") "saved_original" else "360p_copy")
                    .put("duration_seconds", dur ?: JSONObject.NULL)
                    .put("frames_at", JSONArray(shots.map { BiliParse.clock(it.first) }))))
                shots.forEach { content.put(it.second) }
                ToolResult(content)
            }
        },

        Tool("bili_video_save", "Save a Bilibili video",
            "Saves the original Bilibili video on the phone as one mp4 (best quality the user's B站 login can watch: video and audio streams joined, not re-encoded), " +
                "so it stays after the video is deleted, and frames / transcripts use it. Big videos take minutes: if status is running, call again later. " +
                "remove=true deletes the saved copy. Without url, lists saved videos.",
            s("url" to str("B站連結、BV 號或 av 號；省略 = 列出已存的影片"), pageArg,
                "max_height" to int("最高解析度（高度像素，例如 1080、720）。預設：帳號能看的最高"),
                "remove" to bool("刪掉已存的這條影片"),
                "wait_seconds" to int("最多等幾秒，預設 50，上限 80"))) { a ->
            withContext(Dispatchers.IO) {
                if (a.optString("url").isBlank()) {
                    val l = bili.savedList()
                    return@withContext ToolResult.json(JSONObject().put("count", l.size).put("saved", JSONArray(l)))
                }
                val p = try { page(a) } catch (e: BiliException) { return@withContext ToolResult.error(e.message ?: "讀不到") }
                if (a.optBoolean("remove", false)) return@withContext ToolResult.json(JSONObject().put("bvid", p.bvid).put("removed", bili.removeSaved(p)))
                val d = bili.saveOriginal(p, if (a.has("max_height")) a.getInt("max_height") else null)
                val f = try { bili.await(d, a.optInt("wait_seconds", 50).coerceIn(0, 80)) } catch (e: Exception) {
                    return@withContext ToolResult.error("存影片失敗：${e.message}")
                } ?: return@withContext ToolResult.json(waitingJson("save:${p.bvid}_${p.page}", "下載中").put("bvid", p.bvid).put("logged_in", BiliClient.loggedIn()))
                ToolResult.json((bili.savedMeta(p) ?: JSONObject()).put("status", "saved").put("mb", Math.round(f.length() / 1e5) / 10.0)
                    .put("logged_in", BiliClient.loggedIn()))
            }
        },
    )
}
