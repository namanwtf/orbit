package org.orbitmaps.app.packs

import android.content.Context
import android.os.Environment
import android.os.StatFs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.orbitmaps.app.OrbitApp
import org.orbitmaps.app.routing.ValhallaConfigWriter
import java.io.File

/**
 * Where the packs are, on this phone ([StorageLocation] has the rules): the phone's own storage
 * (Context.filesDir) or an SD card's app folder (Context.getExternalFilesDirs, the app-specific
 * directory: no storage permission, removed with the app). The choice is a preference of its own;
 * [packsRoot] is what PackStore reads, so a change takes effect without a restart.
 *
 * The resolution is cached for a few seconds: PackStore asks for the folder on every call, and
 * reading the card's state each time would be a needless round trip. A card taken out is noticed
 * within [CACHE_MS] and the app uses the phone's storage meanwhile.
 */
class AndroidStorage(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("orbit_storage", Context.MODE_PRIVATE)
    private val _wanted = MutableStateFlow(StorageChoice.parse(prefs.getString(KEY, null)))

    /** What the user chose (the card may still be missing: see [resolution]). */
    val wanted: StateFlow<StorageChoice> = _wanted.asStateFlow()

    @Volatile private var cached: Pair<Long, StorageResolution>? = null

    /** The card's app folder, or null when no card is mounted. */
    fun sdBase(): File? = runCatching {
        StorageLocation.sdBase(
            app.getExternalFilesDirs(null).toList(),
            removable = { Environment.isExternalStorageRemovable(it) },
            mounted = { Environment.getExternalStorageState(it) == Environment.MEDIA_MOUNTED },
        )
    }.getOrNull()

    fun resolution(): StorageResolution {
        val now = System.currentTimeMillis()
        cached?.let { (at, r) -> if (now - at in 0 until CACHE_MS && r.wanted == _wanted.value) return r }
        return StorageLocation.resolve(_wanted.value, app.filesDir, sdBase()).also { cached = now to it }
    }

    fun packsRoot(): File = resolution().root

    /** Forget the cached state (the settings screen opened, a move finished). */
    fun refresh() {
        cached = null
    }

    /** Disk reads (StatFs): off the main thread. */
    fun volumes(): List<StorageVolume> {
        fun volume(choice: StorageChoice, base: File?): StorageVolume {
            if (base == null) return StorageVolume(choice, null, 0, 0)
            return runCatching {
                base.mkdirs()
                val s = StatFs(base.path)
                StorageVolume(choice, base, s.availableBytes, s.totalBytes)
            }.getOrDefault(StorageVolume(choice, null, 0, 0))
        }
        return listOf(volume(StorageChoice.INTERNAL, app.filesDir), volume(StorageChoice.SD_CARD, sdBase()))
    }

    /** Point the app at [choice]. Synchronous: the move calls it once everything is copied and verified. */
    fun commit(choice: StorageChoice) {
        prefs.edit().putString(KEY, choice.key).commit()
        _wanted.value = choice
        cached = null
    }

    private companion object {
        const val KEY = "packs_location"
        const val CACHE_MS = 10_000L
    }
}

/** Where a move stands, for the settings screen. */
sealed interface MoveUi {
    data object Idle : MoveUi
    data class Running(val target: StorageChoice, val doneBytes: Long, val totalBytes: Long) : MoveUi
    data class Finished(val message: String) : MoveUi
    data class Failed(val message: String) : MoveUi
}

/**
 * Moves the packs to the other storage location with progress ([PackMover]): copy and verify in the
 * background, switch the app over once everything is in place, then delete the old copies. Refused
 * while a region is downloading. Any failure leaves the packs where they were.
 */
