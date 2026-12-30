package app.mollyhub.x

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.mollyhub.R
import app.mollyhub.data.MollyDb
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener
import java.util.concurrent.ConcurrentHashMap

/** The user's X login lives in the app's WebView cookie jar; nothing else stores it. */
object XWebSession {
    const val UA = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    private fun cookies(): String = runCatching { CookieManager.getInstance().getCookie("https://x.com") }.getOrNull().orEmpty()
    fun loggedIn(): Boolean = cookies().contains("auth_token=")

    /** Numeric user id of the logged-in account, from the `twid` cookie (`u%3D123`). */
    fun userId(): String? = Regex("twid=\"?u(?:%3D|=)(\\d+)").find(cookies())?.groupValues?.get(1)

    /** Expires only X's cookies (Taobao shares the same cookie jar). */
    fun logout(context: Context, done: () -> Unit = {}) {
        app.mollyhub.accounts.WebCookies.clear(
            listOf("https://x.com", "https://api.x.com", "https://twitter.com", "https://api.twitter.com"),
            listOf("x.com", "twitter.com"), done)
        app.mollyhub.accounts.AccountProfiles(context).forget(app.mollyhub.accounts.AccountProfiles.X)
    }

    /** Public web-client bearer (the same one x.com's own JS sends). */
    private const val WEB_BEARER = "AAAAAAAAAAAAAAAAAAAAANRILgAAAAAAnNwIzUejRCOuH5E6I8xnZz4puTs%3D1Zv7ttfk8LF81IUq16cHjhLTvJu4FA33AGWWjCpTnA"

    /** Logged-in account's @handle via the session cookies; null if X refuses. */
    fun fetchHandle(): String? = runCatching {
        val ct0 = Regex("ct0=([^;]+)").find(cookies())?.groupValues?.get(1) ?: return null
        val c = (java.net.URL("https://api.x.com/1.1/account/settings.json").openConnection() as java.net.HttpURLConnection).apply {
            connectTimeout = 10_000; readTimeout = 15_000
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Authorization", "Bearer $WEB_BEARER")
            setRequestProperty("x-csrf-token", ct0)
            setRequestProperty("x-twitter-auth-type", "OAuth2Session")
            setRequestProperty("x-twitter-active-user", "yes")
            setRequestProperty("Cookie", CookieManager.getInstance().getCookie("https://api.x.com") ?: cookies())
        }
        try { if (c.responseCode != 200) null else JSONObject(c.inputStream.bufferedReader().readText()).optString("screen_name").ifBlank { null } }
        finally { c.disconnect() }
    }.getOrNull()

    /** Fills the account card: handle (known or looked up), name and avatar from the public profile. */
    suspend fun refreshProfile(context: Context, client: XClient): Boolean = withContext(Dispatchers.IO) {
        if (!loggedIn()) return@withContext false
        val p = app.mollyhub.accounts.AccountProfiles(context)
        val S = app.mollyhub.accounts.AccountProfiles.X
        val handle = fetchHandle() ?: p.get(S, "handle") ?: return@withContext false
        p.put(S, "handle" to handle)
        val prof = runCatching { client.profile(handle) }.getOrNull() ?: return@withContext true
        p.put(S, "name" to prof.name)
        p.saveAvatar(S, prof.avatarUrl)
        true
    }
}

/**
 * Drives X's own web client in a WebView: it opens the tweet, scrolls, and taps the
 * "show more replies / probable spam" rows, while a hook captures every TweetDetail response.
 * X's client builds the transaction ids, query ids and feature flags itself, so nothing here
 * has to chase X's internal API changes.
 */
class ReplyHarvester(private val context: Context) {
    data class Result(val reason: String, val ticks: Int)

