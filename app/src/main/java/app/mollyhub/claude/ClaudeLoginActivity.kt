package app.mollyhub.claude

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.ClipboardManager
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import app.mollyhub.web.WebTrim

/**
 * Logs in to claude.ai inside MollyHub. Email login sends a link: long-press it in the mail app,
 * copy, then 「貼登入連結」 opens it here. 「貼 sessionKey」 is the fallback (cookie copied from a computer).
 */
class ClaudeLoginActivity : android.app.Activity() {
    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        val accent = 0xFFD97757.toInt()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(accent) }
        val bar = TextView(this).apply {
            text = "登入 claude.ai。用電郵登入的話：在郵件 App 長按登入連結 → 複製 → 按「貼登入連結」。登入完成會自動關閉。"
            setTextColor(0xFFFFFFFF.toInt()); setPadding(32, 48, 32, 12)
        }
        val wv = WebView(this).apply {
            settings.javaScriptEnabled = true; settings.domStorageEnabled = true
            settings.userAgentString = ClaudeClient.userAgent(this@ClaudeLoginActivity)
        }
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(24, 0, 24, 16) }
        fun btn(label: String, onClick: () -> Unit) = Button(this).apply {
            text = label; isAllCaps = false; setOnClickListener { onClick() }
        }.also { buttons.addView(it, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 12 }) }
        btn("貼登入連結") {
            val clip = getSystemService(ClipboardManager::class.java)?.primaryClip
            val txt = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
            val url = WebTrim.findUrl(txt)
            if (url != null && url.contains("claude.ai")) wv.loadUrl(url)
            else Toast.makeText(this, "剪貼簿沒有 claude.ai 的連結", Toast.LENGTH_SHORT).show()
        }
        btn("貼 sessionKey") {
            val input = EditText(this).apply { hint = "sk-ant-sid01-…"; setSingleLine() }
            AlertDialog.Builder(this)
                .setTitle("貼 sessionKey")
                .setMessage("在電腦瀏覽器登入 claude.ai → 開發者工具 → Application › Cookies › claude.ai → 複製 sessionKey 的值。")
                .setView(input)
                .setPositiveButton("儲存") { _, _ -> ClaudeClient(applicationContext).setSessionKey(input.text.toString()) }
                .setNegativeButton("取消", null)
                .show()
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
        root.addView(bar)
        root.addView(buttons)
        root.addView(wv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        root.setOnApplyWindowInsetsListener { v, ins -> v.setPadding(0, ins.systemWindowInsetTop, 0, ins.systemWindowInsetBottom); ins }
        val check = object : Runnable {
            override fun run() {
                if (isFinishing) return
                if (!ClaudeClient.loggedIn()) { wv.postDelayed(this, 1000); return }
                CookieManager.getInstance().flush()
                Toast.makeText(this@ClaudeLoginActivity, "claude.ai 已登入 ✓", Toast.LENGTH_SHORT).show()
                finish()
            }
        }
        wv.webViewClient = object : WebViewClient() {
            // App links (intent://, claude://) stay out.
            override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest): Boolean =
                !WebTrim.isWebUrl(request.url.toString())
        }
        wv.loadUrl("${ClaudeClient.ORIGIN}/login")
        wv.postDelayed(check, 1500)
    }
}