class StorageMove private constructor(private val app: OrbitApp) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private val _state = MutableStateFlow<MoveUi>(MoveUi.Idle)
    val state: StateFlow<MoveUi> = _state.asStateFlow()

    val running: Boolean get() = _state.value is MoveUi.Running

    fun dismiss() {
        if (!running) _state.value = MoveUi.Idle
    }

    fun cancel() {
        job?.cancel()
    }

    /** Move to [target]; [onSwitched] runs after the app points at the new folder (re-read the installed regions). */
    fun start(target: StorageChoice, onSwitched: () -> Unit) {
        if (running) return
        if (app.packsBusy()) {
            _state.value = MoveUi.Failed("Wait for the downloads to finish, or cancel them, then move the maps.")
            return
        }
        val storage = app.storage
        val volumes = storage.volumes()
        val destBase = volumes.firstOrNull { it.choice == target }?.baseDir
        val sourceRoot = storage.packsRoot()
        if (destBase == null) {
            _state.value = MoveUi.Failed(if (target == StorageChoice.SD_CARD) StorageLocation.SD_UNAVAILABLE else "That storage is not available.")
            return
        }
        val destRoot = StorageLocation.packsRoot(destBase)
        if (destRoot.canonicalPath == sourceRoot.canonicalPath) {
            storage.commit(target)
            onSwitched()
            return
        }
        _state.value = MoveUi.Running(target, 0, 0)
        job = scope.launch {
            try {
                _state.value = run(target, sourceRoot, destRoot, onSwitched)
            } catch (e: kotlinx.coroutines.CancellationException) {
                File(destRoot.path).listFiles { f -> f.name.endsWith(PackMover.MOVING) }?.forEach { it.deleteRecursively() }
                _state.value = MoveUi.Failed("Move cancelled. Your maps are where they were.")
                throw e
            }
        }
    }

    private suspend fun run(target: StorageChoice, from: File, to: File, onSwitched: () -> Unit): MoveUi {
        val mover = PackMover()
        val destStore = PackStore(to, app.http)
        // A download started meanwhile would write into the old folder: copy again until nothing is left to copy.
        var plan = mover.plan(from, to)
        var passes = 0
        while (true) {
            val free = freeBytes(to)
            val result = mover.copy(
                plan,
                free,
                { done, total -> _state.value = MoveUi.Running(target, done, total) },
                afterCopy = { dir -> destStore.stored(dir.name)?.file(PackKind.ROUTING)?.let { runCatching { ValhallaConfigWriter.write(it) } } },
            )
            when (result) {
                is MoveResult.NotEnoughSpace ->
                    return MoveUi.Failed("Not enough room: the maps need ${PackDownloads.formatSize(result.requiredBytes)} free, the card has ${PackDownloads.formatSize(result.availableBytes.coerceAtLeast(0))}.")
                is MoveResult.Failed -> return MoveUi.Failed("The move stopped: ${result.message}. Your maps are where they were; try again.")
                is MoveResult.Copied -> Unit
            }
            plan = mover.plan(from, to)
            if (plan.toCopyBytes <= 0 || ++passes >= MAX_PASSES) break
        }
        if (plan.toCopyBytes > 0) return MoveUi.Failed("The maps changed during the move. Try again when no download is running.")
        // Switch first, delete after: if the phone dies in between, the old copy is only wasted space.
        app.storage.commit(target)
        onSwitched()
        val freed = mover.deleteOriginals(plan)
        val where = target.label.lowercase()
        return MoveUi.Finished("Moved ${plan.regions.size} region${if (plan.regions.size == 1) "" else "s"} to the $where (${PackDownloads.formatSize(plan.totalBytes)})" + if (freed < plan.totalBytes) ". Some old files could not be removed." else ".")
    }

    private fun freeBytes(dir: File): Long {
        dir.mkdirs()
        return runCatching { StatFs(dir.path).availableBytes }.getOrDefault(Long.MAX_VALUE)
    }

    companion object {
        private const val MAX_PASSES = 3

        @Volatile private var instance: StorageMove? = null

        fun get(app: OrbitApp): StorageMove = instance ?: synchronized(this) { instance ?: StorageMove(app).also { instance = it } }
    }
}

/** True while a region download is queued or running: packs must not be moved (or changed) then. */
fun OrbitApp.packsBusy(): Boolean = RegionDownloads.get(this).engine.jobs.value.values.any { it.pending }
