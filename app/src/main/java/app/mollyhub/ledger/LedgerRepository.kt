package app.mollyhub.ledger

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import app.mollyhub.data.FeatureStore
import app.mollyhub.data.LedgerConfig
import app.mollyhub.data.MollyDb
import app.mollyhub.data.NotificationEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File

/** 流水賬: turns payment notifications into entries, keeps the screenshot inbox, and serves the screens and MCP. */
class LedgerRepository(private val context: Context, private val db: MollyDb, private val features: FeatureStore) {
    val dao = db.ledger()
    private val lock = Mutex()
    private val seedLock = Mutex()
    /** Bumped when Notion should run soon. */
    val changed = MutableStateFlow(0L)

    private val inboxDir get() = File(context.filesDir, "ledger_inbox")

    suspend fun ensureSeeded() = seedLock.withLock {
        if (dao.rules().isNotEmpty()) return@withLock
        dao.insertRule(LedgerRuleEntity(
            name = "Mox 支出", packageName = "com.mox.app",
            pattern = "於\\s*(?<對手>.+?)\\s*使用\\s*Mox\\s*卡簽賬\\s*(?<幣種>[A-Z]{3})\\s*(?<金額>[\\d,.]+)",
            direction = "out", account = "Mox", exceptionsJson = LedgerException.listToJson(LedgerException.DEFAULTS),
        ))
    }

    /** Apps whose notifications are read for the ledger: 帳單與金融 + added by hand, minus switched off. */
    suspend fun sourceApps(): Set<String> = sourceApps(features.ledgerNow())

    suspend fun sourceApps(cfg: LedgerConfig): Set<String> {
        val finance = db.categories().all().firstOrNull { it.systemKey == "finance" }?.id
        val fromCategory = db.apps().all().filter { (it.manualCategoryId ?: it.autoCategoryId) == finance }.map { it.packageName }
        return (fromCategory + cfg.extraApps).toSet() - cfg.offApps
    }

    private fun bodyOf(n: NotificationEntity) = listOfNotNull(n.title, n.bigText ?: n.text).joinToString("\n").trim()

    /**
     * Called after each recorded notification. Returns a short ledger status for the re-posted notification
     * (「已標記✓課金」, 「已標記・未分類」, 「未有記賬規則」), or null when it isn't a payment (not a source, or a 不是收付款 rule).
     */
    suspend fun onNotification(n: NotificationEntity): String? = lock.withLock {
        val cfg = features.ledgerNow()
        val fromPay = cfg.takeoverPay && n.takeoverChannel == "pay"
        if (!fromPay && n.packageName !in sourceApps(cfg)) return@withLock null
        dao.byNotification(n.id)?.let { return@withLock status(it.category) }
        ensureSeeded()
        val text = bodyOf(n)
        val accounts = cfg.accounts.filter { it.mine }
        val rules = dao.rules().filter { it.enabled && (it.packageName == null || it.packageName == n.packageName) && (it.channel == null || it.channel == n.channelId) }
        // ① 記一筆
        for (rule in rules.filter { !it.isSkip }) {
            val x = LedgerParse.apply(rule, text) { party -> accounts.any { it.matches(party) } } ?: continue
            if (isDuplicate(n.postedAt, x.amount, x.name)) return@withLock "已記過"
            val category = x.category ?: cfg.nameCategories[x.name]
            dao.insert(LedgerEntryEntity(
                at = n.postedAt, name = x.name, amount = x.amount, currency = x.currency,
                hkd = if (x.currency == "HKD") x.amount else null, direction = x.direction, internal = x.internal,
                pending = x.pending || (x.currency != "HKD" && x.currency != "CNY"),
                category = category, account = x.account ?: cfg.accountFor(n.packageName),
                source = LedgerEntryEntity.SRC_NOTIF, notificationId = n.id, ruleId = rule.id, createdBy = LedgerEntryEntity.BY_RULE,
            ))
            hit(rule.id)
            changed.value = System.currentTimeMillis()
            return@withLock status(category)
        }
        // ② 不是收付款: matched, so it never lands in 未分類.
        skipRule(rules, text)?.let { hit(it.id); return@withLock null }
        // ③ 都不中 → 未分類
        if (fromPay || LedgerParse.looksLikePayment(text)) {
            dao.insertPending(LedgerPendingEntity(notificationId = n.id, at = n.postedAt, packageName = n.packageName, appLabel = n.appLabel, text = text,
                channel = n.channelId))
            return@withLock "未有記賬規則"
        }
        null
    }

    private fun status(category: String?) = if (category.isNullOrBlank()) "已標記・未分類" else "已標記✓$category"

    private suspend fun hit(ruleId: Long) {
        val now = System.currentTimeMillis()
        dao.hit(ruleId, now)
        dao.insertHit(LedgerRuleHitEntity(ruleId = ruleId, at = now))
        if (now % 50 == 0L) dao.pruneHits(now - 30L * 86_400_000)
    }

