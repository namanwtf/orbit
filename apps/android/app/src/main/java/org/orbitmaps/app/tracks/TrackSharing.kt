package org.orbitmaps.app.tracks

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

/**
 * Exports a [Track] to a GPX file in the app's cache and offers it to the
 * share sheet, the same way a place is shared (places/PlaceShare): no web link
 * and no server — the file leaves the phone only through the app the user picks
 * to share with. The file is handed over through Orbit's own [FileProvider]
 * (authority `<id>.tracks`, declared in the manifest), so the receiving app
 * reads it through a content URI it is granted, never a world-readable path.
 */
object TrackSharing {
    const val MIME = "application/gpx+xml"
    private const val DIR = "tracks"

    /** Writes [track] to a cache file and returns the share chooser intent, or null if writing failed. */
    fun shareIntent(context: Context, track: Track): Intent? {
        val file = write(context, track) ?: return null
        val uri = runCatching { FileProvider.getUriForFile(context, "${context.packageName}.tracks", file) }.getOrNull() ?: return null
        val send = Intent(Intent.ACTION_SEND)
            .setType(MIME)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, track.name)
            .putExtra(Intent.EXTRA_TITLE, GpxWriter.fileName(track))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return Intent.createChooser(send, "Share track")
            // Orbit opens shared GPX itself; offering it here would only re-import the same track.
            .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(context, "org.orbitmaps.app.MainActivity")))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /**
     * The GPX bytes for [track] written to `cache/tracks/<name>.gpx`. Earlier exports are deleted
     * first, so a copy of a track shared before (perhaps deleted since) does not stay in the cache.
     */
    private fun write(context: Context, track: Track): File? = runCatching {
        val dir = File(context.cacheDir, DIR).apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, GpxWriter.fileName(track))
        file.writeText(GpxWriter.toGpx(track), Charsets.UTF_8)
        file
    }.getOrNull()
}