    companion object {
        private val HOOK = """
            (function(){
              if (window.__mhHook) return; window.__mhHook = 1;
              var re = /\/(TweetDetail|ModeratedTimeline)(\?|$)/;
              function send(u, t){ try { MollyHub.onBody(String(u), t); } catch(e) {} }
              var of = window.fetch;
              window.fetch = function(i, o){
                var p = of.apply(this, arguments);
                try {
                  var u = (typeof i === 'string') ? i : (i && i.url) || '';
                  if (re.test(u)) p.then(function(r){ r.clone().text().then(function(t){ send(u, t); }); });
                } catch(e) {}
                return p;
              };
              var oo = XMLHttpRequest.prototype.open, os = XMLHttpRequest.prototype.send;
              XMLHttpRequest.prototype.open = function(m, u){ this.__mhU = u; return oo.apply(this, arguments); };
              XMLHttpRequest.prototype.send = function(){
                var x = this;
                this.addEventListener('load', function(){ try { if (re.test(x.__mhU || '')) send(x.__mhU, x.responseText); } catch(e) {} });
                return os.apply(this, arguments);
              };
            })();
        """.trimIndent()

        /** Taps only small, article-less rows whose text looks like "show more"; never follow buttons or the composer. */
        private val DRIVE = """
            (function(){
              var r = {}, clicked = 0;
              r.login = /\/i\/flow\/login|^\/login/.test(location.pathname);
              var cells = document.querySelectorAll('[data-testid="cellInnerDiv"]');
              for (var k = 0; k < cells.length; k++) {
                var c = cells[k];
                if (c.querySelector('article,textarea,[contenteditable="true"],[data-testid="UserCell"],[data-testid$="-follow"],[data-testid$="-unfollow"],a[href*="/i/premium"]')) continue;
                var t = (c.innerText || '').trim();
                if (!t || t.length > 80 || !/show|more|repl|spam|offensive|顯示|显示|更多|回覆|回复|表示|返信|もっと/i.test(t)) continue;
                var b = c.querySelector('[role="button"]') || c.querySelector('button');
                if (!b || b.getAttribute('data-mh')) continue;
                b.setAttribute('data-mh', '1'); b.click(); clicked++;
              }
              window.scrollBy(0, Math.max(500, Math.floor(window.innerHeight * 0.9)));
              r.y = Math.round(window.scrollY); r.h = document.documentElement.scrollHeight; r.clicked = clicked;
              r.articles = document.querySelectorAll('article').length;
              return JSON.stringify(r);
            })()
        """.trimIndent()
    }

    private class Bridge(val bodies: Channel<String>) {
        @JavascriptInterface fun onBody(@Suppress("UNUSED_PARAMETER") url: String, text: String) { bodies.trySend(text) }
    }

    /**
     * Runs on the main thread until X stops giving new replies, [maxMillis] passes, or [shouldStop].
     * [host] shows the WebView inside an activity; without it the WebView goes into an invisible overlay window.
     */
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun run(url: String, maxMillis: Long, host: ViewGroup?, bodies: Channel<String>, shouldStop: () -> Boolean, received: () -> Int): Result =
        withContext(Dispatchers.Main) {
            val wv = WebView(context)
            wv.settings.apply {
                javaScriptEnabled = true; domStorageEnabled = true; userAgentString = XWebSession.UA
                loadsImagesAutomatically = false; blockNetworkImage = true; mediaPlaybackRequiresUserGesture = true
            }
            CookieManager.getInstance().setAcceptCookie(true)
            wv.addJavascriptInterface(Bridge(bodies), "MollyHub")
            val startScript = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
            if (startScript) WebViewCompat.addDocumentStartJavaScript(wv, HOOK, setOf("https://x.com", "https://twitter.com", "https://mobile.x.com"))
            wv.webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView, u: String?, favicon: android.graphics.Bitmap?) { if (!startScript) view.evaluateJavascript(HOOK, null) }
            }
            val wm = context.getSystemService(WindowManager::class.java)
            var overlay = false
            if (host != null) host.addView(wv, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            else {
                val dm = context.resources.displayMetrics
                val lp = WindowManager.LayoutParams(dm.widthPixels, dm.heightPixels, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START; alpha = 0f }
                wm.addView(wv, lp); overlay = true
            }
            try {
                wv.loadUrl(url)
                val start = System.currentTimeMillis()
                var lastCount = -1; var lastY = -1; var idle = 0; var ticks = 0; var everArticles = false
                while (true) {
                    delay(1600)
                    ticks++
                    if (shouldStop()) return@withContext Result("stopped", ticks)
                    if (System.currentTimeMillis() - start > maxMillis) return@withContext Result("time_limit", ticks)
                    val raw = CompletableDeferred<String?>()
                    wv.evaluateJavascript(DRIVE) { raw.complete(it) }
                    val s = withTimeoutOrNull(5000) { raw.await() } ?: continue
                    val j = runCatching { JSONObject(JSONTokener(s).nextValue() as String) }.getOrNull() ?: continue
                    if (j.optBoolean("login")) return@withContext Result("not_logged_in", ticks)
                    if (j.optInt("articles") > 0) everArticles = true
                    val count = received()
                    val y = j.optInt("y")
                    idle = if (count == lastCount && y == lastY && j.optInt("clicked") == 0) idle + 1 else 0
                    lastCount = count; lastY = y
                    // ~10 s with no scrolling, no new replies and nothing left to tap: X has shown everything.
                    if (idle >= 6 && (everArticles || ticks > 20)) return@withContext Result(if (everArticles) "done" else "page_empty", ticks)
                }
                @Suppress("UNREACHABLE_CODE") Result("done", ticks)
            } finally {
                runCatching { if (overlay) wm.removeView(wv) else host?.removeView(wv) }
                runCatching { wv.stopLoading(); wv.destroy() }
            }
        }
}

