package app.mollyhub.x

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import app.mollyhub.data.MollyDb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Public, login-free tweet lookups (same approach as the Drawer app): api.fxtwitter.com first,
 * api.vxtwitter.com as a fallback. Locked accounts and anything that needs login are out of reach.
 */
class XClient {
    private val ua = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1"

    private fun open(url: String, follow: Boolean = true) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000; readTimeout = 20_000
        instanceFollowRedirects = follow
        setRequestProperty("User-Agent", ua)
        setRequestProperty("Accept-Language", "zh-TW,zh;q=0.9,ja;q=0.8,en;q=0.7")
    }

    /** Body for any status code: the mirrors put their error JSON in 404 bodies. */
    private fun get(url: String): String {
        val c = open(url)
        try {
            val code = c.responseCode
            val body = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty()
            if (code >= 500 || (code >= 400 && !body.trimStart().startsWith("{"))) throw IOException("HTTP $code")
            return body
        } finally { c.disconnect() }
    }

    /** t.co → where it points. */
    fun resolveShort(url: String): String? = runCatching {
        var u = url
        repeat(4) {
            val c = open(u, follow = false)
            val loc = try { c.responseCode; c.getHeaderField("Location") } finally { c.disconnect() }
            if (loc.isNullOrBlank()) return@runCatching u
            u = URL(URL(u), loc).toString()
            if (XParse.findTweet(u) != null) return@runCatching u
        }
        u
    }.getOrNull()

    fun tweet(id: String, handle: String?): XTweet {
        val h = handle ?: "i"
        val errors = mutableListOf<String>()
        try { return XParse.fxTweet(get("https://api.fxtwitter.com/$h/status/$id")) } catch (e: XException) {
            if (e.notFound) throw XException("找不到這則推文（刪了、帳號上鎖或不存在）", notFound = true)
            errors += "fxtwitter: ${e.message}"
        } catch (e: IOException) { errors += "fxtwitter: ${e.message ?: e.javaClass.simpleName}" }
        try { return XParse.vxTweet(get("https://api.vxtwitter.com/$h/status/$id")) } catch (e: XException) {
            if (e.notFound) throw XException("找不到這則推文（刪了、帳號上鎖或不存在）", notFound = true)
            errors += "vxtwitter: ${e.message}"
        } catch (e: IOException) { errors += "vxtwitter: ${e.message ?: e.javaClass.simpleName}" }
        throw XException("查不到推文：${errors.joinToString("；")}")
    }

    fun profile(handle: String): XProfile = try {
        XParse.fxProfile(get("https://api.fxtwitter.com/$handle"))
    } catch (e: XException) {
        if (e.notFound) throw XException("找不到 @$handle（改名、停用或不存在）", notFound = true) else throw XException("查不到 @$handle：${e.message}")
    } catch (e: IOException) {
        throw XException("查不到 @$handle：${e.message ?: e.javaClass.simpleName}")
    }

    /** Streams [url] into [to] (via a temp file), up to [max] bytes. */
    fun downloadTo(url: String, to: File, max: Long = 300_000_000L) {
        val c = open(url)
        val tmp = File(to.parentFile, to.name + ".part")
        try {
            c.readTimeout = 60_000
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            if (c.contentLengthLong > max) throw IOException("影片太大（${c.contentLengthLong / 1_000_000} MB）")
            var n = 0L
            c.inputStream.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val r = input.read(buf); if (r < 0) break
                        n += r; if (n > max) throw IOException("影片太大")
                        out.write(buf, 0, r)
                    }
                }
            }
            if (n == 0L) throw IOException("empty")
            if (!tmp.renameTo(to)) throw IOException("rename failed")
        } finally { c.disconnect(); tmp.delete() }
    }

    fun download(url: String, max: Int = 15_000_000): ByteArray {
        val c = open(url)
        try {
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            val bytes = c.inputStream.use { it.readNBytes(max + 1) }
            if (bytes.isEmpty() || bytes.size > max) throw IOException("bad size ${bytes.size}")
            return bytes
        } finally { c.disconnect() }
    }
}

