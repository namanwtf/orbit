package org.orbitmaps.app

import android.Manifest
import android.app.PictureInPictureParams
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.util.Rational
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.orbitmaps.app.drive.LaunchRouting
import org.orbitmaps.app.map.MapTheme
import org.orbitmaps.app.location.LocationAccess
import org.orbitmaps.app.location.LocationAccessText
import org.orbitmaps.app.location.LocationAsk
import org.orbitmaps.app.places.SharedText
import org.orbitmaps.app.tracks.TrackImport
import org.orbitmaps.app.ui.DisplayRate
import org.orbitmaps.app.ui.MainScreen
import org.orbitmaps.app.ui.Onboarding
import org.orbitmaps.app.ui.OnboardingScreen
import org.orbitmaps.app.ui.PacksScreen
import org.orbitmaps.app.ui.PipPolicy
import org.orbitmaps.app.ui.RecentsPreview
import org.orbitmaps.app.ui.ScreenOnPolicy
import org.orbitmaps.app.ui.SettingsScreen
import org.orbitmaps.app.ui.ThemeHold
import org.orbitmaps.app.ui.ThemeSwitch
import org.orbitmaps.app.ui.TurnCardBar
import org.orbitmaps.app.ui.theme.OrbitTheme
import org.orbitmaps.app.ui.update.UpdateDialogHost
import org.orbitmaps.app.update.Updates

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()
    private var pendingSimulate: Boolean? = null
    private var pendingFreeDrive = false

    /** Resolve strings in the app's chosen language (ui/AppLocale); blank follows the system. */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(org.orbitmaps.app.ui.AppLocale.wrap(newBase, org.orbitmaps.app.ui.AppLocale.stored(newBase)))
    }

    /**
     * The location question on screen (at most one) and the drive or trip waiting on its answer
     * (location/LocationAsk). Kept across a recreation in the saved state.
     */
    private var locationAsk = LocationAsk()

    private val locationPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val ask = locationAsk
        locationAsk = LocationAsk()
        val answer = LocationAsk.answer(result, Manifest.permission.ACCESS_FINE_LOCATION)
        val d = ask.decide(
            answer,
            rationale = shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION),
            grantedNow = granted(Manifest.permission.ACCESS_FINE_LOCATION),
        )
        vm.onPermissionResult(d.granted)
        if (d.blocked) vm.locationBlocked()
        when (d.then) {
            // "Drive" asked for location first: drive now, or say why not (unless it said where to turn it on).
            LocationAsk.Then.START_FREE_DRIVE -> startFreeDrive()
            LocationAsk.Then.FREE_DRIVE_REFUSED -> vm.startFreeDrive()
            // "Start" on a route asked for location first, the same way: guide now, or say why not.
            LocationAsk.Then.START_NAVIGATION -> startNavigation(d.simulate)
            LocationAsk.Then.NAVIGATION_REFUSED -> vm.startNavigation(d.simulate)
            // Only the approximate location: say what it means instead of nothing.
            LocationAsk.Then.ANSWERED -> vm.locationAnswered()
            LocationAsk.Then.NOTHING -> Unit
        }
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        // Guidance works either way; without the permission there is just no notification.
        pendingSimulate?.let { vm.startNavigation(it) }
        pendingSimulate = null
        if (pendingFreeDrive) vm.startFreeDrive()
        pendingFreeDrive = false
    }

    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = vm.refreshPowerSave()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Before any answer comes back: Android hands a pending one to the new activity once it starts.
        if (savedInstanceState != null) locationAsk = LocationAsk.decode(savedInstanceState.getString(STATE_LOCATION_ASK))
        // For the activity's whole life, not only while on screen: a recording in the background
        // follows battery saver turning on (the GPS interval doubles).
        ContextCompat.registerReceiver(this, powerReceiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        setContent {
            val theme by vm.mapTheme.collectAsStateWithLifecycle()
            val screen by vm.screen.collectAsStateWithLifecycle()
            val nav by vm.nav.collectAsStateWithLifecycle()
            val routing by vm.routing.collectAsStateWithLifecycle()
            val saver by vm.batterySaver.collectAsStateWithLifecycle()
            val inPip by vm.inPip.collectAsStateWithLifecycle()
            val drive by vm.freeDrive.ui.collectAsStateWithLifecycle()
            val dark = isSystemInDarkTheme()
            LaunchedEffect(dark) { vm.setSystemDark(dark) }
            // Picture-in-Picture: arm Android 12+ auto-enter and refresh the window's aspect/source
            // hint whenever the trip starts or ends, so leaving Orbit mid-trip shrinks smoothly and
            // leaving it any other time does nothing (ui/PipPolicy).
            LaunchedEffect(nav.active, nav.arrived) { updatePipParams() }
            // A trip that ends or arrives while shrunk takes the window back to full screen, so it is
            // never stuck as a tiny map with no guidance; a tap on the window also returns to Orbit.
            LaunchedEffect(inPip, nav.active, nav.arrived) {
                if (PipPolicy.exitPip(inPip, navigating = nav.active && !nav.arrived)) {
                    runCatching {
                        startActivity(Intent(this@MainActivity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
                    }
                }
            }
            // One day/night state for the panels and the system bars: during a switch both keep the
            // old theme until the map has loaded the new style (ui/ThemeHold).
            val themeHold = remember { ThemeHold() }
            val uiTheme = ThemeSwitch.ui(theme, themeHold.held)
            val isNight = ThemeSwitch.isNight(theme, themeHold.held)
            // While guiding, the turn card behind the status bar is light glass by day, dark at night (ui/TurnCardBar).
            LaunchedEffect(isNight) {
                val bars = if (isNight) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
                // Dark icons over a light map, light icons over a dark one.
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = TurnCardBar.darkIcons(isNight)
                    isAppearanceLightNavigationBars = !isNight
                }
            }
            // The screen stays on only while guiding: not on the arrival screen (ui/ScreenOnPolicy).
            val keepScreenOn = ScreenOnPolicy.keepOn(nav.active, nav.arrived, drive.active)
            LaunchedEffect(keepScreenOn) {
                if (keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            // A high-refresh screen refreshes at 60 Hz, not 120, while the map draws its 30 fps (ui/DisplayRate).
            val lowRate = DisplayRate.wanted(nav.active, drive.active, saver)
            LaunchedEffect(lowRate) { DisplayRate.apply(window, DisplayRate.displayOf(window), lowRate) }
            // Pages close first; during a trip Back asks before ending guidance (and a
            // second Back keeps going); in the route preview it drops the destination.
            BackHandler(enabled = screen != Screen.MAP || nav.active || drive.active || routing.destination != null) {
                if (!vm.back()) finish()
            }
            OrbitTheme(uiTheme, saver) {
                Box(Modifier.fillMaxSize()) {
                    // The map stays alive under the other screens; it draws nothing while idle.
                    MainScreen(vm, onRequestLocation = ::requestLocation, onStartNavigation = ::startNavigation, themeHold = themeHold)
                    when (screen) {
                        Screen.PACKS -> PacksScreen(vm)
                        Screen.SETTINGS -> SettingsScreen(vm)
                        Screen.MAP -> Unit
                    }
                    // Release builds: the update dialog, from the map's banner or Settings › Updates.
                    UpdateDialogHost()
                    // Fresh install: the welcome and a one-tap download of the area you are in, over
                    // everything else. Shown once (the onboarding-seen flag); returning users skip it.
                    val onboardingSeen by vm.downloads.prefs.onboardingSeen.collectAsStateWithLifecycle()
                    if (Onboarding.shouldShow(onboardingSeen)) {
                        OnboardingScreen(vm, onRequestLocation = ::requestLocation, finish = vm.downloads.prefs::finishOnboarding)
                    }
                    // Upgrade only: the one-time "Orbit now stays offline unless you ask" card (ui/OfflineFirstCard).
                    org.orbitmaps.app.ui.OfflineFirstCardHost(vm, onboardingSeen)
                }
            }
        }
        // "Drive" on the map, and guidance asked for by a shortcut, the widget or the tile: the
        // notification permission is asked here, then the view model starts it.
        lifecycleScope.launch {
            vm.requests.collect {
                when (it) {
                    AppViewModel.UiRequest.START_FREE_DRIVE -> startFreeDrive()
                    AppViewModel.UiRequest.START_NAVIGATION -> startNavigation(false)
                }
            }
        }
        // Private mode: a blank card in the recent-apps screen instead of the map (Android 13+; ui/RecentsPreview).
        lifecycleScope.launch {
            vm.settings.map { it.privateMode }.distinctUntilChanged().collect { RecentsPreview.apply(this@MainActivity, it) }
        }
        if (savedInstanceState == null && !granted(Manifest.permission.ACCESS_FINE_LOCATION)) askLocation(byUser = false)
        // A map link or shared text that started the app (not again after a rotation or process restore).
        if (savedInstanceState == null) handleIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_LOCATION_ASK, locationAsk.encode())
    }

    /** A search key on a hardware keyboard: the search box takes the focus (it keeps out of the default focus after a link, ui/SearchFocusGate). */
    override fun onSearchRequested(): Boolean {
        vm.searchKey()
        return true
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    /** A trip is guiding right now: active and not yet arrived (ui/PipPolicy). */
    private fun navigating(): Boolean = vm.nav.value.let { it.active && !it.arrived }

    /**
     * Picture-in-Picture settings: a portrait-ish mini map (2:3) with the window
     * animating out of the current content, and Android 12+ auto-enter armed only
     * while guiding. The foreground service keeps location and guidance running;
     * this is only the activity shrinking, so no new permission is involved.
     */
    private fun pipParams(): PictureInPictureParams {
        val b = PictureInPictureParams.Builder().setAspectRatio(Rational(2, 3))
        val rect = Rect()
        if (window.decorView.getGlobalVisibleRect(rect) && !rect.isEmpty) b.setSourceRectHint(rect)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) b.setAutoEnterEnabled(PipPolicy.autoEnter(navigating()))
        return b.build()
    }

    private fun updatePipParams() {
        runCatching { setPictureInPictureParams(pipParams()) }
    }

    /** Leaving Orbit (Home, app switch) mid-trip shrinks it into the mini-map window; otherwise it just leaves. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (PipPolicy.enterOnLeave(navigating())) runCatching { enterPictureInPictureMode(pipParams()) }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        // The Compose tree reads this to swap between the compact mini-map and the full UI (ui/PipPolicy).
        vm.setInPip(isInPictureInPictureMode)
    }

    /**
     * geo:, google.navigation: and map web links (ACTION_VIEW), a shared or
     * opened GPX/KML track (ACTION_VIEW / ACTION_SEND), and text shared with
     * Orbit (ACTION_SEND). Only the intent's own bytes are read; nothing is
     * fetched to resolve a link (see places/MapLinks, tracks/TrackImport).
     */
    private fun handleIntent(intent: Intent?) {
        // Reopened from the recent-apps list: the system hands back the old link; it was already opened.
        if (intent == null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        // The "Map updates available" notification: Offline regions, where Update is.
        if (intent.action == ACTION_OFFLINE_REGIONS) {
            vm.show(Screen.PACKS)
            return
        }
        // A launcher shortcut, the home-screen widget or the quick-settings tile (drive/LaunchRouting):
        // only through the non-exported alias, so another app cannot start a drive or a trip.
        LaunchRouting.parse(intent.action, intent.component?.className)?.let {
            vm.onLaunchAction(it)
            return
        }
        // A GPX/KML file (by MIME type or .gpx/.kml name): read off the main thread, then import.
        // Only a content:// Uri is read; a file:// path is refused with a message (tracks/TrackImport).
        if (intent.action == Intent.ACTION_VIEW || intent.action == Intent.ACTION_SEND) {
            if (TrackImport.asksProvider(intent)) {
                // The check asks the other app's content provider (type, file name): never on the main thread.
                lifecycleScope.launch {
                    when (withContext(Dispatchers.IO) { TrackImport.check(this@MainActivity, intent) }) {
                        TrackImport.Verdict.TRACK -> vm.importTrack(withContext(Dispatchers.IO) { TrackImport.read(this@MainActivity, intent) })
                        TrackImport.Verdict.REFUSED -> vm.trackRefused()
                        TrackImport.Verdict.NOT_A_TRACK -> openShared(intent)
                    }
                }
                return
            }
            when (TrackImport.check(this, intent)) {
                TrackImport.Verdict.TRACK -> {
                    lifecycleScope.launch {
                        val text = withContext(Dispatchers.IO) { TrackImport.read(this@MainActivity, intent) }
                        vm.importTrack(text)
                    }
                    return
                }
                TrackImport.Verdict.REFUSED -> {
                    vm.trackRefused()
                    return
                }
                TrackImport.Verdict.NOT_A_TRACK -> Unit
            }
        }
        openShared(intent)
    }

    /** A map link (ACTION_VIEW) or text shared with Orbit (ACTION_SEND), read offline. */
    private fun openShared(intent: Intent) {
        when (intent.action) {
            Intent.ACTION_VIEW -> SharedText.cap(intent.dataString)?.let { vm.openLink(it, null, null) }
            Intent.ACTION_SEND -> {
                // Capped before it is copied: another app can share megabytes of text. Parsed off the main thread.
                val text = SharedText.cap(intent.getCharSequenceExtra(Intent.EXTRA_TEXT))
                val subject = SharedText.cap(intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT))
                if (text != null || subject != null) vm.openLink(null, text, subject)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        vm.setForeground(true)
        // Release builds only: at most one update check a day, never in Private mode or during a trip (update/Updates).
        if (BuildConfig.UPDATER) Updates.get(this).onForeground(navigating = vm.nav.value.active, firstRunDone = vm.downloads.prefs.onboardingSeen.value)
    }

    override fun onStop() {
        // Stop browsing location when not visible; guidance continues in its service.
        vm.setForeground(false)
        // Outside a trip, free the speech engine instead of holding its binding for the rest of the
        // session; the next trip re-binds it ahead of the first prompt (NavigationEngine.prepareVoice).
        // While a trip or a free drive (phone or car) can still speak, keep it bound so voice continues
        // backgrounded and screen-off; a trip on its arrival screen no longer holds it.
        vm.releaseVoiceInBackground()
        super.onStop()
    }

    override fun onDestroy() {
        unregisterReceiver(powerReceiver)
        super.onDestroy()
    }

    private fun granted(permission: String) = ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    /** "Allow location", "Show my position" and the other buttons that ask for location. */
    private fun requestLocation() = askLocation(byUser = true)

    /**
     * Shows the location question, or, while one is already showing (the first start's own
     * question, then "Drive" from a shortcut), joins that one: a second question would be
     * cancelled at once with an empty answer.
     */
    private fun askLocation(byUser: Boolean) {
        val (next, show) = locationAsk.ask(byUser)
        locationAsk = next
        if (show) locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    private fun startFreeDrive() {
        // Free drive needs the position: ask for it first (not the notification question, then only
        // "Allow location to drive."), and drive once it is allowed.
        if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
            locationAsk = locationAsk.copy(freeDriveAfter = true)
            askLocation(byUser = true)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !granted(Manifest.permission.POST_NOTIFICATIONS)) {
            pendingFreeDrive = true
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            vm.startFreeDrive()
        }
    }

    private fun startNavigation(simulate: Boolean) {
        // A real trip needs the precise position: ask for it first, as "Drive" does, and start once it is allowed
        // (not the notification question, then only "Allow location to navigate.").
        val access = LocationAccess.of(granted(Manifest.permission.ACCESS_FINE_LOCATION), granted(Manifest.permission.ACCESS_COARSE_LOCATION))
        if (LocationAccessText.askFirst(simulate || vm.settings.value.simulate, access)) {
            locationAsk = locationAsk.copy(navigationAfter = simulate)
            askLocation(byUser = true)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !granted(Manifest.permission.POST_NOTIFICATIONS)) {
            pendingSimulate = simulate
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            vm.startNavigation(simulate)
        }
    }

    companion object {
        /** Opens Offline regions (the map-update notification's tap). */
        const val ACTION_OFFLINE_REGIONS = "org.orbitmaps.app.action.OFFLINE_REGIONS"

        private const val STATE_LOCATION_ASK = "orbit.locationAsk"
    }
}
