package org.orbitmaps.app.tracks

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat

/**
 * Reads a shared or opened GPX/KML file's bytes, on the phone and from the
 * file's own bytes only. Decides whether an intent is a track from its MIME
 * type or the file name's extension, following how the app already handles
 * `geo:`/map-link intents (MainActivity), then the pure [TrackParser] turns the
 * bytes into tracks. Nothing is fetched.
 *
 * Only a `content://` Uri is read (a file another app hands over through
 * Android's content providers). A `file://` path, or any other scheme, is
 * refused with [REFUSED]: a path is opened with Orbit's own rights, so another
 * app could otherwise make Orbit read a file in Orbit's private storage.
 */
object TrackImport {
    private val EXTENSIONS = listOf(".gpx", ".kml")
    private val MIME_TYPES = setOf(
        "application/gpx+xml",
        "application/vnd.google-earth.kml+xml",
        "application/xml",
        "text/xml",
    )

    /** What to do with an opened or shared intent. */
    enum class Verdict { NOT_A_TRACK, TRACK, REFUSED }

    /** Shown when a track arrives as a file path instead of a shared file. */
    const val REFUSED = "Orbit could not open that file this way. Share it to Orbit from your Files app instead."

    /** Only `content://` Uris are read. */
    fun isReadableScheme(scheme: String?): Boolean = scheme.equals("content", ignoreCase = true)

    /**
     * Whether an intent whose Uri is not `content://` ([scheme]) looks like a
     * track, by its MIME [type] or the file name at the end of its [path], so it
     * is refused with a message instead of being read. A `geo:` or web map link
     * is not a track and goes on to the link handling.
     */
    fun refused(scheme: String?, type: String?, path: String?): Boolean {
        if (isReadableScheme(scheme)) return false
        if (type != null && type.lowercase() in MIME_TYPES) return true
        val name = path?.substringAfterLast('/')?.lowercase() ?: return false
        return EXTENSIONS.any { name.endsWith(it) }
    }

    /**
     * Whether [check] would ask a content provider (the file's type or name) for [intent]: a
     * `content://` Uri. Such a check runs off the main thread, since a slow provider would stall it.
     */
    fun asksProvider(intent: Intent): Boolean = isReadableScheme(uriOf(intent)?.scheme)

    /** [Verdict] for an ACTION_VIEW or ACTION_SEND [intent]. */
    fun check(context: Context, intent: Intent): Verdict {
        val uri = uriOf(intent)
        if (uri != null && !isReadableScheme(uri.scheme)) {
            return if (refused(uri.scheme, intent.type, uri.path)) Verdict.REFUSED else Verdict.NOT_A_TRACK
        }
        return if (isTrack(context, intent)) Verdict.TRACK else Verdict.NOT_A_TRACK
    }

    /** The URI an ACTION_VIEW or ACTION_SEND intent points at, if any. */
    fun uriOf(intent: Intent): Uri? = when (intent.action) {
        Intent.ACTION_VIEW -> intent.data
        Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        else -> null
    }

    /** Whether [intent] looks like a GPX/KML file Orbit should import. */
    private fun isTrack(context: Context, intent: Intent): Boolean {
        val type = intent.type ?: context.contentResolver.getType(uriOf(intent) ?: return false)
        if (type != null && type.lowercase() in MIME_TYPES) return true
        return hasTrackExtension(context, uriOf(intent))
    }

    private fun hasTrackExtension(context: Context, uri: Uri?): Boolean {
        val name = displayName(context, uri)?.lowercase() ?: uri?.lastPathSegment?.lowercase() ?: return false
        return EXTENSIONS.any { name.endsWith(it) }
    }

    /**
     * The file's bytes (up to just past [TrackParser.MAX_BYTES], which the parser
     * then refuses), or null when it cannot be read. Not decoded here: the parser
     * reads the encoding the file declares (UTF-16, ISO-8859-1...).
     */
    fun read(context: Context, intent: Intent): ByteArray? {
        val uri = uriOf(intent)?.takeIf { isReadableScheme(it.scheme) } ?: return null
        return runCatching { context.contentResolver.openInputStream(uri)?.use(::readCapped) }.getOrNull()
    }

    /** At most [TrackParser.MAX_BYTES] and one buffer of [input]; null for an empty stream. */
    fun readCapped(input: java.io.InputStream): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0
        while (total <= TrackParser.MAX_BYTES) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            total += n
        }
        return if (out.size() == 0) null else out.toByteArray()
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
