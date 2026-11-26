package app.mollyhub.x

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert

/** A tweet MollyHub fetched (asked for over MCP, or shared into the app). */
@Entity(tableName = "x_tweets", indices = [Index("savedAt"), Index("authorHandle")])
data class TweetEntity(
    @PrimaryKey val tweetId: String,
    val authorHandle: String,
    val authorName: String?,
    val text: String,
    /** When the tweet was posted (epoch ms), if known. */
    val createdAt: Long?,
    /** Full compact tweet as [XParse.tweetJson] (author, stats, quote, poll…), from the last fetch. */
    val json: String,
    /** [XMedia] list; entries carry `local` once the file was saved on the phone. */
    val mediaJson: String,
    /** First time it was stored. */
    val savedAt: Long,
    /** Last successful fetch. */
    val fetchedAt: Long,
    /** mcp / share */
    val source: String,
)

/** Something shared into MollyHub from another app: text/links and/or images. */
@Entity(tableName = "x_shares", indices = [Index("sharedAt")])
data class ShareEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sharedAt: Long,
    val text: String?,
    /** The tweet this share pointed at, when it held a tweet link that could be fetched. */
    val tweetId: String?,
    /** JSON array of absolute paths of images copied into the app. */
    val imagesJson: String,
    /** Package of the app it came from, when Android tells us. */
    val fromPackage: String?,
    /** Why the tweet couldn't be fetched, if it couldn't. */
    val error: String? = null,
)

@Dao
interface XDao {
    @Upsert suspend fun upsertTweet(t: TweetEntity)

    @Query("SELECT * FROM x_tweets WHERE tweetId = :id")
    suspend fun tweet(id: String): TweetEntity?

    @Query(
        "SELECT * FROM x_tweets WHERE savedAt >= :from AND savedAt < :to " +
            "AND (:author IS NULL OR authorHandle = :author COLLATE NOCASE OR authorName LIKE '%' || :author || '%') " +
            "AND (:text IS NULL OR text LIKE :text OR json LIKE :text) ORDER BY savedAt DESC LIMIT :limit",
    )
    suspend fun searchTweets(from: Long, to: Long, author: String?, text: String?, limit: Int): List<TweetEntity>

    @Query("SELECT COUNT(*) FROM x_tweets") suspend fun tweetCount(): Int

    @Insert suspend fun insertShare(s: ShareEntity): Long

    @Query("UPDATE x_shares SET tweetId = :tweetId, error = :error WHERE id = :id")
    suspend fun setShareTweet(id: Long, tweetId: String?, error: String?)

    @Query("SELECT * FROM x_shares WHERE id = :id") suspend fun share(id: Long): ShareEntity?

    @Query("SELECT * FROM x_shares WHERE sharedAt >= :from AND sharedAt < :to ORDER BY sharedAt DESC LIMIT :limit")
    suspend fun shares(from: Long, to: Long, limit: Int): List<ShareEntity>

    @Query("SELECT COUNT(*) FROM x_shares") suspend fun shareCount(): Int
}
