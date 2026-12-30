package app.mollyhub.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.featureStore by preferencesDataStore(name = "features")

/** A payment account. [mine] = money moving between two of these is an internal transfer, not spending. */
data class LedgerAccount(val name: String, val mine: Boolean, val aliases: List<String> = emptyList()) {
    fun matches(text: String): Boolean = (listOf(name) + aliases).any { it.isNotBlank() && text.contains(it, ignoreCase = true) }
}

data class LedgerConfig(
    /** Apps added by hand on top of the 帳單與金融 category (e.g. 微信). */
    val extraApps: Set<String> = emptySet(),
    /** Apps switched off in 記賬來源 (from either list). */
    val offApps: Set<String> = emptySet(),
    /** Notifications the takeover put in 收付款 also count, whatever app they're from. */
    val takeoverPay: Boolean = true,
    val categories: List<String> = DEFAULT_CATEGORIES,
    val accounts: List<LedgerAccount> = DEFAULT_ACCOUNTS,
    /** App → default account for its rules. */
    val appAccounts: Map<String, String> = DEFAULT_APP_ACCOUNTS,
    val tickers: List<String> = listOf("ANT"),
    /** 記錄詳情「以後 X 都分到 Y」: entry name → category for new uncategorised entries. */
    val nameCategories: Map<String, String> = emptyMap(),
) {
    fun accountFor(pkg: String?): String? = pkg?.let { appAccounts[it] }

    companion object {
        /** Same as the Kind options of 老大's Notion Expense/Log database. */
        val DEFAULT_CATEGORIES = listOf("Breakfast", "Lunch", "Tea", "Dinner", "Snacks", "課金", "生存成本", "裝修", "淘寶", "Topup", "Income") + EXTRA_CATEGORIES
        /** Everyday kinds the first list had no place for (外賣平台, 交通, 轉數快…); added once to existing lists too. */
        val EXTRA_CATEGORIES get() = listOf("外賣", "交通", "購物", "飾物", "日用", "轉賬", "雜項")
        const val CATEGORIES_VERSION = 2
        /** Same as its Payment Method options. */
        val DEFAULT_ACCOUNTS = listOf(
            LedgerAccount("Mox", true), LedgerAccount("citic debit", true, listOf("中信", "CNCBI")), LedgerAccount("Ant Bank", true, listOf("螞蟻銀行")),
            LedgerAccount("Payme", false, listOf("PayMe")), LedgerAccount("Octopus", false, listOf("八達通")), LedgerAccount("WeChat", false, listOf("微信")),
            LedgerAccount("Zhifubao", false, listOf("支付寶", "支付宝")), LedgerAccount("Credit", false), LedgerAccount("Paylater", false),
            LedgerAccount("Cash", false), LedgerAccount("inmotion", false),
        )
        val DEFAULT_APP_ACCOUNTS = mapOf(
            "com.mox.app" to "Mox", "hk.com.hsbc.paymefromhsbc" to "Payme", "com.octopuscards.nfc_reader" to "Octopus",
            "com.tencent.mm" to "WeChat", "com.eg.android.AlipayGphone" to "Zhifubao",
        )
    }
}

/** One 定時清除 time. [days] are 1 (Mon) … 7 (Sun). */
data class AutoClearRule(
    val id: String,
    val time: String,
    val days: Set<Int>,
    /** [SCOPE_ALL] or [SCOPE_APPS] (this time's own [apps]). [SCOPE_CHAT] is the old 聊天類 scope, turned into apps on first use. */
    val scope: String,
    val enabled: Boolean = true,
    val apps: Set<String> = emptySet(),
    /** [KIND_TIME] fires at [time]; [KIND_WIFI] fires once the phone hasn't seen [ssid] nearby for [awayMin] minutes. */
    val kind: String = KIND_TIME,
    val ssid: String = "",
    val awayMin: Int = 10,
) {
    val isWifi get() = kind == KIND_WIFI
    companion object {
        const val KIND_TIME = "time"
        const val KIND_WIFI = "wifi"
        const val SCOPE_ALL = "all"
        const val SCOPE_APPS = "apps"
        const val SCOPE_CHAT = "chat"
        /** Old shared 「標了定時清除」 list; read as [SCOPE_APPS] with the old list. */
        const val SCOPE_TAGGED = "tagged"
    }
}

