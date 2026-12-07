package org.orbitmaps.app.packs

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

/**
 * A question or refusal before a download starts. It can follow a tap
 * anywhere (Download in Offline regions, Retry on the first-start card), so
 * one host shows it: the Offline regions screen while it is open, the main
 * screen otherwise (ui/FirstRun.kt, DownloadPromptHost).
 */
sealed interface DownloadPrompt {
    val region: RegionPack

    data class MobileData(override val region: RegionPack, val kinds: Set<PackKind>, val downloadBytes: Long) : DownloadPrompt

    data class NoSpace(override val region: RegionPack, val verdict: StorageVerdict.NotEnough) : DownloadPrompt {
        val message: String get() = StorageCheck.message(region.name, verdict, PackDownloads::formatSize)
    }
}

/**
 * What the Offline regions screen shows next to each region, read from the
 * disk off the main thread ([DownloadRequests.sizes]).
 *
 * @property freeBytes free storage where packs are stored (StatFs); null until read.
 * @property needs per region id: what downloading it (or its update) would fetch and store.
 * @property onDisk per stored region id: bytes it takes on the phone.
 */
data class PackSizes(
    val freeBytes: Long? = null,
    val needs: Map<String, SpaceNeed> = emptyMap(),
    val onDisk: Map<String, Long> = emptyMap(),
) {
    companion object {
        val UNKNOWN = PackSizes()
    }
}

/**
 * The checks between a tap on Download (or Update, Retry, "Use mobile data")
 * and the queue: storage first, then the Wi-Fi rule ([DownloadPlan]). They
 * read the disk (region.json, partial files, StatFs), so they run on [io],
 * never on the caller's (main) thread; the outcome arrives as state:
 * [prompt] for a question or a refusal, the engine's jobs once queued, and
 * [checking] in between. Plain Kotlin, unit-tested on the JVM.
 */
