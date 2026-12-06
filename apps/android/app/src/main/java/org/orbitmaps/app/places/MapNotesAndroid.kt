package org.orbitmaps.app.places

import android.content.Context
import okhttp3.OkHttpClient
import org.orbitmaps.app.OrbitApp
import java.util.concurrent.TimeUnit

/** The one request of [MapNotes.request], made with OkHttp (no cookie jar, no interceptors: the client has none). */
class OkHttpNoteTransport(http: OkHttpClient) : NoteTransport {
    private val client = http.newBuilder().callTimeout(30, TimeUnit.SECONDS).build()

    override fun post(request: NoteRequest): NoteResponse =
        client.newCall(request.toOkHttp()).execute().use { NoteResponse(it.code, it.body.string().take(4000)) }
}

/** Reports waiting to be sent, in a preferences file of their own, on the phone only. */
class PrefsNoteStore(context: Context) : NoteStore {
    private val prefs = context.applicationContext.getSharedPreferences("orbit_map_notes", Context.MODE_PRIVATE)

    override fun read(): String? = prefs.getString(KEY, null)

    override fun write(json: String) {
        prefs.edit().putString(KEY, json).apply()
    }

    private companion object {
        const val KEY = "queue"
    }
}

/** The process-wide sender behind the "Report a problem" sheet and the waiting-reports row in Settings. */
object MapNoteSender {
    @Volatile private var instance: NoteSender? = null

    fun get(app: OrbitApp): NoteSender =
        instance ?: synchronized(this) { instance ?: NoteSender(OkHttpNoteTransport(app.http), PrefsNoteStore(app), privateMode = { app.settings.value.privateMode }).also { instance = it } }
}
