package app.mollyhub.ui.common

import kotlinx.coroutines.flow.MutableStateFlow
import java.time.LocalDate

/**
 * The one date every section shows (board 51g): pick 12/9 in 通知, switch to 時間線 or Claude and it is still 12/9.
 * Process-wide, so it survives switching tabs; a cold start opens on today.
 * A day you picked is kept until midnight; once the calendar day changes the app jumps to the new today
 * (checked on every resume and at midnight while the app is open).
 */
object GlobalDay {
    val date = MutableStateFlow(LocalDate.now())
    private var today = LocalDate.now()
    fun set(d: LocalDate) { date.value = d }

    /** If the day has turned since we last looked, show the new today. */
    fun rollover(now: LocalDate = LocalDate.now()) {
        if (now != today) { today = now; date.value = now }
    }
}