class XRepository(private val context: Context, private val db: MollyDb, val client: XClient = XClient()) {
    private val dao get() = db.x()
    private val mediaDir get() = File(context.filesDir, "x_media").apply { mkdirs() }
    private val sharedDir get() = File(context.filesDir, "shared").apply { mkdirs() }
    private val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    fun t(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(fmt)

    /** Works out which tweet [input] points at, following t.co links when needed. */
    suspend fun resolve(input: String): XParse.TweetRef? = withContext(Dispatchers.IO) {
        XParse.findTweet(input) ?: XParse.findShortLink(input)?.let { client.resolveShort(it) }?.let { XParse.findTweet(it) }
    }

    /**
     * Fetches the tweet live and (when [save]) stores it. With [saveMedia], photos, original
     * videos/GIFs and their poster frames are downloaded to the phone so they survive the tweet being deleted.
     */
    suspend fun fetch(ref: XParse.TweetRef, save: Boolean, saveMedia: Boolean, source: String): Pair<XTweet, TweetEntity?> = withContext(Dispatchers.IO) {
        val tw = client.tweet(ref.id, ref.handle)
        if (!save) return@withContext tw to null
        val old = dao.tweet(tw.id)
        val oldByUrl = XMedia.listFromJson(old?.mediaJson).associateBy { it.url }
        val oldByIndex = XMedia.listFromJson(old?.mediaJson)
        val media = tw.media.mapIndexed { i, m ->
            val prev = oldByUrl[m.url] ?: oldByIndex.getOrNull(i)?.takeIf { it.type == m.type }
            fun ok(p: String?) = p?.takeIf { File(it).exists() }
            // 0.7.0 saved only the poster frame of a video, in `local`.
            val prevIsThumbOnly = m.isVideo && prev?.local?.let { it.endsWith(".jpg") || it.endsWith(".png") } == true
            var local = ok(prev?.local)?.takeUnless { prevIsThumbOnly }
            var thumb = ok(prev?.localThumb) ?: if (prevIsThumbOnly) ok(prev?.local) else null
            if (saveMedia) {
                if (local == null) local = runCatching { saveMediaFile(tw.id, i, m) }.getOrNull()
                if (m.isVideo && thumb == null) thumb = runCatching { saveThumb(tw.id, i, m) }.getOrNull()
            }
            m.copy(local = local, localThumb = thumb)
        }
        val now = System.currentTimeMillis()
        val e = TweetEntity(
            tweetId = tw.id, authorHandle = tw.author.handle, authorName = tw.author.name, text = tw.text,
            createdAt = tw.createdAt, json = XParse.tweetJson(tw.copy(media = media), ::t).toString(),
            mediaJson = XMedia.listToJson(media).toString(), savedAt = old?.savedAt ?: now, fetchedAt = now,
            source = old?.source ?: source,
        )
        dao.upsertTweet(e)
        tw.copy(media = media) to e
    }

    private fun saveMediaFile(id: String, i: Int, m: XMedia): String {
        if (m.isVideo) {
            // The original mp4 (GIFs come as mp4 too).
            val f = File(mediaDir, "${id}_$i.mp4")
            client.downloadTo(m.url, f)
            return f.absolutePath
        }
        // Photos: ask pbs.twimg.com for the original size.
        val bytes = runCatching { client.download(origPhoto(m.url)) }.getOrElse { client.download(m.url) }
        return writeImage(bytes, "${id}_$i")
    }

    private fun saveThumb(id: String, i: Int, m: XMedia): String =
        writeImage(client.download(m.thumbnailUrl ?: throw IOException("no thumbnail")), "${id}_${i}_thumb")

    private fun writeImage(bytes: ByteArray, base: String): String {
        val ext = if (bytes.size > 3 && bytes[1] == 'P'.code.toByte() && bytes[2] == 'N'.code.toByte()) "png" else "jpg"
        val f = File(mediaDir, "$base.$ext")
        f.writeBytes(bytes)
        return f.absolutePath
    }

    private fun origPhoto(url: String): String =
        if (url.contains("pbs.twimg.com/media/")) url.substringBefore('?').let { base ->
            val ext = base.substringAfterLast('.', "jpg")
            "${base.substringBeforeLast('.')}?format=$ext&name=orig"
        } else url

    /**
     * Stores something shared into the app. Images are copied in right away (the content URIs
     * stop working once the sharing app lets go); a tweet link in the text is fetched afterwards.
     */
    suspend fun saveShare(text: String?, uris: List<Uri>, fromPackage: String?): ShareEntity = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val paths = uris.mapIndexedNotNull { i, u -> runCatching { copyIn(context.contentResolver, u, "${now}_$i") }.getOrNull() }
        val e = ShareEntity(sharedAt = now, text = text?.trim()?.ifBlank { null },
            tweetId = null, imagesJson = JSONArray(paths).toString(), fromPackage = fromPackage)
        e.copy(id = dao.insertShare(e))
    }

    /** Second half of a share: fetch the tweet its text links to, if any. */
    suspend fun fetchShareTweet(s: ShareEntity): ShareResult = withContext(Dispatchers.IO) {
        val n = shareImages(s).size
        val ref = s.text?.let { runCatching { resolve(it) }.getOrNull() } ?: return@withContext ShareResult(s.id, n, null, null)
        try {
            val (tw, _) = fetch(ref, save = true, saveMedia = true, source = "share")
            dao.setShareTweet(s.id, tw.id, null)
            ShareResult(s.id, n, tw, null)
        } catch (e: Exception) {
            val msg = e.message ?: e.javaClass.simpleName
            dao.setShareTweet(s.id, ref.id, msg)
            ShareResult(s.id, n, null, msg)
        }
    }

    private fun copyIn(cr: ContentResolver, uri: Uri, base: String): String {
        val type = cr.getType(uri)
        val ext = type?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) } ?: "jpg"
        val f = File(sharedDir, "$base.$ext")
        cr.openInputStream(uri)!!.use { input -> f.outputStream().use { input.copyTo(it) } }
        if (f.length() == 0L) { f.delete(); throw IOException("empty") }
        return f.absolutePath
    }

    data class ShareResult(val shareId: Long, val images: Int, val tweet: XTweet?, val error: String?)

    fun shareImages(s: ShareEntity): List<String> = runCatching {
        val a = JSONArray(s.imagesJson); (0 until a.length()).map { a.getString(it) }
    }.getOrDefault(emptyList())

    /** The stored tweet as MCP JSON, with times in the phone's zone and saved-copy info. */
    fun storedJson(e: TweetEntity): JSONObject = JSONObject(e.json).apply {
        e.createdAt?.let { put("created_at", t(it)) }
        val media = XMedia.listFromJson(e.mediaJson)
        if (media.isNotEmpty()) put("media", JSONArray().apply {
            media.forEach { m ->
                put(m.copy(local = null, localThumb = null).toJson().put("saved_on_phone", m.local?.let { File(it).exists() } == true)
                    .apply { if (m.isVideo) put("video_mb", m.local?.let { File(it) }?.takeIf { it.exists() }?.let { Math.round(it.length() / 1e5) / 10.0 } ?: JSONObject.NULL) })
            }
        })
        put("saved_at", t(e.savedAt)).put("fetched_at", t(e.fetchedAt)).put("source", e.source)
    }
}
