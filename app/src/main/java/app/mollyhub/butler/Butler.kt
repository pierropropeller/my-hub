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

/** One message sent to a recipient's webhook. */
data class ButlerSent(val at: Long, val to: String, val message: String, val via: String, val status: Int?, val error: String?) {
    val ok get() = status in 200..299
}

/** A bot that takes messages on a Cursor automation webhook (管家, 郭波, …). The key stays sealed here. */
data class Recipient(val id: String, val name: String, val url: String, internal val sealedKey: String?) {
    val hasKey get() = !sealedKey.isNullOrEmpty()
    val configured get() = url.isNotBlank() && hasKey
    /** Last 4 characters of the key, for the masked display. */
    val keyHint: String? get() = sealedKey?.let(SecretBox::open)?.takeLast(4)
    /** Set when the stored key is clearly not a key (pasted curl, placeholder, webhook id…). */
    val keyProblem: String? get() = sealedKey?.let(SecretBox::open)?.let { Butler.keyProblem(it, url) }
}

/**
 * 傳話對象: bots reachable through a webhook (Cursor automations). MollyHub POSTs {"message": "..."} with that bot's
 * Bearer key so MCP clients that can't make HTTP calls themselves (Grok) can pass messages on.
 * Keys are kept encrypted with a Keystore key, never logged, never exported and never returned over MCP.
 */
class Butler(context: Context) {
    private val prefs = context.getSharedPreferences("butler", Context.MODE_PRIVATE)

    init { migrate() }

    /** 0.14.0 stored a single 管家 webhook as url/key. */
    private fun migrate() {
        if (prefs.contains("recipients")) return
        val url = prefs.getString("url", null)
        val key = prefs.getString("key", null)
        val list = if (!url.isNullOrBlank()) listOf(Recipient(newId(), "管家", url, key)) else emptyList()
        prefs.edit().putString("recipients", toJson(list)).remove("url").remove("key").apply()
    }

    private fun toJson(list: List<Recipient>) = JSONArray().apply {
        list.forEach { put(JSONObject().put("id", it.id).put("name", it.name).put("url", it.url).put("key", it.sealedKey ?: JSONObject.NULL)) }
    }.toString()

