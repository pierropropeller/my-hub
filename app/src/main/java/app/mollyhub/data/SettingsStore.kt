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
    private val recordUncategorizedKey = booleanPreferencesKey("record_uncategorized")
    private val skipOngoingKey = booleanPreferencesKey("skip_ongoing")

    val recordUncategorized: Flow<Boolean> = context.dataStore.data.map { it[recordUncategorizedKey] ?: true }
    val skipOngoing: Flow<Boolean> = context.dataStore.data.map { it[skipOngoingKey] ?: true }

    suspend fun recordUncategorizedNow() = recordUncategorized.first()
    suspend fun skipOngoingNow() = skipOngoing.first()

    suspend fun setRecordUncategorized(v: Boolean) = context.dataStore.edit { it[recordUncategorizedKey] = v }
    suspend fun setSkipOngoing(v: Boolean) = context.dataStore.edit { it[skipOngoingKey] = v }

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
