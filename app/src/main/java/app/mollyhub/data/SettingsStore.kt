package app.mollyhub.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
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
}
