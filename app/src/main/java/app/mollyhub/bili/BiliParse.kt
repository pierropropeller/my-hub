package app.mollyhub.bili

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest

/** Pure Bilibili helpers (links, ids, WBI signing, subtitle and danmaku parsing): no Android, unit-tested. */
object BiliParse {
    data class VideoRef(val bvid: String, val page: Int? = null)

    /** Hosts of Bilibili's share short links (b23.tv and its mirrors). */
    private val SHORT_HOSTS = setOf("b23.tv", "bili2233.cn", "bili22.cn", "bili23.cn", "bili33.cn", "b23.wtf")
    private val URL_RE = Regex("""https?://[^\s"'<>，。】）]+""")
    private val BV_RE = Regex("""(?<![0-9A-Za-z])(BV1[0-9A-Za-z]{9})(?![0-9A-Za-z])""")
    private val AV_RE = Regex("""(?:^|[/?=&\s])av(\d{1,17})(?!\d)""", RegexOption.IGNORE_CASE)
    private val P_RE = Regex("""[?&]p=(\d{1,4})""")

    fun firstUrl(text: String): String? = URL_RE.find(text)?.value?.trimEnd('.', ',', '!', '?', ')')

    fun host(url: String): String? = Regex("""^https?://([^/:?#]+)""", RegexOption.IGNORE_CASE).find(url)?.groupValues?.get(1)?.lowercase()

    fun isShortLink(url: String): Boolean = host(url)?.let { h -> SHORT_HOSTS.any { h == it || h.endsWith(".$it") } } == true

    fun isBiliHost(url: String): Boolean = host(url)?.let { it == "bilibili.com" || it.endsWith(".bilibili.com") } == true || isShortLink(url)

