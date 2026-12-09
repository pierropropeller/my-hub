package app.mollyhub.taobao

import android.util.Log
import android.webkit.CookieManager
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Talks to Taobao directly with the login cookies from the WebView jar, so no page (and no
 * "open the Taobao app" redirect) is involved. Requests are signed the way Taobao's H5 pages sign them.
 */
object TaobaoApi {
    private const val UA = TaobaoLoginActivity.UA
    private const val APP_KEY = "12574478"
    private const val H5API = "https://h5api.m.taobao.com"

    data class Resolved(val itemId: String?, val url: String, val price: String?)

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 12_000; readTimeout = 20_000; instanceFollowRedirects = false
        setRequestProperty("User-Agent", UA)
        setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9")
        CookieManager.getInstance().getCookie(url)?.let { setRequestProperty("Cookie", it) }
    }

    private fun keepCookies(url: String, c: HttpURLConnection) {
        val cm = CookieManager.getInstance()
        c.headerFields.filterKeys { it.equals("Set-Cookie", true) }.values.flatten().forEach { cm.setCookie(url, it) }
        cm.flush()
    }

    /** e.tb.cn / m.tb.cn short link → item id (+ the price shown when it was shared), following redirects and the JS-redirect page. */
    fun resolve(url: String): Resolved {
        TaobaoParse.itemId(url)?.let { return Resolved(it, url, TaobaoParse.priceFromLink(url)) }
        var u = url
        var price: String? = TaobaoParse.priceFromLink(url)
        repeat(5) {
            val c = open(u)
            try {
                val code = c.responseCode
                keepCookies(u, c)
                val loc = c.getHeaderField("Location")
                if (code in 300..399 && !loc.isNullOrBlank()) {
                    u = URL(URL(u), loc).toString()
                } else {
                    val body = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                    val next = TaobaoParse.redirectInPage(body) ?: return Resolved(TaobaoParse.itemId(body), u, price ?: TaobaoParse.priceFromLink(body))
                    u = next
                }
                price = price ?: TaobaoParse.priceFromLink(u)
                TaobaoParse.itemId(u)?.let { return Resolved(it, u, price) }
            } finally { c.disconnect() }
        }
        return Resolved(TaobaoParse.itemId(u), u, price)
    }

    /** Raw mtop answer (JSON text) for [api] with [data]; retries once after Taobao hands out a fresh `_m_h5_tk`. */
    fun mtop(api: String, data: JSONObject, v: String = "1.0"): String {
        var last = ""
        repeat(2) {
            val token = CookieManager.getInstance().getCookie(H5API)?.let { Regex("""(?:^|;\s*)_m_h5_tk=([^_;]+)""").find(it)?.groupValues?.get(1) }.orEmpty()
            val t = System.currentTimeMillis().toString()
            val d = data.toString()
            val sign = TaobaoParse.sign(token, t, APP_KEY, d)
            val url = "$H5API/h5/$api/$v/?jsv=2.7.2&appKey=$APP_KEY&t=$t&sign=$sign&api=$api&v=$v&type=originaljson&dataType=json&timeout=20000" +
                "&data=" + URLEncoder.encode(d, "UTF-8")
            val c = open(url).apply {
                setRequestProperty("Referer", "https://main.m.taobao.com/")
                setRequestProperty("Origin", "https://main.m.taobao.com")
            }
            try {
                val code = c.responseCode
                keepCookies(H5API, c)
                last = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            } finally { c.disconnect() }
            if (!Regex("FAIL_SYS_TOKEN_EMPTY|FAIL_SYS_TOKEN_EXOIRED|FAIL_SYS_TOKEN_EXPIRED|FAIL_SYS_ILLEGAL_ACCESS").containsMatchIn(last.take(400))) return last
            Log.i("MollyHub", "taobao mtop token refresh: ${last.take(200)}")
        }
        return last
    }

    /** Visits the mobile home page first, like a person would (sets the usual site cookies). */
    fun warmUp() {
        val u = "https://main.m.taobao.com/"
        val c = open(u)
        try { c.responseCode; keepCookies(u, c); c.inputStream.use { it.readBytes() } } finally { c.disconnect() }
    }

    /** The older detail API. Taobao points H5 callers here (feature.degradeToOldMtop) when the new one answers without item data. */
    fun oldDetail(itemId: String): String = mtop("mtop.taobao.detail.getdetail", JSONObject().put("itemNumId", itemId), "6.0")

    fun detail(itemId: String): String = mtop("mtop.taobao.detail.data.get", JSONObject()
        .put("id", itemId).put("itemNumId", itemId).put("detail_v", "3.3.2")
        .put("exParams", JSONObject().put("id", itemId).toString()))
}
