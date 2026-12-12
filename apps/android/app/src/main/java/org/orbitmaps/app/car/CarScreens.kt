package org.orbitmaps.app.car

import android.Manifest
import androidx.car.app.CarContext
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.ItemList
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.SearchTemplate
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.MessageInfo
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.navigation.model.PlaceListNavigationTemplate
import androidx.car.app.navigation.model.RoutePreviewNavigationTemplate
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.orbitmaps.app.R
import org.orbitmaps.app.drive.DriveNotices
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.nav.NavigationServiceManager
import org.orbitmaps.app.search.PlaceHit

/** A place the driver picked: what to call it and where it is. */
data class CarDestination(val name: String, val position: LngLat)

/** Runs [start] while the screen is in front and cancels what it launched when it is not. */
private fun Screen.whileStarted(start: () -> List<Job>) {
    var jobs = emptyList<Job>()
    lifecycle.addObserver(object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) {
            jobs = start()
        }

        override fun onStop(owner: LifecycleOwner) {
            jobs.forEach { it.cancel() }
            jobs = emptyList()
        }
    })
}

/** How many rows the host takes in a list of [type] (a `ConstraintManager.CONTENT_LIMIT_TYPE_*`); 6 when it cannot say. */
private fun limit(car: CarContext, type: Int): Int =
    runCatching { car.getCarService(ConstraintManager::class.java).getContentLimit(type) }.getOrDefault(CarPlaceRows.LIMIT).coerceAtLeast(1)

private fun action(title: String, onClick: () -> Unit): Action = Action.Builder().setTitle(title).setOnClickListener(onClick).build()

/**
 * The car's home: Home, Work, starred places and recent destinations from the phone's saved places, and
 * Search and Drive in the action strip. The map behind it follows the car.
 */
class HomeScreen(private val env: CarEnv) : Screen(env.car) {
    init {
        whileStarted {
            env.setMode(CarMapMode.Browse)
            listOf(
                env.scope.launch { env.services.saved.data.collect { invalidate() } },
            )
        }
    }

    override fun onGetTemplate(): Template {
        val car = env.car
        val hasLocation = env.app.gps.hasPermission()
        val strip = ActionStrip.Builder()
            .addAction(action("Search") { screenManager.push(SearchScreen(env)) })
            .addAction(
                action("Drive") {
                    if (!hasLocation) {
                        askLocation(car)
                    } else {
                        env.services.startFreeDrive()
                        screenManager.push(NavigationScreen(env, freeDrive = true))
                    }
                },
            )
            .build()
        val list = ItemList.Builder()
        val max = limit(car, ConstraintManager.CONTENT_LIMIT_TYPE_PLACE_LIST)
        val rows = CarPlaceRows.of(env.services.saved.data.value, if (hasLocation) max else max - 1)
        if (!hasLocation) {
            list.addItem(browsable("Allow location", "Orbit needs your position to guide you") { askLocation(car) })
        }
        for (r in rows) {
            list.addItem(browsable(r.title, r.subtitle) { screenManager.push(RoutePreviewScreen(env, CarDestination(r.name, r.position))) })
        }
        if (rows.isEmpty()) {
            list.addItem(browsable("Search for a place", "Home, Work and recent places show up here") { screenManager.push(SearchScreen(env)) })
        }
        return PlaceListNavigationTemplate.Builder()
            .setTitle("Orbit")
            .setHeaderAction(Action.APP_ICON)
            .setItemList(list.build())
            .setActionStrip(strip)
            .build()
    }

    private fun browsable(title: String, text: String, click: () -> Unit): Row =
        Row.Builder().setTitle(title).addText(text).setBrowsable(true).setOnClickListener(click).build()

    private fun askLocation(car: CarContext) {
        car.requestPermissions(listOf(Manifest.permission.ACCESS_FINE_LOCATION)) { granted, _ ->
            // Allowed: the car's GPS starts now (it is otherwise checked only when the screen starts).
            if (granted.isNotEmpty()) env.onLocationGranted()
            invalidate()
        }
    }
}

