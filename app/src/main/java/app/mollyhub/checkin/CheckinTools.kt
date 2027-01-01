package app.mollyhub.checkin

import android.content.Context
import android.util.Base64
import app.mollyhub.mcp.Tool
import app.mollyhub.mcp.ToolResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/** MCP tools for 打卡點: Claude adds places 老大 wants to visit, with reference pictures by URL. */
class CheckinTools(
    private val context: Context,
    private val repo: CheckinRepository,
    private val t: (Long) -> String,
    private val schema: (Array<out Pair<String, JSONObject>>, List<String>) -> JSONObject,
) {
    private fun str(desc: String) = JSONObject().put("type", "string").put("description", desc)
    private fun num(desc: String) = JSONObject().put("type", "number").put("description", desc)
    private fun bool(desc: String) = JSONObject().put("type", "boolean").put("description", desc)
    private fun strs(desc: String) = JSONObject().put("type", "array").put("items", JSONObject().put("type", "string")).put("description", desc)

    private fun JSONObject.strings(k: String): List<String> = optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it).trim() }.filter { it.isNotEmpty() } }
        ?: optString(k).split(',', '，').map { it.trim() }.filter { it.isNotEmpty() }

    private fun spotJson(s: CheckinSpot) = JSONObject().put("id", s.id).put("name", s.name).put("lat", s.lat).put("lng", s.lng)
        .put("address", s.address ?: JSONObject.NULL).put("note", s.note).put("tags", JSONArray(s.tags))
        .put("reference_images", s.refPhotos.size).put("added_by", s.source).put("added_at", t(s.addedAt))
        .put("status", if (s.done) "done" else "todo")
        .put("distance_m", repo.distanceNow(s) ?: JSONObject.NULL)
        .apply {
            if (s.done) put("checkin", JSONObject().put("at", t(s.checkedAt!!)).put("photos", s.myPhotos.size)
                .put("feel", s.feel ?: JSONObject.NULL).put("note", s.checkNote).put("distance_m", s.checkDistM ?: JSONObject.NULL))
        }

    private suspend fun geocode(q: String): Pair<Double, Double>? = withContext(Dispatchers.IO) {
        runCatching {
            @Suppress("DEPRECATION")
            android.location.Geocoder(context).getFromLocationName(q, 1)?.firstOrNull()?.let { it.latitude to it.longitude }
        }.getOrNull()
    }

    private suspend fun reverse(lat: Double, lng: Double): String? = withContext(Dispatchers.IO) {
        runCatching {
            @Suppress("DEPRECATION")
            android.location.Geocoder(context).getFromLocation(lat, lng, 1)?.firstOrNull()?.getAddressLine(0)
        }.getOrNull()
    }

    private fun thumb(f: java.io.File, max: Int = 768): JSONObject? = runCatching {
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(f.path, o)
        var sample = 1
        while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= max) sample *= 2
        val bm = android.graphics.BitmapFactory.decodeFile(f.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val bytes = ByteArrayOutputStream().also { bm.compress(android.graphics.Bitmap.CompressFormat.JPEG, 75, it) }.toByteArray()
        JSONObject().put("type", "image").put("mimeType", "image/jpeg").put("data", Base64.encodeToString(bytes, Base64.NO_WRAP))
    }.getOrNull()

    val tools = listOf(
        Tool("checkin_add", "Add a check-in spot (打卡點)",
            "在老大的時間線地圖加一個打卡點（想去的地方）。最好給 lat/lng（WGS84）；只給 address 會用手機的地理編碼，店名未必找得到。" +
                "image_urls：參考圖的網址（網上找到的圖、推文圖片等），手機會下載存起來；聊天裏的圖片傳不過來。note 是備註（老大之後也可以自己改）。" +
                "走到附近（預設 200 m）手機會提醒，老大可以拍照或直接打卡。",
            schema(arrayOf(
                "name" to str("名稱，例如店名"),
                "lat" to num("緯度"), "lng" to num("經度"),
                "address" to str("地址；沒有 lat/lng 時用來找座標"),
                "note" to str("備註：為甚麼去、推介甚麼、幾點去最好"),
                "tags" to strs("標籤，例如 咖啡、景點"),
                "image_urls" to strs("參考圖網址（最多 6 張）"),
            ), listOf("name"))) { a ->
            val name = a.optString("name").trim().ifEmpty { return@Tool ToolResult.error("要有 name") }
            val address = a.optString("address").trim().ifEmpty { null }
            var lat = a.optDouble("lat", Double.NaN); var lng = a.optDouble("lng", Double.NaN)
            if (lat.isNaN() || lng.isNaN()) {
                val q = address ?: name
                val p = geocode(q) ?: return@Tool ToolResult.error("找不到「$q」的座標，請給 lat/lng")
                lat = p.first; lng = p.second
            }
            if (lat !in -90.0..90.0 || lng !in -180.0..180.0) return@Tool ToolResult.error("座標不對")
            val urls = a.strings("image_urls").take(6)
            val photos = urls.mapNotNull { repo.downloadPhoto(it) }
            val s = repo.add(CheckinSpot(id = 0, name = name, lat = lat, lng = lng, address = address ?: reverse(lat, lng),
                note = a.optString("note").trim(), tags = a.strings("tags"), refPhotos = photos, source = "claude"))
            ToolResult.json(JSONObject().put("ok", true).put("spot", spotJson(s))
                .put("images_saved", photos.size).put("images_failed", urls.size - photos.size))
        },
        Tool("checkin_list", "List check-in spots",
            "打卡點列表：未打卡（todo）／已打卡（done，附打卡時間、相片數、現場感覺 正／普通／伏、備註）。distance_m = 老大現在離那裏多遠（有定位時）。",
            schema(arrayOf("status" to str("all（預設）、todo、done"), "query" to str("名稱、備註、標籤包含的字")), emptyList())) { a ->
            val st = a.optString("status").ifBlank { "all" }
            val q = a.optString("query").trim()
            val list = repo.spots.value
                .filter { when (st) { "todo" -> !it.done; "done" -> it.done; else -> true } }
                .filter { q.isEmpty() || it.name.contains(q, true) || it.note.contains(q, true) || it.tags.any { g -> g.contains(q, true) } }
                .sortedByDescending { it.checkedAt ?: it.addedAt }
            ToolResult.json(JSONObject().put("count", list.size).put("spots", JSONArray().apply { list.forEach { put(spotJson(it)) } }))
        },
        Tool("checkin_get", "Get one check-in spot with pictures",
            "一個打卡點的資料，連圖片：參考圖和老大打卡時拍的相片（縮小）。",
            schema(arrayOf("id" to num("打卡點 id"), "images" to bool("要不要附圖片，預設 true")), listOf("id"))) { a ->
            val s = repo.get(a.optLong("id")) ?: return@Tool ToolResult.error("找不到這個打卡點")
            val content = JSONArray().put(JSONObject().put("type", "text").put("text", spotJson(s).toString()))
            if (a.optBoolean("images", true)) withContext(Dispatchers.IO) {
                s.refPhotos.take(4).forEach { f -> thumb(repo.file(f))?.let { content.put(JSONObject().put("type", "text").put("text", "參考圖")); content.put(it) } }
                s.myPhotos.take(4).forEach { f -> thumb(repo.file(f))?.let { content.put(JSONObject().put("type", "text").put("text", "老大拍的")); content.put(it) } }
            }
            ToolResult(content)
        },
        Tool("checkin_update", "Edit a check-in spot",
            "改打卡點：名稱、座標、地址、備註、標籤（整組換）、加參考圖（add_image_urls）、clear_images 清走舊參考圖。不會改打卡記錄。",
            schema(arrayOf(
                "id" to num("打卡點 id"), "name" to str("新名稱"), "lat" to num("緯度"), "lng" to num("經度"),
                "address" to str("地址"), "note" to str("備註（整段換）"), "tags" to strs("標籤（整組換）"),
                "add_image_urls" to strs("再加參考圖網址"), "clear_images" to bool("先清走舊參考圖"),
            ), listOf("id"))) { a ->
            val id = a.optLong("id")
            repo.get(id) ?: return@Tool ToolResult.error("找不到這個打卡點")
            val added = a.strings("add_image_urls").take(6).mapNotNull { repo.downloadPhoto(it) }
            val s = repo.update(id) { s ->
                var n = s
                a.optString("name").trim().takeIf { it.isNotEmpty() }?.let { n = n.copy(name = it) }
                if (a.has("lat") && a.has("lng")) n = n.copy(lat = a.getDouble("lat"), lng = a.getDouble("lng"))
                if (a.has("address")) n = n.copy(address = a.optString("address").trim().ifEmpty { null })
                if (a.has("note")) n = n.copy(note = a.optString("note").trim())
                if (a.has("tags")) n = n.copy(tags = a.strings("tags"))
                n.copy(refPhotos = (if (a.optBoolean("clear_images")) emptyList() else n.refPhotos) + added)
            }!!
            ToolResult.json(JSONObject().put("ok", true).put("spot", spotJson(s)))
        },
        Tool("checkin_delete", "Delete check-in spots",
            "刪走打卡點（連參考圖和老大的相片）。老大叫你刪才刪。",
            schema(arrayOf("ids" to JSONObject().put("type", "array").put("items", JSONObject().put("type", "number")).put("description", "打卡點 id")), listOf("ids"))) { a ->
            val ids = a.optJSONArray("ids")?.let { arr -> (0 until arr.length()).map { arr.getLong(it) } } ?: listOf(a.optLong("ids"))
            ToolResult.json(JSONObject().put("ok", true).put("deleted", repo.delete(ids.toSet())))
        },
    )
}
