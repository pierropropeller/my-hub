package app.mollyhub.grok

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import app.mollyhub.claude.ClaudeClient
import app.mollyhub.web.WebTrim

/** Logs in to grok.com inside MollyHub (for reading the usage dashboard). Closes itself once logged in. */
class GrokLoginActivity : android.app.Activity() {
    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF24323F.toInt()) }
        val bar = TextView(this).apply {
            text = "登入 grok.com（X 帳號或電郵都可以）。登入完成會自動關閉。"
            setTextColor(0xFFFFFFFF.toInt()); setPadding(32, 48, 32, 16)
        }
        val wv = WebView(this).apply {
            settings.javaScriptEnabled = true; settings.domStorageEnabled = true
            settings.userAgentString = ClaudeClient.userAgent(this@GrokLoginActivity)
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
        root.addView(bar)
        root.addView(wv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        root.setOnApplyWindowInsetsListener { v, ins -> v.setPadding(0, ins.systemWindowInsetTop, 0, ins.systemWindowInsetBottom); ins }
        // Already signed in: open the usage dashboard once so it can set up its own session, and stay open.
        val already = GrokClient.loggedIn()
        if (already) bar.text = "已登入 grok.com。等用量頁顯示出來，再按返回；MollyHub 之後就讀得到用量。"
        val check = object : Runnable {
            override fun run() {
                if (isFinishing) return
                if (!GrokClient.loggedIn()) { wv.postDelayed(this, 1000); return }
                CookieManager.getInstance().flush()
                Toast.makeText(this@GrokLoginActivity, "grok.com 已登入 ✓", Toast.LENGTH_SHORT).show()
                // Visit the dashboard before closing so its session exists too.
                wv.loadUrl("${GrokClient.ORIGIN}/dashboard")
                bar.text = "已登入 ✓ 正在打開用量頁，幾秒後自動關閉…"
                wv.postDelayed({ finish() }, 6000)
            }
        }
        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest): Boolean =
                !WebTrim.isWebUrl(request.url.toString())
        }
        if (already) wv.loadUrl("${GrokClient.ORIGIN}/dashboard")
        else { wv.loadUrl("${GrokClient.ORIGIN}/sign-in"); wv.postDelayed(check, 1500) }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (GrokClient.loggedIn()) app.mollyhub.usage.AiUsage.refresh(applicationContext, force = true)
    }
}
