package app.mollyhub.backup

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.room.withTransaction
import app.mollyhub.AppContainer
import app.mollyhub.BuildConfigInfo
import app.mollyhub.data.OtherMcp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.coroutines.coroutineContext

/** What can go into an export, with counts and rough sizes for the checklist. */
data class ExportSummary(
    val notifications: Int, val notificationBytes: Long,
    /** Of [notifications], how many are already in Notion. */
    val notificationsInNotion: Int,
    val categories: Int, val apps: Int,
    val sessions: Int, val events: Int,
    val shotsUnsynced: Int, val shotsUnsyncedBytes: Long,
    val shotsSynced: Int, val shotsSyncedBytes: Long,
    val ocr: Int, val ocrBytes: Long,
    val mcps: Int,
)

data class ExportOptions(
    val notifications: Boolean = true,
    /** Also pack notifications already in Notion (otherwise they're pulled back from Notion on import). */
    val notificationsSynced: Boolean = false,
    val rules: Boolean = true,
    val timeline: Boolean = true,
    val shotsUnsynced: Boolean = true,
    val shotsSynced: Boolean = false,
    val ocr: Boolean = true,
    val connections: Boolean = true,
)

data class BackupProgress(
    val running: Boolean = false,
    val stage: String = "",
    val done: Int = 0,
    val total: Int = 0,
    val startedAt: Long = 0,
    /** Set when finished. */
    val result: BackupResult? = null,
    val error: String? = null,
)

data class BackupResult(val where: String, val lines: List<Pair<String, String>>, val seconds: Long, val notionPending: Int = 0)

/** The manifest of an export file, read before importing. */
data class BackupManifest(
    val exportedAt: Long, val appVersion: String, val encrypted: Boolean,
    val counts: JSONObject, val firstNotification: Long?, val lastNotification: Long?,
    val fileName: String, val fileBytes: Long,
)

/**
 * Packs MollyHub's data into one `.mhub` file (a zip of JSON lines plus screenshot JPEGs) and reads it back.
 * Tokens only go in when an export password is set; they're encrypted with it (see [BackupCrypto]).
 */
class BackupManager(private val context: Context, private val c: AppContainer) {
    private val _export = MutableStateFlow(BackupProgress())
    val exportState = _export.asStateFlow()
    private val _import = MutableStateFlow(BackupProgress())
    val importState = _import.asStateFlow()
    private var exportJob: Job? = null

    private val shotsDir get() = File(context.filesDir, "screenshots")
    private fun fileSize(p: String?) = p?.let { File(it).length() } ?: 0L

    suspend fun summary(): ExportSummary {
        val shots = c.db.screenshots().all()
        val unsynced = shots.filter { it.path != null && it.notionBlockId == null }
        val synced = shots.filter { it.path != null && it.notionBlockId != null }
        val ocr = shots.filter { it.ocrText != null }
        val n = c.db.notifications().count()
        return ExportSummary(
            notifications = n, notificationBytes = n * 700L, notificationsInNotion = c.db.notifications().countInNotion(),
            categories = c.db.categories().count(), apps = c.db.apps().all().size,
            sessions = c.db.timeline().sessionCount(), events = 0,
            shotsUnsynced = unsynced.size, shotsUnsyncedBytes = unsynced.sumOf { fileSize(it.path) },
            shotsSynced = synced.size, shotsSyncedBytes = synced.sumOf { fileSize(it.path) },
            ocr = ocr.size, ocrBytes = ocr.sumOf { (it.ocrText?.length ?: 0) * 3L },
            mcps = c.config.otherMcps.first().size,
        )
    }

    fun defaultFileName(): String = "mollyhub-${LocalDate.now()}.mhub"

    /** Creates Download/MollyHub/<name> through MediaStore (no storage permission needed). */
    fun createInDownloads(name: String): Uri? {
        val v = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/MollyHub")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        return context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)
    }

    fun cancelExport() { exportJob?.cancel() }

    fun startExport(scope: CoroutineScope, target: Uri, where: String, opts: ExportOptions, password: String?) {
        if (_export.value.running) return
        val started = System.currentTimeMillis()
        _export.value = BackupProgress(running = true, stage = "準備中", startedAt = started)
        exportJob = scope.launch {
            try {
                val lines = export(target, opts, password?.takeIf { it.isNotEmpty() })
                finishPending(target)
                _export.value = BackupProgress(result = BackupResult(where, lines, (System.currentTimeMillis() - started) / 1000))
            } catch (e: Throwable) {
                runCatching { context.contentResolver.delete(target, null, null) }
                _export.value = BackupProgress(error = if (e is kotlinx.coroutines.CancellationException) "已取消" else "匯出失敗：${e.message}")
            }
        }
    }

