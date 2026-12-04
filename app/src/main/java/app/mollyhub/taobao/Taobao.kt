package app.mollyhub.taobao

import android.annotation.SuppressLint
import android.content.Context
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import app.mollyhub.accounts.AccountProfiles
import app.mollyhub.accounts.WebCookies

/** The Taobao login lives in the app's WebView cookie jar (shared with X); nothing else stores it. */
object TaobaoSession {
    private const val PROBE = "https://h5api.m.taobao.com"

    fun loggedIn(): Boolean = WebCookies.value(PROBE, "unb")?.isNotBlank() == true

    fun userId(): String? = WebCookies.value(PROBE, "unb")?.ifBlank { null }

    fun nick(): String? = TaobaoParse.decodeNick(WebCookies.value(PROBE, "_nk_") ?: WebCookies.value(PROBE, "tracknick") ?: WebCookies.value(PROBE, "lgc"))

    fun logout(context: Context, done: () -> Unit = {}) {
        WebCookies.clear(
            listOf("https://h5api.m.taobao.com", "https://login.m.taobao.com", "https://main.m.taobao.com", "https://m.intl.taobao.com",
                "https://www.taobao.com", "https://item.taobao.com", "https://login.taobao.com", "https://detail.m.tmall.com", "https://www.tmall.com"),
            listOf("taobao.com", "m.taobao.com", "tmall.com", "m.tmall.com"), done)
        AccountProfiles(context).forget(AccountProfiles.TAOBAO)
    }
}

/** Logs in to Taobao once, inside MollyHub (QR from the Taobao app, SMS or password all work in the page). */
class TaobaoLoginActivity : android.app.Activity() {
    companion object {
        /** Opens this page instead of the login, and stays until the user leaves (for Taobao's slider check). */
        const val EXTRA_VERIFY_URL = "verify_url"
        const val UA = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        private const val LOGIN = "https://login.m.taobao.com/login.htm?redirectURL=" +
            "https%3A%2F%2Fmain.m.taobao.com%2Fmytaobao%2Findex.html"

        /** Looks for the avatar image on 我的淘寶; returns its URL or "". */
        private val AVATAR_JS = """
            (function(){
              var imgs = document.querySelectorAll('img');
              for (var i = 0; i < imgs.length; i++) {
                var im = imgs[i], src = im.currentSrc || im.src || '';
                var tag = ((im.className || '') + ' ' + ((im.parentElement && im.parentElement.className) || '') + ' ' + (im.alt || '')).toString();
                if (/avatar|head|portrait|user-?pic|头像/i.test(tag + ' ' + src) && /alicdn|taobaocdn|tbcdn/.test(src)) return src;
              }
              return '';
            })()
        """.trimIndent()
    }

    private var verifyMode = false

    /** Leaving the verify page means the user handled it (or gave up); either way stop blocking requests. */
    override fun onDestroy() {
        if (verifyMode) TaobaoGuard.clearCooldown()
        super.onDestroy()
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        val root = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL; setBackgroundColor(0xFFFF5000.toInt()) }
        val bar = android.widget.TextView(this).apply {
            text = "登入淘寶。可以用淘寶 App 掃碼、簡訊或密碼。登入完成會自動關閉。"
            setTextColor(0xFFFFFFFF.toInt()); setPadding(32, 48, 32, 24)
        }
        val wv = WebView(this).apply {
            settings.javaScriptEnabled = true; settings.domStorageEnabled = true; settings.userAgentString = UA
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
        root.addView(bar)
        root.addView(wv, android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        root.setOnApplyWindowInsetsListener { v, ins -> v.setPadding(0, ins.systemWindowInsetTop, 0, ins.systemWindowInsetBottom); ins }
        val verifyUrl = intent.getStringExtra(EXTRA_VERIFY_URL)
        if (verifyUrl != null) {
            verifyMode = true
            bar.text = "淘寶要人手驗證：喺下面親手拖一次滑塊。過咗會自動關閉；按返回都當你拖完。"
            wv.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest): Boolean =
                    !app.mollyhub.web.WebTrim.isWebUrl(request.url.toString())
                // Passing the slider sends the page away from the punish/verify URL.
                override fun onPageFinished(view: WebView, url: String?) {
                    if (url == null || url == verifyUrl || isFinishing || !app.mollyhub.web.WebTrim.isWebUrl(url)) return
                    if (TaobaoParse.isVerifyPage(url)) return
                    view.evaluateJavascript("(document.body&&document.body.innerText||'').slice(0,3000)") { txt ->
                        if (isFinishing || TaobaoParse.needsVerify(txt.orEmpty())) return@evaluateJavascript
                        TaobaoGuard.clearCooldown()
                        android.widget.Toast.makeText(this@TaobaoLoginActivity, "驗證通過 ✓ 可以再叫 Claude 讀", android.widget.Toast.LENGTH_SHORT).show()
                        finish()
                    }
                }
            }
            wv.loadUrl(verifyUrl)
            return
        }
        val profiles = AccountProfiles(this)
        val check = object : Runnable {
            var tries = 0
            override fun run() {
                if (isFinishing) return
                if (!TaobaoSession.loggedIn()) { wv.postDelayed(this, 1000); return }
                CookieManager.getInstance().flush()
                if (tries == 0) {
                    profiles.put(AccountProfiles.TAOBAO, "nick" to TaobaoSession.nick())
                    bar.text = "已登入，讀取頭像中…"
                    if (wv.url?.contains("mytaobao") != true) wv.loadUrl("https://main.m.taobao.com/mytaobao/index.html")
                }
                tries++
                wv.evaluateJavascript(AVATAR_JS) { raw ->
                    if (isFinishing) return@evaluateJavascript
                    val src = raw?.trim('"')?.takeIf { it.startsWith("http") || it.startsWith("//") }
                    if (src != null || tries >= 8) {
                        src?.let { profiles.put(AccountProfiles.TAOBAO, "avatar_pending" to it) }
                        android.widget.Toast.makeText(this@TaobaoLoginActivity, "淘寶已登入 ✓", android.widget.Toast.LENGTH_SHORT).show()
                        finish()
                    } else wv.postDelayed(this, 1000)
                }
            }
        }
        wv.webViewClient = object : WebViewClient() {
            // The login page offers "open Taobao app" (intent://, tbopen://); keep everything inside MollyHub.
            override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest): Boolean =
                !app.mollyhub.web.WebTrim.isWebUrl(request.url.toString())
        }
        wv.loadUrl(LOGIN)
        wv.postDelayed(check, 1500)
    }
}