data class AutoClearConfig(
    val rules: List<AutoClearRule> = DEFAULT_RULES,
    /** Old shared list, only read to fill rules saved before each time had its own apps. */
    val tagged: Set<String> = emptySet(),
    /** Leave anything that arrived in the last 10 minutes. */
    val keepRecent: Boolean = true,
) {
    companion object {
        val DEFAULT_RULES = listOf(
            AutoClearRule("a", "06:00", (1..7).toSet(), AutoClearRule.SCOPE_CHAT),
            AutoClearRule("b", "12:30", (1..5).toSet(), AutoClearRule.SCOPE_APPS),
            AutoClearRule("c", "18:00", (1..5).toSet(), AutoClearRule.SCOPE_APPS),
        )
        const val KEEP_RECENT_MS = 10 * 60_000L
    }
}

/** 未回覆訊息: which chats count, and when to pass them to a bot (傳話對象, by recipient id). */
data class UnrepliedConfig(
    val idleOn: Boolean = false,
    val idleHours: Int = 3,
    val idleTo: String? = null,
    val dailyOn: Boolean = false,
    val dailyTime: String = "21:00",
    val dailyTo: String? = null,
    /** Daily digest leaves out chats already dealt with. */
    val dailyWaitingOnly: Boolean = false,
    /** Apps added on top of the 聊天 category. */
    val extraApps: Set<String> = emptySet(),
    /** Chat-category apps switched off. */
    val offApps: Set<String> = emptySet(),
    /** "package|chat" pairs never counted. */
    val muted: Set<String> = DEFAULT_MUTED,
) {
    fun isMuted(pkg: String, chat: String) = "$pkg|$chat" in muted

    companion object {
        val DEFAULT_MUTED = setOf("com.tencent.mm|服务号", "com.tencent.mm|服務號", "com.tencent.mm|订阅号消息", "com.tencent.mm|訂閱號消息",
            "com.tencent.mm|微信支付", "com.tencent.mm|微信团队", "com.tencent.mm|微信團隊", "com.tencent.mm|WeChat Pay")
    }
}

/** How the day's track is drawn on the map. */
data class TrackStyle(
    /** line, feet, dot, heart, img */
    val kind: String = "line",
    /** 0 疏, 1 中, 2 密 */
    val density: Int = 1,
    /** 0 折線, 1 少少圓, 2 很順 */
    val smooth: Int = 1,
    val color: Long = 0xFFF27BB0,
    val fade: Boolean = false,
    /** The uploaded stamp, already cut to a 48 px circle. */
    val imagePath: String? = null,
)

/** Settings of the newer features (流水賬, 定時清除, 軌跡樣式), kept as JSON in their own store. */
class FeatureStore(private val context: Context) {
    private object K {
        val ledger = stringPreferencesKey("ledger")
        val autoClear = stringPreferencesKey("auto_clear")
        val track = stringPreferencesKey("track_style")
        val tickerCache = stringPreferencesKey("ticker_cache")
        val unreplied = stringPreferencesKey("unreplied")
    }

    private fun strings(a: JSONArray?): List<String> = a?.let { List(it.length()) { i -> it.getString(i) } } ?: emptyList()

