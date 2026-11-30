package org.orbitmaps.app.tracks

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat

/**
 * Reads a shared or opened GPX/KML file into text, on the phone and from the
 * file's own bytes only. Decides whether an intent is a track from its MIME
 * type or the file name's extension, following how the app already handles
 * `geo:`/map-link intents (MainActivity), then the pure [TrackParser] turns the
 * text into tracks. Nothing is fetched.
 */
object TrackImport {
    private val EXTENSIONS = listOf(".gpx", ".kml")
    private val MIME_TYPES = setOf(
        "application/gpx+xml",
        "application/vnd.google-earth.kml+xml",
        "application/xml",
        "text/xml",
    )

    /** The URI an ACTION_VIEW or ACTION_SEND intent points at, if any. */
    fun uriOf(intent: Intent): Uri? = when (intent.action) {
        Intent.ACTION_VIEW -> intent.data
        Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        else -> null
    }

    /** Whether [intent] looks like a GPX/KML file Orbit should import. */
    fun isTrack(context: Context, intent: Intent): Boolean {
        val type = intent.type ?: context.contentResolver.getType(uriOf(intent) ?: return false)
        if (type != null && type.lowercase() in MIME_TYPES) return true
        return hasTrackExtension(context, uriOf(intent))
    }

    private fun hasTrackExtension(context: Context, uri: Uri?): Boolean {
        val name = displayName(context, uri)?.lowercase() ?: uri?.lastPathSegment?.lowercase() ?: return false
        return EXTENSIONS.any { name.endsWith(it) }
    }

    /** The file's text (up to [TrackParser.MAX_BYTES]), or null when it cannot be read. */
    fun read(context: Context, intent: Intent): String? {
        val uri = uriOf(intent) ?: return null
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                var total = 0
                while (total <= TrackParser.MAX_BYTES) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    total += n
                }
                if (out.size() == 0) null else String(out.toByteArray(), Charsets.UTF_8)
            }
        }.getOrNull()
    }

    private fun displayName(context: Context, uri: Uri?): String? {
        if (uri == null) return null
        return runCatching {
            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }
}
