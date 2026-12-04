package app.mollyhub.taobao

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** What we can tell about one Taobao / Tmall item. Every field is best effort. */
data class TaobaoItem(
    val itemId: String?,
    val title: String?,
    val priceText: String?,
    val originalPriceText: String?,
    val shopName: String?,
    val sellerNick: String?,
    val sales: String?,
    val images: List<String>,
    val skuProps: List<Pair<String, List<String>>>,
    val props: List<Pair<String, String>>,
)

/** Pure helpers for Taobao links and the item-detail data the mobile page loads. */
object TaobaoParse {
    private val HOSTS = Regex("""(^|\.)(taobao\.com|tmall\.com|tb\.cn|tmall\.hk|taobao\.hk)$""", RegexOption.IGNORE_CASE)
    private val ITEM_ID = Regex("""(?:[?&;]|%26|%3F)(?:id|itemId|item_id|itemNumId)(?:=|%3D)(\d{6,})""", RegexOption.IGNORE_CASE)
    private val ITEM_PATH = Regex("""/i(\d{6,})\.htm""")
    private val PRICE_PARAM = Regex("""(?:[?&;]|%26|%3F)price(?:=|%3D)([0-9]+(?:\.[0-9]+)?)""", RegexOption.IGNORE_CASE)
    private val JS_REDIRECT = Regex("""(?:url|href|location)\s*[=:]\s*['"](https?:(?:\\?/){2}[^'"\s]+)['"]""", RegexOption.IGNORE_CASE)

    fun isTaobaoUrl(url: String): Boolean = runCatching { HOSTS.containsMatchIn(java.net.URI(url).host.orEmpty()) }.getOrDefault(false)

    fun itemId(url: String): String? = ITEM_ID.find(url)?.groupValues?.get(1) ?: ITEM_PATH.find(url)?.groupValues?.get(1)

    /** Share links carry the price shown when sharing (`price=20.9`); handy when the detail data is missing. */
    fun priceFromLink(url: String): String? = PRICE_PARAM.find(url)?.groupValues?.get(1)

    /** The share page (e.tb.cn) redirects with JavaScript; this pulls out where it goes. */
    fun redirectInPage(html: String): String? = JS_REDIRECT.findAll(html).map { it.groupValues[1].replace("\\/", "/").replace("&amp;", "&") }
        .firstOrNull { isTaobaoUrl(it) && !it.contains("/tbopen/") }

    /** H5 mtop signature: md5("token&t&appKey&data"). */
    fun sign(token: String, t: String, appKey: String, data: String): String =
        java.security.MessageDigest.getInstance("MD5").digest("$token&$t&$appKey&$data".toByteArray()).joinToString("") { "%02x".format(it) }

    fun canonicalUrl(id: String) = "https://item.taobao.com/item.htm?id=$id"

    /**
     * After the item page loads, asks its own mtop client for the full detail data and hands the
     * answer to the capture bridge, so it is recorded even when the page itself loads it by JSONP.
     */
    private val AFTER_LOAD = """
        (function(){
          function send(s, t){ try { MollyHubWeb.onResp('mtop', 'GET', 'https://h5api.m.taobao.com/h5/mtop.taobao.detail.data.get/1.0/?mh=1', s, 'application/json', t); } catch(e) {} }
          try {
            var m = location.href.match(/[?&](?:id|itemId|itemNumId)=(\d{6,})/) || location.href.match(/\/i(\d{6,})\.htm/);
            if (!m) return 'no-id';
            var mt = window.lib && window.lib.mtop;
            if (!mt || !mt.request) return 'no-mtop';
            mt.request({ api: 'mtop.taobao.detail.data.get', v: '1.0', data: { itemNumId: m[1] }, ttid: '2022@taobao_litepro_9.17.0', isSec: 0, ecode: 0, AntiFlood: true, AntiCreep: true, H5Request: true, type: 'jsonp', dataType: 'jsonp' })
              .then(function(r){ send(200, JSON.stringify(r)); }, function(e){ send(0, JSON.stringify(e)); });
            return 'sent ' + m[1];
          } catch(e) { return 'err ' + e; }
        })()
    """.trimIndent()

    fun afterLoadJsFor(url: String): String? = if (isTaobaoUrl(url)) AFTER_LOAD else null

    /** Taobao answers "please log in" in the mtop `ret` field. */
    fun needsLogin(body: String): Boolean = Regex("""FAIL_SYS_SESSION_EXPIRED|FAIL_SYS_TOKEN_EXOIRED|FAIL_SYS_TOKEN_EXPIRED|FAIL_SYS_ILLEGAL_ACCESS|SESSION_EXPIRED|login\.m\.taobao\.com""").containsMatchIn(body)

    private val VERIFY = Regex("""FAIL_SYS_USER_VALIDATE|RGV587_ERROR|_____tmd_____/punish|拖动滑块|安全验证|slide to verify""", RegexOption.IGNORE_CASE)

    fun isVerifyPage(url: String): Boolean = Regex("""_____tmd_____|/punish|x5sec|baxia""", RegexOption.IGNORE_CASE).containsMatchIn(url)

    /** Taobao's risk control answered with its verification (slider) page instead of data. */
    fun needsVerify(body: String): Boolean = VERIFY.containsMatchIn(body.take(20_000))

    /** Where the user can pass the check by hand (`data.url` of an mtop answer, or a punish link in the body). */
    fun verifyUrl(body: String): String? =
        json(body)?.optJSONObject("data")?.optString("url")?.takeIf { it.startsWith("http") }
            ?: Regex("""https?:(?:\\?/){2}[^'"\s]*_____tmd_____\\?/punish[^'"\s]*""").find(body)?.value?.replace("\\/", "/")