/** Fetches and stores all replies of a tweet through the user's X login. */
class XReplies(private val context: Context, private val db: MollyDb) {
    private val dao get() = db.xReplies()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val stopFlags = ConcurrentHashMap<String, Boolean>()
    private val waitingTap = ConcurrentHashMap<String, Long>()
    private val lock = Mutex()

    data class Opts(val maxMinutes: Int = 5)

    fun canRunHidden() = Settings.canDrawOverlays(context)
    fun running(focalId: String) = jobs[focalId]?.isActive == true
    fun stop(focalId: String) { stopFlags[focalId] = true }

    fun url(ref: XParse.TweetRef) = "https://x.com/${ref.handle ?: "i"}/status/${ref.id}"

    /**
     * Starts fetching in the background. Returns "running", "already_running", "waiting_tap"
     * (no overlay permission: a notification asks the user to tap, which opens [XRepliesActivity]),
     * or "not_logged_in".
     */
    suspend fun start(ref: XParse.TweetRef, opts: Opts): String {
        if (!XWebSession.loggedIn()) return "not_logged_in"
        if (running(ref.id)) return "already_running"
        if (!canRunHidden()) {
            waitingTap[ref.id] = opts.maxMinutes.toLong()
            setJob(ref.id, "waiting_tap", "MollyHub 沒有「顯示在其他應用程式上層」權限，已發通知請使用者點一下開始")
            notifyTap(ref)
            return "waiting_tap"
        }
        launch(ref, opts, null)
        return "running"
    }

    /** Called by [XRepliesActivity] with its WebView container. */
    fun runVisible(ref: XParse.TweetRef, host: ViewGroup, onEnd: (String) -> Unit): Job {
        val minutes = waitingTap.remove(ref.id)?.toInt() ?: Opts().maxMinutes
        context.getSystemService(NotificationManager::class.java).cancel(NOTIF_ID)
        return launch(ref, Opts(minutes), host, onEnd)
    }

    private fun launch(ref: XParse.TweetRef, opts: Opts, host: ViewGroup?, onEnd: (String) -> Unit = {}): Job {
        jobs[ref.id]?.takeIf { it.isActive }?.let { return it }
        stopFlags.remove(ref.id)
        val job = scope.launch {
            val started = System.currentTimeMillis()
            val known = dao.ids(ref.id).toMutableSet()
            var seq = dao.maxSeq(ref.id)
            var pages = 0
            var lastErr: String? = null
            setJob(ref.id, "running", null, started)
            val bodies = Channel<String>(Channel.UNLIMITED)
            val consumer = launch {
                for (b in bodies) {
                    pages++
                    XReplyParse.errors(b).firstOrNull()?.let { lastErr = it }
                    val now = System.currentTimeMillis()
                    val fresh = XReplyParse.parse(b, ref.id).filter { known.add(it.id) }
                    if (fresh.isNotEmpty()) lock.withLock {
                        dao.upsert(fresh.map { r ->
                            ReplyEntity(r.id, ref.id, r.inReplyToId, r.authorHandle, r.authorName, r.text, r.createdAt, r.likes, r.replies,
                                r.retweets, r.quotes, r.views, r.lang, XMedia.listToJson(r.media).toString(), ++seq, now)
                        })
                    }
                    setJob(ref.id, "running", null, started, known.size, pages)
                }
            }
            val result = runCatching {
                ReplyHarvester(context).run(url(ref), opts.maxMinutes * 60_000L, host, bodies, { stopFlags[ref.id] == true }, { known.size })
            }
            bodies.close(); consumer.join()
            val (state, msg) = result.fold(
                onSuccess = { r ->
                    when (r.reason) {
                        "done" -> "done" to null
                        "time_limit" -> "stopped" to "到了 ${opts.maxMinutes} 分鐘上限，再呼叫一次會接著抓"
                        "stopped" -> "stopped" to "手動停止"
                        "not_logged_in" -> "error" to "X 登入已失效，請在 MollyHub 設定重新登入"
                        else -> "error" to (lastErr ?: "頁面沒有載入推文（可能被限流、推文不存在或帳號上鎖）")
                    }
                },
                onFailure = { Log.w("MollyHub", "reply harvest failed", it); "error" to (it.message ?: it.javaClass.simpleName) },
            )
            setJob(ref.id, state, msg ?: lastErr?.takeIf { state != "done" }, started, known.size, pages)
            withContext(Dispatchers.Main) { onEnd(state) }
        }
        jobs[ref.id] = job
        job.invokeOnCompletion { jobs.remove(ref.id, job) }
        return job
    }

    private suspend fun setJob(id: String, state: String, msg: String?, started: Long? = null, replies: Int? = null, pages: Int? = null) {
        val old = dao.job(id)
        val now = System.currentTimeMillis()
        dao.upsertJob(ReplyJobEntity(id, state, replies ?: dao.count(id), pages ?: old?.pages ?: 0, started ?: old?.startedAt ?: now, now, msg))
    }

