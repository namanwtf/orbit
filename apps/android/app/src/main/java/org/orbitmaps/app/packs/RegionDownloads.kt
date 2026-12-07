package org.orbitmaps.app.packs

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.orbitmaps.app.OrbitApp
import org.orbitmaps.app.service.DownloadService
import org.orbitmaps.app.settings.DownloadPrefs

/**
 * Region downloads for the whole process: the queue ([engine]), the Wi-Fi
 * and storage checks before a download starts ([request], run off the main
 * thread by [DownloadRequests]), and the foreground service that keeps the
 * queue alive when the app is left ([DownloadService], started with the
 * first download, stopping itself when the queue is empty or every download
 * only waits for a network, started again when one can run). Created on first
 * use.
 */
class RegionDownloads private constructor(private val app: OrbitApp) {
    val prefs = DownloadPrefs(app)
    private val network = ConnectivityNetworkWatch(app)
    private val space = StatFsSpace { app.packs.directory }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val engine = PackDownloads(
        store = app.packs,
        scope = scope,
        network = network,
        space = space,
        baseUrl = { app.settings.value.packsBaseUrl },
        wifiOnly = { prefs.wifiOnly.value },
    )

    private val requests = DownloadRequests(
        engine = engine,
        store = app.packs,
        space = space,
        network = network,
        wifiOnly = { prefs.wifiOnly.value },
        scope = scope,
        onQueued = { DownloadService.start(app) },
    )

    init {
        // An update the app was closed in the middle of can leave the older map next to the new one.
        scope.launch(Dispatchers.IO) { engine.sweep() }
        // The service stops while every download only waits for a network; it comes back when one can run.
        // (The wait itself is the queue's network callback, in this process: no service needed for it.)
        scope.launch {
            engine.jobs.map { PackDownloads.needsForeground(it.values) }.distinctUntilChanged().collect { active ->
                if (active) DownloadService.start(app)
            }
        }
    }

    /** The pending question or refusal; collected by the main screen and the Offline regions screen, one shows it. */
    val prompt: StateFlow<DownloadPrompt?> = requests.prompt

    /** Regions whose download checks are running (between the tap and the queue). */
    val checking: StateFlow<Set<String>> = requests.checking

    /** Free storage, download sizes and sizes on the phone for the Offline regions screen (disk I/O off the main thread). */
    suspend fun sizes(regions: List<RegionPack>, stored: List<InstalledRegion>): PackSizes = requests.sizes(regions, stored)

    /** Installed regions and incomplete first downloads, read off the main thread. */
    suspend fun regionsOnDisk(): Pair<List<InstalledRegion>, List<InstalledRegion>> = requests.regionsOnDisk()

    /**
     * Download or update [region]: refused with a message when the phone
     * lacks the space, a question first when it would use mobile data for a
     * large download with "Wi-Fi only" on, else queued. Returns at once; the
     * checks read the disk on Dispatchers.IO.
     */
    fun request(region: RegionPack, kinds: Set<PackKind>? = null) {
        requests.request(region, kinds)
    }

    /** "Update all": queue the changed files of every region in [regions] (see [DownloadRequests.requestAll]). */
    fun requestAll(regions: List<RegionPack>) {
        requests.requestAll(regions)
    }

    /** The answer to [DownloadPrompt.MobileData]: download now on mobile data, or queue it until Wi-Fi. */
    fun answerMobileData(useMobileData: Boolean) = requests.answerMobileData(useMobileData)

    fun dismissPrompt() = requests.dismissPrompt()

    /** A queued download waiting for Wi-Fi: use mobile data after all. */
    fun useMobileData(id: String) = engine.allowMetered(id)

    /** Continue a failed download where it stopped, with the files [current] (the region list's entry now) names. */
    fun retry(id: String, current: RegionPack? = null) = requests.retry(id, current)

    fun dismiss(id: String) = engine.dismiss(id)

    /** Stop a download and delete what it left: all of a new region, only the unfinished files of an update. */
    fun cancel(id: String) {
        scope.launch { engine.cancel(id) }
    }

    fun cancelAll() {
        scope.launch { engine.cancelAll() }
    }

    companion object {
        @Volatile private var instance: RegionDownloads? = null

        fun get(app: OrbitApp): RegionDownloads =
            instance ?: synchronized(this) { instance ?: RegionDownloads(app).also { instance = it } }
    }
}
