package app.mollyhub.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

private val Context.configStore by preferencesDataStore(name = "config")

data class HubConfig(
    val serverEnabled: Boolean = false,
    val port: Int = 8787,
    /** Public HTTPS base URL through the tunnel, no trailing slash. */
    val publicBaseUrl: String = "",
    /** Password typed once on the consent page; also accepted directly as a Bearer token. */
    val hubToken: String = "",
    val clientId: String = "",
    val clientSecret: String = "",
    /** Cloudflare Tunnel token; when set, the app runs cloudflared itself. */
    val tunnelToken: String = "",
)

data class OtherMcp(val name: String, val url: String, val token: String)

data class NotionConfig(
    val enabled: Boolean = false,
    val token: String = "",
    val notificationsDb: String = "",
    val screenshotsDb: String = "",
    /** 流水賬: one row per entry, phone → Notion only. */
    val ledgerDb: String = "",
    /** 飲食: the Notion Food Log (pulled; relations to Food List / Food Contact). */
    val foodDb: String = "",
    /** 物慾清單: one row per wish, phone → Notion only. */
    val wishDb: String = "",
)

data class ScreenshotConfig(
    val enabled: Boolean = false,
    /** Apps that get a screenshot when they come to the foreground. */
    val onOpenApps: Set<String> = emptySet(),
    /** 0 = off. While one of [intervalApps] is in front, one screenshot every N minutes. */
    val intervalMinutes: Int = 0,
    val intervalApps: Set<String> = emptySet(),
    /** "HH:mm" times for a daily screenshot of whatever is on screen. */
    val dailyTimes: Set<String> = emptySet(),
    val ocrEnabled: Boolean = false,
    /** Flash a small marker on screen when an on-open shot is taken. */
    val flashOnOpen: Boolean = true,
    /** Button labels that mean a launch ad is showing (e.g. 跳過). On-open shots wait until they're gone. */
    val splashWords: List<String> = DEFAULT_SPLASH_WORDS,
    /** Extra labels for particular apps, on top of [splashWords]. */
    val splashWordsByApp: Map<String, List<String>> = emptyMap(),
) {
    fun splashWordsFor(pkg: String): List<String> = splashWords + splashWordsByApp[pkg].orEmpty()

    companion object {
        val DEFAULT_SPLASH_WORDS = listOf("跳過", "跳过", "跳過廣告", "跳过广告", "略過", "略过", "關閉廣告", "关闭广告", "Skip", "Skip ad")
    }
}

class ConfigStore(private val context: Context) {
    private object K {
        val serverEnabled = booleanPreferencesKey("server_enabled")
        val port = intPreferencesKey("port")
        val publicBaseUrl = stringPreferencesKey("public_base_url")
        val hubToken = stringPreferencesKey("hub_token")
        val clientId = stringPreferencesKey("oauth_client_id")
        val clientSecret = stringPreferencesKey("oauth_client_secret")
        val tunnelToken = stringPreferencesKey("tunnel_token")
        val otherMcps = stringPreferencesKey("other_mcps")
        val notionEnabled = booleanPreferencesKey("notion_enabled")
        val notionToken = stringPreferencesKey("notion_token")
        val notionNotifDb = stringPreferencesKey("notion_notif_db")
        val notionShotDb = stringPreferencesKey("notion_shot_db")
        val notionLedgerDb = stringPreferencesKey("notion_ledger_db")
        val notionFoodDb = stringPreferencesKey("notion_food_db")
        val notionWishDb = stringPreferencesKey("notion_wish_db")
        val shotEnabled = booleanPreferencesKey("shot_enabled")
        val shotOnOpen = stringSetPreferencesKey("shot_on_open")
        val shotInterval = intPreferencesKey("shot_interval")
        val shotIntervalApps = stringSetPreferencesKey("shot_interval_apps")
        val shotDaily = stringSetPreferencesKey("shot_daily")
        val ocr = booleanPreferencesKey("ocr")
        val flashOnOpen = booleanPreferencesKey("shot_flash_on_open")
        val splashWords = stringPreferencesKey("shot_splash_words")
        val splashWordsByApp = stringPreferencesKey("shot_splash_words_app")
    }

    private fun Preferences.hub() = HubConfig(
        serverEnabled = this[K.serverEnabled] ?: false,
        port = this[K.port] ?: 8787,
        publicBaseUrl = this[K.publicBaseUrl] ?: "",
        hubToken = this[K.hubToken] ?: "",
        clientId = this[K.clientId] ?: "",
        clientSecret = this[K.clientSecret] ?: "",
        tunnelToken = this[K.tunnelToken] ?: "",
    )

    val hub: Flow<HubConfig> = context.configStore.data.map { it.hub() }
    suspend fun hubNow() = hub.first()

