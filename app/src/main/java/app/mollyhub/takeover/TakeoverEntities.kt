package app.mollyhub.takeover

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * A category MollyHub re-posts taken-over notifications into. Each one is its own Android
 * notification channel with its own white small icon.
 */
@Entity(tableName = "takeover_channels")
data class TakeoverChannelEntity(
    @PrimaryKey val key: String,
    val name: String,
    /** SVG path data (24×24 viewBox), drawn as a white stroke. */
    val iconPath: String,
    /** ARGB accent colour. */
    val color: Long,
    /** pop = sound + heads-up, ring = sound only, quiet = silent. */
    val level: String,
    val sortOrder: Int,
    /** Bumped when the level changes: Android only lets the user change a channel's importance, so we recreate it under a new id. */
    val version: Int = 1,
)

/**
 * One rule. Rules whose target is a channel are tried first (tier ①, by sortOrder), then rules
 * whose target is [TakeoverRules.JUNK] (tier ②). Nothing matched → pending.
 */
@Entity(tableName = "takeover_rules")
data class TakeoverRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** keyword (several separated by |), regex, channel (Android channelId equals), app (every notification of the app). */
    val kind: String,
    val pattern: String,
    /** Only notifications of this package; null = every app. Required for kind = app. */
    val packageName: String? = null,
    /** A channel key, or "junk". */
    val target: String,
    /** default, me, mcp, fix */
    val source: String,
    val sortOrder: Int,
    val enabled: Boolean = true,
    val createdAt: Long,
    val note: String? = null,
)

data class RouteCount(val route: String?, val count: Int)
data class KeyCount(val key: String?, val count: Int)
data class RuleHit(val ruleId: Long, val count: Int)

@Dao
interface TakeoverDao {
    @Query("SELECT * FROM takeover_channels ORDER BY sortOrder, name")
    fun observeChannels(): Flow<List<TakeoverChannelEntity>>

    @Query("SELECT * FROM takeover_channels ORDER BY sortOrder, name")
    suspend fun channels(): List<TakeoverChannelEntity>

    @Query("SELECT * FROM takeover_channels WHERE `key` = :key")
    suspend fun channel(key: String): TakeoverChannelEntity?

    @Upsert
    suspend fun upsertChannel(c: TakeoverChannelEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertChannels(list: List<TakeoverChannelEntity>)

    @Query("DELETE FROM takeover_channels WHERE `key` = :key")
    suspend fun deleteChannel(key: String)

    @Query("SELECT * FROM takeover_rules ORDER BY sortOrder, id")
    fun observeRules(): Flow<List<TakeoverRuleEntity>>

    @Query("SELECT * FROM takeover_rules ORDER BY sortOrder, id")
    suspend fun rules(): List<TakeoverRuleEntity>

    @Query("SELECT * FROM takeover_rules WHERE id = :id")
    suspend fun rule(id: Long): TakeoverRuleEntity?

    @Upsert
    suspend fun upsertRule(r: TakeoverRuleEntity): Long

    @Insert
    suspend fun insertRules(list: List<TakeoverRuleEntity>)

    @Query("DELETE FROM takeover_rules WHERE id = :id")
    suspend fun deleteRule(id: Long)

    @Query("DELETE FROM takeover_rules WHERE target = :key")
    suspend fun deleteRulesFor(key: String)

    @Query("SELECT COALESCE(MAX(sortOrder), 0) FROM takeover_rules")
    suspend fun maxRuleOrder(): Int

    @Query("SELECT route, COUNT(*) AS count FROM notifications WHERE postedAt >= :from GROUP BY route")
    fun observeRouteCounts(from: Long): Flow<List<RouteCount>>

    @Query("SELECT takeoverChannel AS `key`, COUNT(*) AS count FROM notifications WHERE postedAt >= :from AND route = 'reposted' GROUP BY takeoverChannel")
    fun observeChannelCounts(from: Long): Flow<List<KeyCount>>

    @Query("SELECT ruleId, COUNT(*) AS count FROM notifications WHERE postedAt >= :from AND ruleId IS NOT NULL GROUP BY ruleId")
    fun observeRuleHits(from: Long): Flow<List<RuleHit>>

    /** Moves an app's pending notifications to another route (e.g. native). Returns rows changed. */
    @Query("UPDATE notifications SET route = :to, takeoverChannel = NULL WHERE packageName = :pkg AND route = 'pending'")
    suspend fun movePendingOf(pkg: String, to: String): Int

    /** Where an app's notifications usually went: channel keys, or 'junk'. Most used first. */
    @Query("SELECT CASE WHEN route = 'junk' THEN 'junk' ELSE takeoverChannel END AS `key`, COUNT(*) AS count FROM notifications " +
        "WHERE packageName = :pkg AND route IN ('reposted', 'junk') GROUP BY `key` ORDER BY count DESC")
    suspend fun routesFor(pkg: String): List<KeyCount>

    @Query("SELECT * FROM notifications WHERE route = 'pending' AND postedAt >= :from ORDER BY postedAt DESC LIMIT :limit")
    fun observePending(from: Long, limit: Int): Flow<List<app.mollyhub.data.NotificationEntity>>

    @Query("UPDATE notifications SET route = :route, takeoverChannel = :channel, ruleId = :ruleId WHERE id = :id")
    suspend fun setRoute(id: Long, route: String, channel: String?, ruleId: Long?)

    @Query("UPDATE notifications SET route = 'pending', takeoverChannel = NULL WHERE takeoverChannel = :key")
    suspend fun channelDeleted(key: String)

    @Query("SELECT * FROM notifications WHERE postedAt >= :from AND route IS NOT NULL AND route != 'native' ORDER BY postedAt DESC LIMIT :limit")
    suspend fun takenOverSince(from: Long, limit: Int): List<app.mollyhub.data.NotificationEntity>
}
