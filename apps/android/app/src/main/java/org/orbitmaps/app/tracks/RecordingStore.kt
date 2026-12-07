package org.orbitmaps.app.tracks

import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * The recording in progress (or stopped and not yet saved), so it survives
 * Orbit being closed, swiped away or the phone switching off: one small JSON
 * file next to the tracks (`files/tracks/recording.json`), in the app's private
 * files, never backed up or sent.
 *
 * It is written only at boundaries ([TracksBook]: after enough new points and
 * time ([shouldWrite]), when Orbit leaves the screen, on Stop), never per fix, and deleted
 * when the recording is saved or discarded. Writes are atomic like
 * [TracksStore]'s: the new content goes to `recording.json.tmp`, is flushed to
 * disk (fsync), then renamed over `recording.json`, so a crash leaves the old
 * or the new copy. Reading never throws: a damaged file reads as no recording.
 *
 * ```json
 * {"version": 1, "state": "recording", "startedAt": 1764300000000,
 *  "points": [{"lat": 52.37, "lon": 4.89, "ele": 3.1, "t": 1764300000000}]}
 * ```
 *
 * Not thread-safe; [TracksBook] calls it from one writer at a time.
 */
class RecordingStore(private val dir: File) {
    val file: File get() = File(dir, FILE)
    private val tmp: File get() = File(dir, "$FILE.tmp")

    /** The stored recording, or null when there is none (or it cannot be read). */
    fun load(): Recording? {
        val main = read(file)
        tmp.delete()
        if (main == null) file.delete()
        return main
    }

    @Throws(IOException::class)
    fun write(r: Recording) {
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Could not create ${dir.path}")
        val bytes = encode(r).toByteArray(Charsets.UTF_8)
        FileOutputStream(tmp).use { out ->
            out.write(bytes)
            out.flush()
            out.fd.sync()
        }
        try {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /** No recording any more (saved or discarded): the file goes. */
    @Throws(IOException::class)
    fun clear() {
        tmp.delete()
        if (file.exists() && !file.delete()) throw IOException("Could not delete ${file.path}")
    }

    private fun read(f: File): Recording? {
        if (!f.isFile) return null
        return runCatching { decode(f.readText(Charsets.UTF_8)) }.getOrNull()
    }

    companion object {
        const val FILE = "recording.json"
        const val VERSION = 1

        /** Written again after at least this many newly kept points (about 2–5 minutes of driving or walking). */
        const val EVERY_POINTS = 30

        /** And no sooner than this after the last write (a long drive is not rewritten every half minute). */
        const val MIN_GAP_MS = 5 * 60_000L

        /**
         * Whether the recording is written again while it captures: [newPoints] kept since the last
         * write, [totalPoints] in all, [sinceWriteMs] since the last write. Both must hold: at least
         * max([everyPoints], a tenth of the recording) new points, and [minGapMs] gone by (a clock
         * that went backwards counts as gone by). Stop, pause and Orbit leaving the screen always write.
         */
        fun shouldWrite(
            newPoints: Int,
            totalPoints: Int,
            sinceWriteMs: Long,
            everyPoints: Int = EVERY_POINTS,
            minGapMs: Long = MIN_GAP_MS,
        ): Boolean {
            if (newPoints < maxOf(everyPoints, totalPoints / 10)) return false
            return sinceWriteMs < 0 || sinceWriteMs >= minGapMs
        }

        fun encode(r: Recording): String = JSONObject()
            .put("version", VERSION)
            .put("state", if (r.state == RecordState.RECORDING) "recording" else "stopped")
            .put("startedAt", r.startedAt)
            .put("points", TracksJson.encodePoints(r.points))
            .toString()

        /**
         * A stored recording comes back stopped and marked [Recording.restored]: nothing captured
         * while Orbit was closed, and the user chooses to continue or save it. Null for a file with
         * no usable point, or one that is not a recording at all.
         */
        fun decode(text: String): Recording? {
            val o = JSONObject(text)
            if (!o.has("points")) return null
            val points = TracksJson.points(o.optJSONArray("points"))
            if (points.isEmpty()) return null
            return Recording(RecordState.STOPPED, o.optLong("startedAt", 0L), points, restored = true)
        }

        /** True when [r] is already in [data] as a saved track (saved just before Orbit closed). */
        fun alreadySaved(r: Recording, data: TracksData): Boolean =
            data.tracks.any { it.createdAt == r.startedAt && it.points == r.points }
    }
}
