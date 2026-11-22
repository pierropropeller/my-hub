package app.mollyhub.notion

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class NotionException(val status: Int, message: String) : IOException(message)

/** Tiny Notion REST client. Calls are spaced ~350 ms apart to stay under Notion's ~3 requests/second. */
class NotionClient(private val token: String) {
    private val base = "https://api.notion.com/v1"
    private var lastCall = 0L

    private fun pace() {
        val wait = 350 - (System.currentTimeMillis() - lastCall)
        if (wait > 0) Thread.sleep(wait)
        lastCall = System.currentTimeMillis()
    }

    fun call(method: String, path: String, body: JSONObject? = null): JSONObject {
        repeat(4) { attempt ->
            pace()
            val c = (URL(base + path).openConnection() as HttpURLConnection).apply {
                setMethod(this, method)
                connectTimeout = 15_000; readTimeout = 60_000
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Notion-Version", "2022-06-28")
                if (body != null) { doOutput = true; setRequestProperty("Content-Type", "application/json") }
            }
            body?.let { b -> c.outputStream.use { it.write(b.toString().toByteArray()) } }
            val code = c.responseCode
            val text = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty()
            if (code == 429 || code >= 500) {
                Thread.sleep((c.getHeaderField("Retry-After")?.toLongOrNull() ?: (2L shl attempt)) * 1000)
                return@repeat
            }
            if (code >= 400) throw NotionException(code, runCatching { JSONObject(text).optString("message") }.getOrNull() ?: text)
            return if (text.isBlank()) JSONObject() else JSONObject(text)
        }
        throw NotionException(429, "Notion 一直回應太忙")
    }

    /** Android's stack accepts PATCH; plain JDK refuses it, so fall back to setting the field directly. */
    private fun setMethod(c: HttpURLConnection, method: String) {
        try { c.requestMethod = method } catch (e: java.net.ProtocolException) {
            val f = HttpURLConnection::class.java.getDeclaredField("method")
            f.isAccessible = true
            f.set(c, method)
        }
    }

    /** Uploads a small file (< 20 MB) and returns its file_upload id. */
    fun uploadFile(file: File, contentType: String): String {
        val created = call("POST", "/file_uploads", JSONObject().put("filename", file.name).put("content_type", contentType))
        val id = created.getString("id")
        pace()
        val boundary = "----molly" + System.nanoTime()
        val c = (URL("$base/file_uploads/$id/send").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true
            connectTimeout = 15_000; readTimeout = 120_000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Notion-Version", "2022-06-28")
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }
        c.outputStream.use { out ->
            out.write("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"${file.name}\"\r\nContent-Type: $contentType\r\n\r\n".toByteArray())
            file.inputStream().use { it.copyTo(out) }
            out.write("\r\n--$boundary--\r\n".toByteArray())
        }
        val code = c.responseCode
        if (code >= 400) throw NotionException(code, c.errorStream?.bufferedReader()?.readText().orEmpty())
        return id
    }

    companion object {
        /** Accepts a full Notion link or a bare id; returns the dashed UUID form. */
        fun parseId(linkOrId: String): String? {
            val noQuery = linkOrId.substringBefore('?').substringBefore('#')
            val hex = Regex("[0-9a-fA-F]{32}").findAll(noQuery.replace("-", "")).lastOrNull()?.value ?: return null
            return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20)}".lowercase()
        }

        fun richText(s: String): JSONArray {
            val arr = JSONArray()
            s.take(6000).chunked(1900).forEach { arr.put(JSONObject().put("type", "text").put("text", JSONObject().put("content", it))) }
            return arr
        }
    }
}
