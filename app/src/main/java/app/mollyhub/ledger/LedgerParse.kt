package app.mollyhub.ledger

import org.json.JSONArray
import org.json.JSONObject

/**
 * One 例外 of a rule. Every condition that is set must hold; the first exception that holds wins.
 * [myAccount]: 對手 is one of 我的帳戶. [foreign]: 幣種 is not HKD (or RMB).
 */
data class LedgerException(
    val myAccount: Boolean = false,
    val foreign: Boolean = false,
    val amountEq: Double? = null,
    val partyContains: String? = null,
    val internal: Boolean = false,
    val pending: Boolean = false,
    val name: String? = null,
    val category: String? = null,
) {
    fun describeWhen(): String = buildList {
        if (myAccount) add("對手是「我的帳戶」")
        if (foreign) add("幣種不是 HKD／RMB")
        amountEq?.let { add("金額 = " + LedgerParse.fmtAmount(it)) }
        partyContains?.let { add("對手含 $it") }
    }.joinToString(" 且 ").ifEmpty { "任何時候" }

    fun describeThen(): String = buildList {
        if (internal) add("內部轉帳，不計入收支")
        if (pending) add("待結算，等銀行出港幣金額")
        name?.let { add("名稱「$it」") }
        category?.let { add("分類 $it") }
    }.joinToString(" · ").ifEmpty { "不變" }

    fun toJson() = JSONObject().put("my_account", myAccount).put("foreign", foreign)
        .put("amount_eq", amountEq ?: JSONObject.NULL).put("party_contains", partyContains ?: JSONObject.NULL)
        .put("internal", internal).put("pending", pending).put("name", name ?: JSONObject.NULL).put("category", category ?: JSONObject.NULL)

    companion object {
        fun fromJson(o: JSONObject) = LedgerException(
            myAccount = o.optBoolean("my_account"), foreign = o.optBoolean("foreign"),
            amountEq = if (o.isNull("amount_eq") || !o.has("amount_eq")) null else o.getDouble("amount_eq"),
            partyContains = o.optString("party_contains").takeIf { it.isNotBlank() && it != "null" },
            internal = o.optBoolean("internal"), pending = o.optBoolean("pending"),
            name = o.optString("name").takeIf { it.isNotBlank() && it != "null" },
            category = o.optString("category").takeIf { it.isNotBlank() && it != "null" },
        )

        fun listFromJson(s: String?): List<LedgerException> = runCatching {
            val a = JSONArray(s ?: "[]"); List(a.length()) { fromJson(a.getJSONObject(it)) }
        }.getOrDefault(emptyList())

        fun listToJson(l: List<LedgerException>) = JSONArray().apply { l.forEach { put(it.toJson()) } }.toString()

        /** What new rules start with: own accounts → internal; foreign currency → 待結算. */
        val DEFAULTS = listOf(LedgerException(myAccount = true, internal = true), LedgerException(foreign = true, pending = true))
    }
}

/** What a rule read out of a notification, after its exceptions. */
data class LedgerExtract(
    val party: String?,
    val currency: String,
    val amount: Double,
    val direction: String,
    val name: String,
    val category: String?,
    val account: String?,
    val internal: Boolean,
    val pending: Boolean,
    /** Character ranges of the captured groups, for highlighting in 測試通知. */
    val ranges: List<IntRange>,
)

object LedgerParse {
    private val GROUP_NAMES = mapOf("對手" to "party", "幣種" to "currency", "金額" to "amount", "方向" to "dir")

