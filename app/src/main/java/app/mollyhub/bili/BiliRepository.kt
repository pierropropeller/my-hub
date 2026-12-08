package app.mollyhub.bili

import android.content.Context
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Bilibili videos for MCP: info, subtitles, danmaku, saved originals, a small playback cache and transcripts. */
class BiliRepository(private val context: Context) {
    val transcriber = Transcriber(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Deferred<File>>()
    private val progress = ConcurrentHashMap<String, String>()
    private val views = ConcurrentHashMap<String, Pair<JSONObject, Long>>()

    private val root get() = File(context.filesDir, "bili").apply { mkdirs() }
    private val cacheDir get() = File(root, "cache").apply { mkdirs() }
    val savedDir get() = File(root, "saved").apply { mkdirs() }
    private val textDir get() = File(root, "text").apply { mkdirs() }

    data class Page(val bvid: String, val aid: Long, val page: Int, val cid: Long, val duration: Double, val part: String, val view: JSONObject)

    /** Link / share text / BV / av → the video's page. */
    suspend fun page(input: String, page: Int? = null): Page = withContext(Dispatchers.IO) {
        val url = BiliParse.firstUrl(input)
        url?.let { BiliParse.unsupportedKind(it) }?.let { throw BiliException("這是 B站$it，不是一般影片，暫時讀不了") }
        val ref = BiliParse.parse(input)
            ?: url?.takeIf { BiliParse.isShortLink(it) }?.let { BiliClient.resolveShort(it) }?.let { r ->
                BiliParse.unsupportedKind(r)?.let { throw BiliException("這是 B站$it，不是一般影片，暫時讀不了") }
                BiliParse.parse(r)
            }
            ?: throw BiliException("看不出是哪條 B站 影片：${input.take(80)}")
        val v = view(ref.bvid)
        val pages = v.optJSONArray("pages") ?: JSONArray()
        val want = page ?: ref.page ?: 1
        val p = (0 until pages.length()).map { pages.getJSONObject(it) }.firstOrNull { it.optInt("page") == want }
            ?: if (pages.length() > 0) throw BiliException("這條影片只有 ${pages.length()} P，沒有 P$want") else null
        Page(v.optString("bvid", ref.bvid), v.optLong("aid"), p?.optInt("page") ?: 1, p?.optLong("cid") ?: v.optLong("cid"),
            (p?.optDouble("duration") ?: v.optDouble("duration", 0.0)), p?.optString("part").orEmpty(), v)
    }

    fun view(bvid: String): JSONObject {
        views[bvid]?.takeIf { System.currentTimeMillis() - it.second < 600_000 }?.let { return it.first }
        val d = BiliClient.api("/x/web-interface/view?bvid=$bvid").optJSONObject("data") ?: throw BiliException("影片資料是空的")
        views[bvid] = d to System.currentTimeMillis()
        return d
    }

    fun tags(bvid: String): List<String> = runCatching {
        val a = BiliClient.api("/x/tag/archive/tags?bvid=$bvid").optJSONArray("data") ?: JSONArray()
        (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("tag_name")?.ifBlank { null } }
    }.getOrDefault(emptyList())

    /** Subtitle tracks and whether logging in would show more (AI subtitles need login). */
    fun player(p: Page): JSONObject? = runCatching {
        BiliClient.apiWbi("/x/player/wbi/v2", mapOf("bvid" to p.bvid, "cid" to p.cid.toString())).optJSONObject("data")
    }.getOrElse { runCatching { BiliClient.api("/x/player/v2?bvid=${p.bvid}&cid=${p.cid}").optJSONObject("data") }.getOrNull() }

    // ---- text: subtitles & transcripts ----
    private fun textFile(p: Page, kind: String) = File(textDir, "${p.bvid}_${p.cid}.$kind.json")

    fun cachedTranscript(p: Page): JSONObject? = textFile(p, "asr").takeIf { it.exists() }?.let { runCatching { JSONObject(it.readText()) }.getOrNull() }

    data class Subs(val track: BiliParse.Track?, val lines: List<BiliParse.Line>, val all: List<BiliParse.Track>, val needLogin: Boolean, val asrLanguage: String?)

    fun subtitles(p: Page, lang: String?): Subs {
        var data = player(p)
        var tracks = BiliParse.tracks(data)
        // The wbi player API sometimes answers an empty list on the first try right after login.
        if (tracks.isEmpty() && BiliClient.loggedIn()) { data = player(p) ?: data; tracks = BiliParse.tracks(data) }
        val needLogin = data?.optBoolean("need_login_subtitle") == true && !BiliClient.loggedIn()
        val asr = data?.optString("asr_language")?.ifBlank { null } ?: p.view.optJSONArray("pages")?.optJSONObject(p.page - 1)?.optString("asr_language")?.ifBlank { null }
        val t = BiliParse.pickTrack(tracks, lang) ?: return Subs(null, emptyList(), tracks, needLogin, asr)
        val f = textFile(p, "sub-${t.lan}")
        val lines = f.takeIf { it.exists() }?.let { BiliParse.subtitleLines(it.readText()) }?.takeIf { it.isNotEmpty() }
            ?: BiliClient.text(t.url).also { f.writeText(it) }.let { BiliParse.subtitleLines(it) }
        return Subs(t, lines, tracks, needLogin, asr)
    }

    // ---- background jobs (downloads, transcription) ----
    fun status(key: String): String? = progress[key]
    fun running(key: String) = jobs[key]?.isActive == true

    private fun job(key: String, work: suspend () -> File): Deferred<File> {
        jobs[key]?.let { if (it.isActive || (it.isCompleted && !it.isCancelled && runCatching { it.getCompleted().exists() }.getOrDefault(false))) return it }
        val d = scope.async { try { work() } finally { progress.remove(key) } }
        jobs[key] = d
        return d
    }

    /** Waits up to [seconds] for [d]: the file, or null while it's still running. Throws the job's error. */
    suspend fun await(d: Deferred<File>, seconds: Int): File? = withTimeoutOrNull(seconds * 1000L) { d.await() }

    // ---- media ----
    fun savedFile(p: Page) = File(savedDir, "${p.bvid}_p${p.page}.mp4").takeIf { it.exists() && it.length() > 0 }
    fun savedMeta(p: Page) = File(savedDir, "${p.bvid}_p${p.page}.json").takeIf { it.exists() }?.let { runCatching { JSONObject(it.readText()) }.getOrNull() }
    private fun cacheFile(p: Page) = File(cacheDir, "${p.bvid}_${p.cid}.mp4")

    /** A playable file for frames / audio: the saved original if there is one, else a small 360p copy. */
    fun anyVideo(p: Page): Deferred<File> = savedFile(p)?.let { f -> scope.async { f } } ?: lowCopy(p)

    fun lowCopy(p: Page): Deferred<File> = job("low:${p.bvid}_${p.cid}") {
        cacheFile(p).takeIf { it.exists() && it.length() > 0 }?.let { it.setLastModified(System.currentTimeMillis()); return@job it }
        val d = BiliClient.api("/x/player/playurl?bvid=${p.bvid}&cid=${p.cid}&qn=16&fnval=1&platform=html5&high_quality=1").optJSONObject("data")
        val durl = d?.optJSONArray("durl")?.optJSONObject(0)?.optString("url")?.ifBlank { null } ?: throw BiliException("拿不到播放網址（可能要登入、大會員或付費）")
        val out = cacheFile(p)
        BiliClient.downloadTo(durl, out, 400_000_000L) { n, t -> progress["low:${p.bvid}_${p.cid}"] = pct("下載 360P", n, t) }
        cacheDir.listFiles()?.filter { it.extension == "mp4" }?.sortedByDescending { it.lastModified() }?.drop(4)?.forEach { it.delete() }
        out
    }

    /** Best quality the account can watch (DASH video + audio muxed into one mp4, no re-encoding), kept until removed. */
    fun saveOriginal(p: Page, maxHeight: Int?): Deferred<File> = job("save:${p.bvid}_${p.page}") {
        savedFile(p)?.let { return@job it }
        val key = "save:${p.bvid}_${p.page}"
        progress[key] = "取得播放資料"
        val d = BiliClient.apiWbi("/x/player/wbi/playurl", mapOf("bvid" to p.bvid, "cid" to p.cid.toString(), "qn" to "127", "fnval" to "144", "fnver" to "0", "fourk" to "1"))
            .optJSONObject("data") ?: throw BiliException("拿不到播放資料")
        val out = File(savedDir, "${p.bvid}_p${p.page}.mp4")
        val tmp = File(savedDir, "tmp_${p.bvid}_${p.page}").apply { mkdirs() }
        var quality = ""
        var size = ""
        try {
            val dash = d.optJSONObject("dash")
            if (dash != null) {
                val vids = dash.optJSONArray("video").let { a -> (0 until (a?.length() ?: 0)).map { a!!.getJSONObject(it) } }
                val okCodec = { v: JSONObject -> v.optInt("codecid") != 13 || Build.VERSION.SDK_INT >= 34 }
                val pool = vids.filter(okCodec).filter { v -> maxHeight == null || v.optInt("height") in 1..maxHeight || v.optInt("height") == 0 }.ifEmpty { vids.filter(okCodec) }
                val bestQn = pool.maxOfOrNull { it.optInt("id") } ?: throw BiliException("沒有可用的影像串流")
                val v = pool.filter { it.optInt("id") == bestQn }.minBy { when (it.optInt("codecid")) { 7 -> 0; 12 -> 1; else -> 2 } }
                val auds = dash.optJSONArray("audio").let { a -> (0 until (a?.length() ?: 0)).map { a!!.getJSONObject(it) } }
                val a = auds.maxByOrNull { it.optLong("bandwidth") }
                quality = qualityName(d, bestQn) + " · " + (mapOf(7 to "AVC", 12 to "HEVC", 13 to "AV1")[v.optInt("codecid")] ?: v.optString("codecs"))
                size = "${v.optInt("width")}x${v.optInt("height")}"
                val vf = File(tmp, "v.m4s"); val af = File(tmp, "a.m4s")
                fetchStream(v, vf, key, "下載影像")
                a?.let { fetchStream(it, af, key, "下載聲音") }
                progress[key] = "合併影像和聲音"
                BiliMedia.mux(vf, a?.let { af }, File(tmp, "out.mp4"))
                File(tmp, "out.mp4").renameTo(out)
            } else {
                val durl = d.optJSONArray("durl")?.optJSONObject(0)?.optString("url")?.ifBlank { null } ?: throw BiliException("拿不到播放網址")
                quality = qualityName(d, d.optInt("quality"))
                BiliClient.downloadTo(durl, out, 4_000_000_000L) { n, t -> progress[key] = pct("下載", n, t) }
            }
        } finally { tmp.deleteRecursively() }
        File(savedDir, "${p.bvid}_p${p.page}.json").writeText(JSONObject()
            .put("bvid", p.bvid).put("page", p.page).put("cid", p.cid).put("title", p.view.optString("title"))
            .put("part", p.part).put("up", p.view.optJSONObject("owner")?.optString("name"))
            .put("quality", quality).put("resolution", size).put("saved_at", System.currentTimeMillis()).toString())
        cacheFile(p).delete()
        out
    }

    private fun fetchStream(s: JSONObject, to: File, key: String, label: String) {
        val urls = listOfNotNull(s.optString("baseUrl").ifBlank { s.optString("base_url") }.ifBlank { null }) +
            (s.optJSONArray("backupUrl") ?: s.optJSONArray("backup_url") ?: JSONArray()).let { a -> (0 until a.length()).mapNotNull { a.optString(it).ifBlank { null } } }
        var last: Exception? = null
        for (u in urls) {
            try { BiliClient.downloadTo(u, to, 4_000_000_000L) { n, t -> progress[key] = pct(label, n, t) }; return } catch (e: Exception) { last = e }
        }
        throw last ?: BiliException("沒有下載網址")
    }

    private fun qualityName(d: JSONObject, qn: Int): String {
        val f = d.optJSONArray("support_formats")
        (0 until (f?.length() ?: 0)).map { f!!.getJSONObject(it) }.firstOrNull { it.optInt("quality") == qn }?.let { return it.optString("new_description").ifBlank { it.optString("display_desc") } }
        return "qn $qn"
    }

    private fun pct(label: String, n: Long, t: Long) = if (t > 0) "$label ${n * 100 / t}%（${t / 1_000_000} MB）" else "$label ${n / 1_000_000} MB"

    fun removeSaved(p: Page): Boolean {
        val f = File(savedDir, "${p.bvid}_p${p.page}.mp4")
        File(savedDir, "${p.bvid}_p${p.page}.json").delete()
        return f.delete()
    }

    fun savedList(): List<JSONObject> = savedDir.listFiles()?.filter { it.extension == "mp4" && !it.name.startsWith("tmp_") }?.sortedByDescending { it.lastModified() }?.map { f ->
        (File(savedDir, f.nameWithoutExtension + ".json").takeIf { it.exists() }?.let { runCatching { JSONObject(it.readText()) }.getOrNull() } ?: JSONObject().put("file", f.name))
            .put("mb", Math.round(f.length() / 1e5) / 10.0)
    }.orEmpty()

    // ---- transcription ----
    fun transcribe(p: Page, language: String?): Deferred<File> = job("asr:${p.bvid}_${p.cid}") {
        val key = "asr:${p.bvid}_${p.cid}"
        textFile(p, "asr").takeIf { it.exists() }?.let { return@job it }
        if (!transcriber.configured) throw BiliException("還沒設定語音轉文字（MollyHub › 設定 › 帳號管理 › 語音轉文字 填 API key）")
        progress[key] = "準備影片"
        val src = anyVideo(p).await()
        progress[key] = "抽出聲音"
        val chunks = BiliMedia.audioChunks(src, File(root, "asr_tmp_${p.cid}"), 480)
        if (chunks.isEmpty()) throw BiliException("影片沒有聲音")
        val lines = mutableListOf<BiliParse.Line>()
        try {
            chunks.forEachIndexed { i, (f, off) ->
                progress[key] = "轉文字 ${i + 1}/${chunks.size}"
                lines += BiliParse.transcriptLines(transcriber.transcribe(f, language), off)
            }
        } finally { File(root, "asr_tmp_${p.cid}").deleteRecursively() }
        val out = textFile(p, "asr")
        out.writeText(JSONObject().put("model", transcriber.model).put("made_at", System.currentTimeMillis())
            .put("lines", JSONArray(lines.map { JSONObject().put("from", it.from).put("to", it.to).put("content", it.text) })).toString())
        out
    }

    fun transcriptLines(o: JSONObject): List<BiliParse.Line> = BiliParse.subtitleLines(JSONObject().put("body", o.optJSONArray("lines")).toString())
}