    fun json(body: String): JSONObject? = runCatching {
        var t = body.trim()
        // JSONP: mtopjsonp3({...})
        if (!t.startsWith("{")) t = t.substringAfter('(', "").substringBeforeLast(')', "")
        JSONTokener(t).nextValue() as? JSONObject
    }.getOrNull()

    /** Reads an mtop detail response (classic `item/seller/skuBase/apiStack` shape), or null if it isn't one. */
    fun item(body: String): TaobaoItem? {
        val root = json(body) ?: return null
        val data = root.optJSONObject("data") ?: return null
        val item = data.optJSONObject("item") ?: return generic(data)
        val title = item.optString("title").ifBlank { null } ?: return generic(data)
        val stack = data.optJSONArray("apiStack")?.optJSONObject(0)?.optString("value")?.let { json(it) }
        val mock = data.optString("mockData").takeIf { it.startsWith("{") }?.let { json(it) }
        val priceObj = (stack ?: mock)?.optJSONObject("price")
        val price = priceObj?.optJSONObject("price")?.optString("priceText")?.ifBlank { null }
        val orig = priceObj?.optJSONArray("extraPrices")?.optJSONObject(0)?.optString("priceText")?.ifBlank { null }
        val sales = (stack ?: mock)?.optJSONObject("item")?.optString("sellCount")?.ifBlank { null }
            ?: (stack ?: mock)?.optJSONObject("item")?.optString("vagueSellCount")?.ifBlank { null }
        val seller = data.optJSONObject("seller")
        val sku = data.optJSONObject("skuBase")?.optJSONArray("props")
        val skuProps = (0 until (sku?.length() ?: 0)).mapNotNull { i ->
            val p = sku!!.optJSONObject(i) ?: return@mapNotNull null
            val vals = p.optJSONArray("values")
            p.optString("name") to (0 until (vals?.length() ?: 0)).mapNotNull { vals!!.optJSONObject(it)?.optString("name")?.ifBlank { null } }
        }
        val props = mutableListOf<Pair<String, String>>()
        data.optJSONObject("props")?.optJSONArray("groupProps")?.let { g ->
            for (i in 0 until g.length()) {
                val grp = g.optJSONObject(i) ?: continue
                grp.keys().forEach { k ->
                    val arr = grp.optJSONArray(k) ?: return@forEach
                    for (j in 0 until arr.length()) arr.optJSONObject(j)?.let { o -> o.keys().forEach { kk -> props += kk to o.optString(kk) } }
                }
            }
        }
        return TaobaoItem(
            itemId = item.optString("itemId").ifBlank { null },
            title = title,
            priceText = price,
            originalPriceText = orig?.takeIf { it != price },
            shopName = seller?.optString("shopName")?.ifBlank { null },
            sellerNick = seller?.optString("sellerNick")?.ifBlank { null },
            sales = sales,
            images = images(item.optJSONArray("images")),
            skuProps = skuProps,
            props = props,
        )
    }

    /** Newer detail answers move things around: search the whole tree for the usual keys. */
    private fun generic(data: JSONObject): TaobaoItem? {
        var title: String? = null; var price: String? = null; var shop: String? = null; var id: String? = null; var sales: String? = null
        val imgs = mutableListOf<String>()
        fun walk(v: Any?, key: String, depth: Int) {
            if (depth > 12) return
            when (v) {
                is JSONObject -> v.keys().forEach { k -> walk(v.opt(k), k, depth + 1) }
                is JSONArray -> for (i in 0 until v.length()) {
                    val e = v.opt(i)
                    if (e is String && key in setOf("images", "auctionImages", "headImages") ) imgs += e else walk(e, key, depth + 1)
                }
                is String -> when {
                    v.isBlank() -> {}
                    title == null && key in setOf("title", "itemTitle") && v.length >= 6 -> title = v
                    price == null && key in setOf("priceText", "price") && Regex("""^[0-9][0-9.,\- ]*$""").matches(v) -> price = v
                    shop == null && key == "shopName" -> shop = v
                    id == null && key in setOf("itemId", "itemNumId") -> id = v
                    sales == null && key in setOf("sellCount", "vagueSellCount") -> sales = v
                    key == "pic" || key == "picUrl" -> if (imgs.size < 12) imgs += v
                }
                else -> {}
            }
        }
        // apiStack / mockData values are JSON inside strings.
        fun expand(o: Any?): Any? = if (o is String && o.startsWith("{")) json(o) ?: o else o
        walk(data, "", 0)
        data.optJSONArray("apiStack")?.let { a -> for (i in 0 until a.length()) walk(expand(a.optJSONObject(i)?.optString("value")), "", 0) }
        walk(expand(data.optString("mockData")), "", 0)
        val t = title ?: return null
        return TaobaoItem(id, t, price, null, shop, null, sales, images(JSONArray(imgs)), emptyList(), emptyList())
    }

    private fun images(a: JSONArray?): List<String> = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optString(it).ifBlank { null } }
        .map { if (it.startsWith("//")) "https:$it" else it }.distinct()

    /** `_nk_` / `tracknick` cookie → display name (url-encoded, with `\uXXXX` escapes for Chinese). */
    fun decodeNick(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val s = runCatching { java.net.URLDecoder.decode(raw.trim('"'), "UTF-8") }.getOrDefault(raw)
        return Regex("""\\u([0-9a-fA-F]{4})""").replace(s) { it.groupValues[1].toInt(16).toChar().toString() }.ifBlank { null }
    }
}
