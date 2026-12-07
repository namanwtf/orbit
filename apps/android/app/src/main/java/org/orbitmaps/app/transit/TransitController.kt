package org.orbitmaps.app.transit

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.orbitmaps.app.features.StationGate
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.packs.InstalledRegion
import org.orbitmaps.app.packs.PackDownloads
import org.orbitmaps.app.packs.PackFile
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What the transit screen shows. */
data class TransitUi(
    val open: Boolean = false,
    val regionName: String? = null,
    val pack: PackState = PackState.NoRegion,
    val fromLabel: String = "",
    val toLabel: String? = null,
    /** Departure time of the query (epoch seconds); "now" when the screen opened. */
    val departEpochSec: Long = 0,
    val planning: Boolean = false,
    val options: List<TransitOption> = emptyList(),
    val selected: Int = -1,
    val message: String? = null,
) {
    val selectedOption: TransitOption? get() = options.getOrNull(selected)
}

/** The offline timetable situation of the active region. */
sealed interface PackState {
    data object NoRegion : PackState

    /** Nothing installed; the user has not checked the pack server yet. */
    data object NotInstalled : PackState

    data object Checking : PackState

    /** The pack server has no timetables for this region (the honest empty state). */
    data object NoneForRegion : PackState

    data class Available(val file: PackFile) : PackState

    data class Downloading(val fraction: Float) : PackState

    data object Loading : PackState

    data class Ready(val name: String, val validFrom: String, val validUntil: String, val attribution: String, val zoneId: String) : PackState

    data class Failed(val reason: String) : PackState
}

/**
 * The transit screen's state and actions, kept out of the main view model.
 * Everything here is user-started: checking the pack server, downloading the
 * timetable file, planning. Planning itself is offline.
 */
