package app.mollyhub.checkin

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.location.Location
import android.util.Base64
import app.mollyhub.mcp.Tool
import app.mollyhub.mcp.ToolResult
import org.json.JSONArray
import org.json.JSONObject

class CheckinTools(
    private val store: CheckinStore,
    private val here: suspend () -> Pair<Double, Double>?,
    private val t: (Long) -> String,
    private val schema: (Array<out Pair<String, JSONObject>>, List<String>) -> JSONObject,
) {
    private fun prop(type: String, d: String) = JSONObject().put("type", type).put("description", d)
    private fun strings(d: String) = JSONObject().put("type", "array").put("items", JSONObject().put("type", "string")).put("description", d)

    private fun names(o: JSONObject, k: String) = o.optJSONArray(k)?.let { a -> List(a.length()) { a.getString(it) } }.orEmpty()
    private fun done(o: JSONObject) = o.has("checkedAt") && !o.isNull("checkedAt")

    private fun json(o: JSONObject, at: Pair<Double, Double>?): JSONObject {
        val d = at?.let { val r = FloatArray(1); Location.distanceBetween(it.first, it.second, o.getDouble("lat"), o.getDouble("lng"), r); r[0].toInt() }
        val out = JSONObject().put("id", o.getLong("id")).put("name", o.getString("name")).put("lat", o.getDouble("lat")).put("lng", o.getDouble("lng"))
            .put("address", o.opt("address") ?: JSONObject.NULL).put("note", o.optString("note")).put("tags", o.optJSONArray("tags") ?: JSONArray())
            .put("reference_images", names(o, "refPhotos").size).put("added_by", o.optString("source"))
            .put("added_at", t(o.optLong("addedAt"))).put("status", if (done(o)) "done" else "todo").put("distance_m", d ?: JSONObject.NULL)
        if (done(o)) out.put("checkin", JSONObject().put("at", t(o.getLong("checkedAt"))).put("photos", names(o, "myPhotos").size)
            .put("feel", o.opt("feel") ?: JSONObject.NULL).put("note", o.optString("checkNote")).put("distance_m", o.opt("checkDistM") ?: JSONObject.NULL))
        return out
    }

    private fun image(name: String): JSONObject? {
        val bmp = BitmapFactory.decodeFile(store.photo(name).path, BitmapFactory.Options().apply { inSampleSize = 2 }) ?: return null
        val out = java.io.ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 70, out)
        return JSONObject().put("type", "image").put("mimeType", "image/jpeg").put("data", Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
    }

    /** Reads lat/lng, or geocodes the address. Null when neither works. */
    private suspend fun place(a: JSONObject): Pair<Double, Double>? {
        val p = if (a.has("lat") && a.has("lng")) a.optDouble("lat") to a.optDouble("lng")
        else a.optString("address").takeIf { it.isNotBlank() }?.let { store.geocode(it) }
        return p?.takeIf { it.first in -90.0..90.0 && it.second in -180.0..180.0 }
    }

    private val common = arrayOf(
        "lat" to prop("number", "緯度（WGS84）"), "lng" to prop("number", "經度"),
        "address" to prop("string", "地址；沒有 lat/lng 時用來找座標"), "note" to prop("string", "備註"), "tags" to strings("標籤（整組換）"),
    )

    val tools = listOf(
        Tool("checkin_add", "Add a check-in spot (打卡點)", "在老大的時間線地圖加一個打卡點（想去的地方）。最好給 lat/lng；image_urls 是參考圖網址（最多 6 張）。",
            schema(arrayOf("name" to prop("string", "名稱"), *common, "image_urls" to strings("參考圖網址")), listOf("name"))) { a ->
            val name = a.optString("name").trim()
            if (name.isEmpty()) return@Tool ToolResult.error("name 不可以空白")
            val p = place(a) ?: return@Tool ToolResult.error("找不到座標，請給 lat/lng")
            val photos = names(a, "image_urls").take(6).mapNotNull { store.download(it) }
            val row = store.edit { list ->
                val now = System.currentTimeMillis()
                var id = now
                while (list.any { it.getLong("id") == id }) id++
                JSONObject().put("id", id).put("name", name).put("lat", p.first).put("lng", p.second)
                    .put("address", a.optString("address").takeIf { it.isNotBlank() } ?: JSONObject.NULL).put("note", a.optString("note"))
                    .put("tags", a.optJSONArray("tags") ?: JSONArray()).put("refPhotos", JSONArray(photos)).put("source", "claude")
                    .put("addedAt", now).put("alert", true).put("checkedAt", JSONObject.NULL).put("myPhotos", JSONArray())
                    .put("feel", JSONObject.NULL).put("checkNote", "").put("checkDistM", JSONObject.NULL).put("alertDay", JSONObject.NULL)
                    .also { list.add(it) }
            }
            ToolResult.json(JSONObject().put("saved", json(row, here())))
        },
        Tool("checkin_list", "List check-in spots", "打卡點列表。status = all（預設）、todo、done。",
            schema(arrayOf("status" to prop("string", "all、todo、done"), "query" to prop("string", "名稱、備註、標籤包含的字")), emptyList())) { a ->
            val st = a.optString("status").ifBlank { "all" }
            val q = a.optString("query")
            val at = here()
            val rows = store.all().filter { st == "all" || (st == "done") == done(it) }
                .filter { o -> q.isBlank() || (listOf(o.optString("name"), o.optString("note")) + names(o, "tags")).any { it.contains(q, true) } }
            ToolResult.json(JSONObject().put("count", rows.size).put("spots", JSONArray().apply { rows.forEach { put(json(it, at)) } }))
        },
        Tool("checkin_get", "Get one check-in spot with pictures", "一個打卡點的資料，連參考圖和打卡相片。",
            schema(arrayOf("id" to prop("integer", "打卡點 id"), "images" to prop("boolean", "要不要附圖片，預設 true")), listOf("id"))) { a ->
            val o = store.all().firstOrNull { it.getLong("id") == a.getLong("id") } ?: return@Tool ToolResult.error("沒有這個打卡點")
            val data = json(o, here())
            val content = JSONArray().put(JSONObject().put("type", "text").put("text", data.toString()))
            if (a.optBoolean("images", true)) (names(o, "refPhotos") + names(o, "myPhotos")).take(8).forEach { n -> image(n)?.let { content.put(it) } }
            ToolResult(content)
        },
        Tool("checkin_update", "Edit a check-in spot", "改打卡點；add_image_urls 再加參考圖，clear_images 清走舊參考圖。不會改打卡記錄。",
            schema(arrayOf("id" to prop("integer", "打卡點 id"), "name" to prop("string", "新名稱"), *common,
                "add_image_urls" to strings("再加參考圖網址"), "clear_images" to prop("boolean", "先清走舊參考圖")), listOf("id"))) { a ->
            val id = a.getLong("id")
            if (store.all().none { it.getLong("id") == id }) return@Tool ToolResult.error("沒有這個打卡點")
            val p = if (a.has("lat") || a.has("lng") || a.has("address")) place(a) else null
            if ((a.has("lat") || a.has("lng")) && p == null) return@Tool ToolResult.error("lat/lng 要一齊給，而且要有效")
            val added = names(a, "add_image_urls").take(6).mapNotNull { store.download(it) }
            val cleared = mutableListOf<String>()
            val row = store.edit { list ->
                list.firstOrNull { it.getLong("id") == id }?.also { o ->
                    listOf("name", "note", "address").forEach { k -> if (a.has(k) && (k != "name" || a.getString(k).isNotBlank())) o.put(k, a.getString(k)) }
                    if (a.has("tags")) o.put("tags", a.getJSONArray("tags"))
                    p?.let { o.put("lat", it.first).put("lng", it.second) }
                    var refs = names(o, "refPhotos")
                    if (a.optBoolean("clear_images")) { cleared += refs; refs = emptyList() }
                    o.put("refPhotos", JSONArray(refs + added))
                }
            } ?: return@Tool ToolResult.error("沒有這個打卡點")
            cleared.forEach { store.photo(it).delete() }
            ToolResult.json(JSONObject().put("saved", json(row, here())))
        },
        Tool("checkin_delete", "Delete check-in spots", "刪走打卡點（連參考圖和老大的相片）。老大叫你刪才刪。",
            schema(arrayOf("ids" to JSONObject().put("type", "array").put("items", JSONObject().put("type", "integer")).put("description", "打卡點 id")), listOf("ids"))) { a ->
            val ids = a.getJSONArray("ids").let { j -> List(j.length()) { j.getLong(it) } }.toSet()
            val gone = store.edit { list -> list.filter { it.getLong("id") in ids }.also { list.removeAll(it) } }
            gone.forEach { o -> (names(o, "refPhotos") + names(o, "myPhotos")).forEach { store.photo(it).delete() } }
            ToolResult.json(JSONObject().put("deleted", gone.size))
        },
    )
}
