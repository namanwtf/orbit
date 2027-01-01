package org.orbitmaps.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.drawable.Icon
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
import org.orbitmaps.app.drive.DriveNotices
import org.orbitmaps.app.drive.NotificationCard
import org.orbitmaps.app.drive.NotificationCards
import org.orbitmaps.app.drive.NotificationThrottle
import org.orbitmaps.app.nav.GuidanceNotice
import org.orbitmaps.app.nav.Maneuver
import org.orbitmaps.app.nav.NavigationServiceManager
import org.orbitmaps.app.nav.SoundMode
import org.orbitmaps.app.ui.LruMemo
import org.orbitmaps.app.ui.ManeuverPainter
import org.orbitmaps.app.ui.NotificationTile

/**
 * Keeps guidance (and free drive) alive with the screen off: a location-type
 * foreground service with one ongoing, silent notification. While navigating
 * it is a turn card (the next maneuver's arrow, the distance, the road, the
 * distance left and the arrival time); in free drive it shows the road and the
 * speed limit. Voice keeps speaking through TextToSpeech.
 *
 * The notification is posted again only when what it shows changes, and then no
 * sooner than a gap that follows how near the next turn is ([NotificationThrottle]):
 * quick on the final approach to a turn, lazy on a long straight far from one.
 * On Android 16 and later it asks to be a promoted ongoing notification (a
 * live update: progress along the route, the distance in the status-bar chip);
 * older versions get the same card as a normal ongoing notification.
 */
