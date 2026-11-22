package app.mollyhub.notion

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.mollyhub.MollyHubApp
import app.mollyhub.data.ConfigStore
import app.mollyhub.data.MollyDb
import app.mollyhub.data.NotionConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

data class NotionStatus(val lastRunAt: Long? = null, val lastError: String? = null, val pushed: Int = 0)

/**
 * The phone's database is the source of truth; Notion is a mirror.
 * Notifications → one row each in the notifications database.
 * Screenshots → one page per day in the screenshots database, each screenshot an image block.
 */
class NotionSync(private val context: Context, private val db: MollyDb, private val config: ConfigStore) {
    private val mutex = Mutex()
    private val _status = MutableStateFlow(NotionStatus())
    val status = _status.asStateFlow()
    private val zone get() = ZoneId.systemDefault()
    private val dayFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm:ss")
    private val dayPages = HashMap<String, String>()
    private var notifSchemaReady: String? = null
    private var notifTitleProp = "名稱"
    private var shotTitleProp = "名稱"

    fun schedule() {
        val wm = WorkManager.getInstance(context)
        val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        wm.enqueueUniquePeriodicWork("notion-sync", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<NotionWorker>(15, TimeUnit.MINUTES).setConstraints(net).build())
    }

    /** Debounced push soon after new data arrives. */
    fun kick() {
        val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        WorkManager.getInstance(context).enqueueUniqueWork("notion-kick", ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<NotionWorker>().setInitialDelay(60, TimeUnit.SECONDS).setConstraints(net).build())
    }

    suspend fun kickIfEnabled() { if (config.notionNow().enabled) kick() }

    /** Checks the token and both database links; returns a human-readable result. */
    suspend fun test(c: NotionConfig): String = withContext(Dispatchers.IO) {
        val client = NotionClient(c.token.trim())
        val lines = mutableListOf<String>()
        runCatching { client.call("GET", "/users/me") }.onFailure { return@withContext "金鑰無效：${it.message}" }
        listOf("通知資料庫" to c.notificationsDb, "截圖資料庫" to c.screenshotsDb).forEach { (label, link) ->
            if (link.isBlank()) { lines += "$label：未填"; return@forEach }
            val id = NotionClient.parseId(link)
            if (id == null) { lines += "$label：連結看不懂"; return@forEach }
            runCatching { client.call("GET", "/databases/$id") }
                .onSuccess { lines += "$label：可以存取（${titleOf(it)}）" }
                .onFailure { lines += "$label：無法存取，請在 Notion 把這個資料庫分享給你的整合（${it.message}）" }
        }
        lines.joinToString("\n")
    }

    suspend fun runOnce(): NotionStatus = mutex.withLock {
        withContext(Dispatchers.IO) {
            val c = config.notionNow()
            if (!c.enabled || c.token.isBlank()) return@withContext _status.value
            val client = NotionClient(c.token)
            var pushed = 0
            val err = runCatching {
                NotionClient.parseId(c.notificationsDb)?.let { pushed += pushNotifications(client, it) }
                NotionClient.parseId(c.screenshotsDb)?.let { pushed += pushScreenshots(client, it) }
            }.exceptionOrNull()
            if (err != null) Log.w("MollyHub", "Notion sync failed", err)
            NotionStatus(System.currentTimeMillis(), err?.message, pushed).also { _status.value = it }
        }
    }

    private fun titleOf(dbJson: JSONObject): String =
        dbJson.optJSONArray("title")?.let { a -> (0 until a.length()).joinToString("") { a.getJSONObject(it).optString("plain_text") } }
            ?.ifBlank { null } ?: "未命名"

    private fun titlePropName(dbJson: JSONObject): String {
        val props = dbJson.getJSONObject("properties")
        return props.keys().asSequence().first { props.getJSONObject(it).optString("type") == "title" }
    }

    private fun ensureNotifSchema(client: NotionClient, dbId: String) {
        if (notifSchemaReady == dbId) return
        val info = client.call("GET", "/databases/$dbId")
        notifTitleProp = titlePropName(info)
        val have = info.getJSONObject("properties").keys().asSequence().toSet()
        val want = JSONObject()
        if ("時間" !in have) want.put("時間", JSONObject().put("date", JSONObject()))
        if ("App" !in have) want.put("App", JSONObject().put("select", JSONObject()))
        if ("分類" !in have) want.put("分類", JSONObject().put("select", JSONObject()))
        if ("內容" !in have) want.put("內容", JSONObject().put("rich_text", JSONObject()))
        if ("對話" !in have) want.put("對話", JSONObject().put("rich_text", JSONObject()))
        if (want.length() > 0) client.call("PATCH", "/databases/$dbId", JSONObject().put("properties", want))
        notifSchemaReady = dbId
    }