    /** First skip rule (already filtered by app/channel) whose pattern finds something; a blank pattern matches everything. */
    private fun skipRule(rules: List<LedgerRuleEntity>, text: String): LedgerRuleEntity? = rules.filter { it.isSkip }.firstOrNull { r ->
        r.pattern.isBlank() || runCatching { Regex(r.pattern).containsMatchIn(text) }.getOrDefault(false)
    }

    /** A 不是收付款 rule for one app (and channel when known), made from a 未分類 item. Re-runs 未分類. */
    suspend fun addSkipRule(p: LedgerPendingEntity, by: String = LedgerRuleEntity.BY_FIX): Long {
        val name = p.appLabel + (p.channel?.let { " · $it" } ?: "")
        val id = dao.insertRule(LedgerRuleEntity(name = name, packageName = p.packageName, pattern = "", channel = p.channel,
            action = LedgerRuleEntity.SKIP, createdBy = by))
        rerunPending()
        return id
    }

    /** Older 未分類 rows were saved without their channel; fill it in from the notification. */
    suspend fun fillPendingChannels() {
        val missing = dao.pendingList(LedgerPendingEntity.TODO, 500).filter { it.channel == null }
        if (missing.isEmpty()) return
        val byId = db.notifications().byIds(missing.map { it.notificationId }).associateBy { it.id }
        missing.forEach { p -> byId[p.notificationId]?.channelId?.let { dao.updatePending(p.copy(channel = it)) } }
    }

    /** Puts a handled 未分類 item back to 待處理 (復原). An entry made from it by hand or by 管家 is removed. */
    suspend fun reopenPending(id: Long) {
        val p = dao.pending(id) ?: return
        if (p.status == "recorded") dao.byNotification(p.notificationId)?.let { delete(it.id) }
        dao.updatePending(p.copy(status = LedgerPendingEntity.TODO, result = null, resolvedBy = null, resolvedAt = null))
    }

    data class Backfill(val seen: Int, val added: Int, val pending: Int)

    /**
     * Runs notifications already on the phone since [from] through the rules, as if they had just come in.
     * Ones already recorded (or already in 未分類) are skipped, so running it twice adds nothing.
     */
    suspend fun backfill(from: Long, to: Long = System.currentTimeMillis()): Backfill {
        val cfg = features.ledgerNow()
        val pkgs = sourceApps(cfg).toList()
        val beforeE = dao.count(); val beforeP = dao.pendingCount()
        val notifs = buildList {
            if (pkgs.isNotEmpty()) addAll(db.notifications().forPackages(pkgs, from, to))
            if (cfg.takeoverPay) addAll(db.notifications().forChannel("pay", from, to))
        }.distinctBy { it.id }.sortedBy { it.postedAt }
        notifs.forEach { runCatching { onNotification(it) } }
        return Backfill(notifs.size, dao.count() - beforeE, dao.pendingCount() - beforeP)
    }

    /** Same amount and name within 3 minutes (an app posting twice, or an update). */
    private suspend fun isDuplicate(at: Long, amount: Double, name: String): Boolean =
        dao.sameAmount(at - 180_000, at + 180_000, amount).any { it.name == name }

    suspend fun add(e: LedgerEntryEntity): Long {
        val id = dao.insert(e.copy(createdAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis(), notionSyncedAt = null))
        changed.value = System.currentTimeMillis()
        return id
    }

    /**
     * Sets one entry's category from 記錄詳情. With [always], every later entry with the same name gets it too,
     * and earlier ones that still have no category are filled in now.
     */
    suspend fun setCategory(id: Long, category: String, always: Boolean) {
        val e = dao.get(id) ?: return
        update(e.copy(category = category))
        if (always && e.name.isNotBlank()) {
            features.updateLedger { it.copy(nameCategories = it.nameCategories + (e.name to category)) }
            dao.uncategorisedNamed(e.name).forEach { o -> update(o.copy(category = category)) }
        }
    }

    suspend fun update(e: LedgerEntryEntity) {
        dao.update(e.copy(updatedAt = System.currentTimeMillis()))
        changed.value = System.currentTimeMillis()
    }

    /** Soft delete until Notion has archived the page; entries never synced go straight away. */
    suspend fun delete(id: Long) {
        val e = dao.get(id) ?: return
        if (e.notionPageId == null) dao.hardDelete(id) else dao.update(e.copy(deleted = true, updatedAt = System.currentTimeMillis()))
        changed.value = System.currentTimeMillis()
    }

    suspend fun resolvePending(id: Long, status: String, result: String, by: String) {
        val p = dao.pending(id) ?: return
        dao.updatePending(p.copy(status = status, result = result, resolvedBy = by, resolvedAt = System.currentTimeMillis()))
    }