    /** Java regex group names must be ASCII, so the Chinese ones are swapped for English before compiling. */
    fun compile(pattern: String): Regex {
        var p = pattern
        GROUP_NAMES.forEach { (zh, en) -> p = p.replace("(?<$zh>", "(?<$en>") }
        return Regex(p, setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    }

    fun compileError(pattern: String): String? = runCatching { compile(pattern); null }.getOrElse { it.message?.lineSequence()?.firstOrNull() ?: "看不懂" }

    /** "HK$", "港幣", "¥", "人民幣"… → ISO code. Unknown three-letter codes pass through. */
    fun currency(raw: String?, default: String = "HKD"): String {
        val s = raw?.trim()?.uppercase() ?: return default
        return when {
            s.isEmpty() -> default
            s in setOf("HK$", "HKD", "$", "港幣", "港元", "港币", "HK") -> "HKD"
            s in setOf("¥", "￥", "RMB", "CNY", "人民幣", "人民币", "元", "CN¥") -> "CNY"
            s in setOf("JPY", "円", "日元", "日圓", "JP¥") -> "JPY"
            s in setOf("US$", "USD") -> "USD"
            Regex("[A-Z]{3}").matches(s) -> s
            else -> default
        }
    }

    fun amount(raw: String?): Double? = raw?.replace(Regex("[,\\s，$¥￥]"), "")?.toDoubleOrNull()

    fun fmtAmount(v: Double): String = if (v % 1.0 == 0.0) "%,.0f".format(v) else "%,.2f".format(v)

    private val inWords = Regex("收|入|退|received|refund|credited|deposit", RegexOption.IGNORE_CASE)

    fun apply(rule: LedgerRuleEntity, text: String, isMyAccount: (String) -> Boolean): LedgerExtract? {
        val m = runCatching { compile(rule.pattern).find(text) }.getOrNull() ?: return null
        fun g(name: String) = runCatching { m.groups[name] }.getOrNull()
        val party = g("party")?.value?.trim()?.ifBlank { null }
        val amount = amount(g("amount")?.value) ?: return null
        val currency = currency(g("currency")?.value, rule.currency)
        val direction = when (rule.direction) {
            "in" -> LedgerEntryEntity.IN
            "auto" -> if (g("dir")?.value?.let { inWords.containsMatchIn(it) } == true) LedgerEntryEntity.IN else LedgerEntryEntity.OUT
            else -> LedgerEntryEntity.OUT
        }
        var name = rule.nameTemplate?.takeIf { it.isNotBlank() }?.replace("{對手}", party ?: "")?.trim()?.ifBlank { null } ?: party ?: rule.name
        var category = rule.category
        var internal = false
        var pending = false
        val foreign = currency != "HKD" && currency != "CNY"
        LedgerException.listFromJson(rule.exceptionsJson).firstOrNull { e ->
            (!e.myAccount || (party != null && isMyAccount(party))) &&
                (!e.foreign || foreign) &&
                (e.amountEq == null || kotlin.math.abs(e.amountEq - amount) < 0.005) &&
                (e.partyContains == null || party?.contains(e.partyContains, true) == true)
        }?.let { e ->
            internal = e.internal; pending = e.pending
            e.name?.let { name = it }
            e.category?.let { category = it }
        }
        val ranges = listOf("party", "currency", "amount", "dir").mapNotNull { g(it)?.range }
        return LedgerExtract(party, currency, amount, direction, name, category, rule.account, internal, pending, ranges)
    }

    private val payWords = Regex(
        "已收到|你收到|您收到|收款|已付款|付款成功|成功付款|支付成功|轉賬|转账|轉帳|已扣款|扣款|退款|入賬|入账|交易|簽賬|签账|消費|消费|增值|充值|" +
            "received|paid|payment|charged|purchase|transaction|refund|spent|top.?up",
        RegexOption.IGNORE_CASE,
    )
    private val moneyRe = Regex("(?:HK\\$|HKD|US\\$|USD|RMB|CNY|JPY|[A-Z]{3}|\\$|¥|￥)\\s?[\\d,]+(?:\\.\\d{1,2})?|[\\d,]+(?:\\.\\d{1,2})?\\s?(?:元|港幣|HKD|RMB|CNY)")

    /** A notification from a source app that no rule read: worth 管家's attention only if it talks about money. */
    fun looksLikePayment(text: String): Boolean = moneyRe.containsMatchIn(text) && payWords.containsMatchIn(text)

    /** First money amount in the text, for prefilling 「只記這一筆」. */
    fun guess(text: String): Pair<String, Double>? {
        val m = moneyRe.find(text) ?: return null
        val raw = m.value
        val cur = Regex("HK\\$|HKD|US\\$|USD|RMB|CNY|JPY|[A-Z]{3}|\\$|¥|￥|元|港幣").find(raw)?.value
        val num = Regex("[\\d,]+(?:\\.\\d{1,2})?").find(raw)?.value
        return amount(num)?.let { currency(cur) to it }
    }

    fun symbol(currency: String) = when (currency) { "HKD" -> "HK$"; "CNY" -> "¥"; else -> "$currency " }
}
