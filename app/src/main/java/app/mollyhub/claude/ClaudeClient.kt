package app.mollyhub.claude

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import app.mollyhub.accounts.AccountProfiles
import app.mollyhub.accounts.WebCookies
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

class ClaudeException(msg: String, val status: Int = 0) : IOException(msg)

/**
 * claude.ai's own web API (the one the site calls), with the login cookies from MollyHub's WebView jar.
 * Requests go straight over HTTP; if Cloudflare answers with a challenge page instead, the same request
 * is made by a hidden WebView sitting on claude.ai (a real browser, same cookies).
 */
class ClaudeClient(private val context: Context) {
    /** Chats the app read before (rename page, day view); rename/delete keep it in step. */
    val cache by lazy { ClaudeCache(context) }

    companion object {
        const val ORIGIN = "https://claude.ai"
        private const val TAG = "MollyHub"

        fun loggedIn() = WebCookies.value(ORIGIN, "sessionKey")?.isNotBlank() == true

        /** The phone's own Chrome UA without the WebView marker (Google sign-in refuses "; wv"). */
        fun userAgent(context: Context): String = runCatching { WebSettings.getDefaultUserAgent(context) }.getOrDefault(
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
        ).replace("; wv)", ")").replace(Regex(""" Version/\d+\.\d+"""), "")
    }

    private val prefs = context.getSharedPreferences("claude_ai", Context.MODE_PRIVATE)
    private val webLock = Mutex()

    data class Resp(val status: Int, val body: String)

    private fun challenge(r: Resp) = (r.status == 403 || r.status == 503) &&
        (r.body.contains("challenge-platform") || r.body.contains("Just a moment") || r.body.contains("cf-chl", true))

