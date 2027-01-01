package app.mollyhub.wish

import android.content.Context
import android.net.Uri
import app.mollyhub.data.MollyDb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class WishRepository(private val context: Context, db: MollyDb, private val readTaobao: suspend (String) -> JSONObject?) {
    val dao = db.wishes()
    val folder: File get() = File(context.filesDir, "wish").apply { mkdirs() }

    fun file(name: String) = File(folder, name)

    suspend fun save(w: WishEntity): Long = dao.upsert(w.copy(name = w.name.trim(), updatedAt = System.currentTimeMillis()))

    suspend fun delete(w: WishEntity) {
        dao.delete(w.id)
        w.notionPageId?.let { WishPrefs.setNotionTrash(context, WishPrefs.notionTrash(context) + it) }
        withContext(Dispatchers.IO) { w.photoList.forEach { runCatching { file(it).delete() } } }
    }

    /** Copies picked pictures into files/wish (downscaled JPEG) and returns their file names. */
    suspend fun importPhotos(uris: List<Uri>): List<String> = withContext(Dispatchers.IO) {
        uris.mapNotNull { u -> runCatching { context.contentResolver.openInputStream(u)?.use { store(it.readBytes()) } }.getOrNull() }
    }

    suspend fun downloadPhoto(url: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val u = if (url.startsWith("//")) "https:$url" else url
            (URL(u).openConnection() as HttpURLConnection).run {
                connectTimeout = 15_000; readTimeout = 20_000
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) Mobile")
                inputStream.use { store(it.readBytes()) }
            }
        }.getOrNull()
    }

    private fun store(bytes: ByteArray): String? {
        val bm = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val scale = minOf(1f, 1600f / maxOf(bm.width, bm.height))
        val out = if (scale < 1f) android.graphics.Bitmap.createScaledBitmap(bm, (bm.width * scale).toInt(), (bm.height * scale).toInt(), true) else bm
        val name = "w${System.currentTimeMillis()}_${(Math.random() * 1e6).toInt()}.jpg"
        file(name).outputStream().use { out.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, it) }
        return name
    }

    fun deletePhotoFile(name: String) { runCatching { file(name).delete() } }

    data class LinkInfo(val title: String?, val price: Double?, val currency: String, val photos: List<String>, val status: String, val note: String?, val url: String? = null)

    /** Reads a 淘寶 link (name, price in RMB, up to 3 photos) with the phone's Taobao login. */
    suspend fun readLink(url: String): LinkInfo {
        val o = kotlinx.coroutines.withTimeoutOrNull(90_000) { readTaobao(url) }
            ?: return LinkInfo(null, null, "CNY", emptyList(), "timeout", "淘寶太耐冇回應")
        val status = o.optString("status")
        fun num(s: String?) = s?.takeIf { it.isNotBlank() && it != "null" }?.let { Regex("[0-9]+(?:\\.[0-9]+)?").find(it)?.value?.toDoubleOrNull() }
        val canonical = o.optString("item_url").takeIf { it.startsWith("http") }
        // Even when Taobao won't give item data, the share link carries the price: keep that much.
        if (status != "ok") return LinkInfo(null, num(o.optString("price_in_share_link")), "CNY", emptyList(), status, when (status) {
            "need_login" -> "要先喺 設定 › 帳號管理 登入淘寶"
            "captcha", "cooldown" -> "淘寶要人手驗證（睇通知），過一陣再試"
            else -> "淘寶唔俾讀名稱同相片"
        }, canonical)
        val price = num(o.optString("price")) ?: num(o.optString("price_in_share_link"))
        val imgs = o.optJSONArray("images")
        val photos = (0 until minOf(3, imgs?.length() ?: 0)).mapNotNull { i -> imgs?.optString(i)?.takeIf { it.isNotBlank() }?.let { downloadPhoto(it) } }
        return LinkInfo(o.optString("title").takeIf { it.isNotBlank() }, price, "CNY", photos, "ok", null, canonical)
    }

    companion object {
        fun isTaobao(url: String) = app.mollyhub.taobao.TaobaoParse.isTaobaoUrl(url)
    }
}
