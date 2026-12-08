package app.mollyhub.takeover

/** What MollyHub decided to do with one notification. */
sealed class Decision {
    /** Not taken over: the app's own notification stays as it is. */
    data object Native : Decision()
    data class Reposted(val channel: String, val rule: Long) : Decision()
    data class Junk(val rule: Long) : Decision()
    data object Pending : Decision()

    val route: String
        get() = when (this) {
            Native -> TakeoverRules.ROUTE_NATIVE
            is Reposted -> TakeoverRules.ROUTE_REPOSTED
            is Junk -> TakeoverRules.ROUTE_JUNK
            Pending -> TakeoverRules.ROUTE_PENDING
        }
    val channelKey: String? get() = (this as? Reposted)?.channel
    val ruleId: Long? get() = when (this) { is Reposted -> rule; is Junk -> rule; else -> null }
}

/** The text a rule looks at. */
data class RuleInput(
    val packageName: String,
    val channelId: String?,
    val title: String?,
    val text: String?,
    val bigText: String? = null,
    val subText: String? = null,
    val conversationTitle: String? = null,
) {
    val haystack: String by lazy {
        listOfNotNull(conversationTitle, title, text, bigText, subText).joinToString("\n")
    }
}

object TakeoverRules {
    const val JUNK = "junk"
    const val ROUTE_NATIVE = "native"
    const val ROUTE_REPOSTED = "reposted"
    const val ROUTE_JUNK = "junk"
    const val ROUTE_PENDING = "pending"

    val KINDS = listOf("keyword", "regex", "channel", "app")
    val SOURCES = listOf("default", "me", "mcp", "fix")

    /** Returns an error message, or null when the rule is usable. */
    fun validate(kind: String, pattern: String, packageName: String?): String? = when (kind) {
        "keyword" -> if (pattern.split('|').none { it.isNotBlank() }) "關鍵字不能空白" else null
        "regex" -> if (pattern.isBlank()) "正則不能空白" else runCatching { Regex(pattern); null }.getOrElse { "正則寫錯了：${it.message}" }
        "channel" -> if (pattern.isBlank()) "channelId 不能空白" else null
        "app" -> if (packageName.isNullOrBlank()) "整個 app 的規則要指定套件名" else null
        else -> "kind 只可以是 ${KINDS.joinToString("／")}"
    }

    private val regexCache = HashMap<String, Regex?>()

    private fun regex(p: String): Regex? = synchronized(regexCache) {
        regexCache.getOrPut(p) { runCatching { Regex(p, setOf(RegexOption.IGNORE_CASE)) }.getOrNull() }
    }

    fun matches(r: TakeoverRuleEntity, n: RuleInput): Boolean {
        if (!r.enabled) return false
        if (r.packageName != null && r.packageName != n.packageName) return false
        return when (r.kind) {
            "app" -> r.packageName != null
            "channel" -> n.channelId != null && n.channelId == r.pattern.trim()
            "keyword" -> r.pattern.split('|').map { it.trim() }.filter { it.isNotEmpty() }
                .any { n.haystack.contains(it, ignoreCase = true) }
            "regex" -> regex(r.pattern)?.containsMatchIn(n.haystack) == true
            else -> false
        }
    }

    /** Tier ①: rules into a channel, in order. Tier ②: junk rules. Else pending. */
    fun classify(n: RuleInput, rules: List<TakeoverRuleEntity>, channelKeys: Set<String>): Decision {
        val sorted = rules.sortedWith(compareBy({ it.sortOrder }, { it.id }))
        sorted.filter { it.target != JUNK && it.target in channelKeys }.firstOrNull { matches(it, n) }
            ?.let { return Decision.Reposted(it.target, it.id) }
        sorted.filter { it.target == JUNK }.firstOrNull { matches(it, n) }
            ?.let { return Decision.Junk(it.id) }
        return Decision.Pending
    }

    /** Whether this app's notifications are taken over at all. */
    fun isManaged(pkg: String, mode: String, nativeApps: Set<String>, managedApps: Set<String>): Boolean =
        if (mode == MODE_BLACKLIST) pkg in managedApps else pkg !in nativeApps

