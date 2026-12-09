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
    private val context: android.content.Context,
    private val web: WebCaptures,
    private val t: (Long) -> String,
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
                "ask the user to log in to Taobao in MollyHub. Raw responses stay readable with web_capture_read(capture_id). Takes ~10–40 s. " +
                "Requests are paced (≥ 8 s apart, warm-up visit first) and cached per item for 15 min. status: ok | unparsed (API answered, raw data in mtop_data) | need_login | captcha " +
                "(Taobao showed its slider: never retry, the user must drag it by hand via MollyHub's notification) | cooldown (30 min after a captcha) | no_detail_data.",
            schema(arrayOf(
                "url" to str("淘寶 / 天貓連結，或含連結的分享文字"),
                "with_image" to bool("附上主圖（縮小的 JPEG），預設 true"),
                "fresh" to bool("忽略 15 分鐘內的快取重新抓，預設 false。不要連續用"),
            ), listOf("url"))) { a ->
            val url = WebTrim.findUrl(a.getString("url")) ?: return@Tool ToolResult.error("找不到網址：${a.getString("url")}")
            if (!TaobaoParse.isTaobaoUrl(url)) return@Tool ToolResult.error("不是淘寶 / 天貓的連結：$url")
            val loggedIn = TaobaoSession.loggedIn()
            val fresh = a.optBoolean("fresh", false)
            // 0) Share links carry the id; answer from cache without touching Taobao when we can.
            TaobaoParse.itemId(url)?.let { iid -> if (!fresh) TaobaoGuard.cached(iid)?.let { return@Tool done(JSONObject(it.toString()).put("cached", true), a) } }
            if (TaobaoGuard.inCooldown()) return@Tool done(cooldown(TaobaoParse.itemId(url)), a)
            // 1) Short link → item id without any page (the share page only wants to open the Taobao app).
            val res = withContext(Dispatchers.IO) { runCatching { TaobaoGuard.paced { TaobaoApi.resolve(url) } }.getOrNull() }
            var id = res?.itemId
            var price = res?.price ?: TaobaoParse.priceFromLink(url)
            id?.let { iid -> if (!fresh) TaobaoGuard.cached(iid)?.let { return@Tool done(JSONObject(it.toString()).put("cached", true), a) } }
            // 2) Item detail straight from Taobao's API with the login cookies (paced, after a warm-up visit).
            var mtopRet: String? = null
            var verify: String? = null
            var verifyHit = false
            var mtopBody: String? = null
            var item = id?.let { iid ->
                withContext(Dispatchers.IO) { runCatching { TaobaoGuard.paced { TaobaoApi.detail(iid) } }.getOrNull() }?.let { body ->
                    mtopRet = TaobaoParse.json(body)?.optJSONArray("ret")?.optString(0)
                    mtopBody = body
                    if (TaobaoParse.needsVerify(body)) { verifyHit = true; verify = TaobaoParse.verifyUrl(body) }
                    TaobaoParse.item(body)
                }
            }
            // 2b) The new API sometimes answers SUCCESS with only {feature: {degradeToOldMtop: true}}: ask the old one instead.
            if (item == null && !verifyHit && id != null && mtopBody?.contains("degradeToOldMtop") == true) {
                withContext(Dispatchers.IO) { runCatching { TaobaoGuard.paced { TaobaoApi.oldDetail(id!!) } }.getOrNull() }?.let { body ->
                    if (TaobaoParse.needsVerify(body)) { verifyHit = true; verify = TaobaoParse.verifyUrl(body) }
                    else TaobaoParse.item(body)?.let { item = it; mtopBody = body; mtopRet = TaobaoParse.json(body)?.optJSONArray("ret")?.optString(0) }
                }
            }
            // 3) Fallback: open the item page in the hidden browser (app links blocked). Skipped after a slider: retrying only digs deeper.
            var captureId: String? = null
            var pageTitle: String? = null
            var pageText = ""
            var askedLogin = mtopRet?.let { TaobaoParse.needsLogin(it) } ?: false
            val mtopOk = mtopRet?.startsWith("SUCCESS") == true
            if (item == null && !verifyHit && !mtopOk) {
                val target = id?.let { "https://main.m.taobao.com/detail/index.html?id=$it" } ?: url
                withContext(Dispatchers.IO) { TaobaoGuard.paced { } }
                val r = web.fetch(target, 40, false, "taobao")
                captureId = r.id; pageTitle = r.title; pageText = r.pageText
                id = id ?: TaobaoParse.itemId(r.finalUrl)
                price = price ?: TaobaoParse.priceFromLink(r.finalUrl)
                val detailParts = (r.parts + r.embedded).filter { it.url.contains("detail", true) || it.url.contains("pdp", true) }
                item = detailParts.firstNotNullOfOrNull { TaobaoParse.item(it.body) }
                askedLogin = askedLogin || detailParts.any { TaobaoParse.needsLogin(it.body) } || r.finalUrl.contains("login.m.taobao.com")
                if (item == null && (r.finalUrl.contains("_____tmd_____") || TaobaoParse.needsVerify(r.pageText) || detailParts.any { TaobaoParse.needsVerify(it.body) })) {
                    verifyHit = true
                    verify = verify ?: r.finalUrl.takeIf { it.contains("_____tmd_____") } ?: detailParts.firstNotNullOfOrNull { TaobaoParse.verifyUrl(it.body) }
                }
            }
            if (verifyHit) {
                TaobaoGuard.startCooldown(verify ?: id?.let { "https://main.m.taobao.com/detail/index.html?id=$it" })
                TaobaoGuard.notifyVerify(context, TaobaoGuard.lastVerifyUrl)
            }
            val out = JSONObject()
                .put("logged_in", loggedIn)
                .put("item_id", id ?: JSONObject.NULL)
                .put("item_url", id?.let { TaobaoParse.canonicalUrl(it) } ?: JSONObject.NULL)
                .put("price_in_share_link", price ?: JSONObject.NULL)
                .put("source", if (item != null && captureId == null) "api" else "page")
                .put("mtop_ret", mtopRet ?: JSONObject.NULL)
            captureId?.let { out.put("capture_id", it).put("page_title", pageTitle) }
            if (item != null) {
                out.put("status", "ok")
                out.put("title", item.title).put("price", item.priceText ?: JSONObject.NULL).put("original_price", item.originalPriceText ?: JSONObject.NULL)
                    .put("shop", item.shopName ?: JSONObject.NULL).put("seller", item.sellerNick ?: JSONObject.NULL).put("sales", item.sales ?: JSONObject.NULL)
                    .put("images", JSONArray(item.images))
                    .put("sku_options", JSONObject().apply { item.skuProps.forEach { (k, v) -> put(k, JSONArray(v)) } })
                    .put("properties", JSONObject().apply { item.props.forEach { (k, v) -> put(k, v) } })
                id?.let { TaobaoGuard.remember(it, out) }
            } else if (verifyHit) {
                out.put("status", "captcha")
                out.put("cooldown_until", t(TaobaoGuard.cooldownUntil))
                out.put("note", "淘寶彈出滑塊驗證（風控）。MollyHub 不會自動拖，已經停 30 分鐘不碰淘寶，並發了通知：老大點開親手拖一次就得。期間不要重試。")
            } else if (mtopOk) {
                out.put("status", "unparsed")
                out.put("note", "淘寶 API 有回應（SUCCESS）但格式沒認出來；下面 mtop_data 是精簡過的原始資料，自己讀。沒有再開網頁（網頁最容易觸發滑塊）。")
                out.put("mtop_data", (WebTrim.shrinkJson(mtopBody.orEmpty(), true, true) ?: mtopBody.orEmpty()).take(40_000))
            } else {
                out.put("status", if (askedLogin || !loggedIn) "need_login" else "no_detail_data")
                out.put("note", if (askedLogin || !loggedIn) "淘寶要求登入。請老大到 MollyHub 設定 > 帳號管理 登入淘寶（或登入已過期，重新登入）。"
                    else "沒認出商品資料格式。看 mtop_ret、page_text，或用 web_capture_read 讀 capture 的各個 part。")
                out.put("page_text", pageText.take(6000))
            }
            done(out, a)
        },
    )

    private fun cooldown(id: String?) = JSONObject()
        .put("status", "cooldown").put("item_id", id ?: JSONObject.NULL)
        .put("cooldown_until", t(TaobaoGuard.cooldownUntil))
        .put("verify_url", TaobaoGuard.lastVerifyUrl ?: JSONObject.NULL)
        .put("note", "淘寶剛剛要求驗證，MollyHub 冷卻中，到 cooldown_until 前不碰淘寶（已讀過的商品仍會從快取回答）。老大可以點 MollyHub 的「淘寶要人手驗證」通知親手拖滑塊。")

    private suspend fun done(out: JSONObject, a: JSONObject): ToolResult {
        val content = JSONArray().put(block(out.toString(1)))
        if (a.optBoolean("with_image", true) && out.optString("status") == "ok") out.optJSONArray("images")?.optString(0)?.takeIf { it.isNotBlank() }?.let { img ->
            withContext(Dispatchers.IO) { thumb(img) }?.let { content.put(JSONObject().put("type", "image").put("mimeType", "image/jpeg").put("data", it)) }
        }
        return ToolResult(content)
    }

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