class DownloadRequests(
    val engine: PackDownloads,
    private val store: PackStore,
    private val space: FreeSpace,
    private val network: NetworkWatch,
    private val wifiOnly: () -> Boolean,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** Downloads above this many bytes ask before using mobile data with "Wi-Fi only" on (tests use a small value). */
    private val largeBytes: Long = NetworkRule.LARGE_DOWNLOAD_BYTES,
    /** A download was queued (starts the foreground service on the phone). */
    private val onQueued: () -> Unit = {},
) {
    private val _prompt = MutableStateFlow<DownloadPrompt?>(null)
    val prompt: StateFlow<DownloadPrompt?> = _prompt.asStateFlow()

    private val _checking = MutableStateFlow<Set<String>>(emptySet())

    /** Region ids whose storage and network checks are running (the Download button waits). */
    val checking: StateFlow<Set<String>> = _checking.asStateFlow()

    /**
     * Download or update [region]: refused with a message when the phone
     * lacks the space, a question first when it would use mobile data for a
     * large download with "Wi-Fi only" on, else queued. Returns at once.
     * A superseded region (split into smaller ones, [Supersession]) that is
     * not installed is never downloaded: nothing is queued. Without [kinds]:
     * the default ones, plus terrain when the phone has it ([PackDownloads.kindsFor]).
     */
    fun request(region: RegionPack, kinds: Set<PackKind>? = null): Job = scope.launch {
        _checking.update { it + region.id }
        try {
            withContext(io) {
                if (region.superseded && store.installed(region.id) == null) return@withContext
                requestNow(region, kinds ?: engine.kindsFor(region))
            }
        } finally {
            _checking.update { it - region.id }
        }
    }

    private fun requestNow(region: RegionPack, kinds: Set<PackKind>): DownloadPlan {
        val plan = DownloadPlan.of(engine.need(region, kinds), space.availableBytes(), network.current(), wifiOnly(), largeBytes)
        when (plan) {
            // UpToDate too: a stopped first download whose files are all verified only needs finishing.
            DownloadPlan.Start, DownloadPlan.UpToDate -> enqueueNow(region, kinds, allowMetered = false)
            is DownloadPlan.AskMobileData -> _prompt.value = DownloadPrompt.MobileData(region, kinds, plan.downloadBytes)
            is DownloadPlan.NoSpace -> _prompt.value = DownloadPrompt.NoSpace(region, plan.verdict)
        }
        return plan
    }

    /**
     * "Update all": queue every region of [regions] that has changed files,
     * one after the other, without a question per region. Large updates on
     * mobile data with "Wi-Fi only" on wait for Wi-Fi (each row offers "Use
     * mobile data"), so one tap never spends a lot of mobile data. A region
     * that does not fit is refused with the usual message, the others go on.
     * A superseded region is skipped: it is replaced, never re-downloaded.
     * Without [kinds], each region's update includes its terrain when the
     * phone has it, as the update check counts it. Returns at once; the
     * checks run on [io].
     */
    fun requestAll(regions: List<RegionPack>, kinds: Set<PackKind>? = null): Job = scope.launch {
        val ids = regions.map { it.id }.toSet()
        _checking.update { it + ids }
        try {
            withContext(io) {
                for (region in regions) {
                    if (region.superseded) continue
                    val k = kinds ?: engine.kindsFor(region)
                    if (engine.need(region, k).isEmpty) continue
                    enqueueNow(region, k, allowMetered = false)
                }
            }
        } finally {
            _checking.update { it - ids }
        }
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

    /**
     * Try a failed download again; it continues where it stopped (verified files are kept). [current] is the
     * region as the region list has it now: the job holds the entry from when it was queued, and a region
     * republished since (same version, new files) would fetch files the server no longer has, or fail their
     * checks, with it. Without [current] (the list could not be read), the job's entry is used.
     */
    fun retry(id: String, current: RegionPack? = null) {
        val job = engine.jobs.value[id] ?: return
        val region = current?.takeIf { it.id == id } ?: job.region
        engine.dismiss(id)
        // Mobile data was already allowed for this download: do not ask again.
        if (job.allowMetered) enqueue(region, job.kinds, allowMetered = true) else request(region, job.kinds)
    }

    private fun enqueue(region: RegionPack, kinds: Set<PackKind>, allowMetered: Boolean): Job = scope.launch {
        _checking.update { it + region.id }
        try {
            withContext(io) { enqueueNow(region, kinds, allowMetered) }
        } finally {
            _checking.update { it - region.id }
        }
    }

    private fun enqueueNow(region: RegionPack, kinds: Set<PackKind>, allowMetered: Boolean) {
        when (val r = engine.enqueue(region, kinds, allowMetered)) {
            EnqueueResult.Queued, EnqueueResult.AlreadyQueued -> onQueued()
            is EnqueueResult.NotEnoughSpace -> _prompt.value = DownloadPrompt.NoSpace(region, r.verdict)
            EnqueueResult.UpToDate -> Unit
        }
    }

    /**
     * Sizes for the Offline regions screen: free storage, what each of
     * [regions] would download, and what each of [stored] takes. Reads the
     * disk on [io]: once for the whole list, so a world manifest with a
     * thousand regions costs one directory listing, plus a look at the few
     * regions that have a folder on the phone.
     */
    suspend fun sizes(regions: List<RegionPack>, stored: List<InstalledRegion>): PackSizes = withContext(io) {
        val onPhone = store.directory.list()?.toHashSet().orEmpty()
        PackSizes(
            freeBytes = space.availableBytes(),
            needs = regions.associate { it.id to if (it.id in onPhone) engine.need(it) else StorageCheck.need(it, PackKind.DEFAULT, null) },
            onDisk = stored.associate { it.pack.id to it.bytesOnDisk() },
        )
    }

    /** Installed and incomplete regions, read on [io]. */
    suspend fun regionsOnDisk(): Pair<List<InstalledRegion>, List<InstalledRegion>> = withContext(io) {
        val all = store.stored()
        all.filter { it.complete } to all.filter { !it.complete }
    }
}
