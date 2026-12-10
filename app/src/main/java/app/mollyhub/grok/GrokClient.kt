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

    private fun direct(path: String, body: String): Resp {
        val c = (URL(ORIGIN + path).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12_000; readTimeout = 25_000; requestMethod = "POST"
            setRequestProperty("User-Agent", ClaudeClient.userAgent(context))
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Origin", ORIGIN)
            setRequestProperty("Referer", "$ORIGIN/dashboard")
            setRequestProperty("x-cursor-dashboard-surface", "v2")
            setRequestProperty("Cookie", WebCookies.get(ORIGIN))
        }
        try {
            c.doOutput = true; c.outputStream.use { it.write(body.toByteArray()) }
            val code = c.responseCode
            val text = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            return Resp(code, text)
        } finally { c.disconnect() }
    }

    private class Bridge(val out: CompletableDeferred<Resp>) {
        @JavascriptInterface fun done(status: Int, body: String) { out.complete(Resp(status, body)) }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun viaWebView(path: String, body: String): Resp = webLock.withLock {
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
                      fetch(${JSONObject.quote(path)}, { method: 'POST', credentials: 'include', body: ${JSONObject.quote(body)},
                          headers: { 'content-type': 'application/json', 'accept': 'application/json', 'x-cursor-dashboard-surface': 'v2' } })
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

    private suspend fun post(path: String, body: String): JSONObject = withContext(Dispatchers.IO) {
        if (!loggedIn()) throw GrokException("還沒登入 grok.com", 401)
        val viaWeb = prefs.getBoolean("via_webview", false)
        var r = if (viaWeb) viaWebView(path, body) else runCatching { direct(path, body) }.getOrElse {
            Log.w(TAG, "grok direct failed: $it"); Resp(0, "")
        }
        if (!viaWeb && r.status !in 200..299) {
            Log.i(TAG, "grok direct got ${r.status}, retrying in WebView")
            r = viaWebView(path, body)
            if (r.status in 200..299) prefs.edit().putBoolean("via_webview", true).apply()
        }
        when {
            r.status in 200..299 -> runCatching { JSONObject(r.body) }.getOrElse { throw GrokException("grok.com 回應看不懂") }
            r.status == 401 -> throw GrokException("grok.com 未登入（HTTP 401）", 401)
            else -> throw GrokException("grok.com HTTP ${r.status}", r.status)
        }
    }

    /** The dashboard's plan usage: usagePercent, nextResetTimestampUtc, … */
    suspend fun usage(): JSONObject = post("/dashboard/api/dashboard/get-sand-usage-status", "{}")
}
