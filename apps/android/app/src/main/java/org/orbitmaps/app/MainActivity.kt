package org.orbitmaps.app

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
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
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.orbitmaps.app.map.MapTheme
import org.orbitmaps.app.places.SharedText
import org.orbitmaps.app.tracks.TrackImport
import org.orbitmaps.app.ui.MainScreen
import org.orbitmaps.app.ui.Onboarding
import org.orbitmaps.app.ui.OnboardingScreen
import org.orbitmaps.app.ui.PacksScreen
import org.orbitmaps.app.ui.SettingsScreen
import org.orbitmaps.app.ui.theme.OrbitTheme
import org.orbitmaps.app.ui.update.UpdateDialogHost
import org.orbitmaps.app.update.Updates

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()
    private var pendingSimulate: Boolean? = null

    private val locationPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        vm.onPermissionResult(result[Manifest.permission.ACCESS_FINE_LOCATION] == true)
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        // Guidance works either way; without the permission there is just no notification.
        pendingSimulate?.let { vm.startNavigation(it) }
        pendingSimulate = null
    }

    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = vm.refreshPowerSave()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val theme by vm.mapTheme.collectAsStateWithLifecycle()
            val screen by vm.screen.collectAsStateWithLifecycle()
            val nav by vm.nav.collectAsStateWithLifecycle()
            val routing by vm.routing.collectAsStateWithLifecycle()
            val saver by vm.batterySaver.collectAsStateWithLifecycle()
            val dark = isSystemInDarkTheme()
            LaunchedEffect(dark) { vm.setSystemDark(dark) }
            LaunchedEffect(theme) {
                val bars = if (theme == MapTheme.NIGHT) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
            }
            // The screen stays on only while guiding.
            LaunchedEffect(nav.active) {
                if (nav.active) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            // Pages close first; during a trip Back asks before ending guidance (and a
            // second Back keeps going); in the route preview it drops the destination.
            BackHandler(enabled = screen != Screen.MAP || nav.active || routing.destination != null) {
                if (!vm.back()) finish()
            }
            OrbitTheme(theme, saver) {
                Box(Modifier.fillMaxSize()) {
                    // The map stays alive under the other screens; it draws nothing while idle.
                    MainScreen(vm, onRequestLocation = ::requestLocation, onStartNavigation = ::startNavigation)
                    when (screen) {
                        Screen.PACKS -> PacksScreen(vm)
                        Screen.SETTINGS -> SettingsScreen(vm)
                        Screen.MAP -> Unit
                    }
                    // Test builds: the update dialog, from the map's banner or Settings › Updates.
                    UpdateDialogHost()
                    // Fresh install: the welcome and a one-tap download of the area you are in, over
                    // everything else. Shown once (the onboarding-seen flag); returning users skip it.
                    val onboardingSeen by vm.downloads.prefs.onboardingSeen.collectAsStateWithLifecycle()
                    if (Onboarding.shouldShow(onboardingSeen)) {
                        OnboardingScreen(vm, onRequestLocation = ::requestLocation, finish = vm.downloads.prefs::finishOnboarding)
                    }
                }
            }
        }
        if (savedInstanceState == null && !granted(Manifest.permission.ACCESS_FINE_LOCATION)) requestLocation()
        // A map link or shared text that started the app (not again after a rotation or process restore).
        if (savedInstanceState == null) handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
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
        // A GPX/KML file (by MIME type or .gpx/.kml name): read off the main thread, then import.
        if ((intent.action == Intent.ACTION_VIEW || intent.action == Intent.ACTION_SEND) && TrackImport.isTrack(this, intent)) {
            lifecycleScope.launch {
                val text = withContext(Dispatchers.IO) { TrackImport.read(this@MainActivity, intent) }
                vm.importTrack(text)
            }
            return
        }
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
        ContextCompat.registerReceiver(this, powerReceiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        vm.setForeground(true)
        // Test builds only: at most one update check a day, never in Private mode or during a trip (update/Updates).
        if (BuildConfig.UPDATER) Updates.get(this).onForeground(navigating = vm.nav.value.active)
    }

    override fun onStop() {
        // Stop browsing location when not visible; guidance continues in its service.
        vm.setForeground(false)
        unregisterReceiver(powerReceiver)
        super.onStop()
    }

    private fun granted(permission: String) = ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun requestLocation() {
        locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    private fun startNavigation(simulate: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !granted(Manifest.permission.POST_NOTIFICATIONS)) {
            pendingSimulate = simulate
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            vm.startNavigation(simulate)
        }
    }
}
