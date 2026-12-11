package org.orbitmaps.app.nav

/**
 * When the speech engine is bound, for each [SoundMode]. Pure, so it is unit-tested; the engine
 * (nav/NavigationEngine) does what it says through nav/VoiceBinding.
 *
 * - Voice: bound ahead of a trip (as before), so the first turn prompt is not late, and kept for the
 *   trip. Off a trip the app frees it when it leaves the screen (AppViewModel.releaseVoiceInBackground).
 * - Alerts only: never bound ahead and never kept for a trip. An alert with no engine bound binds one,
 *   is held until it is ready (nav/VoiceBinding.notice) and said; [ALERT_LINGER_MS] after the last
 *   alert, with nothing left to say, the engine is freed again. A camera and an average-speed check
 *   a few seconds apart share one binding.
 * - Mute: nothing is said, so nothing is bound; leaving Voice for Mute or Alerts only mid-trip frees
 *   the engine the trip bound.
 *
 * Audio focus is never held either: each run of speech asks for transient, ducking focus and gives
 * it back when done (nav/VoiceOutput), and so does each tone (nav/ToneFocus).
 */
object VoiceLifecycle {
    enum class Change { NONE, BIND, FREE }

    /** How long an engine bound for an alert stays after the last one, for the next alert close behind. */
    const val ALERT_LINGER_MS = 20_000L

    /** Bind ahead of a trip, a free drive or "Directions"? Only when turn prompts will be spoken. */
    fun bindAhead(mode: SoundMode): Boolean = mode.holdsVoice

    /**
     * The mode went from [from] to [to]. Into Voice while a route is guided ([routeActive]): bind now, so
     * the next turn prompt is said (one that comes first is held, nav/VoiceBinding). Out of Voice with
     * an engine [bound]: free it (what it was saying is stopped first).
     */
    fun onModeChange(from: SoundMode, to: SoundMode, routeActive: Boolean, bound: Boolean): Change = when {
        from == to -> Change.NONE
        to.holdsVoice && routeActive && !bound -> Change.BIND
        !to.holdsVoice && bound -> Change.FREE
        else -> Change.NONE
    }

    enum class AfterAlert { FREE, WAIT, KEEP }

    /**
     * The linger after an alert ran out: [AfterAlert.KEEP] when Voice now keeps the engine for a route
     * being guided (it is the trip's from here on), [AfterAlert.WAIT] another linger while something is
     * still being said, else [AfterAlert.FREE].
     */
    fun afterAlert(mode: SoundMode, routeActive: Boolean, speaking: Boolean): AfterAlert = when {
        mode.holdsVoice && routeActive -> AfterAlert.KEEP
        speaking -> AfterAlert.WAIT
        else -> AfterAlert.FREE
    }
}
