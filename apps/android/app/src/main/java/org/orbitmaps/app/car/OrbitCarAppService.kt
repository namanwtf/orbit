package org.orbitmaps.app.car

import android.content.Intent
import android.content.res.Configuration
import androidx.car.app.AppManager
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.ScreenManager
import androidx.car.app.Session
import androidx.car.app.navigation.NavigationManager
import androidx.car.app.navigation.NavigationManagerCallback
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.orbitmaps.app.BuildConfig
import org.orbitmaps.app.OrbitApp
import org.orbitmaps.app.R
import org.orbitmaps.app.drive.DriveNotices
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.nav.NavigationServiceManager
import org.orbitmaps.app.places.LinkTarget
import org.orbitmaps.app.places.MapLinks

/**
 * Orbit on the car's screen (Android Auto, phone-projected): a navigation app built from the car app
 * library's templates. The host (Android Auto) draws the turn card, lists and buttons; Orbit draws the
 * map into the surface the host hands over ([CarMapSurface]) and supplies what the templates show from the
 * same state the phone uses.
 *
 * Bound by the host only while a car is connected. Release builds accept the known Android Auto and
 * built-in hosts only (res/values/car_hosts.xml); debug builds accept any host, for the Desktop Head Unit.
 */
class OrbitCarAppService : CarAppService() {
    override fun createHostValidator(): HostValidator =
        if (BuildConfig.DEBUG) {
            HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        } else {
            HostValidator.Builder(applicationContext).addAllowedHosts(R.array.car_hosts_allowlist).build()
        }

    override fun onCreateSession(): Session = OrbitCarSession()
}

/** One connection to a car. */
class OrbitCarSession : Session() {
    private var env: CarEnv? = null
    private var watching = emptyList<Job>()
    private var hostWatch: Job? = null
    private var announced = false

    override fun onCreateScreen(intent: Intent): Screen {
        val app = carContext.applicationContext as OrbitApp
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val e = CarEnv(carContext, app, scope)
        env = e
        CarAudio.connected = true
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(e.surface)
        carContext.getCarService(NavigationManager::class.java).setNavigationManagerCallback(
            object : NavigationManagerCallback {
                // The host asks for guidance to end (the driver chose another navigation app).
                override fun onStopNavigation() = e.stopTrip()
            },
        )
        lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    e.onStart()
                    // Once per connection: the host hears of the trip while another app is in front too.
                    if (hostWatch == null) hostWatch = watchHost(e)
                    watchTrips(e)
                }

                override fun onStop(owner: LifecycleOwner) {
                    watching.forEach { it.cancel() }
                    watching = emptyList()
                    e.onStop()
                }

                override fun onDestroy(owner: LifecycleOwner) {
                    watching.forEach { it.cancel() }
                    watching = emptyList()
                    hostWatch?.cancel()
                    hostWatch = null
                    // What the car started ends with it: nothing else would end it (CarTrips.onDisconnect).
                    val left = CarTrips.onDisconnect()
                    if (left.trip) runCatching { e.services.stopTrip() }
                    if (left.freeDrive) runCatching { e.services.stopFreeDrive() }
                    CarAudio.connected = false
                    if (announced) runCatching { carContext.getCarService(NavigationManager::class.java).navigationEnded() }
                    announced = false
                    e.onDestroy()
                    env = null
                }
            },
        )
        if (intent.action == CarContext.ACTION_NAVIGATE) e.scope.launch(Dispatchers.Main) { navigateTo(e, intent) }
        return HomeScreen(e)
    }

    override fun onNewIntent(intent: Intent) {
        val e = env ?: return
        if (intent.action == CarContext.ACTION_NAVIGATE) navigateTo(e, intent)
    }

    override fun onCarConfigurationChanged(newConfiguration: Configuration) {
        env?.restyle()
    }

    /** Guidance or a free drive is running. */
    private fun trips() = combine(
        NavigationServiceManager.guidance.map { it != null },
        DriveNotices.free.map { it != null },
    ) { guided, free -> guided to free }.distinctUntilChanged()

    /**
     * Keeps the host in step with the app's trip for the whole connection, Orbit in front or not: it is
     * told navigation started and ended, and gets the next step and the destination for the car's cluster.
     */
    private fun watchHost(e: CarEnv): Job {
        val nav = carContext.getCarService(NavigationManager::class.java)
        return e.scope.launch {
            launch {
                trips().collect { (guided, free) ->
                    val active = guided || free
                    if (active && !announced) {
                        announced = true
                        runCatching { nav.navigationStarted() }
                    } else if (!active && announced) {
                        announced = false
                        runCatching { nav.navigationEnded() }
                    }
                }
            }
            launch {
                e.guidance.collect { g -> if (g != null && announced) runCatching { nav.updateTrip(CarTemplates.trip(g)) } }
            }
        }
    }

    /**
     * Keeps the car screen in step with the app's trip while it is in front: when guidance (or a free
     * drive) is running, the navigation screen for it is on top; when it ends, back to the home screen.
     * A trip already running on the phone when the car connects is shown the same way.
     */
    private fun watchTrips(e: CarEnv) {
        val screens = carContext.getCarService(ScreenManager::class.java)
        watching = listOf(
            e.scope.launch {
                trips().collect { (guided, free) ->
                    val top = screens.top
                    when {
                        guided -> if (top !is NavigationScreen || top.freeDrive) {
                            if (top is NavigationScreen) screens.pop()
                            screens.push(NavigationScreen(e, freeDrive = false))
                        }
                        // A free drive with the ended trip's screen still up: its own screen instead.
                        free -> if (top !is NavigationScreen || !top.freeDrive) {
                            if (top is NavigationScreen) screens.pop()
                            e.setFreeDrive(true)
                            screens.push(NavigationScreen(e, freeDrive = true))
                        }
                        else -> {
                            e.setFreeDrive(false)
                            if (top is NavigationScreen) screens.popToRoot()
                        }
                    }
                }
            },
        )
    }

    /** A navigation request from the host (a spoken "navigate to ..."): geo links go to the route preview, a name to the first offline hit. */
    private fun navigateTo(e: CarEnv, intent: Intent) {
        val screens = carContext.getCarService(ScreenManager::class.java)
        when (val target = intent.dataString?.let { MapLinks.parse(it, e.fix.value?.position) }) {
            is LinkTarget.Point -> screens.push(RoutePreviewScreen(e, CarDestination(target.label ?: "Destination", LngLat(target.lon, target.lat))))
            is LinkTarget.Search -> e.scope.launch {
                val hit = runCatching { e.services.search(target.query, e.fix.value?.position) }.getOrDefault(emptyList()).firstOrNull()
                if (hit != null) screens.push(RoutePreviewScreen(e, CarDestination(hit.name, LngLat(hit.lon, hit.lat)))) else e.toast("Nothing found offline for ${target.query}")
            }
            else -> Unit
        }
    }
}
