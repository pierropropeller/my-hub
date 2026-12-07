package app.mollyhub.unreplied

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * One chat conversation (an app + a chat name) and whether it is waiting on the user.
 * A conversation starts waiting when a message comes in, and stops when the user taps or swipes its
 * notification, the app takes the notification back (read or answered in the app, or on another device),
 * or a reply of the user's own shows up in the notification.
 */
@Entity(tableName = "chat_threads", indices = [Index(value = ["packageName", "chat"], unique = true), Index("waiting")])
data class ChatThreadEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val packageName: String,
    val appLabel: String,
    val chat: String,
    val isGroup: Boolean,
    val lastAt: Long,
    val lastSender: String?,
    val lastText: String?,
    /** Key of the notification that showed the latest message. */
    val sbnKey: String?,
    val waiting: Boolean,
    /** First message the user hasn't dealt with. */
    val waitingSince: Long?,
    /** First message not yet passed to a bot (null = all sent). */
    val pendingSince: Long?,
    val sentAt: Long?,
    val handledAt: Long?,
    /** click, app, swipe, reply, gone, manual */
    val handledHow: String?,
    /** False once the notification left the shade without the user (定時清除, 全部清除), so a later check doesn't count it as read. */
    val inShade: Boolean,
)

@Dao
interface ChatThreadDao {
    @Query("SELECT * FROM chat_threads WHERE packageName = :pkg AND chat = :chat")
    suspend fun get(pkg: String, chat: String): ChatThreadEntity?

    @Query("SELECT * FROM chat_threads WHERE sbnKey = :key")
    suspend fun byKey(key: String): List<ChatThreadEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(t: ChatThreadEntity): Long

    @Query("SELECT * FROM chat_threads WHERE waiting = 1 ORDER BY waitingSince")
    suspend fun waiting(): List<ChatThreadEntity>

    @Query("SELECT * FROM chat_threads WHERE waiting = 1 ORDER BY waitingSince")
    fun observeWaiting(): Flow<List<ChatThreadEntity>>

    @Query("SELECT * FROM chat_threads WHERE lastAt >= :since ORDER BY lastAt DESC")
    suspend fun since(since: Long): List<ChatThreadEntity>
}
