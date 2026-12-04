package app.mollyhub.web

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.util.Collections

/** One network response (fetch / XHR / WebSocket message) or embedded page blob. */
data class WebPart(val index: Int, val kind: String, val method: String, val url: String, val status: Int, val type: String, val body: String) {
    fun toJson() = JSONObject().put("i", index).put("kind", kind).put("method", method).put("url", url)
        .put("status", status).put("type", type).put("body", body)

    companion object {
        fun from(o: JSONObject) = WebPart(o.optInt("i"), o.optString("kind"), o.optString("method"), o.optString("url"),
            o.optInt("status"), o.optString("type"), o.optString("body"))
    }
}

data class WebCaptureResult(
    val id: String, val requestedUrl: String, val finalUrl: String, val title: String,
    val startedAt: Long, val durationMs: Long, val endReason: String, val mode: String, val source: String,
    val parts: List<WebPart>, val pageText: String, val embedded: List<WebPart>,
) {
    fun meta() = JSONObject().put("id", id).put("requested_url", requestedUrl).put("final_url", finalUrl).put("title", title)
        .put("started_at", startedAt).put("duration_ms", durationMs).put("end_reason", endReason).put("mode", mode).put("source", source)
        .put("responses", parts.size).put("page_text_chars", pageText.length).put("embedded", embedded.size)

    fun toJson() = meta().put("parts", JSONArray().apply { parts.forEach { put(it.toJson()) } })
        .put("page_text", pageText).put("embedded_parts", JSONArray().apply { embedded.forEach { put(it.toJson()) } })

    companion object {
        fun from(o: JSONObject): WebCaptureResult {
            fun list(a: JSONArray?) = (0 until (a?.length() ?: 0)).map { WebPart.from(a!!.getJSONObject(it)) }
            return WebCaptureResult(o.getString("id"), o.optString("requested_url"), o.optString("final_url"), o.optString("title"),
                o.optLong("started_at"), o.optLong("duration_ms"), o.optString("end_reason"), o.optString("mode"), o.optString("source"),
                list(o.optJSONArray("parts")), o.optString("page_text"), list(o.optJSONArray("embedded_parts")))
        }
    }
}

/**
 * Opens any page in a hidden WebView and records every data response the page's own JavaScript
 * loads (fetch, XHR, WebSocket), plus the rendered text and embedded JSON at the end.
 * No per-site parsing: whoever reads it (Claude) makes sense of the raw data.
 */
