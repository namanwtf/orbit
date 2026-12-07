package org.orbitmaps.app.packs

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.orbitmaps.app.MainActivity
import org.orbitmaps.app.OrbitApp

/**
 * The "Check for map updates" setting and what the last check found, in preferences of their own (on the
 * phone only). Off until the user turns it on (Orbit makes no network request the user did not ask for);
 * the check itself ([MapUpdateService]) runs at most weekly, on an unmetered network with the battery not
 * low, and never in Private mode.
 */
class MapUpdatePrefs(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.applicationContext.getSharedPreferences("orbit_map_updates", Context.MODE_PRIVATE))

    private val _enabled = MutableStateFlow(prefs.getBoolean(KEY_ENABLED, DEFAULT_ENABLED))
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    // Another instance changed the switch (Reset to defaults): this one follows. Held here, as the
    // preferences keep their listeners weakly.
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { p, key ->
        if (key == null || key == KEY_ENABLED) _enabled.value = p.getBoolean(KEY_ENABLED, DEFAULT_ENABLED)
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun setEnabled(on: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, on).apply()
        _enabled.value = on
    }

    var lastCheckMs: Long
        get() = prefs.getLong(KEY_LAST, 0)
        set(v) = prefs.edit().putLong(KEY_LAST, v).apply()

    /** [MapUpdateCheck.fingerprint] of the updates last announced. */
    var lastAnnounced: String?
        get() = prefs.getString(KEY_ANNOUNCED, null)
        set(v) = prefs.edit().putString(KEY_ANNOUNCED, v).apply()

    companion object {
        /** The weekly check is opt-in. Only a choice the user made is stored, so this applies to everyone else. */
        const val DEFAULT_ENABLED = false

        private const val KEY_ENABLED = "enabled"
        private const val KEY_LAST = "last_check_ms"
        private const val KEY_ANNOUNCED = "last_announced"
    }
}

/**
 * Schedules the weekly check with JobScheduler (no new permission, no WorkManager dependency): one
 * periodic job that needs an unmetered network and a battery that is not low. The system decides the
 * moment inside the window; nothing runs in between, nothing polls. A job is not kept across a reboot
 * (that needs a boot permission Orbit does not have): it is set again each time the app starts.
 */
object MapUpdateScheduler {
    private const val JOB_ID = 4271
    private const val WINDOW_MS = 24L * 60 * 60 * 1000

    fun sync(context: Context, enabled: Boolean) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        if (!enabled) {
            scheduler.cancel(JOB_ID)
            return
        }
        if (scheduler.getPendingJob(JOB_ID) != null) return
        val job = JobInfo.Builder(JOB_ID, ComponentName(context, MapUpdateService::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
            .setRequiresBatteryNotLow(true)
            .setPeriodic(MapUpdateCheck.INTERVAL_MS, WINDOW_MS)
            .setPersisted(false)
            .build()
        runCatching { scheduler.schedule(job) }
    }
}

/**
 * The weekly check. Fetches the regions list (packs.json from the pack server in Settings: the same file
 * the Offline regions screen loads, nothing else, nothing about the phone) and compares the files it lists with the
 * installed packs ([MapUpdateCheck]). Updates are announced with one quiet notification; nothing is
 * downloaded. Does nothing in Private mode or with the setting off.
 */
class MapUpdateService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as OrbitApp
        val prefs = MapUpdatePrefs(app)
        if (!MapUpdateCheck.mayCheck(prefs.enabled.value, app.settings.value.privateMode) ||
            !MapUpdateCheck.due(System.currentTimeMillis(), prefs.lastCheckMs)
        ) {
            return false
        }
        running = scope.launch {
            try {
                val manifest = app.packs.fetchManifest(app.settings.value.packsBaseUrl)
                prefs.lastCheckMs = System.currentTimeMillis()
                val updates = MapUpdateCheck.updates(app.packs.installed(), manifest)
                if (MapUpdateCheck.shouldNotify(updates, prefs.lastAnnounced)) {
                    if (announce(this@MapUpdateService, updates)) prefs.lastAnnounced = MapUpdateCheck.fingerprint(updates)
                } else if (updates.isEmpty()) {
                    prefs.lastAnnounced = null
                    // Installed meanwhile (or the region was removed): "Map updates available" no longer applies.
                    MapUpdateNotice.cancel(this@MapUpdateService)
                } else {
                    // Announced by an older version (stored as "id:version"): keep it, in today's form.
                    val kept = MapUpdateCheck.migrated(updates, prefs.lastAnnounced)
                    if (kept != prefs.lastAnnounced) prefs.lastAnnounced = kept
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // Offline, a server error: next week's window tries again; a failed check is not retried in between.
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        return false
    }

    override fun onDestroy() {
        scope.coroutineContext[Job]?.cancel()
        super.onDestroy()
    }

    private companion object {
        const val CHANNEL = "map_updates"

        /** Posts the notification unless notifications are off (never asks for the permission from the background). Returns whether it was posted. */
        fun announce(context: Context, updates: List<MapUpdate>): Boolean {
            val manager = NotificationManagerCompat.from(context)
            if (!manager.areNotificationsEnabled()) return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                    NotificationChannel(CHANNEL, "Map updates", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
                )
            }
            val open = PendingIntent.getActivity(
                // Straight to Offline regions, where the text says the update is: not the map.
                context, 0, Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_OFFLINE_REGIONS).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val n: Notification = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(MapUpdateCheck.notificationText(updates))
                .setContentText("Open Offline regions to update. Nothing is downloaded until you do.")
                .setAutoCancel(true)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(open)
                .build()
            return runCatching {
                @Suppress("MissingPermission") // areNotificationsEnabled() above covers POST_NOTIFICATIONS
                manager.notify(MapUpdateNotice.NOTIFICATION_ID, n)
            }.isSuccess
        }
    }
}

/**
 * The "Map updates available" notification is taken away once it has done its job: when the Offline
 * regions screen (where the updates are listed and started) is opened, and when a check finds no update.
 */
object MapUpdateNotice {
    const val NOTIFICATION_ID = 4272

    fun cancel(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID) }
    }
}
