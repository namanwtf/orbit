package org.orbitmaps.app.places

import org.orbitmaps.app.search.PlaceIndex
import java.util.Locale

/**
 * Turns the answers waiting on this phone ("Help improve the map", places/MapQuestions [QueuedAnswer])
 * into a standard osmChange 0.6 document the user can review in an OpenStreetMap editor (JOSM, Level0) or
 * share. Plain Kotlin, unit-tested: no I/O, no Android, no network. Writing the file and offering it to the
 * share sheet is places/OsmChangeExport; this object only builds the text, and nothing here is sent
 * anywhere by itself.
 *
 * ## Why created nodes, not modified ones
 * Orbit's offline region files keep no OpenStreetMap element ids — the same reason an answer is sent as a
 * note that names and points at the place, not an edit (see places/MapQuestions). An osmChange `<modify>`
 * needs the target element's id and version, which Orbit does not have, so this document cannot honestly
 * modify the place already on the map. Instead each answer becomes a `<create>` of a new node at the
 * place's position carrying the answered tag(s) and a `fixme` that names the place and asks a mapper to
 * merge it into the existing one. The document is therefore a REVIEW DRAFT: it is not meant to be uploaded
 * as it stands, and [OsmChangeUploader] is a deliberately empty seam (below), never a silent upload.
 *
 * Only answers that carry a machine-usable tag ([MapQuestions.tags] non-empty) are included: an answer
 * written in free words (opening hours in prose, a cuisine that is not a plain word list) has no tag to
 * put on a node, so it stays a note only and is left out of the export.
 */
object OsmChange {
    /** The app that wrote the file. Neutral: no version, no device (as tracks/GpxWriter). */
    const val GENERATOR = "Orbit"

    const val VERSION = "0.6"

    /** The explanation shown before the user exports: this is a draft to review, not an upload. */
    const val EXPORT_NOTICE = "Export the waiting answers as an OpenStreetMap change file (.osc) to review in an " +
        "OpenStreetMap editor such as JOSM. Nothing is sent: the file stays on this phone until you share it, and " +
        "every change is marked for a mapper to check and merge before it ever reaches the map."

    /** The `fixme` every created node carries, so a mapper never uploads it blindly. */
    fun fixme(place: QuestionPlace): String {
        val kind = PlaceIndex.KIND_LABEL[place.kind]?.lowercase(Locale.ROOT)
        val name = MapQuestions.clean(place.name).take(120)
        val what = if (kind == null) "the place" else "the $kind"
        return "Orbit survey: merge into $what \u201C$name\u201D already on the map. Check before you upload."
    }

    /** The answers that carry at least one OpenStreetMap tag, so a node can be created for them. */
    fun exportable(items: List<QueuedAnswer>): List<QueuedAnswer> = items.filter { MapQuestions.tags(it.answer).isNotEmpty() }

    /** How many waiting answers an export would hold (the rest stay notes only). */
    fun exportableCount(items: List<QueuedAnswer>): Int = exportable(items).size

    /**
     * The osmChange 0.6 document for [items] (only the exportable ones). Every created node has a negative
     * id (so editors treat it as new), `version="0"`, the place's position, the answered tag(s) and a
     * `fixme`. When nothing is exportable the document is a well-formed, empty changeset.
     */
    fun document(items: List<QueuedAnswer>): String {
        val exportable = exportable(items)
        val sb = StringBuilder(exportable.size * 160 + 128)
        sb.append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        sb.append("""<osmChange version="$VERSION" generator="${attr(GENERATOR)}">""").append('\n')
        if (exportable.isEmpty()) {
            sb.append("</osmChange>").append('\n')
            return sb.toString()
        }
        sb.append("  <create>").append('\n')
        exportable.forEachIndexed { i, q ->
            val id = -(i + 1)
            sb.append("""    <node id="$id" version="0" lat="${MapNotes.coordinate(q.place.lat)}" lon="${MapNotes.coordinate(q.place.lon)}">""").append('\n')
            for ((k, v) in MapQuestions.tags(q.answer)) {
                sb.append("""      <tag k="${attr(k)}" v="${attr(v)}"/>""").append('\n')
            }
            sb.append("""      <tag k="fixme" v="${attr(fixme(q.place))}"/>""").append('\n')
            sb.append("    </node>").append('\n')
        }
        sb.append("  </create>").append('\n')
        sb.append("</osmChange>").append('\n')
        return sb.toString()
    }

    /** A dated file name for the export, e.g. `orbit-osm-changes-2027-01-01.osc`. */
    fun fileName(dateStamp: String): String = "orbit-osm-changes-$dateStamp.osc"

    /**
     * [s] escaped for an XML attribute. Characters XML 1.0 does not allow at all (control characters other
     * than tab and line breaks, U+FFFE/U+FFFF, half of a broken surrogate pair) are left out, so an odd
     * place name can never break the document (mirrors tracks/GpxWriter.escape).
     */
    internal fun attr(s: String): String {
        val sb = StringBuilder(s.length + 8)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '&' -> sb.append("&amp;")
                c == '<' -> sb.append("&lt;")
                c == '>' -> sb.append("&gt;")
                c == '"' -> sb.append("&quot;")
                c == '\'' -> sb.append("&apos;")
                Character.isHighSurrogate(c) && i + 1 < s.length && Character.isLowSurrogate(s[i + 1]) -> {
                    sb.append(c).append(s[i + 1])
                    i++
                }
                Character.isSurrogate(c) -> Unit
                c < ' ' && c != '\t' && c != '\n' && c != '\r' -> Unit
                c == '\uFFFE' || c == '\uFFFF' -> Unit
                else -> sb.append(c)
            }
            i++
        }
        return sb.toString()
    }
}

/**
 * The seam for uploading an osmChange document to OpenStreetMap under the user's own account. Left
 * unimplemented on purpose: a real upload needs an OSM OAuth 2.0 access token (the user signing in and
 * authorising Orbit), a changeset opened with `PUT /api/0.6/changeset/create`, the document sent with
 * `POST /api/0.6/changeset/{id}/upload`, then the changeset closed — none of which Orbit does today. Until
 * that exists, [NoUploadConfigured] is wired in: the user exports the document and reviews it in an
 * OpenStreetMap editor, and nothing is ever sent silently. This is a deliberate placeholder, not a faked
 * upload.
 *
 * TODO(osm-oauth): implement an OkHttp-backed uploader once OSM OAuth 2.0 sign-in exists. It must
 *   1. require an explicit, per-upload opt-in (privacy-first: never upload in the background);
 *   2. carry the user's own token, never a shared app secret; and
 *   3. surface the changeset id/url so the user sees exactly what went to the public map.
 */
fun interface OsmChangeUploader {
    /** Upload [document]; never performs a silent or background request. */
    fun upload(document: String): OsmUploadResult
}

sealed interface OsmUploadResult {
    /** Uploaded under the user's account; [changesetUrl] when the server told which changeset. */
    data class Done(val changesetUrl: String?) : OsmUploadResult

    /** The upload was attempted but refused or failed. */
    data class Failed(val message: String) : OsmUploadResult

    /** No uploader is wired in: the user exports and reviews the document instead. */
    data object NotConfigured : OsmUploadResult
}

/** The uploader wired in until OSM OAuth exists: it uploads nothing and says so. */
object NoUploadConfigured : OsmChangeUploader {
    const val MESSAGE = "Direct upload to OpenStreetMap is not set up. Export the changes and open them in an " +
        "OpenStreetMap editor to review and upload them yourself."

    override fun upload(document: String): OsmUploadResult = OsmUploadResult.NotConfigured
}
