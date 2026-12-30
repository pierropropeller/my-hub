package app.mollyhub.checkin

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.location.Geocoder
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** 打卡點, stored in files/checkin/spots.json (same format as 0.25.9). Unknown keys are kept. */
class CheckinStore(private val context: Context) {
    private val dir = File(context.filesDir, "checkin").apply { mkdirs() }
    private val file = File(dir, "spots.json")
    private val mutex = Mutex()

    fun photo(name: String) = File(dir, name)

    /** Throws on a damaged file so it is never overwritten with an empty list. */
    fun all(): List<JSONObject> {
        if (!file.exists()) return emptyList()
        val a = JSONArray(file.readText())
        return (0 until a.length()).map { a.getJSONObject(it) }
    }

    private fun write(list: List<JSONObject>) {
        val tmp = File(dir, "spots.json.tmp")
        tmp.writeText(JSONArray(list).toString())
        check(tmp.renameTo(file)) { "寫入失敗" }
    }

    suspend fun <T> edit(block: (MutableList<JSONObject>) -> T): T = mutex.withLock {
        val list = all().toMutableList()
        block(list).also { write(list) }
    }

    suspend fun geocode(address: String): Pair<Double, Double>? = withContext(Dispatchers.IO) {
        @Suppress("DEPRECATION")
        runCatching { Geocoder(context).getFromLocationName(address, 1)?.firstOrNull()?.let { it.latitude to it.longitude } }.getOrNull()
    }

    /** Downloads a reference picture, scaled down. Null when it is not a usable image. */
    suspend fun download(url: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            require(url.startsWith("https://") || url.startsWith("http://"))
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 15_000
            conn.readTimeout = 20_000
            val bytes = conn.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16_384)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    check(out.size() <= 15_000_000) { "圖片太大" }
                }
                out.toByteArray()
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2000) sample *= 2
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: return@runCatching null
            val name = UUID.randomUUID().toString() + ".jpg"
            photo(name).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            name
        }.getOrNull()
    }
}
