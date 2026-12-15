package app.mollyhub.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "settings")

class SettingsStore(private val context: Context) {
    companion object {
        const val ICON_CATEGORY = "category"
        const val ICON_APP = "app"
        const val SIDE_LEFT = "left"
        const val SIDE_RIGHT = "right"
        const val GROUP_ALL = "all"
        const val GROUP_CATEGORY = "category"
        const val GROUP_NONE = "none"
    }

    private val recordUncategorizedKey = booleanPreferencesKey("record_uncategorized")
    private val skipOngoingKey = booleanPreferencesKey("skip_ongoing")

    val recordUncategorized: Flow<Boolean> = context.dataStore.data.map { it[recordUncategorizedKey] ?: true }
    val skipOngoing: Flow<Boolean> = context.dataStore.data.map { it[skipOngoingKey] ?: true }

    suspend fun recordUncategorizedNow() = recordUncategorized.first()
    suspend fun skipOngoingNow() = skipOngoing.first()

    suspend fun setRecordUncategorized(v: Boolean) = context.dataStore.edit { it[recordUncategorizedKey] = v }
    suspend fun setSkipOngoing(v: Boolean) = context.dataStore.edit { it[skipOngoingKey] = v }

    // 通知託管
    private val takeoverEnabledKey = booleanPreferencesKey("takeover_enabled")
    private val takeoverModeKey = androidx.datastore.preferences.core.stringPreferencesKey("takeover_mode")
    private val nativeAppsKey = androidx.datastore.preferences.core.stringSetPreferencesKey("takeover_native_apps")
    private val managedAppsKey = androidx.datastore.preferences.core.stringSetPreferencesKey("takeover_managed_apps")
    private val showPendingKey = booleanPreferencesKey("takeover_show_pending")
    private val takeoverSeededKey = booleanPreferencesKey("takeover_seeded")
    private val iconKindKey = androidx.datastore.preferences.core.stringPreferencesKey("takeover_icon_kind")
    private val iconSideKey = androidx.datastore.preferences.core.stringPreferencesKey("takeover_icon_side")
    private val groupModeKey = androidx.datastore.preferences.core.stringPreferencesKey("takeover_group_mode")

    data class Takeover(
        val enabled: Boolean,
        val mode: String,
        val nativeApps: Set<String>,
        val managedApps: Set<String>,
        val showPending: Boolean,
        /** What the big icon shows: [ICON_CATEGORY] (category icon on its colour) or [ICON_APP] (source app icon). */
        val iconKind: String = ICON_CATEGORY,
        /** Where it sits: [SIDE_LEFT] (conversation layout) or [SIDE_RIGHT] (classic layout). */
        val iconSide: String = SIDE_LEFT,
        /** How re-posts are bundled in the shade: [GROUP_ALL], [GROUP_CATEGORY] or [GROUP_NONE]. */
        val groupMode: String = GROUP_ALL,
    )

    val takeover: Flow<Takeover> = context.dataStore.data.map {
        Takeover(
            enabled = it[takeoverEnabledKey] ?: false,
            mode = it[takeoverModeKey] ?: app.mollyhub.takeover.TakeoverRules.MODE_WHITELIST,
            nativeApps = it[nativeAppsKey] ?: app.mollyhub.takeover.TakeoverRules.DEFAULT_NATIVE,
            managedApps = it[managedAppsKey] ?: emptySet(),
            showPending = it[showPendingKey] ?: true,
            iconKind = it[iconKindKey] ?: ICON_CATEGORY,
            iconSide = it[iconSideKey] ?: SIDE_LEFT,
            groupMode = it[groupModeKey] ?: GROUP_ALL,
        )
    }
    suspend fun takeoverNow() = takeover.first()
    suspend fun setTakeoverEnabled(v: Boolean) = context.dataStore.edit { it[takeoverEnabledKey] = v }
    suspend fun setTakeoverMode(v: String) = context.dataStore.edit { it[takeoverModeKey] = v }
    suspend fun setIconKind(v: String) = context.dataStore.edit { it[iconKindKey] = v }
    suspend fun setIconSide(v: String) = context.dataStore.edit { it[iconSideKey] = v }
    suspend fun setGroupMode(v: String) = context.dataStore.edit { it[groupModeKey] = v }
    suspend fun setShowPending(v: Boolean) = context.dataStore.edit { it[showPendingKey] = v }
    suspend fun setNativeApp(pkg: String, native: Boolean) = context.dataStore.edit {
        val cur = it[nativeAppsKey] ?: app.mollyhub.takeover.TakeoverRules.DEFAULT_NATIVE
        it[nativeAppsKey] = if (native) cur + pkg else cur - pkg
    }
    suspend fun setManagedApp(pkg: String, managed: Boolean) = context.dataStore.edit {
        val cur = it[managedAppsKey] ?: emptySet()
        it[managedAppsKey] = if (managed) cur + pkg else cur - pkg
    }
    suspend fun takeoverSeeded(): Boolean = context.dataStore.data.first()[takeoverSeededKey] ?: false
    suspend fun setTakeoverSeeded() = context.dataStore.edit { it[takeoverSeededKey] = true }