class NavigationService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val throttle = NotificationThrottle()
    /** The large icon per maneuver: drawn once, not on every fix (the card is rebuilt each update). */
    private val turnTiles = LruMemo<NotificationTile.Key, Bitmap>(6)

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
        val free = DriveNotices.free.value
        val firstCard = free ?: NotificationCards.starting(getString(R.string.navigating), NavigationServiceManager.destinationName)
        lastCard = firstCard
        // The sound action's label of the first card is already right: no second post for it.
        shownSound = OrbitApp.instance.navigation.soundMode
        val first = build(firstCard, null)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, first, type)
            running = true
        } catch (e: RuntimeException) {
            // Not allowed to start a location service right now (e.g. permission revoked).
            stopSelf()
            return
        }
        scope.launch {
            NavigationServiceManager.guidance.collect { notice ->
                if (notice != null && DriveNotices.free.value == null) {
                    // While rerouting: "Rerouting…", not the old route's turn (no arrow for it either).
                    val reroute = notice.reroute
                    if (reroute != null) {
                        post(nm, NotificationCards.rerouting(reroute, NavigationServiceManager.destinationName), null)
                    } else {
                        post(nm, turnCard(notice), notice.maneuver)
                    }
                }
            }
        }
        scope.launch {
            DriveNotices.free.collect { card -> if (card != null) post(nm, card, null) }
        }
        scope.launch {
            // Sound mode changed (here, on the phone's HUD or the car screen): the action's label follows at once.
            OrbitApp.instance.navigation.soundModeState.collect { mode ->
                if (mode == shownSound) return@collect
                shownSound = mode
                val card = lastCard ?: return@collect
                nm.notify(NOTIFICATION_ID, build(card, lastManeuver))
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            // Through the engine: a trip no phone screen guides (started from the car) ends there too.
            OrbitApp.instance.navigation.requestStop()
            DriveNotices.requestStop()
            stopSelf()
        } else if (intent?.action == ACTION_MUTE) {
            // The same cycle as the HUD's and the car screen's button: Voice → Alerts only → Mute → Voice.
            val engine = OrbitApp.instance.navigation
            engine.soundMode = engine.soundMode.next
        }
        // A recreated service would have no session to show.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        scope.cancel()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun post(nm: NotificationManager, card: NotificationCard, maneuver: Maneuver?) {
        if (!throttle.shouldPost(card, SystemClock.elapsedRealtime())) return
        lastCard = card
        lastManeuver = maneuver
        nm.notify(NOTIFICATION_ID, build(card, maneuver))
    }

    /** The card last posted, posted again when only the sound action's label changes. */
    private var lastCard: NotificationCard? = null
    private var lastManeuver: Maneuver? = null
    private var shownSound: SoundMode? = null

    private fun turnCard(n: GuidanceNotice): NotificationCard {
        val units = OrbitApp.instance.units()
        return NotificationCards.turn(
            maneuverType = n.maneuver.type,
            verb = n.maneuver.verb(),
            iconKey = "${n.maneuver.type}|${n.maneuver.modifier}|${n.maneuver.exit}",
            target = n.maneuver.target(n.road, NavigationServiceManager.destinationName),
            distanceToNextM = n.distanceToNext,
            remainingM = n.remainingM,
            arriveAtMs = System.currentTimeMillis() + (n.remainingS * 1000).toLong(),
            totalM = n.totalM,
            units = units,
        )
    }

    /**
     * The notification for [card]. On a locked phone the turn always shows (it is what the driver
     * needs), but road names and the destination follow the user's lock-screen setting: a card that
     * names one is private, with a public version without it ([NotificationCard.lockScreen]), so
     * "hide sensitive content" shows the arrow, the distance and "Free drive" or the turn only.
     */
    private fun build(card: NotificationCard, maneuver: Maneuver?): Notification {
        val locked = card.lockScreen()
        if (locked == card) return build(card, maneuver, NotificationCompat.VISIBILITY_PUBLIC, null)
        return build(card, maneuver, NotificationCompat.VISIBILITY_PRIVATE, build(locked, maneuver, NotificationCompat.VISIBILITY_PUBLIC, null))
    }

    private fun build(card: NotificationCard, maneuver: Maneuver?, visibility: Int, publicVersion: Notification?): Notification {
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
        val mute = PendingIntent.getService(
            this, 2,
            Intent(this, NavigationService::class.java).setAction(ACTION_MUTE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val sound = OrbitApp.instance.navigation.soundMode
        val free = DriveNotices.free.value != null
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_orbit)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setVisibility(visibility)
            .setContentIntent(open)
            .addAction(0, getString(soundLabel(sound)), mute)
            .addAction(0, getString(if (free) R.string.stop_drive else R.string.end_navigation), stop)
            .setContentTitle(card.title)
        publicVersion?.let { b.setPublicVersion(it) }
        if (card.text.isNotBlank()) b.setContentText(card.text)
        card.subText?.let { b.setSubText(it) }
        if (maneuver != null) {
            val px = (48 * resources.displayMetrics.density).toInt()
            b.setLargeIcon(turnTiles.getOrPut(NotificationTile.key(maneuver, px)) { ManeuverPainter.notificationTile(maneuver, px) })
        }
        val plain = b.build()
        return if (Build.VERSION.SDK_INT >= 36) promoted(plain, card) else plain
    }

    /**
     * The same card as a promoted ongoing notification (Android 16+, "live updates"): a progress
     * bar along the route when there is a route (the car on it a small car heading along the bar,
     * drawable/ic_progress_tracker), and the distance to the next maneuver (or the
     * limit in free drive) in the status-bar chip. Anything the platform refuses leaves the
     * normal ongoing notification.
     */
    private fun promoted(plain: Notification, card: NotificationCard): Notification = try {
        val b = Notification.Builder.recoverBuilder(this, plain).setRequestPromotedOngoing(true)
        card.shortCritical?.let { b.setShortCriticalText(it) }
        card.progress?.let { percent ->
            b.setStyle(
                Notification.ProgressStyle()
                    .setProgressSegments(listOf(Notification.ProgressStyle.Segment(100)))
                    .setProgress(percent)
                    .setProgressTrackerIcon(Icon.createWithResource(this, R.drawable.ic_progress_tracker)),
            )
        }
        b.build()
    } catch (e: RuntimeException) {
        plain
    }

    companion object {
        const val CHANNEL = "guidance"
        const val NOTIFICATION_ID = 42
        const val ACTION_STOP = "org.orbitmaps.app.action.STOP_NAVIGATION"
        const val ACTION_MUTE = "org.orbitmaps.app.action.TOGGLE_VOICE"

        /** The service is in the foreground (its start was not refused) and not yet destroyed. Read by the quick-settings tile. */
        @Volatile
        var running: Boolean = false
            private set

        /**
         * The sound action says what a tap does, the next step of the speaker button's cycle: Alerts only
         * while the voice speaks, Mute in Alerts only, Unmute (back to Voice) while muted.
         */
        fun soundLabel(mode: SoundMode): Int = when (mode.next) {
            SoundMode.ALERTS -> R.string.voice_alerts_only
            SoundMode.MUTE -> R.string.voice_mute
            SoundMode.VOICE -> R.string.voice_unmute
        }
    }
}