/** Offline search: the phone's place index, typed or spoken on the car's keyboard. */
class SearchScreen(private val env: CarEnv) : Screen(env.car), SearchTemplate.SearchCallback {
    private var hits: List<PlaceHit> = emptyList()
    private var loading = false
    private var job: Job? = null

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                job?.cancel()
            }
        })
    }

    override fun onSearchTextChanged(searchText: String) = run(searchText)

    override fun onSearchSubmitted(searchText: String) = run(searchText)

    private fun run(query: String) {
        job?.cancel()
        if (query.trim().length < 2) {
            hits = emptyList()
            loading = false
            invalidate()
            return
        }
        loading = true
        invalidate()
        job = env.scope.launch {
            val found = runCatching { env.services.search(query, env.fix.value?.position) }.getOrDefault(emptyList())
            hits = found.take(limit(env.car, ConstraintManager.CONTENT_LIMIT_TYPE_LIST))
            loading = false
            invalidate()
        }
    }

    override fun onGetTemplate(): Template {
        val b = SearchTemplate.Builder(this)
            .setHeaderAction(Action.BACK)
            .setSearchHint("Search places")
            .setShowKeyboardByDefault(true)
        if (loading) return b.setLoading(true).build()
        val list = ItemList.Builder().setNoItemsMessage("No places found offline")
        for (h in hits) {
            val sub = listOfNotNull(h.kind.takeIf { it.isNotBlank() }?.let(CarPlaceRows::kindText), h.detail).joinToString(", ")
            list.addItem(
                Row.Builder().setTitle(h.name).apply { if (sub.isNotBlank()) addText(sub) }
                    .setOnClickListener { screenManager.push(RoutePreviewScreen(env, CarDestination(h.name, LngLat(h.lon, h.lat)))) }
                    .build(),
            )
        }
        return b.setItemList(list.build()).build()
    }
}

/** The offline routes to a place on the map and in a list; Start begins guidance. */
class RoutePreviewScreen(private val env: CarEnv, private val destination: CarDestination) : Screen(env.car) {
    /** An alternative is traced on the phone once chosen (nav/ChosenRoute): the map then draws its bridges and tunnels. */
    private fun traceChosen(info: org.orbitmaps.app.nav.RouteInfo) {
        if (!org.orbitmaps.app.lanes.RouteExtras.isPending(info.route)) return
        env.scope.launch {
            val fresh = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { org.orbitmaps.app.nav.ChosenRoute.traced(info) } ?: return@launch
            val shown = routes ?: return@launch
            val swapped = org.orbitmaps.app.nav.ChosenRoute.swap(shown.routes, fresh) ?: return@launch
            routes = CarRoutes(swapped, shown.tags)
            val preview = env.mode.value as? CarMapMode.Preview
            if (preview != null && preview.routes === shown.routes) env.setMode(preview.copy(routes = swapped))
        }
    }

    private var routes: CarRoutes? = null
    private var selected = 0
    private var failure: String? = null
    private var starting = false
    private var job: Job? = null

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) {
                load()
            }

            override fun onDestroy(owner: LifecycleOwner) {
                job?.cancel()
                if (env.mode.value is CarMapMode.Preview) env.setMode(CarMapMode.Browse)
            }
        })
    }

    private fun load() {
        val from = env.fix.value?.position ?: env.app.gps.lastKnown()?.let { LngLat(it.longitude, it.latitude) }
        if (from == null) {
            failure = "Waiting for a GPS position. Try again in a moment."
            return
        }
        job = env.scope.launch {
            try {
                val found = env.services.routes(from, env.fix.value?.heading, destination.position)
                routes = found
                env.setMode(CarMapMode.Preview(found.routes, 0, destination.position))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = org.orbitmaps.app.routing.RouteErrorText.of(e)
            }
            invalidate()
        }
    }

    override fun onGetTemplate(): Template {
        val fail = failure
        if (fail != null) {
            return MessageTemplate.Builder(fail)
                .setTitle(destination.name)
                .setHeaderAction(Action.BACK)
                .addAction(action("Back") { screenManager.pop() })
                .build()
        }
        val r = routes
        val base = RoutePreviewNavigationTemplate.Builder().setTitle(destination.name).setHeaderAction(Action.BACK)
        if (r == null || starting) return base.setLoading(true).build()
        val units = env.app.units()
        val list = ItemList.Builder()
        r.routes.take(limit(env.car, ConstraintManager.CONTENT_LIMIT_TYPE_ROUTE_LIST)).forEachIndexed { i, info ->
            val tag = r.tags.getOrNull(i).orEmpty().joinToString(", ")
            list.addItem(
                Row.Builder()
                    .setTitle(CarTemplates.durationText(info.duration.toLong().coerceAtLeast(60)))
                    .addText(CarTemplates.distanceText(CarDistances.of(units, info.length), if (tag.isNotBlank()) "  $tag" else ""))
                    .build(),
            )
        }
        list.setSelectedIndex(selected.coerceIn(0, r.routes.size - 1)).setOnSelectedListener { index ->
            selected = index
            env.setMode(CarMapMode.Preview(r.routes, index, destination.position))
            r.routes.getOrNull(index)?.let(::traceChosen)
        }
        return base
            .setItemList(list.build())
            .setNavigateAction(
                Action.Builder().setTitle("Start").setFlags(Action.FLAG_PRIMARY).setOnClickListener {
                    val info = r.routes.getOrNull(selected) ?: return@setOnClickListener
                    starting = true
                    invalidate()
                    env.services.startTrip(info, destination.name)
                }.build(),
            )
            .build()
    }
}

