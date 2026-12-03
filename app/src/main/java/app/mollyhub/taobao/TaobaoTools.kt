package app.mollyhub.taobao

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import app.mollyhub.mcp.Tool
import app.mollyhub.mcp.ToolResult
import app.mollyhub.web.WebCaptures
import app.mollyhub.web.WebTrim
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** MCP tool that reads a Taobao / Tmall item (share links like e.tb.cn/h.xxx included) with the phone's Taobao login. */
class TaobaoTools(
    private val web: WebCaptures,
    private val schema: (Array<out Pair<String, JSONObject>>, List<String>) -> JSONObject,
) {
    private fun str(desc: String) = JSONObject().put("type", "string").put("description", desc)
    private fun bool(desc: String) = JSONObject().put("type", "boolean").put("description", desc)
    private fun block(s: String) = JSONObject().put("type", "text").put("text", s)

    val tools: List<Tool> = listOf(
        Tool("taobao_item_fetch", "Read a Taobao item",
            "Opens a Taobao / Tmall item link on the user's phone (share links like https://e.tb.cn/h.xxx or text copied from the Taobao app work too) " +
                "in a hidden browser with the user's Taobao login (Settings > 帳號管理), and returns title, price, shop, sales, SKU options, " +
                "item properties and image URLs, plus the main picture. Taobao only shows item data when logged in: if logged_in is false, " +
                "ask the user to log in to Taobao in MollyHub. Raw responses stay readable with web_capture_read(capture_id). Takes ~15–40 s.",
            schema(arrayOf(
                "url" to str("淘寶 / 天貓連結，或含連結的分享文字"),
                "with_image" to bool("附上主圖（縮小的 JPEG），預設 true"),
            ), listOf("url"))) { a ->
            val url = WebTrim.findUrl(a.getString("url")) ?: return@Tool ToolResult.error("找不到網址：${a.getString("url")}")
            if (!TaobaoParse.isTaobaoUrl(url)) return@Tool ToolResult.error("不是淘寶 / 天貓的連結：$url")
            val loggedIn = TaobaoSession.loggedIn()
            val r = web.fetch(url, 40, false, "taobao")
            val id = TaobaoParse.itemId(r.finalUrl) ?: TaobaoParse.itemId(url)
            val detailParts = (r.parts + r.embedded).filter { it.url.contains("detail", true) || it.url.contains("pdp", true) }
            val item = detailParts.firstNotNullOfOrNull { TaobaoParse.item(it.body) }
            val askedLogin = detailParts.any { TaobaoParse.needsLogin(it.body) } || r.finalUrl.contains("login.m.taobao.com") ||
                r.parts.any { it.body.contains("login.m.taobao.com/havanaone/login") }
            val out = JSONObject()
                .put("logged_in", loggedIn)
                .put("item_id", id ?: JSONObject.NULL)
                .put("item_url", id?.let { TaobaoParse.canonicalUrl(it) } ?: JSONObject.NULL)
                .put("price_in_share_link", TaobaoParse.priceFromLink(r.finalUrl) ?: TaobaoParse.priceFromLink(url) ?: JSONObject.NULL)
                .put("capture_id", r.id)
                .put("page_title", r.title)
            if (item != null) {
                out.put("title", item.title).put("price", item.priceText ?: JSONObject.NULL).put("original_price", item.originalPriceText ?: JSONObject.NULL)
                    .put("shop", item.shopName ?: JSONObject.NULL).put("seller", item.sellerNick ?: JSONObject.NULL).put("sales", item.sales ?: JSONObject.NULL)
                    .put("images", JSONArray(item.images))
                    .put("sku_options", JSONObject().apply { item.skuProps.forEach { (k, v) -> put(k, JSONArray(v)) } })
                    .put("properties", JSONObject().apply { item.props.forEach { (k, v) -> put(k, v) } })
            } else {
                out.put("status", if (askedLogin || !loggedIn) "need_login" else "no_detail_data")
                out.put("note", if (askedLogin || !loggedIn) "淘寶要求登入。請老大到 MollyHub 設定 > 帳號管理 登入淘寶（或登入已過期，重新登入）。"
                    else "沒認出商品資料格式。看 page_text，或用 web_capture_read 讀 capture 的各個 part。")
                out.put("page_text", r.pageText.take(6000))
            }
            val content = JSONArray().put(block(out.toString(1)))
            if (a.optBoolean("with_image", true)) item?.images?.firstOrNull()?.let { img ->
                withContext(Dispatchers.IO) { thumb(img) }?.let { content.put(JSONObject().put("type", "image").put("mimeType", "image/jpeg").put("data", it)) }
            }
            ToolResult(content)
        },
    )

    /** Main picture shrunk to ≤ 800 px and ~250 KB, base64. */
    private fun thumb(url: String): String? = runCatching {
        val sized = if (url.contains("alicdn.com") && !url.contains("_q")) "${url}_800x800q80.jpg" else url
        val c = (URL(sized).openConnection() as HttpURLConnection).apply { connectTimeout = 10_000; readTimeout = 20_000 }
        val bytes = try { c.inputStream.use { it.readBytes() } } finally { c.disconnect() }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val scale = minOf(1f, 800f / maxOf(bmp.width, bmp.height))
        val b = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
        var q = 85; var out: ByteArray
        do { out = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, q, it) }.toByteArray(); q -= 15 } while (out.size > 250_000 && q >= 40)
        Base64.encodeToString(out, Base64.NO_WRAP)
    }.getOrNull()
}
