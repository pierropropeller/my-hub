package app.mollyhub.x

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert

/** A reply under a tweet, read through the user's own X login. */
@Entity(tableName = "x_replies", indices = [Index("focalId"), Index("authorHandle")])
data class ReplyEntity(
    @PrimaryKey val replyId: String,
    /** The tweet whose reply section this came from. */
    val focalId: String,
    val inReplyToId: String?,
    val authorHandle: String,
    val authorName: String?,
    val text: String,
    val createdAt: Long?,
    val likes: Long?,
    val replies: Long?,
    val retweets: Long?,
    val quotes: Long?,
    val views: Long?,
    val lang: String?,
    val mediaJson: String,
    /** Order X showed it in (its "relevance" ranking), across the whole fetch. */
    val seq: Int,
    val fetchedAt: Long,
)

/** Progress of fetching one tweet's replies. */
@Entity(tableName = "x_reply_jobs")
data class ReplyJobEntity(
    @PrimaryKey val focalId: String,
    /** running / waiting_tap / done / stopped / error */
    val state: String,
    val replies: Int,
    val pages: Int,
    val startedAt: Long,
    val updatedAt: Long,
    val message: String? = null,
)

@Dao
interface XReplyDao {
    @Upsert suspend fun upsert(r: List<ReplyEntity>)
    @Upsert suspend fun upsertJob(j: ReplyJobEntity)

    @Query("SELECT * FROM x_reply_jobs WHERE focalId = :id") suspend fun job(id: String): ReplyJobEntity?
    @Query("SELECT COUNT(*) FROM x_replies WHERE focalId = :id") suspend fun count(id: String): Int
    @Query("SELECT COALESCE(MAX(seq), 0) FROM x_replies WHERE focalId = :id") suspend fun maxSeq(id: String): Int
    @Query("SELECT replyId FROM x_replies WHERE focalId = :id") suspend fun ids(id: String): List<String>

    @Query(
        "SELECT * FROM x_replies WHERE focalId = :id AND (:text IS NULL OR text LIKE :text OR authorHandle LIKE :text OR authorName LIKE :text) " +
            "ORDER BY CASE WHEN :sort = 'likes' THEN -COALESCE(likes, 0) WHEN :sort = 'time' THEN COALESCE(createdAt, 0) ELSE seq END, seq " +
            "LIMIT :limit OFFSET :offset",
    )
    suspend fun list(id: String, sort: String, text: String?, limit: Int, offset: Int): List<ReplyEntity>

    @Query("SELECT COUNT(*) FROM x_replies") suspend fun total(): Int
}
