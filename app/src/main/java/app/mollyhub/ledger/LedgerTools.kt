package app.mollyhub.ledger

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.util.Base64
import app.mollyhub.AppContainer
import app.mollyhub.mcp.Tool
import app.mollyhub.mcp.ToolResult
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/** MCP tools for 管家: read and write the 流水賬, handle 未分類 notifications, write rules, read the screenshot inbox. */
class LedgerTools(
    private val c: AppContainer,
    private val parseTime: (String?, Long) -> Long,
    private val t: (Long) -> String,
    private val schema: (Array<out Pair<String, JSONObject>>, List<String>) -> JSONObject,
) {
    private fun str(desc: String) = JSONObject().put("type", "string").put("description", desc)
    private fun num(desc: String) = JSONObject().put("type", "number").put("description", desc)
    private fun int(desc: String) = JSONObject().put("type", "integer").put("description", desc)
    private fun bool(desc: String) = JSONObject().put("type", "boolean").put("description", desc)
    private val repo get() = c.ledger
    private val dao get() = c.ledger.dao

    private fun entryJson(e: LedgerEntryEntity) = JSONObject().put("id", e.id).put("time", t(e.at)).put("name", e.name)
        .put("amount", e.amount).put("currency", e.currency).put("hkd", e.hkdValue() ?: JSONObject.NULL)
        .put("direction", e.direction).put("internal", e.internal).put("pending", e.pending)
        .put("category", e.category ?: JSONObject.NULL).put("account", e.account ?: JSONObject.NULL).put("note", e.note ?: JSONObject.NULL)
        .put("source", e.source).put("created_by", e.createdBy)
        .put("notification_id", e.notificationId ?: JSONObject.NULL).put("inbox_id", e.inboxId ?: JSONObject.NULL)

    private fun ruleJson(r: LedgerRuleEntity) = JSONObject().put("id", r.id).put("name", r.name).put("app", r.packageName ?: JSONObject.NULL)
        .put("pattern", r.pattern).put("direction", r.direction).put("currency", r.currency).put("name_template", r.nameTemplate ?: JSONObject.NULL)
        .put("category", r.category ?: JSONObject.NULL).put("account", r.account ?: JSONObject.NULL)
        .put("exceptions", org.json.JSONArray(r.exceptionsJson)).put("enabled", r.enabled).put("created_by", r.createdBy)
        .put("hits", r.hits).put("last_hit", r.lastHitAt?.let(t) ?: JSONObject.NULL)
        .put("action", r.action).put("channel", r.channel ?: JSONObject.NULL)

    private val entryFields = arrayOf(
        "time" to str("時間，例：2026-12-04 19:40。預設：現在"),
        "name" to str("名稱（商戶／對手）"),
        "amount" to num("金額，正數"),
        "currency" to str("幣種 ISO：HKD、CNY、JPY…，預設 HKD"),
        "hkd" to num("港幣金額（外幣支出結算後填；HKD 不用填）"),
        "direction" to str("out = 支出，in = 收入"),
        "internal" to bool("自己帳戶之間的轉帳：不計入收支"),
        "pending" to bool("待結算（外幣還沒有港幣金額）"),
        "category" to str("分類，用 ledger_settings 的 categories 之一"),
        "account" to str("帳戶（Payment Method），用 ledger_settings 的 accounts 之一"),
        "note" to str("備註"),
    )

    private fun applyFields(e: LedgerEntryEntity, a: JSONObject): LedgerEntryEntity {
        var x = e
        if (a.has("time")) x = x.copy(at = parseTime(a.optString("time"), x.at))
        if (a.has("name")) x = x.copy(name = a.getString("name").trim())
        if (a.has("amount")) x = x.copy(amount = kotlin.math.abs(a.getDouble("amount")))
        if (a.has("currency")) x = x.copy(currency = LedgerParse.currency(a.getString("currency")))
        if (a.has("hkd")) x = x.copy(hkd = if (a.isNull("hkd")) null else kotlin.math.abs(a.getDouble("hkd")))
        if (a.has("direction")) x = x.copy(direction = if (a.getString("direction") == "in") LedgerEntryEntity.IN else LedgerEntryEntity.OUT)
        if (a.has("internal")) x = x.copy(internal = a.getBoolean("internal"))
        if (a.has("pending")) x = x.copy(pending = a.getBoolean("pending"))
        if (a.has("category")) x = x.copy(category = a.optString("category").ifBlank { null })
        if (a.has("account")) x = x.copy(account = a.optString("account").ifBlank { null })
        if (a.has("note")) x = x.copy(note = a.optString("note").ifBlank { null })
        // Settling a foreign entry: once there's an HKD amount it's no longer 待結算 unless told otherwise.
        if (a.has("hkd") && x.hkd != null && !a.has("pending")) x = x.copy(pending = false)
        if (x.currency == "HKD") x = x.copy(hkd = x.amount)
        return x
    }

    private fun scaled(path: String, maxSide: Int): String? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, opts)
        if (opts.outWidth <= 0) return null
        var sample = 1
        while (maxOf(opts.outWidth, opts.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val bmp = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val scale = minOf(1f, maxSide.toFloat() / maxOf(bmp.width, bmp.height))
        val b = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
        return jpeg(b)
    }

    private fun jpeg(b: Bitmap): String {
        var q = 85; var out: ByteArray
        do { out = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, q, it) }.toByteArray(); q -= 15 } while (out.size > 300_000 && q >= 40)
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    /** A tall stitched image is cut into pieces about 2.2× as tall as wide, so the text stays readable. */
    companion object {
        /**
         * Rows [top, bottom) of each readable piece of a tall image: about 2.2× its width, 80 px overlap so a line
         * cut at a seam shows whole in one of them, and a short tail folded into the last piece.
         */
        fun pieceRanges(w: Int, h: Int): List<Pair<Int, Int>> {
            val step = (w * 2.2).toInt().coerceAtLeast(200)
            val out = mutableListOf<Pair<Int, Int>>()
            var top = 0
            while (top < h && out.size < 12) {
                val bottom = if (h - (top + step) < step / 3) h else top + step
                out += top to bottom
                if (bottom >= h) break
                top = bottom - 80
            }
            return out
        }
    }

    private fun pieces(path: String, width: Int): List<String> {
        val dec = runCatching { BitmapRegionDecoder.newInstance(path) }.getOrNull() ?: return listOfNotNull(scaled(path, 1400))
        val w = dec.width; val h = dec.height
        if (h <= (w * 2.2 * 1.2)) return listOfNotNull(scaled(path, 1400))
        val out = mutableListOf<String>()
        for ((top, bottom) in pieceRanges(w, h)) {
            val piece = dec.decodeRegion(Rect(0, top, w, bottom), null) ?: break
            val scale = minOf(1f, width.toFloat() / w)
            out += jpeg(if (scale < 1f) Bitmap.createScaledBitmap(piece, width, ((bottom - top) * scale).toInt(), true) else piece)
        }
        dec.recycle()
        return out
    }

    val tools: List<Tool> = listOf(
        Tool("ledger_settings", "Ledger settings",
            "流水賬 settings: categories (Kind), accounts (Payment Method, with mine = own account for internal transfers), source apps whose " +
                "notifications are read, and counts of open 未分類 items and inbox screenshots. Call this before adding or categorising entries.",
            schema(arrayOf<Pair<String, JSONObject>>(), emptyList())) {
            val cfg = c.features.ledgerNow()
            val labels = c.db.apps().all().associate { it.packageName to it.label }
            ToolResult.json(JSONObject()
                .put("categories", JSONArray(cfg.categories))
                .put("accounts", JSONArray().apply { cfg.accounts.forEach { put(JSONObject().put("name", it.name).put("mine", it.mine).put("aliases", JSONArray(it.aliases))) } })
                .put("source_apps", JSONArray().apply { repo.sourceApps(cfg).forEach { put(JSONObject().put("package", it).put("label", labels[it] ?: it)) } })
                .put("takeover_pay_category", cfg.takeoverPay)
                .put("open_unmatched", dao.pendingList(LedgerPendingEntity.TODO, 500).size)
                .put("inbox_waiting", dao.inboxList("todo", 100).size)
                .put("notion_sign", "Notion 的 HKD 欄：支出為正數，收入為負數（手機自動處理，這裡一律填正數金額＋direction）"))
        },

        Tool("ledger_list", "List ledger entries",
            "流水賬 entries in a time range, newest first. amount is always positive; direction out/in. internal = own-account transfer (not counted). " +
                "pending = foreign spending waiting for the HKD amount.",
            schema(arrayOf("since" to str("開始，預設 30 日前"), "until" to str("結束，預設現在"), "text" to str("名稱或備註包含"),
                "limit" to int("最多幾筆，預設 100")), emptyList())) { a ->
            val now = System.currentTimeMillis()
            val from = parseTime(a.optString("since"), now - 30L * 86_400_000)
            val to = parseTime(a.optString("until"), now + 60_000)
            val q = a.optString("text").takeIf { it.isNotBlank() }
            val rows = dao.range(from, to, 5000).filter { q == null || it.name.contains(q, true) || it.note?.contains(q, true) == true }
                .take(a.optInt("limit", 100).coerceIn(1, 1000))
            ToolResult.json(JSONObject().put("count", rows.size).put("entries", JSONArray().apply { rows.forEach { put(entryJson(it)) } }))
        },

        Tool("ledger_add", "Add a ledger entry",
            "Writes one entry to the 流水賬 (as 管家). Check ledger_list around the same time first so nothing is recorded twice " +
                "(notifications may already have recorded it). Use inbox_id when it came from a screenshot, notification_id when from a notification.",
            schema(entryFields + arrayOf("inbox_id" to int("來源截圖（ledger_inbox_list 的 id）"), "notification_id" to int("來源通知 id")),
                listOf("name", "amount"))) { a ->
            val base = LedgerEntryEntity(at = System.currentTimeMillis(), name = "", amount = 0.0, createdBy = LedgerEntryEntity.BY_BUTLER,
                source = when { a.has("inbox_id") -> LedgerEntryEntity.SRC_SHOT; a.has("notification_id") -> LedgerEntryEntity.SRC_NOTIF; else -> LedgerEntryEntity.SRC_MCP },
                inboxId = if (a.has("inbox_id")) a.getLong("inbox_id") else null,
                notificationId = if (a.has("notification_id")) a.getLong("notification_id") else null)
            var e = applyFields(base, a)
            if (e.name.isBlank() || e.amount <= 0) return@Tool ToolResult.error("name 和 amount（> 0）必填")
            if (e.currency != "HKD" && e.currency != "CNY" && e.hkd == null && !a.has("pending")) e = e.copy(pending = true)
            val id = repo.add(e)
            ToolResult.json(JSONObject().put("ok", true).put("entry", entryJson(dao.get(id)!!)))
        },

        Tool("ledger_update", "Update a ledger entry",
            "Changes fields of one entry, e.g. settle a 待結算 foreign entry with its hkd amount, fix the category, or mark internal.",
            schema(arrayOf("id" to int("記錄 id")) + entryFields, listOf("id"))) { a ->
            val e = dao.get(a.getLong("id"))?.takeIf { !it.deleted } ?: return@Tool ToolResult.error("沒有這筆記錄")
            repo.update(applyFields(e, a))
            ToolResult.json(JSONObject().put("ok", true).put("entry", entryJson(dao.get(e.id)!!)))
        },

        Tool("ledger_delete", "Delete a ledger entry", "Deletes one entry (also archives its Notion row on the next sync).",
            schema(arrayOf("id" to int("記錄 id")), listOf("id"))) { a ->
            dao.get(a.getLong("id")) ?: return@Tool ToolResult.error("沒有這筆記錄")
            repo.delete(a.getLong("id"))
            ToolResult.json(JSONObject().put("ok", true))
        },

        Tool("ledger_unmatched_list", "List unmatched payment notifications",
            "Payment-looking notifications from source apps that no rule could read (未分類收付款). For each: decide whether it's a payment; " +
                "if so record it with ledger_unmatched_resolve(action=record) and, if the app will send more like it, add a rule with ledger_rule_upsert.",
            schema(arrayOf("status" to str("todo（預設）或 done"), "limit" to int("最多幾條，預設 50")), emptyList())) { a ->
            val st = a.optString("status", "todo").let { if (it == "done") null else LedgerPendingEntity.TODO }
            val rows = dao.pendingList(st, a.optInt("limit", 50).coerceIn(1, 300))
            ToolResult.json(JSONObject().put("count", rows.size).put("items", JSONArray().apply {
                rows.forEach { p ->
                    put(JSONObject().put("id", p.id).put("time", t(p.at)).put("app", p.appLabel).put("package", p.packageName)
                        .put("notification_id", p.notificationId).put("channel", p.channel ?: JSONObject.NULL).put("text", p.text).put("status", p.status).put("result", p.result ?: JSONObject.NULL))
                }
            }))
        },

        Tool("ledger_unmatched_resolve", "Resolve an unmatched notification",
            "action = record (also give the entry fields; it's written as 管家), not_payment (moves it out of the list), or rule_added " +
                "(you already wrote a rule that covers it; the rules are re-run so it gets recorded). note = one line shown to 老大.",
            schema(arrayOf("id" to int("未分類項目 id"), "action" to str("record、not_payment 或 rule_added"), "note" to str("給老大看的一行說明")) + entryFields,
                listOf("id", "action"))) { a ->
            val p = dao.pending(a.getLong("id")) ?: return@Tool ToolResult.error("沒有這個項目")
            when (a.getString("action")) {
                "record" -> {
                    val e = applyFields(LedgerEntryEntity(at = p.at, name = "", amount = 0.0, source = LedgerEntryEntity.SRC_NOTIF,
                        notificationId = p.notificationId, createdBy = LedgerEntryEntity.BY_BUTLER,
                        account = c.features.ledgerNow().accountFor(p.packageName)), a)
                    if (e.name.isBlank() || e.amount <= 0) return@Tool ToolResult.error("record 要 name 和 amount")
                    repo.add(e)
                    repo.resolvePending(p.id, "recorded", a.optString("note").ifBlank { "管家：已記一筆（${e.category ?: e.name}）" }, LedgerEntryEntity.BY_BUTLER)
                }
                "not_payment" -> repo.resolvePending(p.id, "not_payment", a.optString("note").ifBlank { "管家：不是收付款" }, LedgerEntryEntity.BY_BUTLER)
                "rule_added" -> {
                    val n = repo.rerunPending()
                    val still = dao.pending(p.id)?.status == LedgerPendingEntity.TODO
                    if (still) return@Tool ToolResult.error("規則重跑後這條仍然對不上（共記了 $n 條其他的）。用 ledger_rule_test 檢查 pattern。")
                }
                else -> return@Tool ToolResult.error("action 只可以是 record、not_payment、rule_added")
            }
            ToolResult.json(JSONObject().put("ok", true))
        },

        Tool("ledger_rules_list", "List ledger rules", "記賬規則 in two tiers: action=record (① 記一筆: regex per app with named groups 對手/幣種/金額/方向, " +
            "plus exceptions checked top to bottom) and action=skip (② 不是收付款: matching notifications are ignored and never reach 未分類). " +
            "Anything matching neither goes to 未分類 (③).",
            schema(arrayOf<Pair<String, JSONObject>>(), emptyList())) {
            ToolResult.json(JSONObject().put("rules", JSONArray().apply { dao.rules().forEach { put(ruleJson(it)) } }))
        },

        Tool("ledger_rule_test", "Test a ledger rule pattern",
            "Runs a pattern against a text (or the app's latest notifications) and shows what it captures. Use before ledger_rule_upsert.",
            schema(arrayOf("pattern" to str("regex，命名群組用 (?<對手>…) (?<幣種>…) (?<金額>…) (?<方向>…)"),
                "text" to str("要測試的通知文字；不給就用 app 最近 5 條通知"), "app" to str("package 名")), listOf("pattern"))) { a ->
            val pattern = a.getString("pattern")
            LedgerParse.compileError(pattern)?.let { return@Tool ToolResult.error("pattern 錯誤：$it") }
            val texts = a.optString("text").takeIf { it.isNotBlank() }?.let { listOf(it) }
                ?: a.optString("app").takeIf { it.isNotBlank() }?.let { pkg ->
                    c.db.notifications().recentForPackage(pkg, 0).take(5).map { listOfNotNull(it.title, it.bigText ?: it.text).joinToString("\n") }
                } ?: return@Tool ToolResult.error("給 text 或 app")
            val rule = LedgerRuleEntity(name = "test", packageName = null, pattern = pattern, direction = "auto")
            val mine = c.features.ledgerNow().accounts.filter { it.mine }
            ToolResult.json(JSONObject().put("results", JSONArray().apply {
                texts.forEach { tx ->
                    val x = LedgerParse.apply(rule, tx) { p -> mine.any { it.matches(p) } }
                    put(JSONObject().put("text", tx).put("matched", x != null).apply {
                        x?.let { put("party", it.party ?: JSONObject.NULL).put("currency", it.currency).put("amount", it.amount).put("direction_if_auto", it.direction) }
                    })
                }
            }))
        },

        Tool("ledger_rule_upsert", "Add or change a ledger rule",
            "Creates a rule (no id) or replaces one (with id). Rules you add show as 管家. After adding, open 未分類 items are re-run. " +
                "action=skip makes a 不是收付款 rule (only app / channel / pattern are used; blank pattern = everything from that app+channel). " +
                "exceptions: array of {my_account?, foreign?, amount_eq?, party_contains? → internal?, pending?, name?, category?}; " +
                "new rules default to [{my_account→internal}, {foreign→pending}].",
            schema(arrayOf(
                "id" to int("改哪條（不給 = 新增）"), "name" to str("規則名，例：Mox 支出"), "app" to str("package 名；不給 = 任何來源 app"),
                "pattern" to str("regex，命名群組 對手／幣種／金額／方向"), "direction" to str("out、in 或 auto（看 方向 群組：收/入/退 = 收入）"),
                "currency" to str("沒有 幣種 群組時用，預設 HKD"), "name_template" to str("名稱，可用 {對手}；不給 = 對手"),
                "category" to str("預設分類"), "account" to str("帳戶"),
                "exceptions" to JSONObject().put("type", "array").put("items", JSONObject().put("type", "object")).put("description", "例外，由上往下"),
                "enabled" to bool("啟用，預設 true"),
                "action" to str("record（記一筆，預設）或 skip（不是收付款，略過）"),
                "channel" to str("只對這個 Android channel id 的通知；不給 = 任何 channel"),
            ), listOf("name"))) { a ->
            val old = if (a.has("id")) dao.rule(a.getLong("id")) ?: return@Tool ToolResult.error("沒有這條規則") else null
            val action = a.optString("action", old?.action ?: LedgerRuleEntity.RECORD).let { if (it == LedgerRuleEntity.SKIP) it else LedgerRuleEntity.RECORD }
            val pattern = a.optString("pattern", old?.pattern ?: "")
            if (action == LedgerRuleEntity.RECORD && pattern.isBlank()) return@Tool ToolResult.error("record 規則要 pattern")
            if (pattern.isNotBlank()) LedgerParse.compileError(pattern)?.let { return@Tool ToolResult.error("pattern 錯誤：$it") }
            val exceptions = a.optJSONArray("exceptions")?.let { arr -> LedgerException.listToJson(List(arr.length()) { LedgerException.fromJson(arr.getJSONObject(it)) }) }
            val r = LedgerRuleEntity(
                id = old?.id ?: 0, name = a.getString("name"), packageName = a.optString("app").ifBlank { null } ?: if (a.has("app")) null else old?.packageName,
                pattern = pattern, direction = a.optString("direction", old?.direction ?: "out").let { if (it in setOf("in", "out", "auto")) it else "out" },
                currency = LedgerParse.currency(a.optString("currency", old?.currency ?: "HKD")),
                nameTemplate = if (a.has("name_template")) a.optString("name_template").ifBlank { null } else old?.nameTemplate,
                category = if (a.has("category")) a.optString("category").ifBlank { null } else old?.category,
                account = if (a.has("account")) a.optString("account").ifBlank { null } else old?.account,
                exceptionsJson = exceptions ?: old?.exceptionsJson ?: LedgerException.listToJson(LedgerException.DEFAULTS),
                createdBy = old?.createdBy ?: LedgerEntryEntity.BY_BUTLER, enabled = a.optBoolean("enabled", old?.enabled ?: true),
                createdAt = old?.createdAt ?: System.currentTimeMillis(), hits = old?.hits ?: 0, lastHitAt = old?.lastHitAt,
                action = action, channel = if (a.has("channel")) a.optString("channel").ifBlank { null } else old?.channel,
            )
            val id = if (old == null) dao.insertRule(r) else { dao.updateRule(r); r.id }
            val recorded = repo.rerunPending()
            ToolResult.json(JSONObject().put("ok", true).put("rule", ruleJson(dao.rule(id)!!)).put("unmatched_now_recorded", recorded))
        },

        Tool("ledger_rule_delete", "Delete a ledger rule", "Deletes a 記賬規則. Entries it already wrote stay.",
            schema(arrayOf("id" to int("規則 id")), listOf("id"))) { a ->
            dao.deleteRule(a.getLong("id")); ToolResult.json(JSONObject().put("ok", true))
        },

        Tool("ledger_backfill", "Backfill ledger from past notifications",
            "Runs notifications already stored on the phone (from source apps / the 收付款 takeover channel) through the 記賬規則, " +
                "as if they had just arrived. Already-recorded ones are skipped. Use after adding or fixing rules to catch up older payments; " +
                "money-like ones no rule reads go to 未分類.",
            schema(arrayOf("since" to str("開始時間（預設 30 天前）")), emptyList())) { a ->
            val from = parseTime(a.optString("since").ifBlank { null }, System.currentTimeMillis() - 30L * 86_400_000)
            val r = repo.backfill(from)
            ToolResult.json(JSONObject().put("notifications_checked", r.seen).put("entries_added", r.added).put("unmatched_added", r.pending))
        },

        Tool("ledger_inbox_list", "List ledger screenshot inbox",
            "Screenshots of bank / wallet transaction lists waiting to be read (截圖收件匣). Read each with ledger_inbox_get, compare with " +
                "ledger_list around those dates to skip what's already recorded, add the rest with ledger_add(inbox_id=…), then ledger_inbox_done. " +
                "kind=text items are text read from apps that refuse screenshots (no images; ledger_inbox_get returns the text).",
            schema(arrayOf("status" to str("todo（預設）或 done")), emptyList())) { a ->
            val rows = dao.inboxList(if (a.optString("status") == "done") "done" else "todo", 100)
            ToolResult.json(JSONObject().put("count", rows.size).put("items", JSONArray().apply {
                rows.forEach { i ->
                    put(JSONObject().put("id", i.id).put("time", t(i.createdAt)).put("title", i.title).put("app", i.packageName ?: JSONObject.NULL)
                        .put("kind", i.kind).put("images", repo.paths(i).size).put("lines", i.text?.lines()?.size ?: JSONObject.NULL).put("status", i.status).put("result", i.result ?: JSONObject.NULL))
                }
            }))
        },

        Tool("ledger_inbox_get", "Read a ledger inbox screenshot",
            "Returns the images of one inbox item. A stitched long screenshot comes back cut into readable pieces (part = which page of pieces; " +
                "each call returns up to 4).",
            schema(arrayOf("id" to int("收件匣 id"), "part" to int("第幾批，從 0 開始"), "width" to int("每張寬度上限，預設 900")), listOf("id"))) { a ->
            val i = dao.inbox(a.getLong("id")) ?: return@Tool ToolResult.error("沒有這個項目")
            i.text?.let { txt -> return@Tool ToolResult.text("${i.title} · ${t(i.createdAt)} · 文字（App 不准截圖，讀的是畫面文字，由上而下）\n\n$txt") }
            val paths = repo.paths(i)
            if (paths.isEmpty()) return@Tool ToolResult.error("圖片已刪除（處理完 30 天後自動刪）")
            val width = a.optInt("width", 900).coerceIn(400, 1400)
            val all = paths.flatMap { pieces(it, width) }
            val part = a.optInt("part", 0).coerceAtLeast(0)
            val chunk = all.drop(part * 4).take(4)
            val content = JSONArray().put(JSONObject().put("type", "text").put("text",
                "${i.title} · ${t(i.createdAt)} · 共 ${all.size} 張，這批是 ${part * 4 + 1}–${part * 4 + chunk.size}" +
                    if (all.size > (part + 1) * 4) "（還有，下一批 part=${part + 1}）" else "（完）"))
            chunk.forEach { content.put(JSONObject().put("type", "image").put("mimeType", "image/jpeg").put("data", it)) }
            ToolResult(content)
        },

        Tool("ledger_inbox_done", "Finish a ledger inbox item",
            "Marks an inbox item as processed with how many entries were added and how many were duplicates (already recorded). " +
                "The images are deleted 30 days later; entries keep pointing to the item.",
            schema(arrayOf("id" to int("收件匣 id"), "added" to int("新增了幾條"), "duplicates" to int("重複略過幾條"), "note" to str("給老大看的一行")),
                listOf("id", "added"))) { a ->
            dao.inbox(a.getLong("id")) ?: return@Tool ToolResult.error("沒有這個項目")
            repo.markInboxDone(a.getLong("id"), a.getInt("added"), a.optInt("duplicates", 0), a.optString("note"))
            ToolResult.json(JSONObject().put("ok", true))
        },
    )
}
