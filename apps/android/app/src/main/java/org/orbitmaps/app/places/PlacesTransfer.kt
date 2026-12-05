package org.orbitmaps.app.places

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/** What the Saved places page shows about a running or finished import. */
sealed interface TransferUi {
    data class Working(val label: String, val done: Int, val total: Int) : TransferUi

    /** A Google Takeout import finished: what was found, and every place that could not be placed. */
    data class TakeoutDone(val report: TakeoutReport) : TransferUi
}

class TakeoutReport(
    val total: Int,
    val added: Int,
    /** Already saved at that spot: only given the list (and note). */
    val merged: Int,
    val fromFile: Int,
    val fromLink: Int,
    val fromSearch: Int,
    val lists: List<String>,
    val unresolved: List<TakeoutItem>,
    val skippedFiles: List<String>,
)

/**
 * Takeout import, backup export and backup import for the Saved places page:
 * the Storage Access Framework files the user picks are read and written here
 * (no storage permission), parsed by [TakeoutParser] / [PlacesExchange] and
 * merged into the [book] as one change. No network: the only lookup is the
 * offline [search] of the installed regions.
 */
class PlacesTransfer(
    private val context: Context,
    private val scope: CoroutineScope,
    private val book: PlacesBook,
    private val search: suspend (String) -> List<NamedPoint>,
    private val say: (String) -> Unit,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val state = MutableStateFlow<TransferUi?>(null)
    val ui: StateFlow<TransferUi?> = state.asStateFlow()
    private var job: Job? = null

    fun dismiss() {
        if (state.value !is TransferUi.Working) state.value = null
    }

    private fun displayName(uri: Uri): String {
        val fromProvider = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
        return fromProvider ?: uri.lastPathSegment ?: "file"
    }

    /** Google Takeout files (json, csv or the export's zip), read and placed offline. */
    fun importTakeout(uris: List<Uri>) {
        if (uris.isEmpty() || state.value is TransferUi.Working) return
        state.value = TransferUi.Working("Reading the files…", 0, 0)
        job = scope.launch {
            val report = runCatching {
                val files = withContext(io) {
                    uris.flatMap { u ->
                        val input = context.contentResolver.openInputStream(u) ?: throw java.io.IOException("Cannot open ${displayName(u)}")
                        input.use { TakeoutParser.load(displayName(u), it) }
                    }
                }
                val parsed = withContext(io) { TakeoutParser.parse(files) }
                val resolved = TakeoutParser.resolve(parsed.items, search) { done, total ->
                    state.value = TransferUi.Working("Finding places on the map…", done, total)
                }
                val merge = book.transact { d ->
                    val r = PlacesMerge.apply(d, resolved.items, emptyList(), clock()) { UUID.randomUUID().toString() }
                    r.data to r
                }
                TakeoutReport(
                    total = parsed.items.size, added = merge.added, merged = merge.merged,
                    fromFile = resolved.counts[TakeoutSource.FILE_POSITION] ?: 0,
                    fromLink = resolved.counts[TakeoutSource.LINK] ?: 0,
                    fromSearch = resolved.counts[TakeoutSource.NAME_SEARCH] ?: 0,
                    lists = resolved.lists, unresolved = resolved.unresolved, skippedFiles = parsed.skippedFiles,
                )
            }
            report.onSuccess { state.value = TransferUi.TakeoutDone(it) }.onFailure {
                state.value = null
                say("Orbit could not read those files: ${it.message ?: "unknown error"}.")
            }
        }
    }

    /** Writes every saved place to [uri] as GeoJSON or GPX. */
    fun exportBackup(uri: Uri, gpx: Boolean) {
        val data = book.data.value
        scope.launch {
            val ok = withContext(io) {
                runCatching {
                    val text = if (gpx) PlacesExchange.gpx(data) else PlacesExchange.geoJson(data)
                    context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray(Charsets.UTF_8)) } ?: error("Cannot write the file")
                }.isSuccess
            }
            say(if (ok) "Saved ${data.saved.size} places to the file." else "Orbit could not write the file.")
        }
    }

    /** Orbit's own backup (GeoJSON) or GPX waypoints, merged into the saved places. */
    fun importBackup(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch {
            val parsed = withContext(io) {
                uris.mapNotNull { u ->
                    runCatching {
                        context.contentResolver.openInputStream(u)?.use { TakeoutParser.load(displayName(u), it) }
                    }.getOrNull()?.flatMap { f -> listOfNotNull(PlacesExchange.parse(f.bytes)) }
                }.flatten()
            }
            if (parsed.isEmpty()) {
                say("Orbit found no places in that file.")
                return@launch
            }
            val r = book.transact { d ->
                val m = PlacesMerge.apply(d, parsed.flatMap { it.items }, parsed.flatMap { it.lists }, clock()) { UUID.randomUUID().toString() }
                m.data to m
            }
            val added = r.added
            val merged = r.merged
            val skipped = parsed.sumOf { it.skipped }
            say("Imported $added places" + (if (merged > 0) ", $merged were already saved" else "") + (if (skipped > 0) ", $skipped had no position" else "") + ".")
        }
    }
}