    fun recipients(): List<Recipient> {
        val arr = runCatching { JSONArray(prefs.getString("recipients", "[]")) }.getOrDefault(JSONArray())
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Recipient(o.getString("id"), o.optString("name"), o.optString("url"), if (o.isNull("key")) null else o.optString("key"))
        }
    }

    /** Finds by exact name, then case-insensitive, then by contained name ("郭波bot" → 郭波). */
    fun find(name: String?): Recipient? {
        val all = recipients()
        if (name.isNullOrBlank()) return all.singleOrNull()
        val n = name.trim()
        return all.firstOrNull { it.name == n } ?: all.firstOrNull { it.name.equals(n, true) }
            ?: all.filter { n.contains(it.name, true) || it.name.contains(n, true) }.singleOrNull()
    }

    /** Adds ([id] null) or edits a recipient. Blank [key] keeps the stored one. */
    @Synchronized fun save(id: String?, name: String, url: String, key: String) {
        val list = recipients().toMutableList()
        val i = list.indexOfFirst { it.id == id }
        val sealed = if (key.isNotBlank()) SecretBox.seal(key.trim()) else list.getOrNull(i)?.sealedKey
        val r = Recipient(id ?: newId(), name.trim(), url.trim(), sealed)
        if (i >= 0) list[i] = r else list += r
        prefs.edit().putString("recipients", toJson(list)).apply()
    }

    @Synchronized fun delete(id: String) {
        prefs.edit().putString("recipients", toJson(recipients().filterNot { it.id == id })).apply()
    }

    suspend fun send(r: Recipient, message: String, via: String): ButlerSent = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val key = r.sealedKey?.let(SecretBox::open)
        fun fail(e: String) = ButlerSent(now, r.name, message, via, null, e)
        val result = when {
            r.url.isBlank() || key.isNullOrBlank() -> fail("「${r.name}」未設定好：請到 MollyHub 設定 › 傳話對象 填網址和密鑰")
            !r.url.startsWith("https://") -> fail("網址要用 https://")
            keyProblem(key, r.url) != null -> fail(keyProblem(key, r.url)!!)
            else -> try {
                val c = (URL(r.url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"; doOutput = true; connectTimeout = 15_000; readTimeout = 20_000
                    setRequestProperty("Authorization", "Bearer $key")
                    setRequestProperty("Content-Type", "application/json")
                }
                try {
                    c.outputStream.use { it.write(JSONObject().put("message", message).toString().toByteArray()) }
                    val code = c.responseCode
                    val body = runCatching { (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes() }?.let { String(it) } }.getOrNull()
                    ButlerSent(now, r.name, message, via, code, if (code in 200..299) null else httpError(code, body))
                } finally { c.disconnect() }
            } catch (e: Exception) {
                // Never show e.message: header errors quote the header value, i.e. the key.
                fail(when (e) {
                    is java.net.UnknownHostException, is java.net.ConnectException -> "連唔到伺服器：檢查網絡或網址"
                    is java.net.SocketTimeoutException -> "伺服器太耐冇回應（逾時），等陣再試"
                    is IllegalArgumentException -> "密鑰格式唔啱：請撳「修改」重新貼密鑰"
                    else -> "傳送失敗（${e.javaClass.simpleName}）"
                })
            }
        }
        record(result)
        result
    }

    @Synchronized private fun record(s: ButlerSent) {
        val arr = runCatching { JSONArray(prefs.getString("history", "[]")) }.getOrDefault(JSONArray())
        val next = JSONArray().put(JSONObject().put("at", s.at).put("to", s.to).put("message", s.message).put("via", s.via)
            .put("status", s.status ?: JSONObject.NULL).put("error", s.error ?: JSONObject.NULL))
        for (i in 0 until minOf(arr.length(), MAX_HISTORY - 1)) next.put(arr.get(i))
        prefs.edit().putString("history", next.toString()).apply()
    }

    /** Newest first. */
    fun history(): List<ButlerSent> {
        val arr = runCatching { JSONArray(prefs.getString("history", "[]")) }.getOrDefault(JSONArray())
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            ButlerSent(o.getLong("at"), o.optString("to", "管家"), o.optString("message"), o.optString("via"),
                if (o.isNull("status")) null else o.optInt("status"),
                // 0.14.0/0.14.1 stored raw exception text, which can quote the Authorization header.
                if (o.isNull("error")) null else o.optString("error").let { e -> if (e.contains("header", true)) "密鑰格式唔啱" else e })
        }
    }

    private fun newId() = java.util.UUID.randomUUID().toString().take(8)

    companion object {
        const val MAX_HISTORY = 300
        private const val WHERE = "真正嘅密鑰要喺 Cursor 個自動化（routine）設定頁複製。"
        private val UUID = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")

        /** Why [key] can't be a Bearer key (pasted URL, curl, placeholder, webhook id…), or null if it looks fine. */
        fun keyProblem(key: String, url: String): String? {
            val k = key.trim()
            if (k.isEmpty()) return null
            return when {
                k.contains("curl", true) || k.contains("Bearer", true) || k.contains("://") || k.contains('\n') ->
                    "呢格只貼密鑰本身，唔好貼成段 curl 或網址。$WHERE"
                k.any { it.code >= 128 } -> "密鑰唔會有中文：「你複製到嘅密鑰」只係範例字。$WHERE"
                k.any { it.isWhitespace() } -> "密鑰入面唔應該有空格。$WHERE"
                UUID.matches(k) || (url.isNotBlank() && url.trimEnd('/').substringAfterLast('/') == k) ->
                    "呢個係 webhook 網址入面嘅 id，唔係密鑰。$WHERE"
                k.length < 12 -> "密鑰太短，可能冇複製齊。$WHERE"
                else -> null
            }
        }

        fun httpError(code: Int, body: String?): String = when (code) {
            401, 403 -> "密鑰唔啱（HTTP $code）。$WHERE 再撳「修改」貼上"
            404 -> "網址唔啱或自動化已刪除（HTTP 404）"
            429 -> "傳得太密，等陣再試（HTTP 429）"
            in 500..599 -> "Cursor 嗰邊出錯（HTTP $code），等陣再試"
            else -> "HTTP $code" + (body?.take(200)?.let { ": $it" } ?: "")
        }

        /** Pulls the webhook URL and Bearer key out of a pasted curl command (or a bare URL). Placeholder keys are ignored. */
        fun parsePaste(input: String): Pair<String?, String?> {
            val url = Regex("https://[^\\s\"'\\\\]+").find(input)?.value
            val key = Regex("Bearer\\s+([^\\s\"'\\\\]+)").find(input)?.groupValues?.get(1)
                ?.takeIf { k -> k.length >= 12 && k.all { it.code < 128 } }
            return url to key
        }
    }
}
