package app.mollyhub.ledger

import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId

/** JSON for the 流水賬 tables in a .mhub backup, and reading Notion Expense Log rows back. */
object LedgerBackup {
    private fun JSONObject.n(k: String, v: Any?): JSONObject = put(k, v ?: JSONObject.NULL)
    private fun JSONObject.str(k: String): String? = if (isNull(k) || !has(k)) null else getString(k)
    private fun JSONObject.long(k: String): Long? = if (isNull(k) || !has(k)) null else getLong(k)
    private fun JSONObject.dbl(k: String): Double? = if (isNull(k) || !has(k)) null else getDouble(k)

    fun entry(e: LedgerEntryEntity) = JSONObject().put("id", e.id).put("at", e.at).put("name", e.name).put("amount", e.amount)
        .put("currency", e.currency).n("hkd", e.hkd).put("direction", e.direction).put("internal", e.internal).put("pending", e.pending)
        .n("category", e.category).n("account", e.account).n("note", e.note).put("source", e.source).n("notificationId", e.notificationId)
        .n("inboxId", e.inboxId).n("ruleId", e.ruleId).put("createdBy", e.createdBy).put("createdAt", e.createdAt).put("updatedAt", e.updatedAt)
        .n("notionPageId", e.notionPageId).n("notionSyncedAt", e.notionSyncedAt).put("deleted", e.deleted)

    fun entry(o: JSONObject) = LedgerEntryEntity(
        id = o.getLong("id"), at = o.getLong("at"), name = o.getString("name"), amount = o.getDouble("amount"),
        currency = o.optString("currency", "HKD"), hkd = o.dbl("hkd"), direction = o.optString("direction", LedgerEntryEntity.OUT),
        internal = o.optBoolean("internal"), pending = o.optBoolean("pending"), category = o.str("category"), account = o.str("account"),
        note = o.str("note"), source = o.optString("source", LedgerEntryEntity.SRC_MANUAL), notificationId = o.long("notificationId"),
        inboxId = o.long("inboxId"), ruleId = o.long("ruleId"), createdBy = o.optString("createdBy", LedgerEntryEntity.BY_ME),
        createdAt = o.optLong("createdAt"), updatedAt = o.optLong("updatedAt"), notionPageId = o.str("notionPageId"),
        notionSyncedAt = o.long("notionSyncedAt"), deleted = o.optBoolean("deleted"),
    )

    fun rule(r: LedgerRuleEntity) = JSONObject().put("id", r.id).put("name", r.name).n("packageName", r.packageName).put("pattern", r.pattern)
        .put("direction", r.direction).put("currency", r.currency).n("nameTemplate", r.nameTemplate).n("category", r.category)
        .n("account", r.account).put("exceptionsJson", r.exceptionsJson).put("createdBy", r.createdBy).put("enabled", r.enabled)
        .put("createdAt", r.createdAt).put("hits", r.hits).n("lastHitAt", r.lastHitAt)

    fun rule(o: JSONObject) = LedgerRuleEntity(
        id = o.getLong("id"), name = o.getString("name"), packageName = o.str("packageName"), pattern = o.getString("pattern"),
        direction = o.optString("direction", "out"), currency = o.optString("currency", "HKD"), nameTemplate = o.str("nameTemplate"),
        category = o.str("category"), account = o.str("account"), exceptionsJson = o.optString("exceptionsJson", "[]"),
        createdBy = o.optString("createdBy", LedgerEntryEntity.BY_ME), enabled = o.optBoolean("enabled", true),
        createdAt = o.optLong("createdAt"), hits = o.optInt("hits"), lastHitAt = o.long("lastHitAt"),
    )

    fun pending(p: LedgerPendingEntity) = JSONObject().put("id", p.id).put("notificationId", p.notificationId).put("at", p.at)
        .put("packageName", p.packageName).put("appLabel", p.appLabel).put("text", p.text).put("status", p.status).n("result", p.result)
        .n("resolvedBy", p.resolvedBy).n("resolvedAt", p.resolvedAt)

    fun pending(o: JSONObject) = LedgerPendingEntity(
        id = o.getLong("id"), notificationId = o.getLong("notificationId"), at = o.getLong("at"), packageName = o.getString("packageName"),
        appLabel = o.getString("appLabel"), text = o.getString("text"), status = o.optString("status", LedgerPendingEntity.TODO),
        result = o.str("result"), resolvedBy = o.str("resolvedBy"), resolvedAt = o.long("resolvedAt"),
    )

