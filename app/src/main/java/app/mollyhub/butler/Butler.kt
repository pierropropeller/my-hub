package app.mollyhub.butler

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** AES-GCM with a key that never leaves the Android Keystore. Stored form: base64(iv ‖ ciphertext). */
internal object SecretBox {
    private const val ALIAS = "mollyhub_butler"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        return g.generateKey()
    }

    fun seal(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val out = c.iv + c.doFinal(plain.toByteArray())
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    fun open(sealed: String): String? = runCatching {
        val b = Base64.decode(sealed, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12)) }
        String(c.doFinal(b, 12, b.size - 12))
    }.getOrNull()
}

/** One message sent to the 管家 Bot webhook. */
data class ButlerSent(val at: Long, val message: String, val via: String, val status: Int?, val error: String?) {
    val ok get() = status in 200..299
}

/**
 * 管家 Bot: a Cursor automation webhook. MollyHub POSTs {"message": "..."} with the user's Bearer key so that
 * MCP clients that can't make HTTP calls themselves (Grok) can pass a message on.
 * The key is kept encrypted with a Keystore key, never logged, never exported and never returned over MCP.
 */
class Butler(context: Context) {
    private val prefs = context.getSharedPreferences("butler", Context.MODE_PRIVATE)

    val url: String get() = prefs.getString("url", "").orEmpty()
    val hasKey: Boolean get() = !prefs.getString("key", null).isNullOrEmpty()
    val configured: Boolean get() = url.isNotBlank() && hasKey

    /** Last 4 characters of the key, for the masked display. */
    val keyHint: String? get() = prefs.getString("key", null)?.let(SecretBox::open)?.takeLast(4)

    /** Blank [key] keeps the stored one. */
    fun save(url: String, key: String) {
        val e = prefs.edit().putString("url", url.trim())
        if (key.isNotBlank()) e.putString("key", SecretBox.seal(key.trim()))
        e.apply()
    }

    fun clear() { prefs.edit().remove("url").remove("key").apply() }

    suspend fun send(message: String, via: String): ButlerSent = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val key = prefs.getString("key", null)?.let(SecretBox::open)
        val result = when {
            url.isBlank() || key.isNullOrBlank() -> ButlerSent(now, message, via, null, "未設定：請到 MollyHub 設定 › 帳號 › 管家 Bot 填網址和密鑰")
            !url.startsWith("https://") -> ButlerSent(now, message, via, null, "網址要用 https://")
            else -> try {
                val c = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"; doOutput = true; connectTimeout = 15_000; readTimeout = 20_000
                    setRequestProperty("Authorization", "Bearer $key")
                    setRequestProperty("Content-Type", "application/json")
                }
                try {
                    c.outputStream.use { it.write(JSONObject().put("message", message).toString().toByteArray()) }
                    val code = c.responseCode
                    val body = runCatching { (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes() }?.let { String(it) } }.getOrNull()
                    ButlerSent(now, message, via, code, if (code in 200..299) null else "HTTP $code" + (body?.take(300)?.let { ": $it" } ?: ""))
                } finally { c.disconnect() }
            } catch (e: Exception) {
                // Exception text can't hold the key (it only travels in a header), but keep it short anyway.
                ButlerSent(now, message, via, null, "${e.javaClass.simpleName}: ${e.message?.take(200)}")
            }
        }
        record(result)
        result
    }

    @Synchronized private fun record(s: ButlerSent) {
        val arr = runCatching { JSONArray(prefs.getString("history", "[]")) }.getOrDefault(JSONArray())
        val next = JSONArray().put(JSONObject().put("at", s.at).put("message", s.message).put("via", s.via)
            .put("status", s.status ?: JSONObject.NULL).put("error", s.error ?: JSONObject.NULL))
        for (i in 0 until minOf(arr.length(), MAX_HISTORY - 1)) next.put(arr.get(i))
        prefs.edit().putString("history", next.toString()).apply()
    }

    /** Newest first. */
    fun history(): List<ButlerSent> {
        val arr = runCatching { JSONArray(prefs.getString("history", "[]")) }.getOrDefault(JSONArray())
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            ButlerSent(o.getLong("at"), o.optString("message"), o.optString("via"),
                if (o.isNull("status")) null else o.optInt("status"), if (o.isNull("error")) null else o.optString("error"))
        }
    }

    companion object {
        const val MAX_HISTORY = 300

        /** Pulls the webhook URL and Bearer key out of a pasted curl command (or a bare URL). Placeholder keys are ignored. */
        fun parsePaste(input: String): Pair<String?, String?> {
            val url = Regex("https://[^\\s\"'\\\\]+").find(input)?.value
            val key = Regex("Bearer\\s+([^\\s\"'\\\\]+)").find(input)?.groupValues?.get(1)
                ?.takeIf { k -> k.length >= 12 && k.all { it.code < 128 } }
            return url to key
        }
    }
}