    const val MODE_WHITELIST = "whitelist"
    const val MODE_BLACKLIST = "blacklist"

    /** Never taken over, whatever the lists say: calls, alarms, the system itself. */
    val EXEMPT_PACKAGES = setOf(
        "android", "com.android.systemui", "com.android.phone", "com.android.server.telecom",
        "com.google.android.dialer", "com.android.dialer", "com.google.android.deskclock", "com.android.deskclock",
        "com.android.shell", "com.android.providers.downloads",
    )

    /** Apps that keep their own notifications by default in whitelist mode. */
    val DEFAULT_NATIVE = setOf(
        "com.whatsapp", "org.telegram.messenger", "com.tencent.mm", "com.tencent.mobileqq", "com.discord",
        "org.thoughtcrime.securesms", "com.google.android.apps.messaging", "com.microsoft.teams", "com.ifast.chat",
    )
}

/** White line icons offered in the picker. Path data on a 24×24 grid, drawn as a stroke. */
object TakeoverIcons {
    val presets: List<Pair<String, String>> = listOf(
        "錢包" to "M19 7V4a1 1 0 0 0-1-1H5a2 2 0 0 0 0 4h15a1 1 0 0 1 1 1v4h-3a2 2 0 0 0 0 4h3a1 1 0 0 0 1-1v-2a1 1 0 0 0-1-1 M3 5v14a2 2 0 0 0 2 2h15a1 1 0 0 0 1-1v-4",
        "信用卡" to "M2 7a2 2 0 0 1 2-2h16a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2z M2 10h20 M6 15h4",
        "飛機" to "M17.8 19.2 16 11l3.5-3.5C21 6 21.5 4 21 3c-1-.5-3 0-4.5 1.5L13 8 4.8 6.2c-.5-.1-.9.1-1.1.5l-.3.3c-.2.5-.1 1 .3 1.3L9 12l-2 3H4l-1 1 3 2 2 3 1-1v-3l3-2 3.5 5.3c.3.4.8.5 1.3.3l.5-.2c.4-.3.6-.7.5-1.2z",
        "包裹" to "M21 16V8a2 2 0 0 0-1-1.73l-7-4a2 2 0 0 0-2 0l-7 4A2 2 0 0 0 3 8v8a2 2 0 0 0 1 1.73l7 4a2 2 0 0 0 2 0l7-4A2 2 0 0 0 21 16z M3.3 7 12 12l8.7-5 M12 22V12",
        // From Lucide (ISC): truck, package, bell-dot.
        "貨車" to "M14 18V6a2 2 0 0 0-2-2H4a2 2 0 0 0-2 2v11a1 1 0 0 0 1 1h2 M15 18H9 M19 18h2a1 1 0 0 0 1-1v-3.65a1 1 0 0 0-.22-.624l-3.48-4.35A1 1 0 0 0 17.52 8H14 M15 18a2 2 0 1 0 4 0a2 2 0 1 0 -4 0z M5 18a2 2 0 1 0 4 0a2 2 0 1 0 -4 0z",
        "紙箱" to "M11 21.73a2 2 0 0 0 2 0l7-4A2 2 0 0 0 21 16V8a2 2 0 0 0-1-1.73l-7-4a2 2 0 0 0-2 0l-7 4A2 2 0 0 0 3 8v8a2 2 0 0 0 1 1.73z M12 22V12 M3.29 7L12 12 20.71 7 M0 0 m7.5 4.27 9 5.15",
        "鈴鐺點" to "M10.268 21a2 2 0 0 0 3.464 0 M11.68 2.009A6 6 0 0 0 6 8c0 4.499-1.411 5.956-2.738 7.326A1 1 0 0 0 4 17h16a1 1 0 0 0 .74-1.673c-.824-.85-1.678-1.731-2.21-3.348 M15 5a3 3 0 1 0 6 0a3 3 0 1 0 -6 0z",
        "鑰匙" to "M12 8a4 4 0 1 1-8 0 4 4 0 0 1 8 0z M11 11l9 9 M16 16l2-2 M18 18l2-2",
        "盾牌" to "M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z M9 12l2 2 4-4",
        "購物袋" to "M6 2 3 6v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2V6l-3-4z M3 6h18 M16 10a4 4 0 0 1-8 0",
        "收據" to "M4 2v20l2-1 2 1 2-1 2 1 2-1 2 1 2-1 2 1V2l-2 1-2-1-2 1-2-1-2 1-2-1-2 1z M8 8h8 M8 12h8 M8 16h5",
        "日曆" to "M8 2v4 M16 2v4 M3 10h18 M5 4h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2z",
        "鈴" to "M6 8a6 6 0 0 1 12 0c0 7 3 9 3 9H3s3-2 3-9 M10.3 21a1.9 1.9 0 0 0 3.4 0",
        "火車" to "M6 3h12a2 2 0 0 1 2 2v9a3 3 0 0 1-3 3H7a3 3 0 0 1-3-3V5a2 2 0 0 1 2-2z M4 11h16 M8 21l2-4 M16 21l-2-4",
        "汽車" to "M5 17h14 M5 17a2 2 0 1 0 4 0 M15 17a2 2 0 1 0 4 0 M3 17v-5l2-5h14l2 5v5 M3 12h18",
        "餐具" to "M3 2v7c0 1.1.9 2 2 2h4a2 2 0 0 0 2-2V2 M7 2v20 M21 15V2a5 5 0 0 0-5 5v6c0 1.1.9 2 2 2h3z M21 15v7",
        "門票" to "M3 9a3 3 0 0 0 0 6v2a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-2a3 3 0 0 0 0-6V7a2 2 0 0 0-2-2H5a2 2 0 0 0-2 2z M13 5v2 M13 17v2 M13 11v2",
        "屋" to "M3 10l9-7 9 7v10a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z M9 22V12h6v10",
        "大廈" to "M4 22V4a2 2 0 0 1 2-2h8a2 2 0 0 1 2 2v18 M16 10h2a2 2 0 0 1 2 2v10 M2 22h20 M8 7h4 M8 11h4 M8 15h4",
        "心" to "M19 14c1.5-1.5 3-3.2 3-5.5A5.5 5.5 0 0 0 16.5 3c-1.8 0-3 .5-4.5 2-1.5-1.5-2.7-2-4.5-2A5.5 5.5 0 0 0 2 8.5c0 2.3 1.5 4 3 5.5l7 7z",
        "藥丸" to "M10.5 20.5 20.5 10.5a5 5 0 0 0-7-7l-10 10a5 5 0 0 0 7 7z M8.5 8.5l7 7",
        "鎖" to "M5 11h14v11H5z M8 11V7a4 4 0 0 1 8 0v4",
        "星" to "M12 2l3.1 6.3 6.9 1-5 4.9 1.2 6.8L12 17.8 5.8 21l1.2-6.8-5-4.9 6.9-1z",
        "禮物" to "M3 8h18v4H3z M5 12v10h14V12 M12 8v14 M12 8S10 3 7.5 3a2.5 2.5 0 0 0 0 5 M12 8s2-5 4.5-5a2.5 2.5 0 0 1 0 5",
        "走勢" to "M3 3v18h18 M7 15l4-4 3 3 6-7",
        "信封" to "M2 6a2 2 0 0 1 2-2h16a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2z M22 7l-10 6L2 7",
        "機械人" to "M12 8V4H8 M4 8h16v12H4z M2 14h2 M20 14h2 M9 13v2 M15 13v2",
    )
    private val byName = presets.toMap()
    fun named(n: String) = byName.getValue(n)

