package app.mollyhub.x

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import app.mollyhub.MollyHubApp
import app.mollyhub.web.WebTrim
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Share target: tweet links, any text, and images from other apps go straight into MollyHub's log
 * (no screen). Claude reads them back with shares_list / x_tweets_search.
 */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val i = intent
        if (savedInstanceState != null || i == null || i.action !in setOf(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE)) { finish(); return }
        val text = listOfNotNull(i.getStringExtra(Intent.EXTRA_SUBJECT), i.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString())
            .distinct().joinToString("\n").ifBlank { null }
        val uris = buildList<Uri> {
            if (i.action == Intent.ACTION_SEND_MULTIPLE) {
                @Suppress("DEPRECATION")
                i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let { addAll(it) }
            } else {
                @Suppress("DEPRECATION")
                (i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))?.let { add(it) }
            }
            i.clipData?.let { c -> for (k in 0 until c.itemCount) c.getItemAt(k).uri?.let { if (it !in this) add(it) } }
        }.filter { it.scheme == "content" }
        if (text == null && uris.isEmpty()) { finish(); return }
        val from = referrer?.takeIf { it.scheme == "android-app" }?.host
        val app = application as MollyHubApp
        // Copy the images while this activity still holds the URI grant, then get out of the way.
        app.appScope.launch {
            val saved = runCatching { app.container.x.saveShare(text, uris, from) }
            withContext(Dispatchers.Main) { if (!isFinishing) finish() }
            val msg = saved.fold(
                onSuccess = { s ->
                    val r = app.container.x.fetchShareTweet(s)
                    when {
                        r.tweet != null -> "已存入 MollyHub：@${r.tweet.author.handle} 的推文" + if (r.images > 0) "＋${r.images} 張圖" else ""
                        r.error != null -> "已存入 MollyHub，但推文抓不到：${r.error}"
                        r.images > 0 -> "已存入 MollyHub：${r.images} 張圖"
                        else -> "已存入 MollyHub"
                    }
                },
                onFailure = { "存不進 MollyHub：${it.message ?: it.javaClass.simpleName}" },
            )
            withContext(Dispatchers.Main) { Toast.makeText(app, msg, Toast.LENGTH_LONG).show() }
            // A non-X link (e.g. a QR ordering menu): read the page's data in the background for Claude.
            val link = saved.getOrNull()?.takeIf { it.tweetId == null }?.text?.let { WebTrim.findUrl(it) }
            if (link != null && XParse.findTweet(link) == null && !Regex("//(\\w+\\.)?(x|twitter)\\.com/|//t\\.co/").containsMatchIn(link)) {
                withContext(Dispatchers.Main) { Toast.makeText(app, "正在讀取網頁資料給 Claude…", Toast.LENGTH_SHORT).show() }
                val w = runCatching { app.container.web.fetch(link, 35, true, "share") }
                val wm = w.fold(
                    onSuccess = { r -> "網頁讀好了：${r.title.ifBlank { r.finalUrl }.take(40)}（${r.parts.size} 個資料回應）" },
                    onFailure = { "網頁讀不到：${it.message ?: it.javaClass.simpleName}" },
                )
                withContext(Dispatchers.Main) { Toast.makeText(app, wm, Toast.LENGTH_LONG).show() }
            }
        }
    }
}