    private fun notifyTap(ref: XParse.TweetRef) {
        if (!app.mollyhub.remind.NotifAlerts.on(context, app.mollyhub.remind.NotifAlerts.X_REPLIES)) return
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "抓推文留言", NotificationManager.IMPORTANCE_HIGH))
        val pi = PendingIntent.getActivity(context, ref.id.hashCode(), XRepliesActivity.intent(context, ref),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        nm.notify(NOTIF_ID, Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_hub)
            .setContentTitle("Claude 想抓一則推文的留言")
            .setContentText("點一下開始（開「顯示在其他應用程式上層」權限後就不用點）")
            .setContentIntent(pi).setAutoCancel(true).build())
    }

    companion object {
        const val CHANNEL = "x_replies"
        const val NOTIF_ID = 7301
    }
}

/** Logs in to X once, inside MollyHub; the session stays in the WebView cookie jar. */
class XLoginActivity : android.app.Activity() {
    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        val root = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL; setBackgroundColor(0xFF000000.toInt()) }
        val bar = android.widget.TextView(this).apply {
            text = "登入 X（建議用小號）。登入完成會自動關閉。"
            setTextColor(0xFFFFFFFF.toInt()); setPadding(32, 48, 32, 24)
        }
        val wv = WebView(this).apply {
            settings.javaScriptEnabled = true; settings.domStorageEnabled = true; settings.userAgentString = XWebSession.UA
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
        root.addView(bar)
        root.addView(wv, android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        root.setOnApplyWindowInsetsListener { v, ins -> v.setPadding(0, ins.systemWindowInsetTop, 0, ins.systemWindowInsetBottom); ins }
        val check = object : Runnable {
            var tries = 0
            override fun run() {
                if (isFinishing) return
                if (XWebSession.loggedIn()) {
                    CookieManager.getInstance().flush()
                    tries++
                    // Grab the @handle from the home page's profile tab for the account card (≤ 8 s).
                    wv.evaluateJavascript("(function(){var a=document.querySelector('a[data-testid=\"AppTabBar_Profile_Link\"]');return a?a.getAttribute('href'):''})()") { h ->
                        val handle = h?.trim('"')?.trim('/')?.takeIf { Regex("[A-Za-z0-9_]{1,15}").matches(it) }
                        if (handle != null || tries >= 8) {
                            if (isFinishing) return@evaluateJavascript
                            handle?.let { app.mollyhub.accounts.AccountProfiles(this@XLoginActivity).put(app.mollyhub.accounts.AccountProfiles.X, "handle" to it) }
                            android.widget.Toast.makeText(this@XLoginActivity, "X 已登入 ✓", android.widget.Toast.LENGTH_SHORT).show()
                            finish()
                        } else wv.postDelayed(this, 1000)
                    }
                } else wv.postDelayed(this, 1000)
            }
        }
        wv.webViewClient = WebViewClient()
        wv.loadUrl("https://x.com/i/flow/login")
        wv.postDelayed(check, 1500)
    }
}

/** Visible fallback when MollyHub may not draw over other apps: shows the page while replies load. */
class XRepliesActivity : android.app.Activity() {
    private var job: Job? = null

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra("id") ?: return finish()
        val ref = XParse.TweetRef(id, intent.getStringExtra("handle"))
        val app = application as app.mollyhub.MollyHubApp
        val root = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL; setBackgroundColor(0xFF000000.toInt()) }
        val bar = android.widget.TextView(this).apply {
            text = "正在抓留言…可以放著，抓完會自動關閉。按返回鍵停止。"
            setTextColor(0xFFFFFFFF.toInt()); setPadding(32, 48, 32, 24)
        }
        val box = android.widget.FrameLayout(this)
        root.addView(bar)
        root.addView(box, android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        root.setOnApplyWindowInsetsListener { v, ins -> v.setPadding(0, ins.systemWindowInsetTop, 0, ins.systemWindowInsetBottom); ins }
        job = app.container.xReplies.runVisible(ref, box) { state ->
            android.widget.Toast.makeText(this, if (state == "done") "留言抓完了" else "留言抓取結束：$state", android.widget.Toast.LENGTH_SHORT).show()
            if (!isFinishing) finish()
        }
        this.ref = ref
    }

    private var ref: XParse.TweetRef? = null

    override fun onDestroy() {
        ref?.let { (application as app.mollyhub.MollyHubApp).container.xReplies.stop(it.id) }
        super.onDestroy()
    }

    companion object {
        fun intent(c: Context, ref: XParse.TweetRef) = Intent(c, XRepliesActivity::class.java)
            .putExtra("id", ref.id).putExtra("handle", ref.handle).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