    private fun ledgerFrom(p: Preferences): LedgerConfig {
        val raw = p[K.ledger] ?: return LedgerConfig()
        return runCatching {
            val o = JSONObject(raw)
            LedgerConfig(
                extraApps = strings(o.optJSONArray("extraApps")).toSet(),
                offApps = strings(o.optJSONArray("offApps")).toSet(),
                takeoverPay = o.optBoolean("takeoverPay", true),
                categories = o.optJSONArray("categories")?.let(::strings)?.let { saved ->
                    if (o.optInt("catsV", 1) < LedgerConfig.CATEGORIES_VERSION) (saved + LedgerConfig.EXTRA_CATEGORIES).distinct() else saved
                } ?: LedgerConfig.DEFAULT_CATEGORIES,
                accounts = o.optJSONArray("accounts")?.let { a ->
                    List(a.length()) { i -> a.getJSONObject(i).let { x -> LedgerAccount(x.getString("name"), x.optBoolean("mine"), strings(x.optJSONArray("aliases"))) } }
                } ?: LedgerConfig.DEFAULT_ACCOUNTS,
                appAccounts = o.optJSONObject("appAccounts")?.let { m -> m.keys().asSequence().associateWith { m.getString(it) } } ?: LedgerConfig.DEFAULT_APP_ACCOUNTS,
                tickers = o.optJSONArray("tickers")?.let(::strings) ?: listOf("ANT"),
                nameCategories = o.optJSONObject("nameCats")?.let { m -> m.keys().asSequence().associateWith { m.getString(it) } } ?: emptyMap(),
            )
        }.getOrDefault(LedgerConfig())
    }

    private fun ledgerJson(c: LedgerConfig) = JSONObject()
        .put("extraApps", JSONArray(c.extraApps.toList())).put("offApps", JSONArray(c.offApps.toList()))
        .put("takeoverPay", c.takeoverPay).put("categories", JSONArray(c.categories)).put("catsV", LedgerConfig.CATEGORIES_VERSION)
        .put("accounts", JSONArray().apply { c.accounts.forEach { put(JSONObject().put("name", it.name).put("mine", it.mine).put("aliases", JSONArray(it.aliases))) } })
        .put("appAccounts", JSONObject().apply { c.appAccounts.forEach { (k, v) -> put(k, v) } })
        .put("tickers", JSONArray(c.tickers))
        .put("nameCats", JSONObject().apply { c.nameCategories.forEach { (k, v) -> put(k, v) } }).toString()

    /** 流水賬 / 定時清除 / 軌跡樣式 settings as stored, for the .mhub backup. */
    suspend fun exportRaw(): JSONObject {
        val p = context.featureStore.data.first()
        return JSONObject().apply { listOf(K.ledger, K.autoClear, K.track, K.unreplied).forEach { k -> p[k]?.let { put(k.name, it) } } }
    }

    suspend fun importRaw(o: JSONObject) = context.featureStore.edit { p ->
        listOf(K.ledger, K.autoClear, K.track, K.unreplied).forEach { k -> o.optString(k.name).takeIf { it.isNotBlank() }?.let { p[k] = it } }
    }

    val ledger: Flow<LedgerConfig> = context.featureStore.data.map(::ledgerFrom)
    suspend fun ledgerNow() = ledger.first()
    suspend fun updateLedger(f: (LedgerConfig) -> LedgerConfig) = context.featureStore.edit { it[K.ledger] = ledgerJson(f(ledgerFrom(it))) }

    private fun clearFrom(p: Preferences): AutoClearConfig {
        val raw = p[K.autoClear] ?: return AutoClearConfig()
        return runCatching {
            val o = JSONObject(raw)
            val a = o.getJSONArray("rules")
            val tagged = strings(o.optJSONArray("tagged")).toSet()
            AutoClearConfig(
                rules = List(a.length()) { i ->
                    val r = a.getJSONObject(i)
                    val sc = r.getString("scope")
                    AutoClearRule(r.getString("id"), r.getString("time"),
                        r.getJSONArray("days").let { d -> List(d.length()) { j -> d.getInt(j) }.toSet() },
                        if (sc == AutoClearRule.SCOPE_TAGGED) AutoClearRule.SCOPE_APPS else sc, r.optBoolean("enabled", true),
                        if (sc == AutoClearRule.SCOPE_TAGGED) tagged else strings(r.optJSONArray("apps")).toSet(),
                        r.optString("kind", AutoClearRule.KIND_TIME), r.optString("ssid"), r.optInt("awayMin", 10))
                },
                tagged = tagged,
                keepRecent = o.optBoolean("keepRecent", true),
            )
        }.getOrDefault(AutoClearConfig())
    }

