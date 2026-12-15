package app.mollyhub.ui.nav

import kotlinx.coroutines.flow.MutableStateFlow

/** A page something outside the UI (the accessibility service) wants opened next time the app shows. */
object PendingRoute {
    val route = MutableStateFlow<String?>(null)
    fun go(r: String) { route.value = r }
}
