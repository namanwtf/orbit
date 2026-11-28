package org.orbitmaps.app.packs

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.orbitmaps.app.OrbitApp
import org.orbitmaps.app.service.DownloadService
import org.orbitmaps.app.settings.DownloadPrefs

/** A question the Offline regions screen shows before a download starts. */
sealed interface DownloadPrompt {
    val region: RegionPack

    data class MobileData(override val region: RegionPack, val kinds: Set<PackKind>, val downloadBytes: Long) : DownloadPrompt

    data class NoSpace(override val region: RegionPack, val verdict: StorageVerdict.NotEnough) : DownloadPrompt {
        val message: String get() = StorageCheck.message(region.name, verdict, PackDownloads::formatSize)
    }
}

/**
 * Region downloads for the whole process: the queue ([engine]), the Wi-Fi
 * and storage checks before a download starts ([request]), and the
 * foreground service that keeps the queue alive when the app is left
 * ([DownloadService], started with the first download, stopping itself when
 * the queue is empty). Created on first use.
 */
class RegionDownloads private constructor(private val app: OrbitApp) {
    val prefs = DownloadPrefs(app)
    private val network = ConnectivityNetworkWatch(app)
    private val space = StatFsSpace(app.packs.directory)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val engine = PackDownloads(
        store = app.packs,
        scope = scope,
        network = network,
        space = space,
        baseUrl = { app.settings.value.packsBaseUrl },
        wifiOnly = { prefs.wifiOnly.value },
    )

    private val _prompt = MutableStateFlow<DownloadPrompt?>(null)
    val prompt: StateFlow<DownloadPrompt?> = _prompt.asStateFlow()

    /** Free bytes where packs are stored (StatFs), for the sizes on the Offline regions screen. */
    fun freeBytes(): Long = space.availableBytes()

    /** Download size, size on the phone and peak need of [region] (only changed files for an update). */
    fun need(region: RegionPack, kinds: Set<PackKind> = PackKind.DEFAULT): SpaceNeed = engine.need(region, kinds)

    /**
     * Download or update [region]: refused with a message when the phone
     * lacks the space, a question first when it would use mobile data for a
     * large download with "Wi-Fi only" on, else queued at once.
     */
    fun request(region: RegionPack, kinds: Set<PackKind> = PackKind.DEFAULT): DownloadPlan {
        val plan = DownloadPlan.of(engine.need(region, kinds), space.availableBytes(), network.current(), prefs.wifiOnly.value)
        when (plan) {
            DownloadPlan.Start -> enqueue(region, kinds, allowMetered = false)
            is DownloadPlan.AskMobileData -> _prompt.value = DownloadPrompt.MobileData(region, kinds, plan.downloadBytes)
            is DownloadPlan.NoSpace -> _prompt.value = DownloadPrompt.NoSpace(region, plan.verdict)
            DownloadPlan.UpToDate -> Unit
        }
        return plan
    }

    /** The answer to [DownloadPrompt.MobileData]: download now on mobile data, or queue it until Wi-Fi. */
    fun answerMobileData(useMobileData: Boolean) {
        val p = _prompt.value as? DownloadPrompt.MobileData ?: return
        _prompt.value = null
        enqueue(p.region, p.kinds, allowMetered = useMobileData)
    }

    fun dismissPrompt() {
        _prompt.value = null
    }

    /** A queued download waiting for Wi-Fi: use mobile data after all. */
    fun useMobileData(id: String) = engine.allowMetered(id)

    fun retry(id: String) {
        val job = engine.jobs.value[id] ?: return
        engine.dismiss(id)
        // Mobile data was already allowed for this download: do not ask again.
        if (job.allowMetered) enqueue(job.region, job.kinds, allowMetered = true) else request(job.region, job.kinds)
    }

    fun dismiss(id: String) = engine.dismiss(id)

    fun cancel(id: String) {
        scope.launch { engine.cancel(id) }
    }

    fun cancelAll() {
        scope.launch { engine.cancelAll() }
    }

    private fun enqueue(region: RegionPack, kinds: Set<PackKind>, allowMetered: Boolean) {
        when (val r = engine.enqueue(region, kinds, allowMetered)) {
            EnqueueResult.Queued, EnqueueResult.AlreadyQueued -> DownloadService.start(app)
            is EnqueueResult.NotEnoughSpace -> _prompt.value = DownloadPrompt.NoSpace(region, r.verdict)
            EnqueueResult.UpToDate -> Unit
        }
    }

    companion object {
        @Volatile private var instance: RegionDownloads? = null

        fun get(app: OrbitApp): RegionDownloads =
            instance ?: synchronized(this) { instance ?: RegionDownloads(app).also { instance = it } }
    }
}