    const val HOURGLASS = "M5 22h14 M5 2h14 M17 22v-4.2a2 2 0 0 0-.6-1.4L12 12l-4.4 4.4a2 2 0 0 0-.6 1.4V22 M7 2v4.2a2 2 0 0 0 .6 1.4L12 12l4.4-4.4a2 2 0 0 0 .6-1.4V2"
    const val ARCHIVE = "M3 4h18v4H3z M5 8v12h14V8 M10 12h4"

    val colors: List<Long> = listOf(0xFF7A2E52, 0xFF6B3A1E, 0xFF7A2626, 0xFF1F4A6B, 0xFF5A4A1A, 0xFF245A3A, 0xFF4A3A6B, 0xFF3A3640)
}

object TakeoverDefaults {
    val channels: List<TakeoverChannelEntity> = listOf(
        TakeoverChannelEntity("pay", "收付款", TakeoverIcons.named("錢包"), 0xFF7A2E52, "pop", 10),
        TakeoverChannelEntity("otp", "驗證碼", TakeoverIcons.named("鑰匙"), 0xFF6B3A1E, "pop", 20),
        TakeoverChannelEntity("security", "帳戶安全", TakeoverIcons.named("盾牌"), 0xFF7A2626, "pop", 30),
        TakeoverChannelEntity("flight", "航班行程", TakeoverIcons.named("飛機"), 0xFF1F4A6B, "pop", 40),
        TakeoverChannelEntity("parcel", "物流", TakeoverIcons.named("包裹"), 0xFF5A4A1A, "ring", 50),
        TakeoverChannelEntity("order", "訂單預約", TakeoverIcons.named("購物袋"), 0xFF245A3A, "ring", 60),
        TakeoverChannelEntity("bill", "帳單到期", TakeoverIcons.named("收據"), 0xFF4A3A6B, "ring", 70),
    )

