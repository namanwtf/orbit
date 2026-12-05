package org.orbitmaps.app.drive

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * What the navigation service's notification shows while free-driving: set by
 * the view model, read by the service (service/NavigationService). While it is
 * not null the service is in free-drive mode; the guided-navigation notice
 * (nav/NavigationServiceManager.guidance) is used otherwise.
 */
object DriveNotices {
    private val card = MutableStateFlow<NotificationCard?>(null)
    val free: StateFlow<NotificationCard?> = card.asStateFlow()

    @Volatile
    private var stop: (() -> Unit)? = null

    fun set(value: NotificationCard?) {
        card.value = value
    }

    /** The "Stop" action of the notification ends the free drive. */
    fun onStop(handler: (() -> Unit)?) {
        stop = handler
    }

    fun requestStop() {
        stop?.invoke()
    }
}
