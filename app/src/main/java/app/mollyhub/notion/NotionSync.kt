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
class NotionSync(private val context: Context, private val db: MollyDb, private val config: ConfigStore, private val features: app.mollyhub.data.FeatureStore) {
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
        listOf("通知資料庫" to c.notificationsDb, "截圖資料庫" to c.screenshotsDb, "流水賬資料庫" to c.ledgerDb, "飲食資料庫" to c.foodDb, "物慾資料庫" to c.wishDb,
            "生理期資料庫" to (context.applicationContext as app.mollyhub.MollyHubApp).container.period.settings.value.notionDb).forEach { (label, link) ->
            if (label in setOf("流水賬資料庫", "飲食資料庫", "物慾資料庫", "生理期資料庫") && link.isBlank()) return@forEach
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
                NotionClient.parseId(c.ledgerDb)?.let { pushed += pushLedger(client, it) }
                val box = (context.applicationContext as app.mollyhub.MollyHubApp).container
                NotionClient.parseId(c.wishDb)?.let { pushed += box.wishNotion.push(client, it) }
                if (box.period.configured()) pushed += box.period.sync()
            }.exceptionOrNull()
            // 飲食 goes the other way: pick up what 管家 added to the Food Log (every run, about every 15 minutes).
            if (NotionClient.parseId(c.foodDb) != null) (context.applicationContext as app.mollyhub.MollyHubApp).container.food.pullIfStale(10 * 60_000L)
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

    // ---- 流水賬 (one way: the phone overwrites; nothing is read back) ----

    /** Property names found in the ledger database, by role. */
    private data class LedgerProps(val title: String, val date: String?, val hkd: String?, val rmb: String?, val kind: String?, val kindMulti: Boolean, val method: String?,
        val kindOptions: Set<String> = emptySet())
    private var ledgerProps: Pair<String, LedgerProps>? = null

    private fun ledgerSchema(client: NotionClient, dbId: String): LedgerProps {
        ledgerProps?.takeIf { it.first == dbId }?.let { return it.second }
        val props = client.call("GET", "/databases/$dbId").getJSONObject("properties")
        fun type(k: String) = props.optJSONObject(k)?.optString("type")
        fun find(names: List<String>, types: Set<String>) = names.firstOrNull { it in props.keys().asSequence().toSet() && type(it) in types }
        val keys = props.keys().asSequence().toList()
        val title = keys.first { type(it) == "title" }
        fun options(k: String?): Set<String> {
            val o = k?.let { props.optJSONObject(it) } ?: return emptySet()
            val arr = o.optJSONObject(o.optString("type"))?.optJSONArray("options") ?: return emptySet()
            return List(arr.length()) { arr.getJSONObject(it).getString("name") }.toSet()
        }
        val kindKey = find(listOf("Kind", "分類", "Category"), setOf("multi_select", "select"))
        val p = LedgerProps(
            title = title,
            date = find(listOf("Date", "日期", "時間"), setOf("date")) ?: keys.firstOrNull { type(it) == "date" },
            hkd = find(listOf("HKD", "港幣", "金額"), setOf("number")),
            rmb = find(listOf("RMB", "CNY", "人民幣"), setOf("number")),
            kind = kindKey,
            kindMulti = type(kindKey ?: "") == "multi_select",
            kindOptions = options(kindKey),
            method = find(listOf("Payment Method", "帳戶", "Account", "付款方式"), setOf("select")),
        )
        ledgerProps = dbId to p
        return p
    }

    /** Spending is positive and income negative, like the rows 老大 typed by hand. */
    private fun signed(e: app.mollyhub.ledger.LedgerEntryEntity, v: Double) = if (e.direction == app.mollyhub.ledger.LedgerEntryEntity.IN) -v else v