    // 位置與步數
    private val locEnabledKey = booleanPreferencesKey("loc_enabled")
    private val stepsEnabledKey = booleanPreferencesKey("steps_enabled")
    private val showMockKey = booleanPreferencesKey("loc_show_mock")
    private val locIntervalKey = androidx.datastore.preferences.core.intPreferencesKey("loc_interval_min")

    data class Location(val enabled: Boolean, val steps: Boolean, val showMock: Boolean, val intervalMin: Int)

    val location: Flow<Location> = context.dataStore.data.map {
        Location(
            enabled = it[locEnabledKey] ?: false,
            steps = it[stepsEnabledKey] ?: false,
            showMock = it[showMockKey] ?: false,
            intervalMin = it[locIntervalKey] ?: 1,
        )
    }
    suspend fun locationNow() = location.first()

    // 常駐通知：狀態或隨機摘錄
    private val quoteOnKey = booleanPreferencesKey("quote_on")
    private val quoteLinesKey = androidx.datastore.preferences.core.stringPreferencesKey("quote_lines")
    private val quoteMinutesKey = androidx.datastore.preferences.core.intPreferencesKey("quote_minutes")
    private val quoteNotionDbKey = androidx.datastore.preferences.core.stringPreferencesKey("quote_notion_db")
    private val quoteNotionCacheKey = androidx.datastore.preferences.core.stringPreferencesKey("quote_notion_cache")
    private val quoteNotionAtKey = longPreferencesKey("quote_notion_at")
    private val walkStepsKey = booleanPreferencesKey("pinned_walk_steps")
    private val walkMinutesKey = androidx.datastore.preferences.core.intPreferencesKey("pinned_walk_minutes")
    private val walkThresholdKey = androidx.datastore.preferences.core.intPreferencesKey("pinned_walk_threshold")

    data class Quotes(
        val on: Boolean,
        /** The user's own list, one per line. */
        val lines: List<String>,
        val minutes: Int,
        val notionDb: String,
        /** Titles last pulled from the Notion database. */
        val notionLines: List<String>,
        val notionAt: Long,
        /** Rule 1: while walking (≥ [walkThreshold] steps in the last [walkMinutes] min) show today's steps. */
        val walkSteps: Boolean = true,
        val walkMinutes: Int = 2,
        val walkThreshold: Int = 50,
    ) {
        val pool get() = (lines + notionLines).distinct()
    }