    /** Re-runs the rules over open 未分類 items (after a rule was added or changed). Returns how many got recorded. */
    suspend fun rerunPending(): Int {
        var n = 0
        dao.pendingList(LedgerPendingEntity.TODO, 500).forEach { p ->
            val notif = db.notifications().byIds(listOf(p.notificationId)).firstOrNull() ?: return@forEach
            onNotification(notif)
            val e = dao.byNotification(notif.id)
            if (e != null) { resolvePending(p.id, "rule", "規則已記一筆：${e.name}", LedgerEntryEntity.BY_RULE); n++; return@forEach }
            val text = bodyOf(notif)
            val rules = dao.rules().filter { it.enabled && (it.packageName == null || it.packageName == notif.packageName) && (it.channel == null || it.channel == notif.channelId) }
            skipRule(rules, text)?.let { r -> resolvePending(p.id, "skipped", "略過規則「${r.name}」：不是收付款", LedgerEntryEntity.BY_RULE) }
        }
        return n
    }

    // ---- 截圖收件匣 ----

    private fun newInboxFolder(): File = File(inboxDir, System.currentTimeMillis().toString()).apply { mkdirs() }

    /** Saves bitmaps (already stitched or one per frame) as a new inbox item. */
    suspend fun addInbox(title: String, pkg: String?, kind: String, images: List<Bitmap>): Long = withContext(Dispatchers.IO) {
        val folder = newInboxFolder()
        val paths = images.mapIndexed { i, b ->
            File(folder, "%02d.jpg".format(i + 1)).also { f -> f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 88, it) } }.absolutePath
        }
        dao.insertInbox(LedgerInboxEntity(createdAt = System.currentTimeMillis(), title = title, packageName = pkg, kind = kind,
            pathsJson = JSONArray(paths).toString(), imageCount = paths.size))
    }

    /** Same, from files already on disk (frames written while capturing). */
    suspend fun addInboxFiles(title: String, pkg: String?, kind: String, files: List<File>): Long = withContext(Dispatchers.IO) {
        dao.insertInbox(LedgerInboxEntity(createdAt = System.currentTimeMillis(), title = title, packageName = pkg, kind = kind,
            pathsJson = JSONArray(files.map { it.absolutePath }).toString(), imageCount = files.size))
    }

    fun captureFolder(): File = newInboxFolder()

    /** Copies picked images in (downscaled to ≤ 2400 px tall pieces kept as they are). */
    suspend fun addUploads(uris: List<Uri>): Long? = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) return@withContext null
        val folder = newInboxFolder()
        val files = uris.mapIndexedNotNull { i, u ->
            runCatching {
                val f = File(folder, "%02d.jpg".format(i + 1))
                val bmp = context.contentResolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it) } ?: return@runCatching null
                f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
                f
            }.onFailure { Log.w("MollyHub", "upload copy failed", it) }.getOrNull()
        }
        if (files.isEmpty()) return@withContext null
        dao.insertInbox(LedgerInboxEntity(createdAt = System.currentTimeMillis(), title = "上載的圖片", packageName = null, kind = "upload",
            pathsJson = JSONArray(files.map { it.absolutePath }).toString(), imageCount = files.size))
    }

    fun paths(i: LedgerInboxEntity): List<String> = runCatching {
        val a = JSONArray(i.pathsJson); List(a.length()) { a.getString(it) }
    }.getOrDefault(emptyList()).filter { File(it).exists() }

    suspend fun markInboxDone(id: Long, added: Int, duplicates: Int, note: String?) {
        val i = dao.inbox(id) ?: return
        val result = note?.takeIf { it.isNotBlank() } ?: when {
            added == 0 && duplicates > 0 -> "→ 0 條新記錄，$duplicates 條已經記過"
            else -> "這張圖 → $added 條" + if (duplicates > 0) "，$duplicates 條重複略過" else ""
        }
        dao.updateInbox(i.copy(status = "done", result = result, added = added, duplicates = duplicates, processedAt = System.currentTimeMillis()))
    }

    suspend fun deleteInbox(id: Long) {
        val i = dao.inbox(id) ?: return
        paths(i).forEach { File(it).delete() }
        File(paths(i).firstOrNull() ?: "").parentFile?.delete()
        dao.deleteInbox(id)
    }

    /** Images of processed items go after 30 days; the item and the entries that point to it stay. */
    suspend fun purgeOldImages() {
        val before = System.currentTimeMillis() - PURGE_AFTER_MS
        dao.inboxToPurge(before).forEach { i ->
            val ps = runCatching { val a = JSONArray(i.pathsJson); List(a.length()) { a.getString(it) } }.getOrDefault(emptyList())
            ps.forEach { File(it).delete() }
            ps.firstOrNull()?.let { File(it).parentFile?.delete() }
            dao.updateInbox(i.copy(pathsJson = "[]"))
        }
    }

    fun observeRange(from: Long, to: Long): Flow<List<LedgerEntryEntity>> = dao.observeRange(from, to)

    companion object {
        const val PURGE_AFTER_MS = 30L * 24 * 3600 * 1000
    }
}
