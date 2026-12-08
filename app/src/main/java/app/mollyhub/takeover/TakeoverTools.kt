package app.mollyhub.takeover

import app.mollyhub.AppContainer
import app.mollyhub.mcp.Tool
import app.mollyhub.mcp.ToolResult
import org.json.JSONArray
import org.json.JSONObject

/** MCP tools for 通知託管: lets a butler bot read pending notifications and grow the rule library. */
class TakeoverTools(
    private val c: AppContainer,
    private val parseTime: (String?, Long) -> Long,
    private val t: (Long) -> String,
    private val schema: (Array<out Pair<String, JSONObject>>, List<String>) -> JSONObject,
) {
    private val dao get() = c.db.takeover()
    private fun str(desc: String) = JSONObject().put("type", "string").put("description", desc)
    private fun int(desc: String) = JSONObject().put("type", "integer").put("description", desc)
    private fun bool(desc: String) = JSONObject().put("type", "boolean").put("description", desc)
    private fun s(vararg p: Pair<String, JSONObject>, required: List<String> = emptyList()) = schema(p, required)

    private suspend fun resolveTarget(v: String): String? {
        if (v == TakeoverRules.JUNK || v == "垃圾") return TakeoverRules.JUNK
        return dao.channels().firstOrNull { it.key == v || it.name == v }?.key
    }

    private suspend fun ruleJson(r: TakeoverRuleEntity, hits: Map<Long, Int>? = null): JSONObject {
        val names = dao.channels().associate { it.key to it.name }
        return JSONObject().put("id", r.id).put("kind", r.kind).put("pattern", r.pattern)
            .put("package", r.packageName ?: JSONObject.NULL)
            .put("target", if (r.target == TakeoverRules.JUNK) "垃圾" else names[r.target] ?: r.target)
            .put("target_key", r.target)
            .put("tier", if (r.target == TakeoverRules.JUNK) 2 else 1)
            .put("order", r.sortOrder).put("source", r.source).put("enabled", r.enabled)
            .put("created_at", t(r.createdAt)).put("note", r.note ?: JSONObject.NULL)
            .apply { hits?.let { put("hits_7d", it[r.id] ?: 0) } }
    }

    private fun notifJson(n: app.mollyhub.data.NotificationEntity) = JSONObject()
        .put("id", n.id).put("time", t(n.postedAt)).put("app", n.appLabel).put("package", n.packageName)
        .put("channel_id", n.channelId ?: JSONObject.NULL)
        .put("title", n.conversationTitle ?: n.title ?: JSONObject.NULL)
        .put("text", n.bigText ?: n.text ?: JSONObject.NULL)
        .put("route", n.route ?: JSONObject.NULL)
        .put("takeover_channel", n.takeoverChannel ?: JSONObject.NULL)

    private val ruleProps = arrayOf(
        "kind" to str("keyword（多個用 | 分隔，包含任一即中）、regex（不分大小寫）、channel（Android channelId 完全相同）、app（整個 app，要填 package）"),
        "pattern" to str("關鍵字／正則／channelId。kind=app 時可留空"),
        "package" to str("只套用到這個套件名（可省略 = 所有 app）"),
        "target" to str("代發分類的 key 或名稱（例如 pay、收付款），或「垃圾」/ junk"),
    )

    val tools: List<Tool> = listOf(
        Tool("takeover_status", "Notification takeover status",
            "通知託管的設定：開關、白名單／黑名單模式、原生放行或託管的 app、代發分類（Android 通知類別，各有白色 icon 和提醒方式），以及今日各去向的數量。",
            s()) {
            val cfg = c.settings.takeoverNow()
            val now = System.currentTimeMillis()
            val today = java.time.LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            val rows = c.db.notifications().search(today, now + 1, null, null, null, 5000)
            ToolResult.json(JSONObject()
                .put("enabled", cfg.enabled).put("mode", cfg.mode)
                .put("native_apps", JSONArray(cfg.nativeApps.sorted()))
                .put("managed_apps", JSONArray(cfg.managedApps.sorted()))
                .put("show_pending_in_shade", cfg.showPending)
                .put("channels", JSONArray().apply {
                    dao.channels().forEach { ch ->
                        put(JSONObject().put("key", ch.key).put("name", ch.name).put("level", ch.level)
                            .put("today", rows.count { it.route == TakeoverRules.ROUTE_REPOSTED && it.takeoverChannel == ch.key }))
                    }
                })
                .put("today", JSONObject().apply { rows.groupBy { it.route ?: "untracked" }.forEach { (k, v) -> put(k, v.size) } }))
        },

        Tool("takeover_pending_list", "Pending notifications",
            "規則都沒命中的「待定」通知（還沒被歸類），附 package 和 Android channelId。用來歸納新規則，再用 takeover_rule_test 試跑、takeover_rule_upsert 寫入。",
            s("since" to str("開始時間，預設 7 天前"), "until" to str("結束時間，預設現在"),
                "app" to str("App 名稱或套件名（可省略）"), "limit" to int("最多幾筆，預設 100，上限 500"))) { a ->
            val now = System.currentTimeMillis()
            val from = parseTime(a.optString("since"), now - 7 * 86_400_000L)
            val to = parseTime(a.optString("until"), now + 1)
            val rows = c.db.notifications().search(from, to, a.optString("app").takeIf { it.isNotBlank() }, null, null,
                a.optInt("limit", 100).coerceIn(1, 500), TakeoverRules.ROUTE_PENDING, null)
            ToolResult.json(JSONObject().put("count", rows.size).put("notifications", JSONArray().apply { rows.forEach { put(notifJson(it)) } }))
        },

        Tool("takeover_rules_list", "Takeover rules",
            "整個規則庫。判斷次序：tier 1（代發到分類）按 order 由小到大，先中先得；都不中再試 tier 2（垃圾）；再不中就是待定。source：default 預設、me 老大手動、mcp 經 MCP 加的、fix 誤判修正。",
            s()) {
            val hits = mutableMapOf<Long, Int>()
            c.db.notifications().search(System.currentTimeMillis() - 7 * 86_400_000L, System.currentTimeMillis() + 1, null, null, null, 20_000)
                .forEach { n -> n.ruleId?.let { hits[it] = (hits[it] ?: 0) + 1 } }
            ToolResult.json(JSONObject()
                .put("channels", JSONArray().apply { dao.channels().forEach { put(JSONObject().put("key", it.key).put("name", it.name)) } })
                .put("rules", JSONArray().apply { dao.rules().forEach { put(ruleJson(it, hits)) } }))
        },

        Tool("takeover_rule_test", "Test a takeover rule",
            "試跑一條規則（不會寫入）：用過去幾天被託管的通知重新判斷一次，回傳會命中幾條、有幾條的去向會改變，以及例子。寫入前先用這個確認。",
            s(*ruleProps, "id" to int("測試修改現有規則時填它的 id（可省略 = 當作新規則）"),
                "days" to int("回看幾天，預設 7，上限 30"), required = listOf("kind", "target"))) { a ->
            val r = buildRule(a, source = "mcp") ?: return@Tool lastError()
            val now = System.currentTimeMillis()
            val rows = dao.takenOverSince(now - a.optInt("days", 7).coerceIn(1, 30) * 86_400_000L, 20_000)
            val others = dao.rules().filter { it.id != r.id }
            val keys = dao.channels().map { it.key }.toSet()
            val withRule = others + r.copy(id = if (r.id == 0L) Long.MAX_VALUE else r.id)
            val matched = rows.filter { TakeoverRules.matches(r, TakeoverEngine.inputOf(it)) }
            val changed = rows.mapNotNull { n ->
                val before = TakeoverRules.classify(TakeoverEngine.inputOf(n), others, keys)
                val after = TakeoverRules.classify(TakeoverEngine.inputOf(n), withRule, keys)
                if (before.route != after.route || before.channelKey != after.channelKey) Triple(n, before, after) else null
            }
            fun d(x: Decision) = x.channelKey ?: x.route
            ToolResult.json(JSONObject()
                .put("checked", rows.size).put("matches", matched.size).put("would_change", changed.size)
                .put("examples_changed", JSONArray().apply {
                    changed.take(20).forEach { (n, b, af) -> put(notifJson(n).put("from", d(b)).put("to", d(af))) }
                })
                .put("examples_matched", JSONArray().apply { matched.take(10).forEach { put(notifJson(it)) } }))
        },

        Tool("takeover_rule_upsert", "Add or edit a takeover rule",
            "新增（不填 id）或修改（填 id）一條規則，即時生效，來源記為 mcp，老大可在 app 內撤銷。新規則預設排在同一 tier 的最後；要排前面就填 order（數字越小越先）。",
            s(*ruleProps, "id" to int("要修改的規則 id（可省略 = 新增）"),
                "order" to int("排序，數字越小越先（可省略）"), "enabled" to bool("是否啟用，預設 true"),
                "note" to str("備註，例如為甚麼加這條"), required = listOf("kind", "target"))) { a ->
            val r = buildRule(a, source = "mcp") ?: return@Tool lastError()
            val id = dao.upsertRule(r)
            val saved = dao.rule(if (r.id != 0L) r.id else id) ?: return@Tool ToolResult.error("寫入失敗")
            ToolResult.json(JSONObject().put("saved", ruleJson(saved)))
        },

        Tool("takeover_rule_delete", "Delete a takeover rule", "刪除一條規則。",
            s("id" to int("規則 id"), required = listOf("id"))) { a ->
            val r = dao.rule(a.getLong("id")) ?: return@Tool ToolResult.error("沒有這條規則")
            dao.deleteRule(r.id)
            ToolResult.json(JSONObject().put("deleted", ruleJson(r)))
        },

        Tool("takeover_native_set", "Let an app's notifications through natively",
            "把一個 app 加入（native=true）或移出（native=false）原生放行：放行的 app 通知照常由它自己顯示，不再託管。會按目前的白名單／黑名單模式改對應名單，可隨時反過來撤銷。" +
                "native=true 時預設順便把這個 app 還在「待定」的記錄改成「原生」（move_pending=false 可跳過）。",
            s("package" to str("套件名，例如 com.ifast.chat"), "native" to bool("true = 原生放行，false = 改回託管"),
                "move_pending" to bool("同時把它的待定記錄改成原生，預設 true"), required = listOf("package", "native"))) { a ->
            val pkg = a.getString("package").trim()
            if (!Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+").matches(pkg)) return@Tool ToolResult.error("套件名格式不對：$pkg")
            val native = a.getBoolean("native")
            val mode = c.settings.takeoverNow().mode
            if (mode == TakeoverRules.MODE_BLACKLIST) c.settings.setManagedApp(pkg, !native) else c.settings.setNativeApp(pkg, native)
            val moved = if (native && a.optBoolean("move_pending", true)) dao.movePendingOf(pkg, TakeoverRules.ROUTE_NATIVE) else 0
            val cfg = c.settings.takeoverNow()
            ToolResult.json(JSONObject().put("package", pkg).put("native", native).put("mode", cfg.mode)
                .put("managed_now", TakeoverRules.isManaged(pkg, cfg.mode, cfg.nativeApps, cfg.managedApps))
                .put("pending_moved_to_native", moved))
        },

        Tool("takeover_reclassify", "Reclassify a notification",
            "把一條已記錄的通知改歸到某個代發分類、垃圾或「原生」（只改記錄，不會補發通知）。make_rule=true 時順便用它的 channelId（沒有的話用整個 app）建一條規則（原生不建規則，要整個 app 放行請用 takeover_native_set）。",
            s("id" to int("通知 id"), "target" to str("代發分類的 key 或名稱，或「垃圾」，或「原生」"),
                "make_rule" to bool("同時建立規則，預設 false"), required = listOf("id", "target"))) { a ->
            val n = c.db.notifications().byIds(listOf(a.getLong("id"))).firstOrNull() ?: return@Tool ToolResult.error("沒有這條通知")
            if (a.getString("target").trim().lowercase() in setOf("原生", "native", "原生放行")) {
                dao.setRoute(n.id, TakeoverRules.ROUTE_NATIVE, null, n.ruleId)
                return@Tool ToolResult.json(JSONObject().put("notification", notifJson(c.db.notifications().byIds(listOf(n.id)).first())).put("rule_id", JSONObject.NULL))
            }
            val target = resolveTarget(a.getString("target")) ?: return@Tool ToolResult.error("沒有這個分類：${a.getString("target")}")
            var ruleId: Long? = null
            if (a.optBoolean("make_rule", false)) {
                val rule = TakeoverRuleEntity(
                    kind = if (n.channelId != null) "channel" else "app", pattern = n.channelId ?: "",
                    packageName = n.packageName, target = target, source = "mcp",
                    sortOrder = 5, createdAt = System.currentTimeMillis(), note = "由通知 #${n.id} 歸類",
                )
                ruleId = dao.upsertRule(rule)
            }
            dao.setRoute(n.id, if (target == TakeoverRules.JUNK) TakeoverRules.ROUTE_JUNK else TakeoverRules.ROUTE_REPOSTED,
                target.takeIf { it != TakeoverRules.JUNK }, ruleId ?: n.ruleId)
            ToolResult.json(JSONObject().put("notification", notifJson(c.db.notifications().byIds(listOf(n.id)).first()))
                .put("rule_id", ruleId ?: JSONObject.NULL))
        },
    )

    private var error: String? = null
    private fun lastError() = ToolResult.error(error ?: "參數有誤")

    private suspend fun buildRule(a: JSONObject, source: String): TakeoverRuleEntity? {
        val kind = a.optString("kind")
        val pattern = a.optString("pattern")
        val pkg = a.optString("package").takeIf { it.isNotBlank() }
        TakeoverRules.validate(kind, pattern, pkg)?.let { error = it; return null }
        val target = resolveTarget(a.optString("target"))
            ?: run { error = "沒有這個分類：${a.optString("target")}。可用：${dao.channels().joinToString("、") { "${it.name}(${it.key})" }}、垃圾"; return null }
        val existing = if (a.has("id")) dao.rule(a.getLong("id")) ?: run { error = "沒有這條規則"; return null } else null
        val order = if (a.has("order")) a.getInt("order") else existing?.sortOrder ?: (dao.maxRuleOrder() + 10)
        return TakeoverRuleEntity(
            id = existing?.id ?: 0, kind = kind, pattern = pattern, packageName = pkg, target = target,
            source = existing?.source ?: source, sortOrder = order, enabled = a.optBoolean("enabled", existing?.enabled ?: true),
            createdAt = existing?.createdAt ?: System.currentTimeMillis(), note = a.optString("note").takeIf { it.isNotBlank() } ?: existing?.note,
        )
    }
}
