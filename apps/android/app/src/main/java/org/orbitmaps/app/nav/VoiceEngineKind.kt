package org.orbitmaps.app.nav

/**
 * Which speech engine says the spoken guidance:
 *
 * - [PLATFORM]: the device's own text-to-speech (what every install has used so far). Always
 *   available, needs no download, and is the default and the fallback.
 * - [NEURAL]: an on-device neural voice (nav/NeuralSpeechEngine) that reads from a downloaded
 *   voice model. More natural, fully offline, but only usable once its model is downloaded and the
 *   engine initialises; until then guidance falls back to [PLATFORM] with nothing lost.
 *
 * The choice is kept in the settings (Settings › Voice & sound). Choosing [NEURAL] never risks
 * silence: [VoiceEngineChoice] decides per prompt which engine actually speaks, and only lets the
 * neural one through when its model is ready and it has not failed.
 */
enum class VoiceEngineKind(
    /** The name shown in Settings. Neutral wording. */
    val label: String,
    /** The stored id (kept stable across builds). */
    val id: String,
) {
    PLATFORM("Standard", "platform"),
    NEURAL("Natural (offline)", "neural");

    companion object {
        /** The default and the fallback: the device's own voice, which is always there. */
        val DEFAULT = PLATFORM

        /** The stored id back to a kind; an unknown or missing value is the [DEFAULT]. */
        fun read(stored: String?): VoiceEngineKind = entries.firstOrNull { it.id == stored } ?: DEFAULT
    }
}

/**
 * Decides, from the user's preference and the neural engine's state, which speech engine actually
 * speaks, and whether the neural model should be fetched. Pure, so it is unit-tested; the engine
 * (nav/NavigationEngine, nav/NeuralVoice) does what it says.
 *
 * The rule, in one line: speak with [VoiceEngineKind.NEURAL] only when the user asked for it AND its
 * model is downloaded AND the engine has not failed to initialise; otherwise speak with
 * [VoiceEngineKind.PLATFORM]. Falling back is silent — the user still hears every prompt.
 */
object VoiceEngineChoice {
    /** Why the neural voice is not the one speaking, for logs and (optionally) a settings hint. */
    enum class Fallback {
        /** No fallback: the neural voice is active and speaking. */
        NONE,

        /** The user prefers the device voice, so the neural one was never asked for. */
        NOT_PREFERRED,

        /** The neural voice is preferred but its model is not downloaded yet. */
        MODEL_MISSING,

        /** The neural voice is preferred and its model is present, but the engine failed to start. */
        INIT_FAILED,
    }

    /**
     * The engine that should speak now.
     *
     * @param preference what the user chose in Settings.
     * @param modelReady the neural model is downloaded and its files are present ([NeuralVoiceModel.isInstalled]).
     * @param neuralFailed the neural engine has already failed to initialise this session.
     */
    fun active(preference: VoiceEngineKind, modelReady: Boolean, neuralFailed: Boolean): VoiceEngineKind =
        if (preference == VoiceEngineKind.NEURAL && modelReady && !neuralFailed) VoiceEngineKind.NEURAL else VoiceEngineKind.PLATFORM

    /** True when the neural engine is the one that should speak now. */
    fun usesNeural(preference: VoiceEngineKind, modelReady: Boolean, neuralFailed: Boolean): Boolean =
        active(preference, modelReady, neuralFailed) == VoiceEngineKind.NEURAL

    /** Why the platform voice is speaking instead of the neural one (or [Fallback.NONE] when neural is active). */
    fun fallback(preference: VoiceEngineKind, modelReady: Boolean, neuralFailed: Boolean): Fallback = when {
        preference != VoiceEngineKind.NEURAL -> Fallback.NOT_PREFERRED
        !modelReady -> Fallback.MODEL_MISSING
        neuralFailed -> Fallback.INIT_FAILED
        else -> Fallback.NONE
    }

    /**
     * Whether the neural engine is worth initialising when the voice is bound: only when the user
     * prefers it, its model is present, and it has not already failed this session. Saves loading a
     * heavy model that would never be used.
     */
    fun shouldInitNeural(preference: VoiceEngineKind, modelReady: Boolean, neuralFailed: Boolean): Boolean =
        preference == VoiceEngineKind.NEURAL && modelReady && !neuralFailed

    /**
     * Whether the neural model should be downloaded: the user prefers the neural voice and its model
     * is not installed yet. A missing model is the one thing the user can fix, so this drives the
     * "Download voice" affordance.
     */
    fun shouldFetchModel(preference: VoiceEngineKind, modelInstalled: Boolean): Boolean =
        preference == VoiceEngineKind.NEURAL && !modelInstalled
}
