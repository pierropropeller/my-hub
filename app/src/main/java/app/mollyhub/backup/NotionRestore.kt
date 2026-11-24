package app.mollyhub.backup

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.mollyhub.MollyHubApp
import app.mollyhub.data.ConfigStore
import app.mollyhub.data.MollyDb
import app.mollyhub.notion.NotionClient
import app.mollyhub.notion.NotionException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class RestoreStatus(val total: Int = 0, val done: Int = 0, val failed: Int = 0, val error: String? = null) {
    val pending get() = total - done - failed
}

/**
 * After an import, screenshots that were already in Notion (and weren't packed into the file)
 * are downloaded back from their Notion image blocks, a few at a time in the background.
 */
class NotionRestore(private val context: Context, private val db: MollyDb, private val config: ConfigStore) {
    private val queueFile get() = File(context.filesDir, "notion-restore.json")
    private val mutex = Mutex()
    private val _status = MutableStateFlow(load())
    val status = _status.asStateFlow()

    private fun load(): RestoreStatus = runCatching {
        val o = JSONObject(queueFile.readText())
        RestoreStatus(o.getInt("total"), o.getInt("done"), o.optInt("failed"))
    }.getOrDefault(RestoreStatus())

    private fun queue(): MutableList<Long> = runCatching {
        val a = JSONObject(queueFile.readText()).getJSONArray("ids")
        (0 until a.length()).map { a.getLong(it) }.toMutableList()
    }.getOrDefault(mutableListOf())

    private fun save(ids: List<Long>, s: RestoreStatus) {
        queueFile.writeText(JSONObject().put("ids", JSONArray(ids)).put("total", s.total).put("done", s.done).put("failed", s.failed).toString())
        _status.value = s
    }

    suspend fun enqueue(ids: List<Long>) = mutex.withLock {
        val q = queue().apply { addAll(ids) }
        val s = _status.value
        save(q, s.copy(total = s.total + ids.size))
        kick()
    }

    fun kick() {
        val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        WorkManager.getInstance(context).enqueueUniqueWork("notion-restore", ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<NotionRestoreWorker>().setConstraints(net)
                .setBackoffCriteria(androidx.work.BackoffPolicy.LINEAR, 30, java.util.concurrent.TimeUnit.SECONDS).build())
    }

    /** Returns true when the queue is empty. */
    suspend fun runOnce(): Boolean = mutex.withLock {
        withContext(Dispatchers.IO) {
            val q = queue()
            if (q.isEmpty()) return@withContext true
            val token = config.notionNow().token
            if (token.isBlank()) { _status.value = _status.value.copy(error = "還沒有 Notion 金鑰"); return@withContext true }
            val client = NotionClient(token)
            val dayFmt = DateTimeFormatter.ofPattern("yyyyMMdd")
            val timeFmt = DateTimeFormatter.ofPattern("HHmmss")
            var s = _status.value.copy(error = null)
            val it = q.iterator()
            var n = 0
            while (it.hasNext() && n < 40) {
                val id = it.next(); n++
                val shot = db.screenshots().get(id)
                val ok = shot?.notionBlockId != null && runCatching {
                    val block = client.call("GET", "/blocks/${shot.notionBlockId}")
                    val img = block.getJSONObject("image")
                    val url = img.optJSONObject(img.optString("type"))?.optString("url").orEmpty()
                    require(url.isNotEmpty()) { "no image url" }
                    val z = Instant.ofEpochMilli(shot.takenAt).atZone(ZoneId.systemDefault())
                    val folder = File(File(context.filesDir, "screenshots"), z.format(dayFmt)).apply { mkdirs() }
                    val f = File(folder, "${z.format(timeFmt)}_${shot.trigger}_${shot.packageName ?: "unknown"}.jpg")
                    (URL(url).openConnection() as HttpURLConnection).run {
                        connectTimeout = 15_000; readTimeout = 60_000
                        inputStream.use { input -> f.outputStream().use { input.copyTo(it) } }
                    }
                    db.screenshots().setPath(id, f.absolutePath)
                }.onFailure { e -> if (e is NotionException && e.status == 401) throw e }.isSuccess
                it.remove()
                s = if (ok) s.copy(done = s.done + 1) else s.copy(failed = s.failed + 1)
                save(q, s)
            }
            q.isEmpty()
        }
    }
}

class NotionRestoreWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as MollyHubApp
        return try {
            // Batches of 40; give the rest back to WorkManager every few minutes so it isn't stopped mid-way.
            val until = System.currentTimeMillis() + 5 * 60_000
            while (System.currentTimeMillis() < until) {
                if (app.container.notionRestore.runOnce()) return Result.success()
            }
            Result.retry()
        } catch (e: Exception) {
            Result.retry()
        }
    }
}
