package org.orbitmaps.app.places

import android.content.Context
import org.orbitmaps.app.OrbitApp

/**
 * The answers waiting to be sent and the questions already answered or dismissed, in a preferences file of
 * their own on the phone only (no backup: data_extraction_rules); Android's "Clear data" removes them.
 */
class PrefsAnswerStore(context: Context) : AnswerStore {
    private val prefs = context.applicationContext.getSharedPreferences("orbit_map_questions", Context.MODE_PRIVATE)

    override fun readQueue(): String? = prefs.getString(QUEUE, null)

    override fun writeQueue(json: String) {
        prefs.edit().putString(QUEUE, json).apply()
    }

    override fun readAsked(): String? = prefs.getString(ASKED, null)

    override fun writeAsked(json: String) {
        prefs.edit().putString(ASKED, json).apply()
    }

    private companion object {
        const val QUEUE = "queue"
        const val ASKED = "asked"
    }
}

/** The process-wide sender behind the place card's question line and Settings › Help improve the map. */
object MapAnswers {
    @Volatile private var instance: MapAnswerSender? = null

    fun get(app: OrbitApp): MapAnswerSender =
        instance ?: synchronized(this) {
            instance ?: MapAnswerSender(OkHttpNoteTransport(app.http), PrefsAnswerStore(app), privateMode = { app.settings.value.privateMode }).also { instance = it }
        }
}
