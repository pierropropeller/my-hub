package app.mollyhub.wish

import app.mollyhub.mcp.Tool
import app.mollyhub.mcp.ToolResult
import org.json.JSONArray
import org.json.JSONObject

/** MCP tools for 物慾清單: read, add and edit wishes (no delete; the user deletes in the app). */
class WishTools(
    private val repo: WishRepository,
    private val t: (Long) -> String,
    private val schema: (Array<out Pair<String, JSONObject>>, List<String>) -> JSONObject,
) {
    private fun str(d: String) = JSONObject().put("type", "string").put("description", d)
    private fun int(d: String) = JSONObject().put("type", "integer").put("description", d)
    private fun num(d: String) = JSONObject().put("type", "number").put("description", d)
    private fun bool(d: String) = JSONObject().put("type", "boolean").put("description", d)

    private fun json(w: WishEntity) = JSONObject()
        .put("id", w.id).put("name", w.name).put("note", w.note ?: JSONObject.NULL)
        .put("price", w.price ?: JSONObject.NULL).put("currency", w.currency)
        .put("approx_hkd", WishMoney.hkd(w.price, w.currency)?.let { Math.round(it) } ?: JSONObject.NULL)
        .put("link", w.link ?: JSONObject.NULL).put("love", w.love).put("love_label", WishLove.label(w.love))
        .put("photos", w.photoList.size).put("added", t(w.createdAt))
        .put("days_wanted", ((System.currentTimeMillis() - w.createdAt) / 86_400_000L))
        .put("bought", w.bought).put("bought_at", w.boughtAt?.let(t) ?: JSONObject.NULL)
        .put("ledger_entry_id", w.ledgerEntryId ?: JSONObject.NULL).put("source", w.source)
        .put("status", status(w)).put("categories", JSONArray(w.categoryList))

    private fun status(w: WishEntity) = if (w.bought) "bought" else if (w.pulled) "pulled" else "want"

    private fun categoryText(a: JSONObject): String = a.optJSONArray("categories")?.let { arr ->
        (0 until arr.length()).map { arr.optString(it).replace('\n', ' ').trim() }.filter { it.isNotEmpty() }.distinct().joinToString("\n")
    }.orEmpty()

    private val fields = arrayOf(
        "categories" to JSONObject().put("type", "array").put("items", JSONObject().put("type", "string")).put("description", "分類，可以多個；會整組取代"),
        "note" to str("備註"),
        "price" to num("大約價錢（數字）"),
        "currency" to str("HKD（預設）、CNY、JPY、TWD、USD、EUR、GBP、KRW、THB、MOP、SGD"),
        "link" to str("連結"),
        "love" to int("想要程度 0–100（心填得幾滿），預設 50"),
    )

    val tools: List<Tool> = listOf(
        Tool("wish_list", "List 物慾清單",
            "老大的物慾清單：想要但不急的東西（不是流水賬，不計入支出）。status=want（預設）/bought（已入手）/pulled（已拔草＝不想要了）/all。love 0–100 = 想要程度。",
            schema(arrayOf("status" to str("want | bought | pulled | all，預設 want")), emptyList())) { a ->
            val st = a.optString("status").ifBlank { "want" }
            val list = repo.dao.all().filter { st == "all" || status(it) == st }
            ToolResult.json(JSONObject().put("count", list.size)
                .put("approx_total_hkd", Math.round(list.sumOf { WishMoney.hkd(it.price, it.currency) ?: 0.0 }))
                .put("wishes", JSONArray().apply { list.sortedByDescending { it.love }.forEach { put(json(it)) } }))
        },
        Tool("wish_add", "Add to 物慾清單",
            "加一件東西到物慾清單（老大想要但不急的東西）。只有 name 必填。來源記為 mcp。",
            schema(arrayOf("name" to str("名稱"), *fields), listOf("name"))) { a ->
            val name = a.optString("name").trim().ifBlank { return@Tool ToolResult.error("name 不可以空白") }
            val w = WishEntity(
                name = name, note = a.optString("note").ifBlank { null },
                price = if (a.has("price")) a.optDouble("price") else null, currency = WishMoney.normalize(a.optString("currency")),
                link = a.optString("link").ifBlank { null }, love = a.optInt("love", 50).coerceIn(0, 100), source = "mcp", categories = categoryText(a),
            )
            val id = repo.save(w)
            ToolResult.json(JSONObject().put("saved", json(repo.dao.get(id)!!)))
        },
        Tool("wish_update", "Edit a 物慾清單 item",
            "改一件物慾：只改有填的欄位。bought=true 標記入手（可填 ledger_entry_id 連到流水賬那一筆），bought=false 復原。pulled=true 拔草（不想要了），pulled=false 改回想要。",
            schema(arrayOf("id" to int("物慾 id"), "name" to str("名稱"), *fields,
                "bought" to bool("true = 入手了，false = 改回想要"), "pulled" to bool("true = 拔草（不想要了），false = 改回想要"), "ledger_entry_id" to int("入手那一筆流水賬的 id（可省略）")), listOf("id"))) { a ->
            var w = repo.dao.get(a.getLong("id")) ?: return@Tool ToolResult.error("沒有這件")
            if (a.has("name")) w = w.copy(name = a.getString("name").trim().ifBlank { w.name })
            if (a.has("note")) w = w.copy(note = a.optString("note").ifBlank { null })
            if (a.has("price")) w = w.copy(price = a.optDouble("price").takeIf { !it.isNaN() })
            if (a.has("currency")) w = w.copy(currency = WishMoney.normalize(a.optString("currency")))
            if (a.has("link")) w = w.copy(link = a.optString("link").ifBlank { null })
            if (a.has("love")) w = w.copy(love = a.optInt("love").coerceIn(0, 100))
            if (a.has("bought")) w = if (a.getBoolean("bought")) w.copy(boughtAt = w.boughtAt ?: System.currentTimeMillis(),
                ledgerEntryId = if (a.has("ledger_entry_id")) a.optLong("ledger_entry_id") else w.ledgerEntryId) else w.copy(boughtAt = null, ledgerEntryId = null)
            if (a.has("categories")) w = w.copy(categories = categoryText(a))
            if (a.has("pulled")) w = w.copy(pulledAt = if (a.getBoolean("pulled")) w.pulledAt ?: System.currentTimeMillis() else null)
            repo.save(w)
            ToolResult.json(JSONObject().put("saved", json(repo.dao.get(w.id)!!)))
        },
    )
}