    private fun ledgerProperties(e: app.mollyhub.ledger.LedgerEntryEntity, p: LedgerProps): JSONObject {
        val foreign = e.currency != "HKD" && e.currency != "CNY"
        val title = if (foreign) "${e.name}（${e.currency}${app.mollyhub.ledger.LedgerParse.fmtAmount(e.amount)} ≈）" else e.name
        val o = JSONObject().put(p.title, JSONObject().put("title", NotionClient.richText(title.take(200))))
        p.date?.let { o.put(it, JSONObject().put("date", JSONObject().put("start", Instant.ofEpochMilli(e.at).atZone(zone).format(dayFmt)))) }
        p.hkd?.let { k -> o.put(k, JSONObject().put("number", e.hkdValue()?.let { v -> Math.round(signed(e, v) * 100) / 100.0 } ?: JSONObject.NULL)) }
        p.rmb?.let { k -> o.put(k, JSONObject().put("number", if (e.currency == "CNY") Math.round(signed(e, e.amount) * 100) / 100.0 else JSONObject.NULL)) }
        p.kind?.let { k ->
            // Only Kind options Notion already has: a new name would quietly add an option to the database.
            val cat = e.category?.replace(",", " ")?.take(100)?.takeIf { it in p.kindOptions }
            o.put(k, if (p.kindMulti) JSONObject().put("multi_select", JSONArray().apply { cat?.let { put(JSONObject().put("name", it)) } })
                else JSONObject().put("select", cat?.let { JSONObject().put("name", it) } ?: JSONObject.NULL))
        }
        p.method?.let { k -> o.put(k, JSONObject().put("select", e.account?.let { JSONObject().put("name", it.replace(",", " ").take(100)) } ?: JSONObject.NULL)) }
        return o
    }

    private suspend fun pushLedger(client: NotionClient, dbId: String): Int {
        val dao = db.ledger()
        ledgerProps = null // re-read the schema each run so new Kind options are picked up
        // Keep the phone's category list in step with Notion's Kind options (adds, never removes).
        runCatching { ledgerSchema(client, dbId).kindOptions }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { kinds ->
            features.updateLedger { cfg -> if (kinds.all { it in cfg.categories }) cfg else cfg.copy(categories = (cfg.categories + kinds).distinct()) }
        }
        var total = 0
        var guard = 0
        while (guard++ < 40) {
            val batch = dao.needingNotion(50)
            if (batch.isEmpty()) break
            val p = ledgerSchema(client, dbId)
            for (e in batch) {
                if (e.deleted) {
                    e.notionPageId?.let { runCatching { client.call("PATCH", "/pages/$it", JSONObject().put("archived", true)) } }
                    dao.hardDelete(e.id)
                    continue
                }
                val props = ledgerProperties(e, p)
                val pageId = if (e.notionPageId != null) {
                    runCatching { client.call("PATCH", "/pages/${e.notionPageId}", JSONObject().put("properties", props)); e.notionPageId }
                        .recoverCatching { err ->
                            // Deleted in Notion: phone is the original, so put it back as a new row.
                            if (err is NotionException && (err.status == 404 || err.status == 400)) null else throw err
                        }.getOrThrow()
                        ?: createLedgerPage(client, dbId, props)
                } else createLedgerPage(client, dbId, props)
                dao.markSynced(e.id, pageId, maxOf(System.currentTimeMillis(), e.updatedAt))
                total++
            }
        }
        return total
    }

    private fun createLedgerPage(client: NotionClient, dbId: String, props: JSONObject): String =
        client.call("POST", "/pages", JSONObject().put("parent", JSONObject().put("database_id", dbId)).put("properties", props)).getString("id")

    /** Kind and Payment Method options of the ledger database, for 「從 Notion 讀取」. */
    suspend fun ledgerOptions(): Pair<List<String>, List<String>>? = withContext(Dispatchers.IO) {
        val c = config.notionNow()
        val id = NotionClient.parseId(c.ledgerDb) ?: return@withContext null
        if (c.token.isBlank()) return@withContext null
        val props = NotionClient(c.token).call("GET", "/databases/$id").getJSONObject("properties")
        fun options(k: String?): List<String> {
            val o = k?.let { props.optJSONObject(it) } ?: return emptyList()
            val arr = o.optJSONObject(o.optString("type"))?.optJSONArray("options") ?: return emptyList()
            return List(arr.length()) { arr.getJSONObject(it).getString("name") }
        }
        ledgerProps = null
        val p = ledgerSchema(NotionClient(c.token), id)
        options(p.kind) to options(p.method)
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