    val autoClear: Flow<AutoClearConfig> = context.featureStore.data.map(::clearFrom)
    suspend fun autoClearNow() = autoClear.first()
    suspend fun updateAutoClear(f: (AutoClearConfig) -> AutoClearConfig) = context.featureStore.edit {
        val c = f(clearFrom(it))
        it[K.autoClear] = JSONObject()
            .put("rules", JSONArray().apply {
                c.rules.forEach { r -> put(JSONObject().put("id", r.id).put("time", r.time).put("days", JSONArray(r.days.sorted())).put("scope", r.scope).put("enabled", r.enabled).put("apps", JSONArray(r.apps.sorted()))
                    .put("kind", r.kind).put("ssid", r.ssid).put("awayMin", r.awayMin)) }
            })
            .put("keepRecent", c.keepRecent).toString()
    }

    private fun trackFrom(p: Preferences): TrackStyle {
        val raw = p[K.track] ?: return TrackStyle()
        return runCatching {
            val o = JSONObject(raw)
            TrackStyle(o.optString("kind", "line"), o.optInt("density", 1), o.optInt("smooth", 1), o.optLong("color", 0xFFF27BB0),
                o.optBoolean("fade"), o.optString("imagePath").ifBlank { null })
        }.getOrDefault(TrackStyle())
    }

    val trackStyle: Flow<TrackStyle> = context.featureStore.data.map(::trackFrom)
    suspend fun updateTrackStyle(f: (TrackStyle) -> TrackStyle) = context.featureStore.edit {
        val s = f(trackFrom(it))
        it[K.track] = JSONObject().put("kind", s.kind).put("density", s.density).put("smooth", s.smooth).put("color", s.color)
            .put("fade", s.fade).put("imagePath", s.imagePath ?: "").toString()
    }

    private fun unrepliedFrom(p: Preferences): UnrepliedConfig {
        val raw = p[K.unreplied] ?: return UnrepliedConfig()
        return runCatching {
            val o = JSONObject(raw)
            UnrepliedConfig(
                idleOn = o.optBoolean("idleOn"), idleHours = o.optInt("idleHours", 3).coerceIn(1, 72),
                idleTo = o.optString("idleTo").ifBlank { null },
                dailyOn = o.optBoolean("dailyOn"), dailyTime = o.optString("dailyTime", "21:00").ifBlank { "21:00" },
                dailyTo = o.optString("dailyTo").ifBlank { null }, dailyWaitingOnly = o.optBoolean("dailyWaitingOnly"),
                extraApps = strings(o.optJSONArray("extraApps")).toSet(), offApps = strings(o.optJSONArray("offApps")).toSet(),
                muted = o.optJSONArray("muted")?.let(::strings)?.toSet() ?: UnrepliedConfig.DEFAULT_MUTED,
            )
        }.getOrDefault(UnrepliedConfig())
    }

    val unreplied: Flow<UnrepliedConfig> = context.featureStore.data.map(::unrepliedFrom)
    suspend fun unrepliedNow() = unreplied.first()
    suspend fun updateUnreplied(f: (UnrepliedConfig) -> UnrepliedConfig) = context.featureStore.edit {
        val c = f(unrepliedFrom(it))
        it[K.unreplied] = JSONObject().put("idleOn", c.idleOn).put("idleHours", c.idleHours).put("idleTo", c.idleTo ?: "")
            .put("dailyOn", c.dailyOn).put("dailyTime", c.dailyTime).put("dailyTo", c.dailyTo ?: "").put("dailyWaitingOnly", c.dailyWaitingOnly)
            .put("extraApps", JSONArray(c.extraApps.sorted())).put("offApps", JSONArray(c.offApps.sorted()))
            .put("muted", JSONArray(c.muted.sorted())).toString()
    }

    val tickerCache: Flow<String?> = context.featureStore.data.map { it[K.tickerCache] }
    suspend fun tickerCacheNow() = tickerCache.first()
    suspend fun setTickerCache(json: String) = context.featureStore.edit { it[K.tickerCache] = json }
}
