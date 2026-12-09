package app.mollyhub.accounts

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.webkit.CookieManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * All web logins (X, Taobao) share the app's single WebView cookie jar.
 * Logging out of one service must only expire that service's cookies.
 */
object WebCookies {
    fun get(url: String): String = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull().orEmpty()

    fun value(url: String, name: String): String? =
        get(url).split(';').map { it.trim() }.firstOrNull { it.startsWith("$name=") }?.substringAfter('=')

    /** Expires every cookie visible on [urls], for the host and for each parent domain in [domains]. */
    fun clear(urls: List<String>, domains: List<String>, done: () -> Unit = {}) {
        val cm = CookieManager.getInstance()
        val past = "Expires=Thu, 01 Jan 1970 00:00:00 GMT; Max-Age=0"
        for (u in urls) {
            val names = get(u).split(';').mapNotNull { it.trim().substringBefore('=').ifBlank { null } }.distinct()
            for (n in names) {
                cm.setCookie(u, "$n=; $past; Path=/")
                for (d in domains) cm.setCookie(u, "$n=; $past; Path=/; Domain=.$d")
            }
        }
        cm.flush()
        done()
    }
}

/** Display info for the account cards; the logins themselves live only in cookies. */
class AccountProfiles(private val context: Context) {
    private val prefs = context.getSharedPreferences("account_profiles", Context.MODE_PRIVATE)
    private val dir get() = File(context.filesDir, "avatars").apply { mkdirs() }

    fun get(service: String, key: String): String? = prefs.getString("$service.$key", null)
    fun put(service: String, vararg kv: Pair<String, String?>) {
        val e = prefs.edit()
        kv.forEach { (k, v) -> if (v == null) e.remove("$service.$k") else e.putString("$service.$k", v) }
        e.apply()
    }

    fun forget(service: String) {
        prefs.edit().apply { prefs.all.keys.filter { it.startsWith("$service.") }.forEach { remove(it) } }.apply()
        File(dir, "$service.png").delete()
    }

    fun avatar(service: String): Bitmap? = File(dir, "$service.png").takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }

    /** Downloads [url] as this service's avatar. Returns false on any failure. */
    suspend fun saveAvatar(service: String, url: String?): Boolean = withContext(Dispatchers.IO) {
        if (url.isNullOrBlank()) return@withContext false
        runCatching {
            val full = if (url.startsWith("//")) "https:$url" else url
            val c = (URL(full).openConnection() as HttpURLConnection).apply { connectTimeout = 10_000; readTimeout = 15_000 }
            val bytes = try { c.inputStream.use { it.readBytes() } } finally { c.disconnect() }
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@runCatching false
            val side = minOf(256, bmp.width, bmp.height)
            val sq = Bitmap.createScaledBitmap(bmp, side, side, true)
            File(dir, "$service.png").outputStream().use { sq.compress(Bitmap.CompressFormat.PNG, 100, it) }
            put(service, "avatar_url" to full)
            true
        }.getOrDefault(false)
    }

    companion object {
        const val X = "x"
        const val TAOBAO = "taobao"
        const val BILI = "bili"
        const val CLAUDE = "claude"
    }
}
