package org.orbitmaps.app.packs

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable

/** The phone's default network: what it is now and, while collected, every change. */
interface NetworkWatch {
    fun current(): NetworkKind

    /** Emits the current kind first, then each change. Collected only while a download waits or runs. */
    fun changes(): Flow<NetworkKind>
}

/** Free bytes where region packs are stored (StatFs on the phone). */
fun interface FreeSpace {
    fun availableBytes(): Long
}

enum class DownloadStatus {
    QUEUED,
    RUNNING,
    WAITING_FOR_NETWORK,
    WAITING_FOR_WIFI,
    RETRYING,
    FAILED,
}

/** One requested region download, as the Offline regions screen and the notification show it. */
data class DownloadJob(
    val region: RegionPack,
    val kinds: Set<PackKind>,
    /** The user chose to use mobile data for this download (asked once, when it was requested). */
    val allowMetered: Boolean,
    /** Whether the region was installed when the download was requested (an update). */
    val update: Boolean,
    val downloadBytes: Long,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val doneBytes: Long = 0,
    /** Failed attempts so far. */
    val attempt: Int = 0,
    /** Why it failed (FAILED) or what went wrong last (RETRYING). */
    val message: String? = null,
) {
    val id: String get() = region.id

    val fraction: Float get() = if (downloadBytes > 0) (doneBytes.toFloat() / downloadBytes).coerceIn(0f, 1f) else 0f

    /** Still queued, running or waiting (not failed). */
    val pending: Boolean get() = status != DownloadStatus.FAILED
}

sealed interface DownloadEvent {
    data class Installed(val region: InstalledRegion, val update: Boolean) : DownloadEvent

    data class Failed(val region: RegionPack, val message: String) : DownloadEvent

    /** Cancelled by the user; [freedBytes] of partial files were deleted. */
    data class Cancelled(val region: RegionPack, val freedBytes: Long) : DownloadEvent
}

/** What [PackDownloads.enqueue] did. */
sealed interface EnqueueResult {
    data object Queued : EnqueueResult

    data object AlreadyQueued : EnqueueResult

    data object UpToDate : EnqueueResult

    data class NotEnoughSpace(val verdict: StorageVerdict.NotEnough) : EnqueueResult
}

/**
 * The download queue for region packs, process-wide (a foreground service
 * keeps the process alive while it runs). One region downloads at a time, in
 * the order requested, so the first region is usable as soon as possible.
 *
 * Each attempt waits for a network the Wi-Fi rule allows ([NetworkRule]),
 * checks free storage ([StorageCheck]), then lets [PackStore.install] fetch,
 * resume and verify the files. Failures are retried with [backoff]; while the
 * network is gone, the download waits for it without counting attempts.
 * Plain Kotlin (no Android types), unit-tested with a fake network and clock.
 */