/**
 * Guidance on the car screen, or free drive: the next maneuver with distance and road, lanes when the
 * router gave them or the phone estimates them (car/CarLanes), the trip's time, distance and arrival, and Stop, voice and recenter. Driven by the
 * app's one navigation state ([NavigationServiceManager.guidance]), so a trip started on the phone shows
 * here the moment the car connects, and the phone and the car always agree.
 */
class NavigationScreen(private val env: CarEnv, val freeDrive: Boolean = false) : Screen(env.car) {
    private var guidance: CarGuidance? = null
    private var speedText = ""
    private val laneImages = CarLaneImageCache { CarLaneImage.icon(it, CarLaneImageLayout.heightPx(env.car.resources.displayMetrics.density)) }

    init {
        whileStarted {
            env.setMode(if (freeDrive) CarMapMode.FreeDrive else CarMapMode.Navigate)
            val units = env.app.units()
            listOf(
                // The host's trip (the car's cluster) is kept up to date by the session, in front or not.
                env.scope.launch {
                    env.guidance.collect { g ->
                        guidance = g
                        invalidate()
                    }
                },
                env.scope.launch {
                    env.fix.map { "${units.speed(it?.speedMps ?: 0.0)} ${units.speedUnit}" }.distinctUntilChanged().collect {
                        speedText = it
                        if (freeDrive) invalidate()
                    }
                },
                env.scope.launch { env.sound.collect { invalidate() } },
                env.scope.launch { env.following.collect { invalidate() } },
            )
        }
    }

    override fun onGetTemplate(): Template {
        val voice = Action.Builder()
            .setIcon(CarTemplates.icon(env.car, CarSoundIcon.of(env.sound.value)))
            .setOnClickListener {
                // Voice → Alerts only → Mute, the same cycle as the phone's speaker button.
                val next = env.services.soundMode.next
                env.services.soundMode = next
                env.sound.value = next
                env.toast(next.changedText)
            }
            .build()
        val stop = Action.Builder()
            .setTitle(if (freeDrive) "Stop drive" else "Stop")
            .setBackgroundColor(CarColor.RED)
            .setFlags(Action.FLAG_PRIMARY)
            .setOnClickListener {
                if (freeDrive) {
                    // Whoever started it (the car or the phone) ends it, GPS and all.
                    DriveNotices.requestStop()
                    env.setFreeDrive(false)
                    env.setMode(CarMapMode.Browse)
                    screenManager.pop()
                } else {
                    env.stopTrip()
                }
            }
            .build()
        val recenter = Action.Builder()
            .setIcon(CarTemplates.icon(env.car, R.drawable.ic_car_recenter))
            .setOnClickListener { env.recenter() }
            .build()
        val b = NavigationTemplate.Builder()
            .setActionStrip(ActionStrip.Builder().addAction(stop).addAction(voice).build())
            .setMapActionStrip(
                ActionStrip.Builder().apply {
                    if (!env.following.value) addAction(recenter)
                    addAction(Action.PAN)
                }.build(),
            )
            .setPanModeListener { panning ->
                env.surface.panning = panning
                if (!panning) env.recenter()
            }
        if (freeDrive) {
            return b.setNavigationInfo(MessageInfo.Builder("Free drive").setText(speedText).build()).build()
        }
        val g = guidance ?: return b.setNavigationInfo(CarTemplates.loadingInfo()).build()
        // While rerouting: "Rerouting…" alone, not the old route's turn, distance or arrival.
        CarTemplates.rerouteInfo(g)?.let { return b.setNavigationInfo(it).build() }
        return b
            .setNavigationInfo(CarTemplates.routingInfo(g, g.step.laneImage?.let(laneImages::get)))
            .setDestinationTravelEstimate(CarTemplates.estimate(g))
            .build()
    }
}