    private fun finishPending(uri: Uri) {
        if (uri.authority != MediaStore.AUTHORITY) return
        runCatching { context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null) }
    }

    private fun progress(stage: String, done: Int, total: Int) {
        _export.value = _export.value.copy(stage = stage, done = done, total = total)
    }

    private suspend fun export(target: Uri, o: ExportOptions, password: String?): List<Pair<String, String>> {
        val out = context.contentResolver.openOutputStream(target, "w") ?: error("無法寫入檔案")
        val db = c.db
        val shots = db.screenshots().all()
        val packed = shots.filter { s ->
            s.path != null && File(s.path).exists() &&
                ((s.notionBlockId == null && o.shotsUnsynced) || (s.notionBlockId != null && o.shotsSynced))
        }
        val packedIds = packed.map { it.id }.toHashSet()
        val inNotion = db.notifications().countInNotion()
        val notifCount = if (!o.notifications) 0 else if (o.notificationsSynced) db.notifications().count() else db.notifications().count() - inNotion
        val sessions = if (o.timeline) db.timeline().allSessions() else emptyList()
        val events = if (o.timeline) db.timeline().allEvents() else emptyList()
        val gaps = if (o.timeline) db.timeline().allGaps() else emptyList()
        val summary = mutableListOf<Pair<String, String>>()

        ZipOutputStream(out.buffered()).use { zip ->
            fun put(name: String, text: String) { zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray()); zip.closeEntry() }

            val counts = JSONObject().put("notifications", notifCount)
                .put("notifications_notion", if (o.notifications && !o.notificationsSynced) inNotion else 0).put("sessions", sessions.size).put("events", events.size)
                .put("screenshots_packed", packed.size)
                .put("screenshots_notion", shots.count { it.id !in packedIds && it.path != null && it.notionBlockId != null })
                .put("categories", if (o.rules) db.categories().count() else 0)
                .put("mcps", if (o.connections) c.config.otherMcps.first().size else 0)
                .put("secrets", password != null)
            put("manifest.json", JSONObject().put("format", BackupJson.FORMAT).put("exportedAt", System.currentTimeMillis())
                .put("appVersion", BuildConfigInfo.versionName(context)).put("fromPackage", context.packageName)
                .put("encrypted", password != null).put("counts", counts)
                .put("firstNotification", db.notifications().firstPostedAt() ?: JSONObject.NULL)
                .put("lastNotification", db.notifications().lastPostedAt() ?: JSONObject.NULL)
                .put("includes", JSONObject().put("notifications", o.notifications).put("rules", o.rules).put("timeline", o.timeline)
                    .put("ocr", o.ocr).put("connections", o.connections)).toString(2))

            if (password != null) {
                put("secrets.enc", BackupCrypto.encrypt(secrets().toString().toByteArray(), password).toString())
                summary += "密碼與 token" to "已加密"
            }
            if (o.rules || o.connections) put("config.json", config(o).toString())

            if (o.rules) {
                put("categories.json", JSONArray().apply { db.categories().all().forEach { put(BackupJson.category(it)) } }.toString())
                put("apps.json", JSONArray().apply { db.apps().all().forEach { put(BackupJson.app(it)) } }.toString())
                summary += "分類與規則" to "${db.categories().count()} 個分類"
            }
            if (o.notifications) {
                zip.putNextEntry(ZipEntry("notifications.jsonl"))
                var after = 0L; var n = 0
                while (true) {
                    coroutineContext.ensureActive()
                    val page = db.notifications().page(after, 500)
                    if (page.isEmpty()) break
                    val keep = if (o.notificationsSynced) page else page.filter { (it.notionSyncedAt ?: 0L) <= 0L }
                    keep.forEach { zip.write((BackupJson.notification(it).toString() + "\n").toByteArray()) }
                    after = page.last().id; n += keep.size
                    progress("打包中：通知 $n / $notifCount", n, notifCount)
                }
                zip.closeEntry()
                summary += "通知記錄" to "$n 條" + if (!o.notificationsSynced && inNotion > 0) "（另 $inNotion 條在 Notion）" else ""
            }
            if (o.timeline) {
                progress("打包中：時間線", 0, 1)
                put("sessions.jsonl", sessions.joinToString("\n") { BackupJson.session(it).toString() })
                put("device_events.jsonl", events.joinToString("\n") { BackupJson.event(it).toString() })
                put("gaps.jsonl", gaps.joinToString("\n") { BackupJson.gap(it).toString() })
                summary += "App 時間線" to "${sessions.size} 筆"
            }
            // 流水賬 always goes in: it's small and only lives on the phone (Notion only has a copy of the entries).
            run {
                val dao = db.ledger()
                val entries = dao.allEntries(); val rules = dao.rules(); val pend = dao.allPending(); val inbox = dao.allInbox()
                put("ledger_rules.jsonl", rules.joinToString("\n") { app.mollyhub.ledger.LedgerBackup.rule(it).toString() })
                put("ledger_pending.jsonl", pend.joinToString("\n") { app.mollyhub.ledger.LedgerBackup.pending(it).toString() })
                put("ledger_inbox.jsonl", inbox.joinToString("\n") { app.mollyhub.ledger.LedgerBackup.inbox(it).toString() })
                put("features.json", c.features.exportRaw().toString())
                // Entries last: on import they point at the rules / inbox items / notifications read before them.
                put("ledger_entries.jsonl", entries.joinToString("\n") { app.mollyhub.ledger.LedgerBackup.entry(it).toString() })
                inbox.filter { it.status == "todo" }.forEach { i ->
                    c.ledger.paths(i).forEachIndexed { k, path ->
                        val f = File(path); if (!f.exists()) return@forEachIndexed
                        zip.putNextEntry(ZipEntry("ledger_inbox/${i.id}/%02d.jpg".format(k + 1)))
                        f.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
                }
                summary += "流水賬" to "${entries.count { !it.deleted }} 筆 · ${rules.size} 條規則" + if (inbox.isNotEmpty()) " · 收件匣 ${inbox.size} 項" else ""
            }
            // Screenshot rows always go in (they're small); images only for the ticked groups.
            put("screenshots.jsonl", shots.joinToString("\n") { BackupJson.screenshot(it, it.id in packedIds, o.ocr).toString() })
            zip.setLevel(Deflater.NO_COMPRESSION)
            packed.forEachIndexed { i, s ->
                coroutineContext.ensureActive()
                progress("打包中：截圖 ${i + 1} / ${packed.size}", i + 1, packed.size)
                zip.putNextEntry(ZipEntry("shots/${s.id}.jpg"))
                File(s.path!!).inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            summary += "截圖" to "${packed.size} 張在檔案內"
        }
        return summary
    }

    private suspend fun config(o: ExportOptions): JSONObject {
        val j = JSONObject()
        if (o.rules) {
            val s = c.config.screenshotsNow()
            j.put("screenshots", JSONObject().put("enabled", s.enabled).put("onOpenApps", JSONArray(s.onOpenApps.toList()))
                .put("intervalMinutes", s.intervalMinutes).put("intervalApps", JSONArray(s.intervalApps.toList()))
                .put("dailyTimes", JSONArray(s.dailyTimes.toList())).put("ocrEnabled", s.ocrEnabled))
            j.put("settings", JSONObject().put("recordUncategorized", c.settings.recordUncategorizedNow()).put("skipOngoing", c.settings.skipOngoingNow()))
        }
        if (o.connections) {
            val h = c.config.hubNow()
            j.put("hub", JSONObject().put("serverEnabled", h.serverEnabled).put("port", h.port).put("publicBaseUrl", h.publicBaseUrl))
            j.put("otherMcps", JSONArray().apply { c.config.otherMcps.first().forEach { put(JSONObject().put("name", it.name).put("url", it.url)) } })
            val n = c.config.notionNow()
            j.put("notion", JSONObject().put("enabled", n.enabled).put("notificationsDb", n.notificationsDb).put("screenshotsDb", n.screenshotsDb).put("ledgerDb", n.ledgerDb).put("foodDb", n.foodDb))
        }
        return j
    }

    private suspend fun secrets(): JSONObject {
        val h = c.config.hubNow()
        val oauth = File(context.filesDir, "oauth-store.json").takeIf { it.exists() }?.readText()
        return JSONObject().put("hubToken", h.hubToken).put("clientId", h.clientId).put("clientSecret", h.clientSecret)
            .put("tunnelToken", h.tunnelToken).put("notionToken", c.config.notionNow().token)
            .put("otherMcps", JSONArray().apply { c.config.otherMcps.first().forEach { put(JSONObject().put("name", it.name).put("url", it.url).put("token", it.token)) } })
            .put("oauthStore", oauth ?: JSONObject.NULL)
    }

    // ---------------------------------------------------------------- import

    fun displayName(uri: Uri): Pair<String, Long> {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cur ->
            if (cur.moveToFirst()) return (cur.getString(0) ?: "mollyhub.mhub") to cur.getLong(1)
        }
        return "mollyhub.mhub" to 0L
    }

    fun peek(uri: Uri): BackupManifest {
        val (name, size) = displayName(uri)
        context.contentResolver.openInputStream(uri)?.use { input ->
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    if (e.name == "manifest.json") {
                        val m = JSONObject(zip.readBytes().decodeToString())
                        return BackupManifest(m.getLong("exportedAt"), m.optString("appVersion"), m.optBoolean("encrypted"),
                            m.optJSONObject("counts") ?: JSONObject(),
                            m.optLong("firstNotification").takeIf { !m.isNull("firstNotification") && it > 0 },
                            m.optLong("lastNotification").takeIf { !m.isNull("lastNotification") && it > 0 }, name, size)
                    }
                }
            }
        }
        error("這不是 MollyHub 的匯出檔")
    }

    suspend fun existingNotifications() = c.db.notifications().count()

    fun startImport(scope: CoroutineScope, uri: Uri, password: String?, overwrite: Boolean, notionNotifs: Boolean = false, notionShots: Boolean = true) {
        if (_import.value.running) return
        val started = System.currentTimeMillis()
        _import.value = BackupProgress(running = true, stage = "讀取中", startedAt = started)
        scope.launch {
            try {
                val (lines0, pending) = import(uri, password, overwrite, notionShots)
                val lines = if (notionNotifs) lines0 + ("通知（Notion）" to "背景從 Notion 取回中") else lines0
                _import.value = BackupProgress(result = BackupResult("", lines, (System.currentTimeMillis() - started) / 1000, pending))
                if (notionNotifs) scope.launch { c.notionNotifRestore.restoreAll() }
            } catch (e: WrongPasswordException) {
                _import.value = BackupProgress(error = "匯出密碼不對，沒有匯入任何東西")
            } catch (e: Throwable) {
                _import.value = BackupProgress(error = "匯入失敗：${e.message}")
            }
        }
    }

    fun resetImport() { if (!_import.value.running) _import.value = BackupProgress() }
    fun resetExport() { if (!_export.value.running) _export.value = BackupProgress() }

    private fun iprogress(stage: String, done: Int = 0, total: Int = 0) {
        _import.value = _import.value.copy(stage = stage, done = done, total = total)
    }

    private fun lines(input: InputStream) = input.bufferedReader().lineSequence().filter { it.isNotBlank() }.map { JSONObject(it) }

    private suspend fun import(uri: Uri, password: String?, overwrite: Boolean, notionShots: Boolean = true): Pair<List<Pair<String, String>>, Int> {
        val db = c.db
        // Let a fresh install finish its own first timeline pass, so it doesn't wipe what we import.
        c.timeline.sync(force = true)
        c.notifications.ensureDefaultCategories()
        val catMap = HashMap<Long, Long>()
        val shotMap = HashMap<Long, Long>()
        val restore = ArrayList<Long>()
        var notifIn = 0; var notifSkipped = 0; var sessionsIn = 0; var shotsIn = 0; var shotFiles = 0
        var secretsRestored = false
        val summary = mutableListOf<Pair<String, String>>()
        val manifest = peek(uri)
        val totalNotif = manifest.counts.optInt("notifications")
        val totalShots = manifest.counts.optInt("screenshots_packed")
        val dayFmt = DateTimeFormatter.ofPattern("yyyyMMdd")
        val timeFmt = DateTimeFormatter.ofPattern("HHmmss")

        // Check the password before touching anything.
        if (manifest.encrypted) {
            if (password.isNullOrEmpty()) throw WrongPasswordException()
            readEntry(uri, "secrets.enc") { BackupCrypto.decrypt(JSONObject(it.readBytes().decodeToString()), password) }
        }

        if (overwrite) db.withTransaction {
            db.notifications().clearAll(); db.apps().clearAll(); db.categories().clearAll()
            db.timeline().clearSessions(); db.timeline().clearEvents(); db.timeline().clearGaps(); db.screenshots().clearAll()
            db.ledger().clearEntries(); db.ledger().clearRules(); db.ledger().clearPending(); db.ledger().clearInbox()
        }
        val notifMap = HashMap<Long, Long>()
        val ruleMap = HashMap<Long, Long>()
        val inboxMap = HashMap<Long, Long>()
        val inboxFiles = HashMap<Long, MutableList<String>>()
        var ledgerIn = 0
        if (overwrite) c.notifications.ensureDefaultCategories()

        context.contentResolver.openInputStream(uri)!!.use { raw ->
            ZipInputStream(raw.buffered()).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    when {
                        e.name == "secrets.enc" && password != null -> {
                            val s = JSONObject(BackupCrypto.decrypt(JSONObject(zip.readBytes().decodeToString()), password).decodeToString())
                            applySecrets(s); secretsRestored = true
                        }
                        e.name == "config.json" -> applyConfig(JSONObject(zip.readBytes().decodeToString()))
                        e.name == "categories.json" -> {
                            val existing = db.categories().all()
                            val arr = JSONArray(zip.readBytes().decodeToString())
                            for (i in 0 until arr.length()) {
                                val cat = BackupJson.category(arr.getJSONObject(i))
                                val match = existing.firstOrNull { cat.systemKey != null && it.systemKey == cat.systemKey }
                                    ?: existing.firstOrNull { it.name == cat.name }
                                catMap[cat.id] = match?.id ?: db.categories().insert(cat.copy(id = 0))
                            }
                        }
                        e.name == "apps.json" -> {
                            val arr = JSONArray(zip.readBytes().decodeToString())
                            for (i in 0 until arr.length()) {
                                val a = BackupJson.app(arr.getJSONObject(i))
                                val mine = db.apps().get(a.packageName)
                                db.apps().upsert(a.copy(
                                    manualCategoryId = a.manualCategoryId?.let { catMap[it] } ?: mine?.manualCategoryId,
                                    autoCategoryId = mine?.autoCategoryId ?: catMap[a.autoCategoryId] ?: a.autoCategoryId,
                                    notificationCount = a.notificationCount + (mine?.notificationCount ?: 0),
                                ))
                            }
                        }
                        e.name == "notifications.jsonl" -> {
                            val fallback = db.categories().all().lastOrNull()?.id ?: 0
                            val known = db.categories().all().map { it.id }.toHashSet()
                            lines(zip).chunked(300).forEach { chunk ->
                                db.withTransaction {
                                    chunk.forEach { o ->
                                        val n = BackupJson.notification(o)
                                        if (!overwrite && db.notifications().countSame(n.sbnKey, n.postedAt, n.contentHash) > 0) { notifSkipped++; return@forEach }
                                        val cat = catMap[n.categoryId] ?: n.categoryId.takeIf { it in known } ?: fallback
                                        notifMap[n.id] = db.notifications().insert(n.copy(id = 0, categoryId = cat))
                                        notifIn++
                                    }
                                }
                                iprogress("匯入中：通知 ${notifIn + notifSkipped} / $totalNotif", notifIn + notifSkipped, totalNotif)
                            }
                        }
                        e.name == "sessions.jsonl" -> {
                            iprogress("匯入中：時間線")
                            lines(zip).chunked(500).forEach { chunk ->
                                val fresh = chunk.map { BackupJson.session(it) }.filter { s -> db.timeline().sessionNear(s.packageName, s.startAt - 2_000, s.startAt + 2_000) == null }
                                db.timeline().insertSessions(fresh); sessionsIn += fresh.size
                            }
                        }
                        e.name == "device_events.jsonl" -> lines(zip).chunked(500).forEach { ch -> db.timeline().insertEvents(ch.map { BackupJson.event(it) }) }
                        e.name == "gaps.jsonl" -> lines(zip).forEach { db.timeline().insertGap(BackupJson.gap(it)) }
                        e.name == "screenshots.jsonl" -> {
                            lines(zip).forEach { o ->
                                val s = BackupJson.screenshot(o)
                                val oldId = o.getLong("id")
                                if (!overwrite && db.screenshots().idAt(s.takenAt) != null) return@forEach
                                val id = db.screenshots().insert(s)
                                shotMap[oldId] = id; shotsIn++
                                if (notionShots && !o.optBoolean("packed") && o.optBoolean("onPhone") && s.notionBlockId != null) restore += id
                            }
                        }
                        e.name == "features.json" -> c.features.importRaw(JSONObject(zip.readBytes().decodeToString()))
                        e.name == "ledger_rules.jsonl" -> lines(zip).forEach { o ->
                            val r = app.mollyhub.ledger.LedgerBackup.rule(o)
                            val same = db.ledger().rules().firstOrNull { it.pattern == r.pattern && it.packageName == r.packageName }
                            ruleMap[r.id] = same?.id ?: db.ledger().insertRule(r.copy(id = 0))
                        }
                        e.name == "ledger_inbox.jsonl" -> lines(zip).forEach { o ->
                            val i = app.mollyhub.ledger.LedgerBackup.inbox(o)
                            if (!overwrite && db.ledger().allInbox().any { it.createdAt == i.createdAt && it.title == i.title }) return@forEach
                            inboxMap[i.id] = db.ledger().insertInbox(i.copy(id = 0, pathsJson = "[]"))
                        }
                        e.name.startsWith("ledger_inbox/") -> {
                            val oldId = e.name.removePrefix("ledger_inbox/").substringBefore('/').toLongOrNull() ?: continue
                            val id = inboxMap[oldId] ?: continue
                            val folder = File(File(context.filesDir, "ledger_inbox"), "restored_$id").apply { mkdirs() }
                            val f = File(folder, e.name.substringAfterLast('/'))
                            f.outputStream().use { zip.copyTo(it) }
                            inboxFiles.getOrPut(id) { mutableListOf() } += f.absolutePath
                        }
                        e.name == "ledger_pending.jsonl" -> lines(zip).forEach { o ->
                            val p = app.mollyhub.ledger.LedgerBackup.pending(o)
                            // Point at the imported notification; one that wasn't packed keeps a negative id so it can't clash.
                            db.ledger().insertPending(p.copy(id = 0, notificationId = notifMap[p.notificationId] ?: -p.notificationId))
                        }
                        e.name == "ledger_entries.jsonl" -> lines(zip).chunked(300).forEach { chunk ->
                            db.withTransaction {
                                chunk.forEach { o ->
                                    val x = app.mollyhub.ledger.LedgerBackup.entry(o)
                                    if (!overwrite && ((x.notionPageId != null && db.ledger().byNotionPage(x.notionPageId) != null) ||
                                            db.ledger().findSame(x.at - 60_000, x.at + 60_000, x.name, x.amount) != null)) return@forEach
                                    db.ledger().insert(x.copy(id = 0, notificationId = x.notificationId?.let { notifMap[it] },
                                        ruleId = x.ruleId?.let { ruleMap[it] }, inboxId = x.inboxId?.let { inboxMap[it] }))
                                    ledgerIn++
                                }
                            }
                        }
                        e.name.startsWith("shots/") -> {
                            val oldId = e.name.removePrefix("shots/").substringBefore('.').toLongOrNull() ?: continue
                            val id = shotMap[oldId] ?: continue
                            val s = db.screenshots().get(id) ?: continue
                            val z = Instant.ofEpochMilli(s.takenAt).atZone(ZoneId.systemDefault())
                            val folder = File(shotsDir, z.format(dayFmt)).apply { mkdirs() }
                            val f = File(folder, "${z.format(timeFmt)}_${s.trigger}_${s.packageName ?: "unknown"}.jpg")
                            f.outputStream().use { zip.copyTo(it) }
                            db.screenshots().setPath(id, f.absolutePath)
                            shotFiles++
                            iprogress("匯入中：截圖 $shotFiles / $totalShots", shotFiles, totalShots)
                        }
                    }
                }
            }
        }
        inboxFiles.forEach { (id, files) ->
            db.ledger().inbox(id)?.let { db.ledger().updateInbox(it.copy(pathsJson = JSONArray(files.sorted()).toString(), imageCount = files.size)) }
        }
        if (ledgerIn > 0 || ruleMap.isNotEmpty()) summary += "流水賬" to "$ledgerIn 筆 · ${ruleMap.size} 條規則"
        if (restore.isNotEmpty()) c.notionRestore.enqueue(restore)
        if (manifest.counts.optInt("notifications") > 0) summary += "通知記錄" to (if (notifSkipped > 0) "$notifIn 條匯入 · $notifSkipped 條重複已略過" else "$notifIn 條")
        if (manifest.counts.optInt("sessions") > 0) summary += "App 時間線" to "$sessionsIn 筆"
        summary += "截圖" to buildString {
            append("$shotFiles 張完成")
            if (restore.isNotEmpty()) append(" · ${restore.size} 張背景從 Notion 下載")
        }
        if (catMap.isNotEmpty()) summary += "分類、規則、MCP" to "全部完成"
        summary += "密碼與 token" to (if (secretsRestored) "已還原" else "沒有一併搬過來，請重新輸入")
        return summary to restore.size
    }

    private fun <T> readEntry(uri: Uri, name: String, read: (InputStream) -> T): T? {
        context.contentResolver.openInputStream(uri)?.use { raw ->
            ZipInputStream(raw.buffered()).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    if (e.name == name) return read(zip)
                }
            }
        }
        return null
    }

    private suspend fun applyConfig(j: JSONObject) {
        j.optJSONObject("screenshots")?.let { s ->
            fun set(k: String) = s.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } ?: emptySet()
            c.config.setScreenshots(c.config.screenshotsNow().copy(enabled = s.optBoolean("enabled"), onOpenApps = set("onOpenApps"),
                intervalMinutes = s.optInt("intervalMinutes"), intervalApps = set("intervalApps"), dailyTimes = set("dailyTimes"), ocrEnabled = s.optBoolean("ocrEnabled")))
        }
        j.optJSONObject("settings")?.let { s ->
            c.settings.setRecordUncategorized(s.optBoolean("recordUncategorized", true))
            c.settings.setSkipOngoing(s.optBoolean("skipOngoing", true))
        }
        j.optJSONObject("hub")?.let { h ->
            // Leave the server off; it's switched on from the app (Android needs that from the foreground).
            c.config.updateHub { it.copy(port = h.optInt("port", it.port), publicBaseUrl = h.optString("publicBaseUrl", it.publicBaseUrl)) }
        }
        j.optJSONArray("otherMcps")?.let { arr ->
            val mine = c.config.otherMcps.first()
            val add = (0 until arr.length()).map { arr.getJSONObject(it) }.map { OtherMcp(it.optString("name"), it.optString("url"), "") }
                .filter { a -> mine.none { it.url == a.url } }
            c.config.setOtherMcps(mine + add)
        }
        j.optJSONObject("notion")?.let { n ->
            val cur = c.config.notionNow()
            c.config.setNotion(cur.copy(enabled = n.optBoolean("enabled") && cur.token.isNotBlank(),
                notificationsDb = n.optString("notificationsDb"), screenshotsDb = n.optString("screenshotsDb"),
                ledgerDb = n.optString("ledgerDb", cur.ledgerDb), foodDb = n.optString("foodDb", cur.foodDb)))
        }
    }

    private suspend fun applySecrets(s: JSONObject) {
        c.config.updateHub { it.copy(hubToken = s.optString("hubToken", it.hubToken), clientId = s.optString("clientId", it.clientId),
            clientSecret = s.optString("clientSecret", it.clientSecret), tunnelToken = s.optString("tunnelToken", it.tunnelToken)) }
        val notion = c.config.notionNow()
        val token = s.optString("notionToken")
        if (token.isNotBlank()) c.config.setNotion(notion.copy(token = token))
        s.optJSONArray("otherMcps")?.let { arr ->
            val tokens = (0 until arr.length()).map { arr.getJSONObject(it) }.associate { it.optString("url") to it.optString("token") }
            val mine = c.config.otherMcps.first()
            val merged = mine.map { m -> if (m.token.isBlank() && tokens[m.url] != null) m.copy(token = tokens[m.url]!!) else m }
            val missing = (0 until arr.length()).map { arr.getJSONObject(it) }.filter { o -> merged.none { it.url == o.optString("url") } }
                .map { OtherMcp(it.optString("name"), it.optString("url"), it.optString("token")) }
            c.config.setOtherMcps(merged + missing)
        }
        if (!s.isNull("oauthStore")) File(context.filesDir, "oauth-store.json").writeText(s.getString("oauthStore"))
    }
}