    fun inbox(i: LedgerInboxEntity) = JSONObject().put("id", i.id).put("createdAt", i.createdAt).put("title", i.title).n("packageName", i.packageName)
        .put("kind", i.kind).put("pathsJson", i.pathsJson).put("imageCount", i.imageCount).put("status", i.status).n("result", i.result)
        .put("added", i.added).put("duplicates", i.duplicates).n("processedAt", i.processedAt)

    fun inbox(o: JSONObject) = LedgerInboxEntity(
        id = o.getLong("id"), createdAt = o.getLong("createdAt"), title = o.getString("title"), packageName = o.str("packageName"),
        kind = o.getString("kind"), pathsJson = o.optString("pathsJson", "[]"), imageCount = o.optInt("imageCount"),
        status = o.optString("status", "todo"), result = o.str("result"), added = o.optInt("added"), duplicates = o.optInt("duplicates"),
        processedAt = o.long("processedAt"),
    )

    // ---- Notion Expense Log → entries (for 從 Notion 取回) ----

    private val foreignTail = Regex("""[（(]\s*([A-Z]{3})\s*([\d,.]+)\s*≈?\s*[)）]\s*$""")

    /**
     * One Notion row as an entry, or null when it has no date or amount. Rows the phone wrote come back the same way
     * they went out: spending positive, income negative, foreign amount in the name like 「Google 課金（ARS29,900 ≈）」.
     */
    fun fromNotion(pageId: String, props: JSONObject, zone: ZoneId, now: Long): LedgerEntryEntity? {
        var title = ""; var dateKey: String? = null
        for (k in props.keys()) {
            val p = props.getJSONObject(k)
            when (p.optString("type")) {
                "title" -> title = plain(p.optJSONArray("title"))
                "date" -> if (dateKey == null || k in listOf("Date", "日期", "時間")) dateKey = k
            }
        }
        fun num(vararg names: String): Double? = names.firstNotNullOfOrNull { n ->
            props.optJSONObject(n)?.takeIf { it.optString("type") == "number" && !it.isNull("number") }?.getDouble("number")
        }
        fun pick(vararg names: String): String? = names.firstNotNullOfOrNull { n ->
            val p = props.optJSONObject(n) ?: return@firstNotNullOfOrNull null
            when (p.optString("type")) {
                "select" -> p.optJSONObject("select")?.optString("name")
                "multi_select" -> p.optJSONArray("multi_select")?.optJSONObject(0)?.optString("name")
                else -> null
            }?.ifBlank { null }
        }
        val start = dateKey?.let { props.getJSONObject(it).optJSONObject("date")?.optString("start") }?.ifBlank { null } ?: return null
        val day = runCatching { LocalDate.parse(start.take(10)) }.getOrNull() ?: return null
        // Date-only rows: put them at noon so they don't slip into the day before in another zone.
        val at = if (start.length > 10) runCatching { java.time.OffsetDateTime.parse(start).toInstant().toEpochMilli() }.getOrNull()
            ?: day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli() else day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val hkd = num("HKD", "港幣", "金額")
        val rmb = num("RMB", "CNY", "人民幣")
        val signed = hkd ?: rmb ?: return null
        val dir = if (signed < 0) LedgerEntryEntity.IN else LedgerEntryEntity.OUT
        val foreign = foreignTail.find(title)
        val name = (if (foreign != null) title.substring(0, foreign.range.first) else title).trim().ifBlank { "（未命名）" }
        val (currency, amount, hkdVal) = when {
            foreign != null -> Triple(foreign.groupValues[1], LedgerParse.amount(foreign.groupValues[2]) ?: kotlin.math.abs(signed), hkd?.let { kotlin.math.abs(it) })
            hkd != null -> Triple("HKD", kotlin.math.abs(hkd), null)
            else -> Triple("CNY", kotlin.math.abs(rmb!!), null)
        }
        return LedgerEntryEntity(
            at = at, name = name, amount = amount, currency = currency, hkd = hkdVal, direction = dir,
            pending = foreign != null && hkd == null, category = pick("Kind", "分類", "Category"), account = pick("Payment Method", "帳戶", "Account", "付款方式"),
            source = LedgerEntryEntity.SRC_MANUAL, note = "從 Notion 取回", createdAt = now, updatedAt = now, notionPageId = pageId, notionSyncedAt = now,
        )
    }

    private fun plain(a: org.json.JSONArray?): String =
        if (a == null) "" else (0 until a.length()).joinToString("") { a.getJSONObject(it).optString("plain_text") }
}