    private data class R(val kind: String, val pattern: String, val target: String, val pkg: String? = null)

    private val list = listOf(
        R("keyword", "驗證碼|校驗碼|驗證代碼|动态码|動態密碼|一次性密碼|一次性密码|认证码|認證碼|OTP|verification code|security code|one-time password|login code", "otp"),
        R("keyword", "新裝置|新設備|新设备|登入提醒|登錄提醒|登录提醒|異常登入|异常登录|密碼已更改|密碼已重設|密码已修改|new sign-in|new login|password changed|password was changed|security alert", "security"),
        R("keyword", "已收到|你收到|您收到|收款成功|已收款|已付款|付款成功|成功付款|支付成功|已轉賬|轉賬成功|成功轉賬|已转账|转账成功|已扣款|扣款成功|已退款|退款成功|已入賬|入账|交易成功|交易通知|you received|you've received|you paid|payment successful|has been charged", "pay"),
        R("keyword", "航班|登機|登机|閘口|登機閘|延誤|延误|起飛|起飞|網上值機|網上登機|boarding|flight|check-in", "flight"),
        R("keyword", "已發貨|已发货|派送中|派送|派件|待取件|取件碼|取件码|已簽收|已签收|智能櫃|智能柜|快遞|快递|包裹|運單|运单|物流|delivered|out for delivery|shipped|parcel", "parcel"),
        R("keyword", "訂單已確認|订单已确认|預約成功|预约成功|預訂確認|预订确认|已出餐|取餐|待取餐|骑手|騎手|已接單|已接单|booking confirmed|order confirmed|reservation confirmed|your order", "order"),
        R("keyword", "到期|繳費|缴费|月結單|月结单|賬單|账单|帳單|payment due|statement is ready|自動轉賬失敗|餘額不足|余额不足", "bill"),
        // Tier ②
        R("keyword", "優惠|优惠|折扣|優惠券|优惠券|券|限時|限时|快閃|積分|积分|紅包|红包|直播|推薦|推荐|為你精選|为你精选|新品|促銷|促销|特價|特价|大促|會員日|抽獎|抽奖|回贈|返現|賺|天氣|天气|新聞|快訊|% off|sale|promo|deal", TakeoverRules.JUNK),
        R("app", "", TakeoverRules.JUNK, "com.yuurewards.app"),
        R("app", "", TakeoverRules.JUNK, "com.citysuper.crm"),
        R("app", "", TakeoverRules.JUNK, "com.circlek.loyalty"),
        R("app", "", TakeoverRules.JUNK, "com.asw.moneyback"),
        R("app", "", TakeoverRules.JUNK, "com.aeonstores.app"),
    )

    fun rules(now: Long): List<TakeoverRuleEntity> = list.mapIndexed { i, r ->
        TakeoverRuleEntity(kind = r.kind, pattern = r.pattern, packageName = r.pkg, target = r.target, source = "default", sortOrder = (i + 1) * 10, createdAt = now)
    }
}