class PackDownloads(
    private val store: PackStore,
    private val scope: CoroutineScope,
    private val network: NetworkWatch,
    private val space: FreeSpace,
    private val baseUrl: () -> String,
    private val wifiOnly: () -> Boolean,
    private val backoff: Backoff = Backoff(),
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    /** Downloads above this many bytes wait for Wi-Fi when [wifiOnly] (tests use a small value). */
    private val largeBytes: Long = NetworkRule.LARGE_DOWNLOAD_BYTES,
) {
    private val _jobs = MutableStateFlow<Map<String, DownloadJob>>(emptyMap())

    /** Requested downloads in queue order (the running one first). */
    val jobs: StateFlow<Map<String, DownloadJob>> = _jobs.asStateFlow()

    private val _events = MutableSharedFlow<DownloadEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<DownloadEvent> = _events.asSharedFlow()

    private val lock = Any()
    private var worker: Job? = null
    private var current: Pair<String, Job>? = null

    /** True while any download is queued, running or waiting. */
    val busy: Boolean get() = _jobs.value.values.any { it.pending }

    /** The space [region] needs and what the phone has, for the sizes shown before downloading. */
    fun need(region: RegionPack, kinds: Set<PackKind> = PackKind.DEFAULT): SpaceNeed =
        StorageCheck.need(region, kinds, store.stored(region.id), store.partialBytes(region.id))

    fun check(region: RegionPack, kinds: Set<PackKind> = PackKind.DEFAULT): StorageVerdict =
        StorageCheck.check(need(region, kinds), space.availableBytes())

    /**
     * Queue [kinds] of [region]. Refuses when the phone lacks the space
     * (with margin) or nothing changed. [allowMetered]: the user agreed to
     * use mobile data for it.
     */
    fun enqueue(region: RegionPack, kinds: Set<PackKind> = PackKind.DEFAULT, allowMetered: Boolean = false): EnqueueResult {
        synchronized(lock) {
            val existing = _jobs.value[region.id]
            if (existing != null && existing.pending) {
                if (allowMetered && !existing.allowMetered) _jobs.update { it + (region.id to existing.copy(allowMetered = true)) }
                return EnqueueResult.AlreadyQueued
            }
            // A stopped first download (incomplete) continues: its verified files are not fetched again,
            // but it is still a new region (a cancel removes all of it).
            val stored = store.stored(region.id)
            val need = StorageCheck.need(region, kinds, stored, store.partialBytes(region.id))
            // (Every file verified but not yet marked complete, e.g. stopped just before: install only finishes it.)
            if (need.isEmpty && stored?.complete != false) return EnqueueResult.UpToDate
            val verdict = StorageCheck.check(need, space.availableBytes())
            if (verdict is StorageVerdict.NotEnough) return EnqueueResult.NotEnoughSpace(verdict)
            val job = DownloadJob(region, kinds, allowMetered, update = stored?.complete == true, downloadBytes = need.downloadBytes)
            // A failed entry for the same region is replaced (and moves to the end of the queue).
            _jobs.update { (it - region.id) + (region.id to job) }
            ensureWorker()
            return EnqueueResult.Queued
        }
    }

    /** Try a failed download again, with the same choices. */
    fun retry(id: String): EnqueueResult {
        val job = _jobs.value[id]?.takeIf { it.status == DownloadStatus.FAILED } ?: return EnqueueResult.AlreadyQueued
        return enqueue(job.region, job.kinds, job.allowMetered)
    }

    /** Let a waiting download use mobile data after all. */
    fun allowMetered(id: String) {
        _jobs.update { m -> m[id]?.let { m + (id to it.copy(allowMetered = true)) } ?: m }
    }

    /** Forget a failed download (its partial files stay for a later resume). */
    fun dismiss(id: String) {
        _jobs.update { m -> if (m[id]?.status == DownloadStatus.FAILED) m - id else m }
    }

    /**
     * Stop and forget the download of [id] and delete its partial files: all
     * of a new region, only the unfinished files of an update. Suspends until
     * the files are gone.
     */
    suspend fun cancel(id: String) {
        val (job, running) = synchronized(lock) {
            val job = _jobs.value[id] ?: return
            _jobs.update { it - id }
            job to current?.takeIf { it.first == id }?.second
        }
        running?.cancelAndJoinQuietly()
        val freed = withContext(kotlinx.coroutines.Dispatchers.IO) { store.discardPartial(id, wasInstalled = job.update) }
        _events.tryEmit(DownloadEvent.Cancelled(job.region, freed))
    }

    suspend fun cancelAll() {
        for (id in _jobs.value.keys.toList()) cancel(id)
    }

    private fun ensureWorker() {
        if (worker?.isActive == true) return
        worker = scope.launch {
            while (true) {
                val next = synchronized(lock) {
                    val job = _jobs.value.values.firstOrNull { it.status != DownloadStatus.FAILED }
                    if (job == null) {
                        worker = null
                        null
                    } else {
                        val run = scope.launch {
                            try {
                                process(job.id)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                // Anything unexpected (e.g. the network service refusing a callback): stop this one, keep the queue going.
                                fail(job.id, describe(e))
                            }
                        }
                        current = job.id to run
                        run
                    }
                } ?: break
                next.join()
                synchronized(lock) { current = null }
            }
        }
    }

    private fun job(id: String): DownloadJob? = _jobs.value[id]

    private fun set(id: String, change: (DownloadJob) -> DownloadJob) {
        _jobs.update { m -> m[id]?.let { m + (id to change(it)) } ?: m }
    }

    private suspend fun process(id: String) {
        var integrity = 0
        while (true) {
            awaitNetwork(id) ?: return
            val job = job(id) ?: return
            // The phone may have filled up since the download was queued.
            val verdict = StorageCheck.check(StorageCheck.need(job.region, job.kinds, store.stored(id), store.partialBytes(id)), space.availableBytes())
            if (verdict is StorageVerdict.NotEnough) {
                fail(id, StorageCheck.message(job.region.name, verdict, ::formatSize))
                return
            }
            set(id) { it.copy(status = DownloadStatus.RUNNING, message = null) }
            var shownPermille = -1L
            try {
                val installed = store.install(baseUrl(), job.region, job.kinds) { done, total ->
                    val permille = if (total > 0) done * 1000 / total else 0
                    if (permille != shownPermille) {
                        shownPermille = permille
                        set(id) { it.copy(doneBytes = done, downloadBytes = total) }
                    }
                }
                // The event first: the service stops once the queue is empty and still has to see it.
                val delivered = _events.tryEmit(DownloadEvent.Installed(installed, job.update))
                android.util.Log.i("OrbitPacks", "installed ${job.region.id} (event delivered: $delivered, listeners: ${_events.subscriptionCount.value})")
                synchronized(lock) { _jobs.update { it - id } }
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val attempt = (job(id)?.attempt ?: 0) + 1
                if (e is PackIntegrityException) integrity++
                val why = describe(e)
                if (network.current() == NetworkKind.NONE && Backoff.isTransient(e)) {
                    // The network went away: wait for it (next loop) without using up an attempt.
                    set(id) { it.copy(message = why) }
                    continue
                }
                set(id) { it.copy(attempt = attempt) }
                if (!backoff.shouldRetry(attempt, e, integrity)) {
                    fail(id, why)
                    return
                }
                set(id) { it.copy(status = DownloadStatus.RETRYING, attempt = attempt, message = why) }
                sleep(backoff.delayMs(attempt))
            }
        }
    }

    /** Wait until the Wi-Fi rule lets [id] run; null when it was cancelled meanwhile. */
    private suspend fun awaitNetwork(id: String): DownloadJob? {
        fun decision(kind: NetworkKind): NetworkDecision {
            val j = job(id) ?: return NetworkDecision.START
            // The whole download counts (a large region does not become "small" halfway through).
            return NetworkRule.canRun(kind, j.downloadBytes, wifiOnly(), j.allowMetered, largeBytes)
        }
        val now = decision(network.current())
        if (now != NetworkDecision.START) {
            set(id) {
                it.copy(status = if (now == NetworkDecision.WAIT_FOR_NETWORK) DownloadStatus.WAITING_FOR_NETWORK else DownloadStatus.WAITING_FOR_WIFI)
            }
            // Re-evaluated on every change, and when the user allows mobile data (jobs change).
            kotlinx.coroutines.flow.combine(network.changes(), _jobs) { kind, _ -> kind }.first { kind ->
                val d = decision(kind)
                if (d != NetworkDecision.START && job(id) != null) {
                    val status = if (d == NetworkDecision.WAIT_FOR_NETWORK) DownloadStatus.WAITING_FOR_NETWORK else DownloadStatus.WAITING_FOR_WIFI
                    if (job(id)?.status != status) set(id) { it.copy(status = status) }
                }
                d == NetworkDecision.START
            }
        }
        return job(id)
    }

    private fun fail(id: String, message: String) {
        val job = job(id) ?: return
        _events.tryEmit(DownloadEvent.Failed(job.region, message))
        set(id) { it.copy(status = DownloadStatus.FAILED, message = message) }
    }

    companion object {
        /** A short, plain reason for the region list and the notification. */
        fun describe(e: Throwable): String = when {
            Backoff.isOutOfSpace(e) -> "The phone ran out of storage"
            e is PackHttpException && e.code == 404 -> "A file of this region is missing on the server (HTTP 404)"
            e is PackHttpException -> "The server answered HTTP ${e.code}"
            e is PackIntegrityException -> "A downloaded file did not match its checksum"
            e is java.net.UnknownHostException -> "Could not reach the pack server"
            e is java.net.SocketTimeoutException -> "The connection timed out"
            e is java.io.IOException -> "The connection was interrupted"
            else -> e.message ?: e.javaClass.simpleName
        }

        /** Same style as the Offline regions screen ("26.7 MB"). */
        fun formatSize(bytes: Long): String = when {
            bytes >= 1_000_000_000 -> String.format(java.util.Locale.ROOT, "%.2f GB", bytes / 1e9)
            bytes >= 1_000_000 -> String.format(java.util.Locale.ROOT, "%.1f MB", bytes / 1e6)
            bytes >= 1_000 -> String.format(java.util.Locale.ROOT, "%.0f kB", bytes / 1e3)
            else -> "$bytes B"
        }
    }
}

private suspend fun Job.cancelAndJoinQuietly() {
    cancel()
    withContext(NonCancellable) { join() }
}
