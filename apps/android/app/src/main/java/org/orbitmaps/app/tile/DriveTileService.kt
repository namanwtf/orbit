package org.orbitmaps.app.tile

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import org.orbitmaps.app.drive.DriveNotices
import org.orbitmaps.app.drive.LaunchAction
import org.orbitmaps.app.drive.LaunchRouting

/**
 * The "Orbit Drive" quick-settings tile: a tap opens the app straight into free
 * drive ([LaunchAction.DRIVE]). The tile only starts the app; nothing runs in
 * the tile itself, and it holds no location or other state.
 */
class DriveTileService : TileService() {
    override fun onStartListening() {
        val tile = qsTile ?: return
        tile.state = if (DriveNotices.free.value != null) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    override fun onClick() {
        if (isLocked) unlockAndRun { open() } else open()
    }

    private fun open() {
        val intent = Intent().setClassName(this, LaunchRouting.ENTRY_CLASS)
            .setAction(LaunchAction.DRIVE.intentAction)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            val pending = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            startActivityAndCollapse(pending)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
