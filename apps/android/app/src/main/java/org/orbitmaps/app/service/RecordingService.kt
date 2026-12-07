package org.orbitmaps.app.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import org.orbitmaps.app.MainActivity
import org.orbitmaps.app.R

/**
 * Keeps a track recording going with the screen off or Orbit in the
 * background: a location-type foreground service with one silent ongoing
 * notification, "Recording a track", with Stop. It does no work of its own —
 * no timer, no wake lock, no extra GPS request: while it runs, the app's
 * existing 5–10 s GPS stream (location/GpsLocationProvider.browseWanted) is
 * allowed to go on in the background, and the recorder thins it as before.
 *
 * Started from the screen when a recording starts (Android 14+ only lets a
 * location foreground service start while the app is in use, which is why no
 * background location permission is needed), and stopped when the recording
 * stops or is saved. Not started while guidance or a free drive runs: their
 * own service already keeps the position coming (tracks/RecordingKeepAlive).
 */
class RecordingService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopHandler?.invoke()
            stopSelf()
            return START_NOT_STICKY
        }
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Track recording", NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                    description = "Shown while Orbit records a track"
                },
            )
        }
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        try {
            // Every start: a second startForegroundService (the recording continued) needs it too.
            ServiceCompat.startForeground(this, NOTIFICATION_ID, build(), type)
        } catch (e: RuntimeException) {
            // Not allowed now (location permission revoked, or started from the background):
            // the recording goes on while Orbit is on screen.
            stopSelf()
        }
        // A recreated service would have no recording to keep going.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun build(): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, RecordingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_orbit)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(open)
            .setContentTitle("Recording a track")
            .setContentText("Kept only on this phone. Stop, then save it in Tracks.")
            .addAction(0, "Stop", stop)
            .build()
    }

    companion object {
        const val CHANNEL = "recording"
        const val NOTIFICATION_ID = 45
        const val ACTION_STOP = "org.orbitmaps.app.action.STOP_RECORDING"

        @Volatile
        private var stopHandler: (() -> Unit)? = null

        /** What the notification's Stop does (stops the recording; the points stay to save). */
        fun onStop(handler: (() -> Unit)?) {
            stopHandler = handler
        }

        fun hasPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

        /** Start (or keep) the service; refused quietly when Android does not allow it now. */
        fun start(context: Context) {
            if (!hasPermission(context)) return
            runCatching { ContextCompat.startForegroundService(context, Intent(context, RecordingService::class.java)) }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, RecordingService::class.java))
        }
    }
}
