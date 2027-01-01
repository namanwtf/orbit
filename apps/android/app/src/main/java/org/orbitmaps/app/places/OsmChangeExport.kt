package org.orbitmaps.app.places

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Exports the answers waiting on this phone (places/MapQuestions) to an osmChange file in the app's cache
 * and offers it to the share sheet, the same way a track is shared (tracks/TrackSharing): no web link and
 * no server. The file leaves the phone only through the app the user picks, read through a granted content
 * URI (Orbit's own [FileProvider], authority `<id>.quests`, declared in the manifest), never a
 * world-readable path. Nothing is uploaded: the user exports a draft to review in an OpenStreetMap editor.
 */
object OsmChangeExport {
    const val MIME = "application/xml"
    private const val DIR = "quests"

    /**
     * Writes the exportable answers in [items] to a cache `.osc` file and returns the share chooser
     * intent, or null when there is nothing to export or the file could not be written.
     */
    fun shareIntent(context: Context, items: List<QueuedAnswer>): Intent? {
        if (OsmChange.exportableCount(items) == 0) return null
        val file = write(context, OsmChange.document(items)) ?: return null
        val uri = runCatching { FileProvider.getUriForFile(context, "${context.packageName}.quests", file) }.getOrNull() ?: return null
        val send = Intent(Intent.ACTION_SEND)
            .setType(MIME)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_TITLE, file.name)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return Intent.createChooser(send, "Export map changes")
            // Orbit is not an OpenStreetMap editor; offering itself here would do nothing useful.
            .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(context, "org.orbitmaps.app.MainActivity")))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /**
     * The osmChange bytes written to `cache/quests/orbit-osm-changes-<date>.osc`. Earlier exports are
     * deleted first, so a draft shared before (perhaps since sent or deleted) does not stay in the cache.
     */
    private fun write(context: Context, xml: String): File? = runCatching {
        val dir = File(context.cacheDir, DIR).apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date())
        val file = File(dir, OsmChange.fileName(stamp))
        file.writeText(xml, Charsets.UTF_8)
        file
    }.getOrNull()
}