class WebCapturer(private val context: Context) {
    companion object {
        const val UA = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        private const val MAX_BODY = 3_000_000
        private const val MAX_PARTS = 150

        private val HOOK = """
            (function(){
              if (window.__mhWeb) return; window.__mhWeb = 1;
              var MAX = $MAX_BODY;
              function abs(u){ try { return new URL(String(u), location.href).href; } catch(e) { return String(u); } }
              function send(k, m, u, s, ct, t){
                try { if (typeof t !== 'string' || !t) return; if (t.length > MAX) t = t.slice(0, MAX);
                  MollyHubWeb.onResp(k, String(m || 'GET'), String(u || ''), s | 0, String(ct || ''), t); } catch(e) {}
              }
              var skip = /image|font|video|audio|css|octet-stream|protobuf|wasm|javascript|ecmascript/i;
              var of = window.fetch;
              if (of) window.fetch = function(i, o){
                var p = of.apply(this, arguments);
                try {
                  var u = abs(typeof i === 'string' ? i : (i && i.url) || i);
                  var m = (o && o.method) || (i && i.method) || 'GET';
                  p.then(function(r){
                    try { var ct = r.headers.get('content-type') || ''; if (skip.test(ct)) return;
                      r.clone().text().then(function(t){ send('fetch', m, u, r.status, ct, t); }).catch(function(){}); } catch(e) {}
                  }).catch(function(){});
                } catch(e) {}
                return p;
              };
              var X = XMLHttpRequest.prototype, oo = X.open, os = X.send;
              X.open = function(m, u){ this.__mhM = m; this.__mhU = abs(u); return oo.apply(this, arguments); };
              X.send = function(){
                var x = this;
                this.addEventListener('load', function(){
                  try {
                    var ct = x.getResponseHeader('content-type') || ''; if (skip.test(ct)) return;
                    var t = (x.responseType === '' || x.responseType === 'text') ? x.responseText
                          : (x.responseType === 'json' ? JSON.stringify(x.response) : null);
                    send('xhr', x.__mhM, x.__mhU, x.status, ct, t);
                  } catch(e) {}
                });
                return os.apply(this, arguments);
              };
              var W = window.WebSocket;
              if (W) {
                var NW = function(u, p){
                  var ws = (p === undefined) ? new W(u) : new W(u, p);
                  try { ws.addEventListener('message', function(e){ if (typeof e.data === 'string') send('ws', 'WS', abs(u), 0, '', e.data); }); } catch(e) {}
                  return ws;
                };
                NW.prototype = W.prototype; NW.CONNECTING = 0; NW.OPEN = 1; NW.CLOSING = 2; NW.CLOSED = 3;
                window.WebSocket = NW;
              }
            })();
        """.trimIndent()

        private val SCROLL = """
            (function(){
              var se = document.scrollingElement || document.documentElement;
              var before = Math.round(window.scrollY);
              window.scrollBy(0, Math.max(500, Math.floor(window.innerHeight * 0.9)));
              // Also scroll inner scrollable panes (menu lists often live in one).
              var els = document.querySelectorAll('div,section,main,ul');
              for (var k = 0; k < els.length && k < 4000; k++) {
                var e = els[k];
                if (e.scrollHeight > e.clientHeight + 40 && e.clientHeight > 150) {
                  var st = getComputedStyle(e).overflowY;
                  if (st === 'auto' || st === 'scroll') e.scrollTop += Math.max(400, e.clientHeight * 0.9);
                }
              }
              return JSON.stringify({ ready: document.readyState, y: Math.round(window.scrollY), moved: Math.round(window.scrollY) !== before,
                h: se.scrollHeight, vh: window.innerHeight, href: location.href });
            })()
        """.trimIndent()

        private val EXTRACT = """
            (function(){
              var r = { title: document.title || '', href: location.href, text: '', embedded: [] };
              try { r.text = (document.body && document.body.innerText || '').slice(0, 400000); } catch(e) {}
              try {
                var ss = document.querySelectorAll('script[type*="json"], script#__NEXT_DATA__, script#__NUXT_DATA__');
                for (var k = 0; k < ss.length && k < 30; k++) {
                  var t = ss[k].textContent || '';
                  if (t.length > 20) r.embedded.push({ name: 'script' + (ss[k].id ? '#' + ss[k].id : '') + '[' + (ss[k].type || '') + ']', body: t.slice(0, 2000000) });
                }
              } catch(e) {}
              var names = ['__NUXT__', '__INITIAL_STATE__', '__PRELOADED_STATE__', '__APOLLO_STATE__', '__NEXT_DATA__', '__remixContext', 'initialState'];
              for (var n = 0; n < names.length; n++) {
                try { var v = window[names[n]]; if (v && typeof v === 'object') { var s = JSON.stringify(v); if (s && s.length > 20) r.embedded.push({ name: 'window.' + names[n], body: s.slice(0, 2000000) }); } } catch(e) {}
              }
              return JSON.stringify(r);
            })()
        """.trimIndent()
    }

