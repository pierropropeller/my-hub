package app.mollyhub.bili

import android.annotation.SuppressLint
import android.content.Context
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import app.mollyhub.accounts.AccountProfiles
import app.mollyhub.accounts.WebCookies
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The B站 login lives in the app's WebView cookie jar (shared with X / Taobao). */
object BiliSession {
    fun loggedIn() = BiliClient.loggedIn()

    /** Fills the account card (name + avatar) from the nav API. */
    suspend fun refreshProfile(context: Context) = withContext(Dispatchers.IO) {
        if (!loggedIn()) return@withContext
        val profiles = AccountProfiles(context)
        runCatching { BiliClient.me() }.getOrNull()?.let { (name, face, mid) ->
            profiles.put(AccountProfiles.BILI, "name" to name, "mid" to mid.toString())
            if (face != null && face != profiles.get(AccountProfiles.BILI, "avatar_url")) profiles.saveAvatar(AccountProfiles.BILI, face)
        }
    }

    fun logout(context: Context, done: () -> Unit = {}) {
        // Drops every bilibili.com cookie; the anonymous buvid3 is fetched again when needed.
        WebCookies.clear(
            listOf("https://www.bilibili.com", "https://api.bilibili.com", "https://m.bilibili.com", "https://passport.bilibili.com"),
            listOf("bilibili.com"), done)
        AccountProfiles(context).forget(AccountProfiles.BILI)
    }
}

/** Logs in to Bilibili once, inside MollyHub (QR from the B站 app on another phone, SMS or password all work in the page). */
class BiliLoginActivity : android.app.Activity() {
    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        val root = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL; setBackgroundColor(0xFFFB7299.toInt()) }
        val bar = android.widget.TextView(this).apply {
            text = "登入 B站（簡訊或密碼）。登入完成會自動關閉。"
            setTextColor(0xFFFFFFFF.toInt()); setPadding(32, 48, 32, 24)
        }
        val wv = WebView(this).apply {
            settings.javaScriptEnabled = true; settings.domStorageEnabled = true; settings.userAgentString = BiliClient.MOBILE_UA
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
        root.addView(bar)
        root.addView(wv, android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        root.setOnApplyWindowInsetsListener { v, ins -> v.setPadding(0, ins.systemWindowInsetTop, 0, ins.systemWindowInsetBottom); ins }
        val check = object : Runnable {
            override fun run() {
                if (isFinishing) return
                if (!BiliClient.loggedIn()) { wv.postDelayed(this, 1000); return }
                CookieManager.getInstance().flush()
                android.widget.Toast.makeText(this@BiliLoginActivity, "B站已登入 ✓", android.widget.Toast.LENGTH_SHORT).show()
                finish()
            }
        }
        wv.webViewClient = object : WebViewClient() {
            // "Open in the B站 app" links (bilibili://, intent://) stay out.
            override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest): Boolean =
                !app.mollyhub.web.WebTrim.isWebUrl(request.url.toString())
        }
        wv.loadUrl("https://passport.bilibili.com/h5-app/passport/login?gourl=https%3A%2F%2Fm.bilibili.com%2F")
        wv.postDelayed(check, 1500)
    }
}
