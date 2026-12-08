package app.mollyhub.bili

import android.webkit.CookieManager
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.Inflater

class BiliException(msg: String, val code: Int? = null) : IOException(msg)

/**
 * Bilibili web APIs with the login cookies from the app's WebView jar (shared with X / Taobao).
 * Works logged out too; logging in unlocks AI subtitles and higher video qualities.
 */
object BiliClient {
    const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    const val MOBILE_UA = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    private const val API = "https://api.bilibili.com"
    private const val REFERER = "https://www.bilibili.com/"

    private fun cookies(): String {
        val cm = CookieManager.getInstance()
        var c = runCatching { cm.getCookie(API) }.getOrNull().orEmpty()
        if (!c.contains("buvid3=")) {
            // Anonymous device id: without it some APIs answer -352 (risk control).
            runCatching {
                val d = getJson("$API/x/frontend/finger/spi", cookie = c).optJSONObject("data")
                d?.optString("b_3")?.ifBlank { null }?.let { cm.setCookie("https://www.bilibili.com", "buvid3=$it; Domain=.bilibili.com; Path=/; Max-Age=31536000") }
                d?.optString("b_4")?.ifBlank { null }?.let { cm.setCookie("https://www.bilibili.com", "buvid4=$it; Domain=.bilibili.com; Path=/; Max-Age=31536000") }
                cm.flush()
            }
            c = runCatching { cm.getCookie(API) }.getOrNull().orEmpty()
        }
        return c
    }

    fun open(url: String, cookie: String? = null, ua: String = UA, follow: Boolean = true) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 12_000; readTimeout = 25_000; instanceFollowRedirects = follow
        setRequestProperty("User-Agent", ua)
        setRequestProperty("Referer", REFERER)
        setRequestProperty("Origin", "https://www.bilibili.com")
        setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9")
        cookie?.takeIf { it.isNotBlank() }?.let { setRequestProperty("Cookie", it) }
    }

    private fun getJson(url: String, cookie: String?): JSONObject {
        val c = open(url, cookie)
        try {
            val code = c.responseCode
            val body = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code >= 400) throw BiliException("B站回應 HTTP $code")
            return runCatching { JSONObject(body) }.getOrElse { throw BiliException("B站回應不是 JSON") }
        } finally { c.disconnect() }
    }

    /** GET an api.bilibili.com JSON endpoint; throws on a non-zero code. Returns the whole object. */
    fun api(pathAndQuery: String): JSONObject {
        val o = getJson(if (pathAndQuery.startsWith("http")) pathAndQuery else API + pathAndQuery, cookies())
        val code = o.optInt("code", 0)
        if (code != 0) throw BiliException(message(code, o.optString("message")), code)
        return o
    }

    private fun message(code: Int, msg: String) = when (code) {
        -404, 62002, 62004 -> "影片不存在、已刪除或只限部分人看（$code）"
        -403 -> "沒有權限看（可能要登入或大會員）"
        -352, -412 -> "B站風控擋了這次請求（$code），過一陣再試"
        -101 -> "未登入"
        87008 -> "充電專屬影片，要先充電"
        else -> "B站錯誤 $code ${msg.take(60)}"
    }

    // ---- WBI ----
    @Volatile private var wbi: Pair<String, Long>? = null

    private fun mixinKey(): String {
        wbi?.takeIf { System.currentTimeMillis() - it.second < 3_600_000 }?.let { return it.first }
        val d = getJson("$API/x/web-interface/nav", cookies()).optJSONObject("data")?.optJSONObject("wbi_img")
            ?: throw BiliException("拿不到 WBI key")
        val k = BiliParse.mixinKey(BiliParse.wbiKey(d.optString("img_url")), BiliParse.wbiKey(d.optString("sub_url")))
        wbi = k to System.currentTimeMillis()
        return k
    }

    fun apiWbi(path: String, params: Map<String, String>): JSONObject =
        api("$path?" + BiliParse.signWbi(params, mixinKey(), System.currentTimeMillis() / 1000))

    // ---- links ----
    /** Follows b23.tv / bili2233.cn short links to the video page; returns the final URL. */
    fun resolveShort(url: String): String {
        var u = url
        repeat(6) {
            if (!BiliParse.isShortLink(u) && BiliParse.parse(u) != null) return u
            val c = open(u, ua = MOBILE_UA, follow = false)
            try {
                val loc = c.getHeaderField("Location")
                if (c.responseCode in 300..399 && !loc.isNullOrBlank()) u = URL(URL(u), loc).toString() else return u
            } finally { c.disconnect() }
        }
        return u
    }

    // ---- account ----
    fun loggedIn(): Boolean = runCatching { CookieManager.getInstance().getCookie(API) }.getOrNull().orEmpty()
        .split(';').any { it.trim().startsWith("SESSDATA=") && it.trim().length > "SESSDATA=".length }

    /** Logged-in user's (name, avatar url, mid) or null. */
    fun me(): Triple<String, String?, Long>? {
        val d = getJson("$API/x/web-interface/nav", cookies()).optJSONObject("data") ?: return null
        if (!d.optBoolean("isLogin")) return null
        return Triple(d.optString("uname"), d.optString("face").ifBlank { null }, d.optLong("mid"))
    }

    // ---- content ----
    fun text(url: String): String {
        val c = open(if (url.startsWith("//")) "https:$url" else url)
        try {
            if (c.responseCode != 200) throw BiliException("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }

    /** Danmaku XML for a cid (the server sends it raw-deflated). */
    fun danmakuXml(cid: Long): String {
        val c = open("$API/x/v1/dm/list.so?oid=$cid", cookies())
        try {
            if (c.responseCode != 200) throw BiliException("彈幕 HTTP ${c.responseCode}")
            val bytes = c.inputStream.use { it.readBytes() }
            return inflate(bytes).toString(Charsets.UTF_8)
        } finally { c.disconnect() }
    }

    private fun inflate(b: ByteArray): ByteArray {
        if (b.isNotEmpty() && b[0] == '<'.code.toByte()) return b
        for (nowrap in listOf(true, false)) {
            runCatching {
                val inf = Inflater(nowrap).apply { setInput(b) }
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                while (!inf.finished()) {
                    val n = inf.inflate(buf)
                    if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break
                    out.write(buf, 0, n)
                }
                inf.end()
                if (out.size() > 0) return out.toByteArray()
            }
        }
        return b
    }

    /** Downloads [url] (Bilibili CDN needs the Referer) into [to], max [max] bytes. */
    fun downloadTo(url: String, to: File, max: Long, progress: (Long, Long) -> Unit = { _, _ -> }) {
        val c = open(url)
        val tmp = File(to.parentFile, to.name + ".part")
        try {
            c.readTimeout = 60_000
            if (c.responseCode !in 200..299) throw BiliException("下載 HTTP ${c.responseCode}")
            val total = c.contentLengthLong
            if (total > max) throw BiliException("檔案太大（${total / 1_000_000} MB）")
            var n = 0L
            c.inputStream.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(128 * 1024)
                    while (true) {
                        val r = input.read(buf); if (r < 0) break
                        n += r; if (n > max) throw BiliException("檔案太大")
                        out.write(buf, 0, r)
                        progress(n, total)
                    }
                }
            }
            if (n == 0L) throw BiliException("下載到空檔")
            to.delete()
            if (!tmp.renameTo(to)) throw IOException("rename failed")
        } finally { c.disconnect(); tmp.delete() }
    }
}