    private class Bridge(val parts: MutableList<WebPart>, val seen: MutableSet<Int>, val lastAt: LongArray) {
        @JavascriptInterface
        fun onResp(kind: String, method: String, url: String, status: Int, type: String, body: String) {
            if (WebTrim.isNoiseUrl(url)) return
            val isJson = WebTrim.jsonPayload(body) != null
            val textish = type.contains("html", true) || type.contains("text/plain", true) || type.contains("xml", true)
            if (!isJson && !(textish && body.length < 500_000)) return
            if (!seen.add((url + "\u0000" + body).hashCode())) return
            synchronized(parts) {
                if (parts.size >= MAX_PARTS) return
                parts.add(WebPart(parts.size, kind, method.uppercase(), url, status, if (isJson) "json" else type.substringBefore(';').ifBlank { "text" }, body))
            }
            lastAt[0] = System.currentTimeMillis()
        }
    }

    fun canRunHidden() = Settings.canDrawOverlays(context)

    @SuppressLint("SetJavaScriptEnabled")
    /** [afterLoadJs] runs once when the page first looks loaded; it may report extra data via `MollyHubWeb.onResp`. */
    suspend fun run(id: String, url: String, maxMillis: Long, scroll: Boolean, source: String, afterLoadJs: String? = null): WebCaptureResult = withContext(Dispatchers.Main) {
        val parts = Collections.synchronizedList(mutableListOf<WebPart>())
        val lastAt = longArrayOf(System.currentTimeMillis())
        val wv = WebView(context)
        wv.settings.apply {
            javaScriptEnabled = true; domStorageEnabled = true; userAgentString = UA
            loadsImagesAutomatically = false; blockNetworkImage = true; mediaPlaybackRequiresUserGesture = true
            @Suppress("DEPRECATION") databaseEnabled = true
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
        wv.addJavascriptInterface(Bridge(parts, Collections.synchronizedSet(HashSet()), lastAt), "MollyHubWeb")
        val startScript = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        if (startScript) WebViewCompat.addDocumentStartJavaScript(wv, HOOK, setOf("*"))
        var finished = 0L
        var lastHttpUrl = url
        wv.webViewClient = object : WebViewClient() {
            // Shopping sites try to wake their app (intent://, tbopen://…); stay on the page instead.
            override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest): Boolean {
                val u = request.url.toString()
                if (!WebTrim.isWebUrl(u)) { Log.i("MollyHub", "web capture blocked app link ${u.take(120)}"); return true }
                if (request.isForMainFrame) lastHttpUrl = u
                return false
            }
            override fun onPageStarted(view: WebView, u: String?, favicon: android.graphics.Bitmap?) {
                finished = 0L
                if (u != null && WebTrim.isWebUrl(u)) lastHttpUrl = u
                if (!startScript) view.evaluateJavascript(HOOK, null)
            }
            override fun onPageFinished(view: WebView, u: String?) { finished = System.currentTimeMillis() }
        }
        val wm = context.getSystemService(WindowManager::class.java)
        val dm = context.resources.displayMetrics
        val overlay = canRunHidden()
        if (overlay) {
            val lp = WindowManager.LayoutParams(dm.widthPixels, dm.heightPixels, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START; alpha = 0f }
            wm.addView(wv, lp)
        } else {
            // No overlay permission: run detached with a fake size. Loads and runs JS; scrolling may do less.
            wv.measure(View.MeasureSpec.makeMeasureSpec(dm.widthPixels, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(dm.heightPixels, View.MeasureSpec.EXACTLY))
            wv.layout(0, 0, dm.widthPixels, dm.heightPixels)
        }
        val start = System.currentTimeMillis()
        var reason = "time_limit"
        try {
            wv.loadUrl(url)
            var bottomTicks = 0
            var afterRan = afterLoadJs == null
            while (System.currentTimeMillis() - start < maxMillis) {
                delay(1200)
                val now = System.currentTimeMillis()
                val j = evalJson(wv, if (scroll) SCROLL else "(function(){return JSON.stringify({ready:document.readyState,moved:false})})()")
                val ready = finished > 0 || j?.optString("ready") == "complete"
                if (ready && !afterRan && now - start > 2500) {
                    afterRan = true; lastAt[0] = now
                    wv.evaluateJavascript(afterLoadJs!!) { Log.i("MollyHub", "web capture after-load: $it") }
                    continue
                }
                if (j != null && !j.optBoolean("moved")) bottomTicks++ else bottomTicks = 0
                // Loaded, at the bottom (or not scrolling), and nothing new arrived for ~4 s, at least 6 s in.
                if (ready && bottomTicks >= 3 && now - lastAt[0] > 4000 && now - start > 6000) { reason = "settled"; break }
            }
            val ex = evalJson(wv, EXTRACT, 8000)
            val emb = ex?.optJSONArray("embedded")
            val embedded = (0 until (emb?.length() ?: 0)).map { k ->
                val o = emb!!.getJSONObject(k)
                WebPart(k, "embedded", "", o.optString("name"), 0, if (WebTrim.jsonPayload(o.optString("body")) != null) "json" else "text", o.optString("body"))
            }
            WebCaptureResult(id, url, ex?.optString("href")?.takeIf { WebTrim.isWebUrl(it) } ?: wv.url?.takeIf { WebTrim.isWebUrl(it) } ?: lastHttpUrl, ex?.optString("title").orEmpty(),
                start, System.currentTimeMillis() - start, reason, if (overlay) "hidden_overlay" else "detached", source,
                synchronized(parts) { parts.toList() }, WebTrim.tidyText(ex?.optString("text").orEmpty()), embedded)
        } finally {
            runCatching { if (overlay) wm.removeView(wv) }
            runCatching { wv.stopLoading(); wv.destroy() }
        }
    }

    private suspend fun evalJson(wv: WebView, js: String, timeout: Long = 5000): JSONObject? {
        val raw = CompletableDeferred<String?>()
        wv.evaluateJavascript(js) { raw.complete(it) }
        val s = withTimeoutOrNull(timeout) { raw.await() } ?: return null
        return runCatching { JSONObject(JSONTokener(s).nextValue() as String) }.getOrNull()
    }
}

/** Stores captures as files (newest 40 kept) and runs one at a time. */
class WebCaptures(private val context: Context) {
    private val dir get() = File(context.filesDir, "web_captures").apply { mkdirs() }
    private val lock = Mutex()
    @Volatile var running: String? = null
        private set

