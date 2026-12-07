package org.orbitmaps.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.orbitmaps.app.MainActivity
import org.orbitmaps.app.OrbitApp
import org.orbitmaps.app.packs.DownloadEvent
import org.orbitmaps.app.packs.DownloadJob
import org.orbitmaps.app.packs.DownloadStatus
import org.orbitmaps.app.packs.PackDownloads
import org.orbitmaps.app.packs.RegionDownloads

/**
 * Keeps region downloads going when the user leaves the app: a dataSync
 * foreground service with one silent progress notification (region, bytes,
 * queue, Cancel). It holds no wake lock and does no work of its own; it only
 * keeps the process alive while the queue in packs/PackDownloads runs and
 * stops itself as soon as the queue is empty. When a download finishes or
 * fails while the app is in the background, one notification per region says
 * so; when Android ends the service's background time, one says the download
 * is paused until Orbit is opened.
 */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var lastPostAt = 0L
    private var lastKey: String? = null
    private var started = false
    private var scheduled: Job? = null
    private var lastStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        createChannel(nm)
        val downloads = RegionDownloads.get(application as OrbitApp)
        val first = build(PackDownloads.headline(downloads.engine.jobs.value.values), queued = 0)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, first, type)
            started = true
            // Going again: an earlier "Download paused" no longer applies.
            nm.cancel(DownloadNotices.PAUSED_ID)
        } catch (e: RuntimeException) {
            // Not allowed right now (started from the background, or the dataSync time budget is used up):
            // the downloads still run while the app is open.
            stopSelf()
            return
        }
        scope.launch {
            downloads.engine.jobs.collect { jobs ->
                val pending = jobs.values.filter { it.pending }
                if (pending.isEmpty()) {
                    // Not if a newer start arrived meanwhile (a download queued right now).
                    stopSelfResult(lastStartId)
                    return@collect
                }
                post(nm, PackDownloads.headline(pending)!!, pending.size - 1)
            }
        }
        scope.launch {
            downloads.engine.events.collect { e -> if (!appVisible()) notifyOutcome(nm, e) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        val downloads = RegionDownloads.get(application as OrbitApp)
        if (intent?.action == ACTION_CANCEL) {
            downloads.cancelAll()
        } else if (!downloads.engine.busy) {
            // The queue emptied before this start arrived.
            stopSelfResult(startId)
        }
        // A restarted service would have no queue (it lives in the process): do not recreate it.
        return START_NOT_STICKY
    }

    /**
     * Android 15+: the dataSync time budget ran out. Stop the service; the queue goes on while the app is open.
     * Without the service the process is soon stopped in the background, so the user is told the download is
     * paused rather than seeing its notification just vanish.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        // Only the service stops: the queue keeps every download as it is (waiting ones too), so it goes on
        // when the app is opened again, and partial files resume where they stopped.
        if (!appVisible()) notifyPaused(getSystemService(NotificationManager::class.java))
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        if (started) ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun post(nm: NotificationManager, job: DownloadJob, queued: Int) {
        val now = SystemClock.elapsedRealtime()
        // A change of region or state at once; progress at most once a second (the latest value).
        if (key(job, queued) != lastKey || now - lastPostAt >= MIN_UPDATE_MS) {
            scheduled?.cancel()
            scheduled = null
            postNow(nm, job, queued)
            return
        }
        if (scheduled?.isActive == true) return
        scheduled = scope.launch {
            delay(MIN_UPDATE_MS - (now - lastPostAt))
            val latest = RegionDownloads.get(application as OrbitApp).engine.jobs.value.values.filter { it.pending }
            PackDownloads.headline(latest)?.let { postNow(nm, it, latest.size - 1) }
        }
    }

    private fun key(job: DownloadJob, queued: Int) = "${job.id}|${job.status}|$queued|${job.message}"

    private fun postNow(nm: NotificationManager, job: DownloadJob, queued: Int) {
        lastKey = key(job, queued)
        lastPostAt = SystemClock.elapsedRealtime()
        nm.notify(NOTIFICATION_ID, build(job, queued))
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        this, 0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Straight to Offline regions, where the paused downloads show and go on. */
    private fun offlineRegions(): PendingIntent = PendingIntent.getActivity(
        this, 2,
        Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_OFFLINE_REGIONS).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun build(job: DownloadJob?, queued: Int): Notification {
        val cancel = PendingIntent.getService(
            this, 1,
            Intent(this, DownloadService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openApp())
            .addAction(0, "Cancel", cancel)
        if (job == null) return b.setContentTitle("Preparing download").setProgress(0, 0, true).build()
        val more = if (queued > 0) " · $queued more queued" else ""
        val name = job.region.name
        when (job.status) {
            DownloadStatus.RUNNING, DownloadStatus.QUEUED -> {
                val size = PackDownloads::formatSize
                b.setContentTitle(if (job.update) "Updating $name" else "Downloading $name")
                b.setContentText("${size(job.doneBytes)} of ${size(job.downloadBytes)}$more")
                if (job.status == DownloadStatus.RUNNING && job.downloadBytes > 0) {
                    b.setProgress(1000, (job.fraction * 1000).toInt(), false)
                } else {
                    b.setProgress(0, 0, true)
                }
            }
            DownloadStatus.WAITING_FOR_WIFI -> b.setContentTitle("$name: waiting for Wi-Fi").setContentText("Large downloads use Wi-Fi only$more")
            DownloadStatus.WAITING_FOR_NETWORK -> b.setContentTitle("$name: waiting for a connection").setContentText("Continues when the phone is online$more")
            DownloadStatus.RETRYING -> b.setContentTitle("$name: retrying").setContentText("${job.message ?: "Connection problem"} · trying again shortly$more")
            DownloadStatus.FAILED -> b.setContentTitle("$name: download failed").setContentText(job.message ?: "")
        }
        return b.build()
    }

    private fun notifyPaused(nm: NotificationManager) {
        val pending = RegionDownloads.get(application as OrbitApp).engine.jobs.value.values.filter { it.pending }
        val (title, text) = DownloadNotices.paused(pending) ?: return
        if (!canNotify()) return
        val n = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setSilent(true)
            .setContentIntent(offlineRegions())
            .build()
        runCatching { nm.notify(DownloadNotices.PAUSED_ID, n) }
    }

    private fun notifyOutcome(nm: NotificationManager, e: DownloadEvent) {
        val (id, title, text) = when (e) {
            is DownloadEvent.Installed -> Triple(e.region.pack.id, "${e.region.pack.name} is ready offline", "Map, search and directions work without a connection.")
            is DownloadEvent.Failed -> Triple(e.region.id, "${e.region.name} could not be downloaded", e.message)
            is DownloadEvent.Cancelled -> return
        }
        if (!canNotify()) return
        val n = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setSilent(true)
            .setContentIntent(openApp())
            .build()
        // One per region: a later region's outcome does not replace this one's.
        runCatching { nm.notify(DownloadNotices.outcomeId(id), n) }
    }

    /** Notifications are allowed (POST_NOTIFICATIONS granted, not turned off); never asked for from the background. */
    private fun canNotify(): Boolean = NotificationManagerCompat.from(this).areNotificationsEnabled()

    private fun appVisible(): Boolean = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    private fun createChannel(nm: NotificationManager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Region downloads", NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                    description = "Progress of offline region downloads"
                },
            )
        }
    }

    companion object {
        const val CHANNEL = "downloads"
        const val NOTIFICATION_ID = 43
        const val ACTION_CANCEL = "org.orbitmaps.app.action.CANCEL_DOWNLOADS"
        private const val MIN_UPDATE_MS = 1_000L

        /** Takes away "Download paused" (the Offline regions screen is open: the downloads show there). */
        fun clearPaused(context: Context) {
            runCatching { NotificationManagerCompat.from(context).cancel(DownloadNotices.PAUSED_ID) }
        }

        /** Start (or keep) the service for the download queue. Call from the app while it is open. */
        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
            } catch (e: RuntimeException) {
                // Not allowed from the background (Android 12+): the queue runs while the app is open.
            }
        }
    }
}
