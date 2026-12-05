package org.orbitmaps.app.drive

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import org.orbitmaps.app.service.NavigationService

/**
 * Free drive runs in the guidance foreground service ([NavigationService]), which
 * shows the ongoing notification from [DriveNotices] while a free drive is set.
 * Started only after the location permission is granted (a location-type
 * foreground service needs it) and stopped with the drive.
 */
object FreeDriveService {
    fun start(context: Context) {
        runCatching { ContextCompat.startForegroundService(context, Intent(context, NavigationService::class.java)) }
    }

    fun stop(context: Context) {
        context.stopService(Intent(context, NavigationService::class.java))
    }
}
