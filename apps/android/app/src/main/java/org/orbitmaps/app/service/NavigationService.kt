package org.orbitmaps.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.orbitmaps.app.MainActivity
import org.orbitmaps.app.OrbitApp
import org.orbitmaps.app.R
import org.orbitmaps.app.nav.GuidanceNotice
import org.orbitmaps.app.nav.NavigationServiceManager
import org.orbitmaps.app.ui.ManeuverPainter

/**
 * Keeps guidance alive with the screen off: a location-type foreground
 * service with one ongoing, silent notification (next maneuver, distance,
 * ETA). Voice keeps speaking through TextToSpeech. The notification is only
 * re-posted when what it says changes, and at most every few seconds for the
 * distance countdown.
 */
class NavigationService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var lastText: String? = null
    private var lastManeuver: String? = null
    private var lastPostAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.channel_guidance), NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                    description = getString(R.string.channel_guidance_description)
                },
            )
        }
        val first = build(null)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, first, type)
        } catch (e: RuntimeException) {
            // Not allowed to start a location service right now (e.g. permission revoked).
            stopSelf()
            return
        }
        scope.launch {
            NavigationServiceManager.guidance.collect { notice ->
                if (notice != null) maybePost(nm, notice)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            NavigationServiceManager.requestStop()
            stopSelf()
        }
        // A recreated service would have no session to show.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun maybePost(nm: NotificationManager, n: GuidanceNotice) {
        val units = OrbitApp.instance.units()
        val text = title(n, units)
        val maneuverKey = "${n.maneuver}|${n.road}"
        val now = SystemClock.elapsedRealtime()
        val changedManeuver = maneuverKey != lastManeuver
        if (!changedManeuver && (text == lastText || now - lastPostAt < MIN_UPDATE_MS)) return
        lastText = text
        lastManeuver = maneuverKey
        lastPostAt = now
        nm.notify(NOTIFICATION_ID, build(n))
    }

    private fun title(n: GuidanceNotice, units: org.orbitmaps.app.format.Units): String =
        if (n.maneuver.type == "arrive" && n.distanceToNext < 30) "Arriving" else "${units.distance(n.distanceToNext)} · ${n.maneuver.verb()}"

    private fun build(n: GuidanceNotice?): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, NavigationService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_orbit)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(open)
            .addAction(0, getString(R.string.end_navigation), stop)
        if (n == null) {
            b.setContentTitle(getString(R.string.navigating))
            NavigationServiceManager.destinationName?.let { b.setContentText(it) }
        } else {
            val units = OrbitApp.instance.units()
            val eta = units.clock(System.currentTimeMillis() + (n.remainingS * 1000).toLong())
            b.setContentTitle(title(n, units))
            val road = n.maneuver.target(n.road, NavigationServiceManager.destinationName)
            b.setContentText(listOf(road, "${units.distance(n.remainingM)} · Arrive $eta").filter { it.isNotBlank() }.joinToString(" · "))
            val px = (48 * resources.displayMetrics.density).toInt()
            b.setLargeIcon(ManeuverPainter.bitmap(n.maneuver, px, 0xFF15803D.toInt()))
        }
        return b.build()
    }

    companion object {
        const val CHANNEL = "guidance"
        const val NOTIFICATION_ID = 42
        const val ACTION_STOP = "org.orbitmaps.app.action.STOP_NAVIGATION"
        private const val MIN_UPDATE_MS = 4_000L
    }
}