    suspend fun fetch(url: String, maxSeconds: Int, scroll: Boolean, source: String,
                      afterLoadJs: String? = app.mollyhub.taobao.TaobaoParse.afterLoadJsFor(url)): WebCaptureResult = lock.withLock {
        val base = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())
        var id = base; var n = 2
        while (File(dir, "$id.json").exists()) id = "$base-${n++}"
        running = url
        try {
            val r = WebCapturer(context).run(id, url, maxSeconds * 1000L, scroll, source, afterLoadJs)
            withContext(Dispatchers.IO) {
                File(dir, "$id.json").writeText(r.toJson().toString())
                File(dir, "$id.meta.json").writeText(r.meta().toString())
                prune()
            }
            r
        } catch (e: Exception) {
            Log.w("MollyHub", "web capture failed", e); throw e
        } finally { running = null }
    }

    private fun prune() {
        dir.listFiles { f -> f.name.endsWith(".meta.json") }?.sortedByDescending { it.name }?.drop(40)?.forEach { m ->
            m.delete(); File(dir, m.name.removeSuffix(".meta.json") + ".json").delete()
        }
    }

    fun list(limit: Int): List<JSONObject> = dir.listFiles { f -> f.name.endsWith(".meta.json") }.orEmpty()
        .sortedByDescending { it.name }.take(limit).mapNotNull { runCatching { JSONObject(it.readText()) }.getOrNull() }

    fun get(id: String): WebCaptureResult? {
        if (!Regex("[0-9-]+").matches(id)) return null
        val f = File(dir, "$id.json")
        return if (f.exists()) runCatching { WebCaptureResult.from(JSONObject(f.readText())) }.getOrNull() else null
    }
}