    /** BV id (or av number) and page from a link, a bare id, or share text. Short links need resolving first. */
    fun parse(text: String): VideoRef? {
        val s = text.trim()
        val page = P_RE.find(s)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it >= 1 }
        BV_RE.find(s)?.let { return VideoRef(it.groupValues[1], page) }
        AV_RE.find(" $s")?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it > 0 }?.let { return VideoRef(av2bv(it), page) }
        return null
    }

    /** Season / bangumi / live links that aren't ordinary videos, for a clearer error. */
    fun unsupportedKind(url: String): String? = when {
        Regex("""/bangumi/play/(ep|ss)\d+""").containsMatchIn(url) -> "番劇／電影"
        host(url)?.startsWith("live.") == true -> "直播"
        Regex("""/opus/\d+|t\.bilibili\.com/\d+""").containsMatchIn(url) -> "動態"
        Regex("""/read/(mobile/)?cv\d+""").containsMatchIn(url) -> "專欄文章"
        else -> null
    }

    // ---- av ⇄ BV (2024 algorithm) ----
    private const val XOR_CODE = 23442827791579L
    private const val MASK_CODE = 2251799813685247L
    private const val MAX_AID = 1L shl 51
    private const val ALPHABET = "FcwAPNKTMug3GV5Lj7EJnHpWsx4tb8haYeviqBz6rkCy12mUSDQX9RdoZf"

    fun av2bv(aid: Long): String {
        val b = "BV1000000000".toCharArray()
        var i = b.size - 1
        var tmp = (MAX_AID or aid) xor XOR_CODE
        while (tmp > 0) { b[i] = ALPHABET[(tmp % 58).toInt()]; tmp /= 58; i-- }
        b[3] = b[9].also { b[9] = b[3] }
        b[4] = b[7].also { b[7] = b[4] }
        return String(b)
    }

    fun bv2av(bvid: String): Long {
        val b = bvid.toCharArray()
        b[3] = b[9].also { b[9] = b[3] }
        b[4] = b[7].also { b[7] = b[4] }
        var tmp = 0L
        for (c in b.drop(3)) tmp = tmp * 58 + ALPHABET.indexOf(c)
        return (tmp and MASK_CODE) xor XOR_CODE
    }

    // ---- WBI signing (x/player/wbi/v2 and friends) ----
    private val MIXIN = intArrayOf(46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35, 27, 43, 5, 49, 33, 9, 42, 19, 29, 28, 14, 39,
        12, 38, 41, 13, 37, 48, 7, 16, 24, 55, 40, 61, 26, 17, 0, 1, 60, 51, 30, 4, 22, 25, 54, 21, 56, 59, 6, 63, 57, 62, 11, 36, 20, 34, 44, 52)

    /** img_key / sub_key from nav's wbi_img URLs (file name without extension). */
    fun wbiKey(url: String): String = url.substringAfterLast('/').substringBefore('.')

    fun mixinKey(imgKey: String, subKey: String): String {
        val raw = imgKey + subKey
        return MIXIN.filter { it < raw.length }.map { raw[it] }.joinToString("").take(32)
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20").replace("%7E", "~").replace("*", "%2A")

    /** Query string with wts and w_rid added, as Bilibili's web player signs it. */
    fun signWbi(params: Map<String, String>, mixinKey: String, wts: Long): String {
        val all = (params + ("wts" to wts.toString())).toSortedMap()
        val q = all.entries.joinToString("&") { (k, v) -> "${enc(k)}=${enc(v.filterNot { it in "!'()*" })}" }
        val md5 = MessageDigest.getInstance("MD5").digest((q + mixinKey).toByteArray()).joinToString("") { "%02x".format(it) }
        return "$q&w_rid=$md5"
    }

    // ---- time ----
    fun clock(sec: Double): String {
        val s = sec.toLong().coerceAtLeast(0)
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
    }

    // ---- subtitles ----
    data class Line(val from: Double, val to: Double, val text: String)

    /** Body of a Bilibili subtitle JSON ({"body":[{"from","to","content"}]}). */
    fun subtitleLines(json: String): List<Line> {
        val body = runCatching { JSONObject(json).optJSONArray("body") }.getOrNull() ?: return emptyList()
        return (0 until body.length()).mapNotNull { i ->
            val o = body.optJSONObject(i) ?: return@mapNotNull null
            val t = o.optString("content").trim().ifBlank { return@mapNotNull null }
            Line(o.optDouble("from", 0.0), o.optDouble("to", 0.0), t)
        }
    }

    data class Track(val lan: String, val name: String, val url: String, val ai: Boolean)

    /** Subtitle tracks from x/player/(wbi/)v2 data.subtitle.subtitles. AI tracks are "ai-zh" etc. */
    fun tracks(data: JSONObject?): List<Track> {
        val arr = data?.optJSONObject("subtitle")?.optJSONArray("subtitles") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val lan = o.optString("lan")
            val url = o.optString("subtitle_url").ifBlank { o.optString("subtitle_url_v2") }.let { if (it.startsWith("//")) "https:$it" else it }
            Track(lan, o.optString("lan_doc").ifBlank { lan }, url, lan.startsWith("ai-") || o.optInt("type", 0) == 1)
        }
    }

    /** Human subtitles beat AI ones; among each, the requested language, then Chinese. */
    fun pickTrack(tracks: List<Track>, lang: String?): Track? {
        val usable = tracks.filter { it.url.isNotBlank() }
        lang?.takeIf { it.isNotBlank() }?.let { l -> usable.firstOrNull { it.lan.equals(l, true) }?.let { return it } }
        fun zh(t: Track) = t.lan.removePrefix("ai-").startsWith("zh")
        return usable.firstOrNull { !it.ai && zh(it) } ?: usable.firstOrNull { !it.ai } ?: usable.firstOrNull { zh(it) } ?: usable.firstOrNull()
    }

    fun linesText(lines: List<Line>): String = lines.joinToString("\n") { "[${clock(it.from)}] ${it.text}" }

    // ---- danmaku ----
    data class Danmaku(val at: Double, val mode: Int, val sentAt: Long, val text: String)

    private val D_RE = Regex("""<d p="([^"]*)">([^<]*)</d>""")

    fun danmaku(xml: String): List<Danmaku> = D_RE.findAll(xml).mapNotNull { m ->
        val p = m.groupValues[1].split(',')
        val text = unescape(m.groupValues[2]).trim().ifBlank { return@mapNotNull null }
        Danmaku(p.getOrNull(0)?.toDoubleOrNull() ?: return@mapNotNull null, p.getOrNull(1)?.toIntOrNull() ?: 1, p.getOrNull(4)?.toLongOrNull() ?: 0L, text)
    }.sortedBy { it.at }.toList()

    private fun unescape(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&#39;", "'").replace("&amp;", "&")

    /** Repeats like 哈哈哈哈 / 2333333 / ！！！ fold together when counting. */
    fun normalize(t: String): String {
        var s = t.trim().lowercase()
        s = s.replace(Regex("""(.)\1{2,}"""), "$1$1$1")
        s = s.replace(Regex("""(..)\1{2,}"""), "$1$1")
        return s
    }

    /** Totals, busiest moments, most repeated lines, and an even time-ordered sample of [limit] lines. */
    fun danmakuSummary(all: List<Danmaku>, durationSec: Double?, limit: Int, text: String? = null, from: Double? = null, to: Double? = null): JSONObject {
        val list = all.filter { d -> (from == null || d.at >= from) && (to == null || d.at < to) && (text == null || d.text.contains(text, true)) }
        val dur = (durationSec ?: list.maxOfOrNull { it.at } ?: 0.0).coerceAtLeast(1.0)
        val bucket = when { dur <= 120 -> 10.0; dur <= 900 -> 30.0; dur <= 3600 -> 60.0; else -> 180.0 }
        val buckets = list.groupBy { (it.at / bucket).toInt() }
        val hot = buckets.entries.sortedByDescending { it.value.size }.take(5).sortedBy { it.key }.map { (k, v) ->
            JSONObject().put("from", clock(k * bucket)).put("to", clock((k + 1) * bucket)).put("count", v.size)
                .put("top", JSONArray(topTexts(v, 5).map { (t, n) -> if (n > 1) "$t ×$n" else t }))
        }
        val sample = if (list.size <= limit) list else (0 until limit).map { list[(it.toLong() * list.size / limit).toInt()] }
        return JSONObject()
            .put("total", list.size)
            .put("bucket_seconds", bucket.toInt())
            .put("per_bucket", JSONArray((0..(dur / bucket).toInt()).map { buckets[it]?.size ?: 0 }))
            .put("hot_moments", JSONArray(hot))
            .put("most_repeated", JSONArray(topTexts(list, 25).filter { it.second > 1 }.map { (t, n) -> JSONObject().put("text", t).put("count", n) }))
            .put("lines", JSONArray(sample.map { "[${clock(it.at)}] ${it.text}" + if (it.mode in 4..5) " (${if (it.mode == 4) "底部" else "頂部"})" else "" }))
            .put("lines_note", if (list.size > limit) "依時間平均抽 ${sample.size}／${list.size} 條；用 from/to 看某一段的全部" else "全部")
    }

    private fun topTexts(list: List<Danmaku>, n: Int): List<Pair<String, Int>> =
        list.groupBy { normalize(it.text) }.map { (_, v) -> v.groupingBy { it.text }.eachCount().maxByOrNull { it.value }!!.key to v.size }
            .sortedByDescending { it.second }.take(n)

    // ---- transcription (OpenAI-compatible verbose_json) ----
    fun transcriptLines(json: String, offset: Double): List<Line> {
        val o = runCatching { JSONObject(json) }.getOrNull() ?: return emptyList()
        val segs = o.optJSONArray("segments")
        if (segs == null || segs.length() == 0) return o.optString("text").trim().ifBlank { null }?.let { listOf(Line(offset, offset, it)) } ?: emptyList()
        return (0 until segs.length()).mapNotNull { i ->
            val s = segs.optJSONObject(i) ?: return@mapNotNull null
            val t = s.optString("text").trim().ifBlank { return@mapNotNull null }
            Line(offset + s.optDouble("start", 0.0), offset + s.optDouble("end", 0.0), t)
        }
    }
}