    /** First run: generate credentials so the server is usable without typing anything. */
    suspend fun ensureHubSecrets() = context.configStore.edit {
        if (it[K.hubToken].isNullOrEmpty()) it[K.hubToken] = randomSecret(24)
        if (it[K.clientId].isNullOrEmpty()) it[K.clientId] = "mollyhub-" + randomSecret(6)
        if (it[K.clientSecret].isNullOrEmpty()) it[K.clientSecret] = randomSecret(32)
    }

    suspend fun updateHub(f: (HubConfig) -> HubConfig) = context.configStore.edit {
        val n = f(it.hub())
        it[K.serverEnabled] = n.serverEnabled
        it[K.port] = n.port
        it[K.publicBaseUrl] = n.publicBaseUrl.trim().trimEnd('/')
        it[K.hubToken] = n.hubToken.trim()
        it[K.clientId] = n.clientId.trim()
        it[K.clientSecret] = n.clientSecret.trim()
        it[K.tunnelToken] = extractTunnelToken(n.tunnelToken)
    }

    val otherMcps: Flow<List<OtherMcp>> = context.configStore.data.map { p ->
        val raw = p[K.otherMcps] ?: return@map emptyList()
        val arr = JSONArray(raw)
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            OtherMcp(o.optString("name"), o.optString("url"), o.optString("token"))
        }
    }

    suspend fun setOtherMcps(list: List<OtherMcp>) = context.configStore.edit { p ->
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("name", it.name).put("url", it.url).put("token", it.token)) }
        p[K.otherMcps] = arr.toString()
    }

    val notion: Flow<NotionConfig> = context.configStore.data.map {
        NotionConfig(it[K.notionEnabled] ?: false, it[K.notionToken] ?: "", it[K.notionNotifDb] ?: "", it[K.notionShotDb] ?: "", it[K.notionLedgerDb] ?: "", it[K.notionFoodDb] ?: "", it[K.notionWishDb] ?: "")
    }
    suspend fun notionNow() = notion.first()
    suspend fun setNotion(c: NotionConfig) = context.configStore.edit {
        it[K.notionEnabled] = c.enabled
        it[K.notionToken] = c.token.trim()
        it[K.notionNotifDb] = c.notificationsDb.trim()
        it[K.notionShotDb] = c.screenshotsDb.trim()
        it[K.notionLedgerDb] = c.ledgerDb.trim()
        it[K.notionFoodDb] = c.foodDb.trim()
        it[K.notionWishDb] = c.wishDb.trim()
    }

    val screenshots: Flow<ScreenshotConfig> = context.configStore.data.map {
        ScreenshotConfig(
            enabled = it[K.shotEnabled] ?: false,
            onOpenApps = it[K.shotOnOpen] ?: emptySet(),
            intervalMinutes = it[K.shotInterval] ?: 0,
            intervalApps = it[K.shotIntervalApps] ?: emptySet(),
            dailyTimes = it[K.shotDaily] ?: emptySet(),
            ocrEnabled = it[K.ocr] ?: false,
            flashOnOpen = it[K.flashOnOpen] ?: true,
            splashWords = it[K.splashWords]?.let(::wordsFromJson) ?: ScreenshotConfig.DEFAULT_SPLASH_WORDS,
            splashWordsByApp = it[K.splashWordsByApp]?.let { s ->
                runCatching { val o = org.json.JSONObject(s); o.keys().asSequence().associateWith { k -> wordsFromJson(o.getJSONArray(k).toString()) } }.getOrNull()
            } ?: emptyMap(),
        )
    }
    suspend fun screenshotsNow() = screenshots.first()
    suspend fun setScreenshots(c: ScreenshotConfig) = context.configStore.edit {
        it[K.shotEnabled] = c.enabled
        it[K.shotOnOpen] = c.onOpenApps
        it[K.shotInterval] = c.intervalMinutes
        it[K.shotIntervalApps] = c.intervalApps
        it[K.shotDaily] = c.dailyTimes
        it[K.ocr] = c.ocrEnabled
        it[K.flashOnOpen] = c.flashOnOpen
        it[K.splashWords] = org.json.JSONArray(c.splashWords).toString()
        it[K.splashWordsByApp] = org.json.JSONObject().apply {
            c.splashWordsByApp.filterValues { v -> v.isNotEmpty() }.forEach { (k, v) -> put(k, org.json.JSONArray(v)) }
        }.toString()
    }

    private fun wordsFromJson(s: String): List<String> =
        runCatching { val a = org.json.JSONArray(s); List(a.length()) { a.getString(it) } }.getOrDefault(emptyList())

    companion object {
        /** Accepts the bare token or the whole install command Cloudflare shows (…service install eyJ… / --token eyJ…). */
        fun extractTunnelToken(input: String): String =
            Regex("eyJ[A-Za-z0-9_\\-+/=]{20,}").findAll(input).lastOrNull()?.value ?: input.trim()

        private val rng = SecureRandom()
        fun randomSecret(bytes: Int): String {
            val b = ByteArray(bytes).also { rng.nextBytes(it) }
            return android.util.Base64.encodeToString(b, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
        }
    }
}