    val quotes: Flow<Quotes> = context.dataStore.data.map {
        Quotes(
            on = it[quoteOnKey] ?: false,
            lines = splitLines(it[quoteLinesKey].orEmpty()),
            minutes = it[quoteMinutesKey] ?: 30,
            notionDb = it[quoteNotionDbKey].orEmpty(),
            notionLines = splitLines(it[quoteNotionCacheKey].orEmpty()),
            notionAt = it[quoteNotionAtKey] ?: 0L,
            walkSteps = it[walkStepsKey] ?: true,
            walkMinutes = it[walkMinutesKey] ?: 2,
            walkThreshold = it[walkThresholdKey] ?: 50,
        )
    }
    suspend fun quotesNow() = quotes.first()
    suspend fun setQuotesOn(v: Boolean) = context.dataStore.edit { it[quoteOnKey] = v }
    suspend fun setQuoteLines(text: String) = context.dataStore.edit { it[quoteLinesKey] = splitLines(text).joinToString("\n") }
    suspend fun setWalkSteps(v: Boolean) = context.dataStore.edit { it[walkStepsKey] = v }
    suspend fun setWalkMinutes(v: Int) = context.dataStore.edit { it[walkMinutesKey] = v.coerceIn(1, 10) }
    suspend fun setWalkThreshold(v: Int) = context.dataStore.edit { it[walkThresholdKey] = v.coerceIn(10, 500) }
    suspend fun setQuoteMinutes(v: Int) = context.dataStore.edit { it[quoteMinutesKey] = v.coerceIn(1, 1440) }
    suspend fun setQuoteNotionDb(v: String) = context.dataStore.edit { it[quoteNotionDbKey] = v.trim() }
    suspend fun setQuoteNotionCache(lines: List<String>) = context.dataStore.edit {
        it[quoteNotionCacheKey] = lines.joinToString("\n"); it[quoteNotionAtKey] = System.currentTimeMillis()
    }
    private fun splitLines(t: String) = t.lines().map { it.trim() }.filter { it.isNotEmpty() }
    suspend fun setLocationEnabled(v: Boolean) = context.dataStore.edit { it[locEnabledKey] = v }
    suspend fun setStepsEnabled(v: Boolean) = context.dataStore.edit { it[stepsEnabledKey] = v }
    suspend fun setShowMock(v: Boolean) = context.dataStore.edit { it[showMockKey] = v }
    suspend fun setLocationInterval(min: Int) = context.dataStore.edit { it[locIntervalKey] = min.coerceIn(1, 30) }

    // Internal bookkeeping (not shown in Settings).
    private val timelineCursorKey = longPreferencesKey("timeline_cursor")
    private val lastExitHandledKey = longPreferencesKey("last_exit_handled")
    private val listenerDownAtKey = longPreferencesKey("listener_down_at")
    private val lastTimelineSyncKey = longPreferencesKey("last_timeline_sync")

    private val importOfferedKey = booleanPreferencesKey("import_offered")
    suspend fun importOffered(): Boolean = context.dataStore.data.first()[importOfferedKey] ?: false
    suspend fun setImportOffered() = context.dataStore.edit { it[importOfferedKey] = true }

    private val timelineParserKey = androidx.datastore.preferences.core.intPreferencesKey("timeline_parser_version")
    suspend fun timelineParserVersion(): Int = context.dataStore.data.first()[timelineParserKey] ?: 1
    suspend fun setTimelineParserVersion(v: Int) = context.dataStore.edit { it[timelineParserKey] = v }
    suspend fun clearTimelineCursor() = context.dataStore.edit { it.remove(timelineCursorKey) }

    suspend fun timelineCursor(): Long? = context.dataStore.data.first()[timelineCursorKey]
    suspend fun setTimelineCursor(v: Long) = context.dataStore.edit { it[timelineCursorKey] = v }
    suspend fun lastExitHandled(): Long? = context.dataStore.data.first()[lastExitHandledKey]
    suspend fun setLastExitHandled(v: Long) = context.dataStore.edit { it[lastExitHandledKey] = v }
    suspend fun listenerDownAt(): Long? = context.dataStore.data.first()[listenerDownAtKey]
    suspend fun setListenerDownAt(v: Long?) = context.dataStore.edit { if (v == null) it.remove(listenerDownAtKey) else it[listenerDownAtKey] = v }
    suspend fun lastTimelineSync(): Long = context.dataStore.data.first()[lastTimelineSyncKey] ?: 0L
    suspend fun setLastTimelineSync(v: Long) = context.dataStore.edit { it[lastTimelineSyncKey] = v }
}