    private fun direct(method: String, path: String, body: String?): Resp {
        val c = (URL(ORIGIN + path).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12_000; readTimeout = 25_000; requestMethod = method
            setRequestProperty("User-Agent", userAgent(context))
            setRequestProperty("Accept", "*/*")
            setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Origin", ORIGIN)
            setRequestProperty("Referer", "$ORIGIN/chats")
            setRequestProperty("anthropic-client-platform", "web_claude_ai")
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

    /** Runs fetch() from a hidden WebView on claude.ai, so Cloudflare sees a real browser. */
    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun viaWebView(method: String, path: String, body: String?): Resp = webLock.withLock {
        withContext(Dispatchers.Main) {
            val wv = WebView(context)
            wv.settings.apply { javaScriptEnabled = true; domStorageEnabled = true; userAgentString = userAgent(context); blockNetworkImage = true }
            CookieManager.getInstance().setAcceptCookie(true)
            val dm = context.resources.displayMetrics
            wv.measure(View.MeasureSpec.makeMeasureSpec(dm.widthPixels, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(dm.heightPixels, View.MeasureSpec.EXACTLY))
            wv.layout(0, 0, dm.widthPixels, dm.heightPixels)
            var loaded = false
            wv.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String?) { if (url?.startsWith(ORIGIN) == true) loaded = true }
            }
            val out = CompletableDeferred<Resp>()
            wv.addJavascriptInterface(Bridge(out), "MollyClaude")
            try {
                wv.loadUrl("$ORIGIN/robots.txt")
                val start = System.currentTimeMillis()
                // Wait for the page (and any Cloudflare check) to settle on claude.ai.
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
                      var o = { method: ${JSONObject.quote(method)}, credentials: 'include',
                                headers: { 'content-type': 'application/json', 'anthropic-client-platform': 'web_claude_ai' } };
                      ${if (body != null) "o.body = ${JSONObject.quote(body)};" else ""}
                      fetch(${JSONObject.quote(path)}, o)
                        .then(function(r){ return r.text().then(function(t){ MollyClaude.done(r.status, t); }); })
                        .catch(function(e){ MollyClaude.done(0, String(e)); });
                    })();
                """.trimIndent()
                wv.evaluateJavascript(js, null)
                withTimeoutOrNull(30_000) { out.await() } ?: throw ClaudeException("claude.ai 沒有回應（網頁模式）")
            } finally {
                runCatching { wv.stopLoading(); wv.destroy() }
                CookieManager.getInstance().flush()
            }
        }
    }

    private suspend fun call(method: String, path: String, body: String? = null): Resp = withContext(Dispatchers.IO) {
        if (!loggedIn()) throw ClaudeException("還沒登入 claude.ai：到 MollyHub 設定 › 帳號 › 帳號管理 登入", 401)
        val viaWeb = prefs.getBoolean("via_webview", false)
        var r = if (viaWeb) viaWebView(method, path, body) else runCatching { direct(method, path, body) }.getOrElse {
            Log.w(TAG, "claude.ai direct failed: $it"); Resp(0, "")
        }
        if (!viaWeb && (r.status == 0 || challenge(r))) {
            Log.i(TAG, "claude.ai direct got ${r.status}, retrying in WebView")
            r = viaWebView(method, path, body)
            if (r.status in 200..299) prefs.edit().putBoolean("via_webview", true).apply()
        }
        when {
            r.status in 200..299 -> r
            r.status == 401 || r.status == 403 && !challenge(r) ->
                throw ClaudeException("claude.ai 說未登入或沒權限（HTTP ${r.status}）：可能要重新登入", r.status)
            r.status == 404 -> throw ClaudeException("claude.ai 找不到（HTTP 404）：對話 id 對嗎？", 404)
            r.status == 429 -> throw ClaudeException("claude.ai 說太頻繁（HTTP 429），等一下再試", 429)
            else -> throw ClaudeException("claude.ai HTTP ${r.status} ${r.body.take(160)}", r.status)
        }
    }

    private suspend fun getJson(path: String): Any = call("GET", path).body.trim().let {
        if (it.startsWith("[")) JSONArray(it) else JSONObject(it)
    }

    /** The organization chats live in: the site's lastActiveOrg cookie, else the first org that can chat. */
    suspend fun orgId(): String {
        WebCookies.value(ORIGIN, "lastActiveOrg")?.takeIf { it.length >= 32 }?.let { return it }
        prefs.getString("org", null)?.let { return it }
        val orgs = getJson("/api/organizations") as? JSONArray ?: throw ClaudeException("讀不到 claude.ai 組織")
        val list = (0 until orgs.length()).mapNotNull { orgs.optJSONObject(it) }
        val pick = list.firstOrNull { o -> o.optJSONArray("capabilities")?.let { c -> (0 until c.length()).any { c.optString(it) == "chat" } } == true }
            ?: list.firstOrNull() ?: throw ClaudeException("claude.ai 帳號沒有組織")
        return pick.getString("uuid").also { prefs.edit().putString("org", it).apply() }
    }

    /** One page of conversations, most recently updated first. Returns (items, has_more). */
    suspend fun list(limit: Int, offset: Int): Pair<List<JSONObject>, Boolean> {
        val o = getJson("/api/organizations/${orgId()}/chat_conversations_v2?limit=$limit&offset=$offset&archived=false&light_settings=true&short_summaries=true")
        val (arr, more) = when (o) {
            is JSONObject -> (o.optJSONArray("data") ?: JSONArray()) to o.optBoolean("has_more")
            is JSONArray -> o to (o.length() >= limit)
            else -> JSONArray() to false
        }
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) } to more
    }

    /** Every chat created on [date] in [zone], oldest first (the list is newest-updated first, so stop once updates fall before the day). */
    suspend fun createdOn(date: java.time.LocalDate, zone: java.time.ZoneId, startOffset: Int = 0, max: Int = 200): List<JSONObject> {
        val start = date.atStartOfDay(zone).toOffsetDateTime()
        val picked = mutableListOf<JSONObject>()
        var offset = startOffset
        var scanned = 0
        while (true) {
            val (items, more) = list(50, offset)
            offset += items.size; scanned += items.size
            for (item in items) if (ClaudeTitles.localDate(item.optString("created_at"), zone) == date) picked += item
            val oldest = items.lastOrNull()?.optString("updated_at")?.let { ClaudeTitles.parseIso(it) }
            if (!more || items.isEmpty() || (oldest != null && oldest.isBefore(start)) || scanned >= 500 || picked.size >= max) break
        }
        return picked.sortedBy { it.optString("created_at") }
    }

    /** The whole conversation (current branch) with its messages. */
    suspend fun conversation(uuid: String): JSONObject =
        getJson("/api/organizations/${orgId()}/chat_conversations/${uuid.trim()}?tree=False&rendering_mode=messages&render_all_tools=true") as JSONObject

    suspend fun rename(uuid: String, name: String) {
        call("PUT", "/api/organizations/${orgId()}/chat_conversations/${uuid.trim()}", JSONObject().put("name", name).toString())
        runCatching { cache.rename(uuid.trim(), name) }
        app.mollyhub.ui.nav.ClaudeDayIndex.renamed(uuid.trim(), name)
    }

    /** Deletes a chat for good (claude.ai has no trash). The site sends the chat's fields as the body; uuid is enough. */
    suspend fun delete(uuid: String) {
        val id = uuid.trim()
        call("DELETE", "/api/organizations/${orgId()}/chat_conversations/$id", JSONObject().put("uuid", id).toString())
        runCatching { cache.remove(id) }
        // The 對話 day list drops it straight away, no refetch.
        app.mollyhub.ui.nav.ClaudeDayIndex.forget(id)
    }

    /** The site's usage page data: five_hour / seven_day { utilization, resets_at }. */
    suspend fun usage(): JSONObject = getJson("/api/organizations/${orgId()}/usage?via=plan") as JSONObject

    /** Name / email for the account card. */
    suspend fun refreshProfile() {
        if (!loggedIn()) return
        runCatching {
            val a = getJson("/api/account") as JSONObject
            val name = a.optString("display_name").ifBlank { a.optString("full_name") }.ifBlank { null }
            AccountProfiles(context).put(AccountProfiles.CLAUDE, "name" to name, "email" to a.optString("email_address").ifBlank { null })
        }.onFailure { Log.w(TAG, "claude.ai profile: $it") }
    }

    fun logout(done: () -> Unit = {}) {
        WebCookies.clear(listOf(ORIGIN, "https://www.claude.ai"), listOf("claude.ai"), done)
        prefs.edit().clear().apply()
        AccountProfiles(context).forget(AccountProfiles.CLAUDE)
    }

    /** Sets the session cookie by hand (copied from a desktop browser), for when the in-app login can't finish. */
    fun setSessionKey(key: String) {
        val k = key.trim().removePrefix("sessionKey=").substringBefore(';').trim()
        if (k.isBlank()) return
        val cm = CookieManager.getInstance()
        cm.setCookie(ORIGIN, "sessionKey=$k; Domain=.claude.ai; Path=/; Secure; HttpOnly; Max-Age=2592000")
        cm.flush()
        prefs.edit().remove("org").apply()
    }
}
