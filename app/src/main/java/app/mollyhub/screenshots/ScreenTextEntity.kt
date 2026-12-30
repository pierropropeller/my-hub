package app.mollyhub.screenshots

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "screen_texts", indices = [Index("takenAt"), Index("packageName")])
data class ScreenTextEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val takenAt: Long,
    val packageName: String?,
    val appLabel: String?,
    val trigger: String,
    val text: String,
    val lineCount: Int,
    val screens: Int,
    val openedAt: Long?,
    /** How many ledger entries the phone booked from this capture. */
    val booked: Int,
    val inboxId: Long?,
)