    private fun sel(name: String) = JSONObject().put("select", JSONObject().put("name", name.replace(",", " ").take(100)))

    private suspend fun pushNotifications(client: NotionClient, dbId: String): Int {
        val dao = db.notifications()
        val cats = db.categories().all().associateBy { it.id }
        var total = 0
        while (true) {
            val batch = dao.unsynced(50)
            if (batch.isEmpty()) break
            ensureNotifSchema(client, dbId)
            val skipped = mutableListOf<Long>()
            for (n in batch) {
                val cat = cats[n.categoryId]
                if (cat != null && !cat.syncToNotion) { skipped += n.id; continue }
                val body = buildString {
                    val msgs = n.messagesJson?.let { runCatching { JSONArray(it) }.getOrNull() }
                    if (msgs != null && msgs.length() > 0) {
                        for (i in 0 until msgs.length()) {
                            val m = msgs.getJSONObject(i)
                            append(m.optString("sender").ifBlank { "?" }).append("：").append(m.optString("text")).append('\n')
                        }
                    } else append(n.bigText ?: n.text ?: "")
                }.trim()
                val props = JSONObject()
                    .put(notifTitleProp, JSONObject().put("title", NotionClient.richText((n.title ?: n.appLabel).take(200))))
                    .put("時間", JSONObject().put("date", JSONObject().put("start",
                        Instant.ofEpochMilli(n.postedAt).atZone(zone).toOffsetDateTime().toString())))
                    .put("App", sel(n.appLabel))
                    .put("分類", sel(cat?.name ?: "未分類"))
                    .put("內容", JSONObject().put("rich_text", NotionClient.richText(body)))
                n.conversationTitle?.let { props.put("對話", JSONObject().put("rich_text", NotionClient.richText(it))) }
                client.call("POST", "/pages", JSONObject().put("parent", JSONObject().put("database_id", dbId)).put("properties", props))
                dao.markSynced(listOf(n.id), System.currentTimeMillis())
                total++
            }
            if (skipped.isNotEmpty()) dao.markSynced(skipped, 0) // 0 = intentionally not mirrored
        }
        return total
    }

    private fun dayPage(client: NotionClient, dbId: String, day: String): String {
        dayPages["$dbId/$day"]?.let { return it }
        val info = client.call("GET", "/databases/$dbId")
        shotTitleProp = titlePropName(info)
        val found = client.call("POST", "/databases/$dbId/query", JSONObject().put("filter",
            JSONObject().put("property", shotTitleProp).put("title", JSONObject().put("equals", day))))
            .getJSONArray("results")
        val id = if (found.length() > 0) found.getJSONObject(0).getString("id") else {
            client.call("POST", "/pages", JSONObject()
                .put("parent", JSONObject().put("database_id", dbId))
                .put("properties", JSONObject().put(shotTitleProp, JSONObject().put("title", NotionClient.richText(day))))
            ).getString("id")
        }
        dayPages["$dbId/$day"] = id
        return id
    }

    private suspend fun pushScreenshots(client: NotionClient, dbId: String): Int {
        val dao = db.screenshots()
        var total = 0
        while (true) {
            val batch = dao.unsynced(20)
            if (batch.isEmpty()) break
            for (s in batch) {
                val file = s.path?.let(::File)
                if (file == null || !file.exists()) { dao.markSynced(s.id, 0, null); continue }
                val z = Instant.ofEpochMilli(s.takenAt).atZone(zone)
                val page = dayPage(client, dbId, z.format(dayFmt))
                val uploadId = client.uploadFile(file, "image/jpeg")
                val trigger = when (s.trigger) { "open" -> "開啟時"; "interval" -> "定時"; "daily" -> "每日"; else -> "手動" }
                val caption = "${z.format(timeFmt)} · ${s.appLabel ?: s.packageName ?: "?"} · $trigger"
                val res = client.call("PATCH", "/blocks/$page/children", JSONObject().put("children", JSONArray().put(
                    JSONObject().put("type", "image").put("image", JSONObject()
                        .put("type", "file_upload").put("file_upload", JSONObject().put("id", uploadId))
                        .put("caption", NotionClient.richText(caption))))))
                val blockId = res.optJSONArray("results")?.optJSONObject(0)?.optString("id")
                dao.markSynced(s.id, System.currentTimeMillis(), blockId)
                total++
            }
        }
        return total
    }

    /** Removes one screenshot's image block from Notion (used by 「兩邊都刪」). */
    suspend fun deleteBlock(blockId: String) = withContext(Dispatchers.IO) {
        val c = config.notionNow()
        if (c.token.isBlank()) return@withContext
        NotionClient(c.token).call("DELETE", "/blocks/$blockId")
    }
}

class NotionWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as MollyHubApp
        val s = app.container.notion.runOnce()
        return if (s.lastError == null) Result.success() else Result.retry()
    }
}
