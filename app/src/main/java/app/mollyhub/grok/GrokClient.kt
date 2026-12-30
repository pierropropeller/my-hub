package app.mollyhub.grok

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import app.mollyhub.accounts.WebCookies
import app.mollyhub.claude.ClaudeClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class GrokException(msg: String, val status: Int = 0) : IOException(msg)

/**
 * grok.com's own web API with the WebView login cookies. Only the usage dashboard for now.
 * Cloudflare often challenges plain HTTP, so a refused request is retried from a hidden WebView on grok.com.
 */
class GrokClient(private val context: Context) {
    companion object {
        const val ORIGIN = "https://grok.com"
        private const val TAG = "MollyHub"
        private val SESSION_COOKIES = listOf("sso", "sso-rw")

        fun loggedIn() = SESSION_COOKIES.any { WebCookies.value(ORIGIN, it)?.isNotBlank() == true }

        fun logout(done: () -> Unit = {}) = WebCookies.clear(listOf(ORIGIN, "https://accounts.x.ai"), listOf("grok.com", "x.ai"), done)
    }

    private val prefs = context.getSharedPreferences("grok", Context.MODE_PRIVATE)
    private val webLock = Mutex()

    data class Resp(val status: Int, val body: String)

    private fun challenge(r: Resp) = (r.status == 403 || r.status == 503) &&
        (r.body.contains("challenge-platform") || r.body.contains("Just a moment") || r.body.contains("cf-chl", true))

    private fun direct(method: String, path: String, body: String?): Resp {
        val c = (URL(ORIGIN + path).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12_000; readTimeout = 25_000; requestMethod = method
            setRequestProperty("User-Agent", ClaudeClient.userAgent(context))
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Origin", ORIGIN)
            setRequestProperty("Referer", if (path.startsWith("/dashboard")) "$ORIGIN/dashboard" else "$ORIGIN/")
            if (path.startsWith("/dashboard")) setRequestProperty("x-cursor-dashboard-surface", "v2")
            setRequestProperty("Cookie", WebCookies.get(ORIGIN))
        }
        try {
            if (body != null) { c.doOutput = true; c.outputStream.use { it.write(body.toByteArray()) } }
            val code = c.responseCode
            val text = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            return Resp(code, text)
        } finally { c.disconnect() }
    }

