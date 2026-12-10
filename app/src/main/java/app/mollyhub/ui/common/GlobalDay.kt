package app.mollyhub.ui.common

import kotlinx.coroutines.flow.MutableStateFlow
import java.time.LocalDate

/**
 * The one date every section shows (board 51g): pick 12/9 in 通知, switch to 時間線 or Claude and it is still 12/9.
 * Process-wide, so it survives switching tabs; a cold start opens on today.
 */
object GlobalDay {
    val date = MutableStateFlow(LocalDate.now())
    fun set(d: LocalDate) { date.value = d }
}
