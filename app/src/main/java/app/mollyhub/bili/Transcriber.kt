package app.mollyhub.bili

import android.content.Context
import java.io.DataOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Speech-to-text through any OpenAI-compatible /audio/transcriptions endpoint (Groq by default: free key, Whisper large v3).
 * Used only for videos that have neither human nor Bilibili AI subtitles.
 */
class Transcriber(context: Context) {
    private val prefs = context.getSharedPreferences("transcribe", Context.MODE_PRIVATE)

    var baseUrl: String
        get() = prefs.getString("base_url", null)?.ifBlank { null } ?: DEFAULT_BASE
        set(v) = prefs.edit().putString("base_url", v.trim().trimEnd('/')).apply()
    var apiKey: String
        get() = prefs.getString("api_key", "").orEmpty()
        set(v) = prefs.edit().putString("api_key", v.trim()).apply()
    var model: String
        get() = prefs.getString("model", null)?.ifBlank { null } ?: DEFAULT_MODEL
        set(v) = prefs.edit().putString("model", v.trim()).apply()

    val configured get() = apiKey.isNotBlank()

    /** One audio file → verbose_json text (segments with start/end seconds). */
    fun transcribe(file: File, language: String?): String {
        val boundary = "----molly" + System.nanoTime()
        val c = (URL("$baseUrl/audio/transcriptions").openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 180_000; doOutput = true; requestMethod = "POST"
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            setChunkedStreamingMode(64 * 1024)
        }
        try {
            DataOutputStream(c.outputStream).use { o ->
                fun field(k: String, v: String) {
                    o.writeBytes("--$boundary\r\nContent-Disposition: form-data; name=\"$k\"\r\n\r\n")
                    o.write(v.toByteArray()); o.writeBytes("\r\n")
                }
                field("model", model)
                field("response_format", "verbose_json")
                field("temperature", "0")
                language?.takeIf { it.isNotBlank() }?.let { field("language", it) }
                o.writeBytes("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"${file.name}\"\r\nContent-Type: audio/mp4\r\n\r\n")
                file.inputStream().use { it.copyTo(o, 64 * 1024) }
                o.writeBytes("\r\n--$boundary--\r\n")
            }
            val code = c.responseCode
            val body = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code == 401) throw BiliException("語音轉文字的 API key 不對（401），請到 MollyHub 設定 › 帳號管理 重新填")
            if (code == 429) throw BiliException("語音轉文字服務限流（429），過一陣再試")
            if (code >= 400) throw BiliException("語音轉文字失敗 HTTP $code ${body.take(200)}")
            return body
        } finally { c.disconnect() }
    }

    companion object {
        const val DEFAULT_BASE = "https://api.groq.com/openai/v1"
        const val DEFAULT_MODEL = "whisper-large-v3"
    }
}