    private class Bridge(val out: CompletableDeferred<Resp>) {
        @JavascriptInterface fun done(status: Int, body: String) { out.complete(Resp(status, body)) }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun viaWebView(method: String, path: String, body: String?): Resp = webLock.withLock {
        withContext(Dispatchers.Main) {
            val wv = WebView(context)
            wv.settings.apply { javaScriptEnabled = true; domStorageEnabled = true; userAgentString = ClaudeClient.userAgent(context); blockNetworkImage = true }
            CookieManager.getInstance().setAcceptCookie(true)
            val dm = context.resources.displayMetrics
            wv.measure(View.MeasureSpec.makeMeasureSpec(dm.widthPixels, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(dm.heightPixels, View.MeasureSpec.EXACTLY))
            wv.layout(0, 0, dm.widthPixels, dm.heightPixels)
            var loaded = false
            wv.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String?) { if (url?.startsWith(ORIGIN) == true) loaded = true }
                // Stay on grok.com: a sign-in redirect would mean we're not logged in there.
                override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest) =
                    !request.url.toString().startsWith(ORIGIN)
            }
            val out = CompletableDeferred<Resp>()
            wv.addJavascriptInterface(Bridge(out), "MollyGrok")
            try {
                wv.loadUrl("$ORIGIN/dashboard")
                val start = System.currentTimeMillis()
                while (System.currentTimeMillis() - start < 25_000) {
                    delay(700)
                    if (!loaded) continue
                    val title = CompletableDeferred<String?>()
                    wv.evaluateJavascript("document.title") { title.complete(it) }
                    val t = withTimeoutOrNull(3000) { title.await() }.orEmpty()
                    if (!t.contains("Just a moment", true)) break
                }
                val js = """
                    (function(){
                      fetch(${JSONObject.quote(path)}, { method: ${JSONObject.quote(method)}, credentials: 'include',
                          body: ${if (body == null) "undefined" else JSONObject.quote(body)},
                          headers: { 'content-type': 'application/json', 'accept': 'application/json'${if (path.startsWith("/dashboard")) ", 'x-cursor-dashboard-surface': 'v2'" else ""} } })
                        .then(function(r){ return r.text().then(function(t){ MollyGrok.done(r.status, t); }); })
                        .catch(function(e){ MollyGrok.done(0, String(e)); });
                    })();
                """.trimIndent()
                wv.evaluateJavascript(js, null)
                withTimeoutOrNull(30_000) { out.await() } ?: throw GrokException("grok.com 沒有回應（網頁模式）")
            } finally {
                runCatching { wv.stopLoading(); wv.destroy() }
                CookieManager.getInstance().flush()
            }
        }
    }

    private suspend fun post(path: String, body: String): JSONObject = call("POST", path, body)

    private suspend fun call(method: String, path: String, body: String?): JSONObject = withContext(Dispatchers.IO) {
        if (!loggedIn()) throw GrokException("還沒登入 grok.com", 401)
        val viaWeb = prefs.getBoolean("via_webview", false)
        var r = if (viaWeb) viaWebView(method, path, body) else runCatching { direct(method, path, body) }.getOrElse {
            Log.w(TAG, "grok direct failed: $it"); Resp(0, "")
        }
        if (!viaWeb && r.status !in 200..299) {
            Log.i(TAG, "grok direct got ${r.status}, retrying in WebView")
            r = viaWebView(method, path, body)
            if (r.status in 200..299) prefs.edit().putBoolean("via_webview", true).apply()
        }
        when {
            r.status in 200..299 -> runCatching { JSONObject(r.body.ifBlank { "{}" }) }.getOrElse { throw GrokException("grok.com 回應看不懂") }
            r.status == 401 -> throw GrokException("grok.com 未登入（HTTP 401）", 401)
            else -> throw GrokException("grok.com HTTP ${r.status}", r.status)
        }
    }

    /** The dashboard's plan usage: usagePercent, nextResetTimestampUtc, … */
    suspend fun usage(): JSONObject = post("/dashboard/api/dashboard/get-sand-usage-status", "{}")

    // ── Chats (grok.com's own web API, as the sidebar uses it) ──

    /** One page of chats, newest-modified first: {conversations:[{conversationId,title,starred,createTime,modifyTime,…}], nextPageToken?}. */
    suspend fun chats(pageSize: Int = 60, pageToken: String? = null): JSONObject =
        call("GET", "/rest/app-chat/conversations?pageSize=$pageSize" +
            (pageToken?.let { "&pageToken=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""), null)

    /** Chats CREATED on [date] (phone zone), oldest first; pages until modifyTime is older than that day. */
    suspend fun createdOn(date: java.time.LocalDate, zone: java.time.ZoneId, max: Int = 200): List<JSONObject> {
        val start = date.atStartOfDay(zone).toInstant()
        val end = date.plusDays(1).atStartOfDay(zone).toInstant()
        val picked = mutableListOf<JSONObject>()
        var token: String? = null
        var scanned = 0
        while (scanned < 600 && picked.size < max) {
            val page = chats(60, token)
            val arr = page.optJSONArray("conversations") ?: break
            var older = false
            for (i in 0 until arr.length()) {
                val c = arr.getJSONObject(i); scanned++
                val created = instant(c.optString("createTime"))
                if (created != null && !created.isBefore(start) && created.isBefore(end)) picked += c
                if ((instant(c.optString("modifyTime")) ?: continue).isBefore(start)) older = true
            }
            token = page.optString("nextPageToken").ifBlank { null }
            if (older || token == null || arr.length() == 0) break
        }
        return picked.sortedBy { it.optString("createTime") }
    }

    /** 老大's own messages on the chat's current branch (falls back to every human message if the tree can't be walked). */
    suspend fun myMessages(id: String): List<String> {
        val nodes = call("GET", "/rest/app-chat/conversations/${id.trim()}/response-node?includeThreads=true", null)
            .optJSONArray("responseNodes") ?: return emptyList()
        val ids = (0 until nodes.length()).map { nodes.getJSONObject(it).optString("responseId") }.filter { it.isNotBlank() }
        if (ids.isEmpty()) return emptyList()
        val all = ids.chunked(100).flatMap { part ->
            val r = call("POST", "/rest/app-chat/conversations/${id.trim()}/load-responses", JSONObject().put("responseIds", JSONArray(part)).toString())
            r.optJSONArray("responses")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.orEmpty()
        }
        val byId = all.associateBy { it.optString("responseId") }
        val leaf = all.maxByOrNull { it.optString("createTime") } ?: return emptyList()
        val branch = generateSequence(leaf) { byId[it.optString("parentResponseId")] }.take(5000).toList().reversed()
        val pick = if (branch.size > 1 || all.size <= 1) branch else all
        return pick.filter { it.optString("sender") == "human" }.map { it.optString("message") }
    }

    /** Same request as renaming in the sidebar; grok.com wants starred alongside the title, so pass the chat's current one. */
    suspend fun rename(id: String, title: String, starred: Boolean) {
        call("PUT", "/rest/app-chat/conversations/${id.trim()}", JSONObject().put("title", title).put("starred", starred).toString())
    }

    private fun instant(iso: String) = runCatching { java.time.Instant.parse(iso) }.getOrNull()
}