class TransitController(
    private val scope: CoroutineScope,
    private val packs: TransitPacks,
    private val packsBaseUrl: () -> String,
    private val clock: () -> Long = { System.currentTimeMillis() / 1000 },
    /** Where files are read (never the main thread). */
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** The metro entrances of the active region's pack (none for packs built without them). */
    private val gates: suspend () -> List<StationGate> = { emptyList() },
) {
    private val _ui = MutableStateFlow(TransitUi())
    val ui: StateFlow<TransitUi> = _ui.asStateFlow()

    private var planner: Pair<String, TransitPlanner>? = null
    private var region: InstalledRegion? = null
    private var from: LngLat? = null
    private var to: LngLat? = null
    private var job: Job? = null

    /**
     * Opens the screen for [region], planning from [origin] (GPS fix or map
     * centre, labelled [originLabel]) to [destination] when one is chosen.
     */
    fun open(region: InstalledRegion?, origin: LngLat?, originLabel: String, destination: LngLat?, destinationName: String?) {
        this.region = region
        from = origin
        to = destination
        _ui.value = TransitUi(
            open = true,
            regionName = region?.pack?.name,
            pack = if (region == null) PackState.NoRegion else PackState.Loading,
            fromLabel = originLabel,
            toLabel = destinationName,
            departEpochSec = clock(),
        )
        if (region == null) return
        job?.cancel()
        job = scope.launch { loadAndPlan(region) }
    }

    fun close() {
        job?.cancel()
        _ui.value = TransitUi()
    }

    /** Shift the departure time by [minutes] and plan again. */
    fun shiftDeparture(minutes: Int) {
        val now = clock()
        _ui.update { it.copy(departEpochSec = maxOf(now, it.departEpochSec + minutes * 60L)) }
        replan()
    }

    fun select(i: Int) {
        _ui.update { if (i in it.options.indices) it.copy(selected = if (it.selected == i) -1 else i) else it }
    }

    /** Ask the pack server whether this region has timetables (one request for packs.json). */
    fun check() {
        val r = region ?: return
        job?.cancel()
        _ui.update { it.copy(pack = PackState.Checking, message = null) }
        job = scope.launch {
            _ui.update {
                it.copy(
                    pack = try {
                        packs.lookup(packsBaseUrl(), r.pack.id)?.let { f -> PackState.Available(f) } ?: PackState.NoneForRegion
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // Plain words on screen, never the exception's text (a host name, "Failed to connect to /…").
                        PackState.Failed(CHECK_FAILED)
                    },
                )
            }
        }
    }

    fun download() {
        val r = region ?: return
        val file = (_ui.value.pack as? PackState.Available)?.file ?: return
        job?.cancel()
        _ui.update { it.copy(pack = PackState.Downloading(0f)) }
        job = scope.launch {
            try {
                var last = -1f
                packs.install(packsBaseUrl(), r.pack.id, file) { done, total ->
                    val f = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
                    if (f - last >= 0.02f || done == total) {
                        last = f
                        _ui.update { it.copy(pack = PackState.Downloading(f)) }
                    }
                }
                // The planner of the old timetable (if any) must not answer for the new one.
                forget(r.pack.id)
                loadAndPlan(r)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(pack = PackState.Failed("Download failed: ${PackDownloads.describe(e)}.")) }
            }
        }
    }

    fun forget(regionId: String) {
        if (planner?.first == regionId) planner = null
    }

    private suspend fun loadAndPlan(r: InstalledRegion) {
        val p = planner?.takeIf { it.first == r.pack.id }?.second ?: run {
            // Disk reads (transit.json, the file checks, the timetable itself) stay off the main thread.
            val file = withContext(io) { packs.installed(r.pack.id, r.dir) }
            if (file == null) {
                _ui.update { it.copy(pack = PackState.NotInstalled) }
                return
            }
            _ui.update { it.copy(pack = PackState.Loading) }
            try {
                withContext(io) { TransitPlanner.open(file) }.also { planner = r.pack.id to it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(pack = PackState.Failed(READ_FAILED)) }
                return
            }
        }
        val days = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
        _ui.update {
            it.copy(pack = PackState.Ready(p.name, days.format(p.firstDay), days.format(p.lastDay), p.attribution, p.zone.id))
        }
        plan(p)
    }

    private fun replan() {
        val p = planner?.second ?: return
        job?.cancel()
        job = scope.launch { plan(p) }
    }

    private suspend fun plan(p: TransitPlanner) {
        val a = from
        val b = to
        if (a == null || b == null) {
            _ui.update {
                it.copy(
                    options = emptyList(),
                    selected = -1,
                    message = if (a == null) "No position yet. Wait for GPS or move the map to your start point." else "Choose a destination: search for a place or long-press the map.",
                )
            }
            return
        }
        val t = _ui.value.departEpochSec
        if (!p.covers(t)) {
            _ui.update { it.copy(options = emptyList(), selected = -1, message = "The offline timetables cover ${(it.pack as? PackState.Ready)?.let { r -> "${r.validFrom} to ${r.validUntil}" } ?: "other dates"}, not this day. Update the region's timetables.") }
            return
        }
        _ui.update { it.copy(planning = true, message = null) }
        // A planner error (a timetable it cannot use) is a message on the screen, never a crash.
        val planned = planOrNull { withContext(Dispatchers.Default) { p.plan(a, b, t) } }
        if (planned == null) {
            _ui.update { it.copy(planning = false, options = emptyList(), selected = -1, message = PLAN_FAILED) }
            return
        }
        val entrances = runCatching { gates() }.getOrDefault(emptyList())
        val options = if (entrances.isEmpty()) planned else planned.map { TransitGates.apply(it, entrances) }
        _ui.update {
            it.copy(
                planning = false,
                options = options,
                selected = if (options.isNotEmpty()) 0 else -1,
                message = if (options.isEmpty()) "No connection in the offline timetables for this trip and time." else null,
            )
        }
    }

    companion object {
        /** "Check for timetables" could not ask the pack server (no connection, server down). */
        const val CHECK_FAILED = "Could not reach the pack server. Check your connection and try again."

        /** The downloaded timetable file is damaged or of an unknown format. */
        const val READ_FAILED = "The timetable file could not be read. Download it again."

        /** Planning failed inside the planner (the timetable has something it cannot use). */
        const val PLAN_FAILED = "Could not plan this trip with the offline timetables. Try another time, or download the timetables again."

        /** [block]'s options, or null when it fails; cancelling still cancels. */
        suspend fun planOrNull(block: suspend () -> List<TransitOption>): List<TransitOption>? = try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }
}
