package org.orbitmaps.app.privacy

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * The "Went online" log: in memory, plus one small file in the app's private
 * storage (`files/went-online.jsonl`, one JSON line per entry, see
 * [WentOnline.encode]) so it survives a restart. Never sent, never backed up
 * (the backup rules exclude every file). Bounded to [WentOnline.MAX_ENTRIES]
 * entries and [WentOnline.MAX_AGE_MS].
 *
 * Writes are cheap: a request only updates the list in memory; the file is
 * rewritten (through a temporary file, no fsync) once, [flushDelayMs] after
 * the first request of a burst, on [io]. No timer runs while nothing goes
 * online. In Private mode entries are kept in memory only.
 */
class WentOnlineStore(
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = System::currentTimeMillis,
    private val flushDelayMs: Long = FLUSH_DELAY_MS,
) {
    private val lock = Any()
    private val fileLock = Any()
    private val state = MutableStateFlow<List<OnlineEntry>>(emptyList())

    /** Oldest first. */
    val entries: StateFlow<List<OnlineEntry>> = state.asStateFlow()

    /** Set once the file has been read; until then nothing is written, so an unread file is never replaced. */
    @Volatile
    private var file: File? = null

    /** Until [attach], entries are not written (as in Private mode). */
    @Volatile
    private var privateMode: () -> Boolean = { true }

    private val flushQueued = AtomicBoolean(false)
    private val clears = AtomicInteger(0)

    /** Reads [target] (on [io]) and from then on keeps the log there, except in [privateMode]. */
    fun attach(target: File, privateMode: () -> Boolean) {
        this.privateMode = privateMode
        val generation = clears.get()
        scope.launch(io) {
            val loaded = synchronized(fileLock) {
                runCatching { if (target.isFile) WentOnline.parse(target.readText(Charsets.UTF_8)) else emptyList() }.getOrDefault(emptyList())
            }
            val merged = synchronized(lock) {
                // Cleared while reading: what was read is gone.
                val base = if (clears.get() == generation) loaded else emptyList()
                WentOnline.prune(base + state.value, now()).also { state.value = it }
            }
            file = target
            if (merged.filter { it.kept } != loaded) scheduleFlush()
        }
    }

    /** One request that went online. Called from the HTTP clients' threads. */
    fun record(host: String?, purpose: OnlinePurpose, bytes: Long, ok: Boolean) {
        val entry = OnlineEntry(
            timeMs = now(),
            host = WentOnline.cleanHost(host) ?: UNKNOWN_HOST,
            purpose = purpose,
            bytes = bytes.coerceAtLeast(0L),
            ok = ok,
            kept = !privateMode(),
        )
        synchronized(lock) { state.value = WentOnline.add(state.value, entry) }
        if (entry.kept) scheduleFlush()
    }

    /** Empties the log, in memory and on the phone. */
    fun clear() {
        clears.incrementAndGet()
        synchronized(lock) { state.value = emptyList() }
        scope.launch(io) { synchronized(fileLock) { file?.let { runCatching { it.delete() } } } }
    }

    /** Writes the kept entries now (blocking; on [io] in the app). Nothing before the file was read. */
    fun flushNow() {
        val target = file ?: return
        synchronized(fileLock) {
            val text = WentOnline.encodeAll(state.value)
            runCatching {
                if (text.isEmpty()) {
                    target.delete()
                } else {
                    target.parentFile?.mkdirs()
                    val tmp = File(target.parentFile, target.name + ".tmp")
                    tmp.writeText(text, Charsets.UTF_8)
                    if (!tmp.renameTo(target)) {
                        target.delete()
                        tmp.renameTo(target)
                    }
                }
            }
        }
    }

    private fun scheduleFlush() {
        if (!flushQueued.compareAndSet(false, true)) return
        scope.launch(io) {
            delay(flushDelayMs)
            flushQueued.set(false)
            flushNow()
        }
    }

    companion object {
        const val FLUSH_DELAY_MS = 5_000L
        const val UNKNOWN_HOST = "unknown"
    }
}

/** The app's one [WentOnlineStore], fed by the HTTP clients (see [WentOnlineRecorder]). */
object WentOnlineLog {
    const val FILE_NAME = "went-online.jsonl"

    val store = WentOnlineStore(CoroutineScope(SupervisorJob() + Dispatchers.IO))

    /** Called once from OrbitApp.onCreate: the log file in [filesDir], memory only while [privateMode]. */
    fun install(filesDir: File, privateMode: () -> Boolean) = store.attach(File(filesDir, FILE_NAME), privateMode)

    fun record(host: String?, purpose: OnlinePurpose, bytes: Long, ok: Boolean) = store.record(host, purpose, bytes, ok)
}
