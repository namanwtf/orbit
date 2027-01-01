package org.orbitmaps.app.nav

/**
 * A downloadable on-device neural voice model (nav/NeuralSpeechEngine speaks from it). English
 * first; other languages are added as more [entries] once their models are published.
 *
 * The model is fetched ahead of time, exactly like a region pack (nav/NeuralVoiceStore): one
 * compressed archive is downloaded, its SHA-256 checked, then it is unpacked into the model
 * directory. Readiness is "the files the engine needs are on disk" ([isInstalled]). No weights are
 * ever bundled in the app (the archive is large and has its own licence); the app ships only this
 * descriptor and downloads the bytes on request.
 *
 * A neural TTS model is a small set of files — the ONNX weights, the token table, and (for the
 * phonemiser) a data directory. [requiredFiles] names the ones that must be present for the engine
 * to start; [files] names everything the archive unpacks (what a clean-up deletes).
 */
data class NeuralVoiceModel(
    /** Stable id, also the sub-directory the model unpacks into (filesDir/voices/<id>/). */
    val id: String,
    /** Shown in Settings, e.g. "English (US)". */
    val displayName: String,
    /** BCP-47 language tag the model speaks, e.g. "en-US". */
    val language: String,
    /** The archive's file name at the base URL (see [NeuralVoiceConfig.archiveUrl]). */
    val archiveFileName: String,
    /** Lowercase hex SHA-256 of the archive, verified after download. */
    val archiveSha256: String,
    /** Compressed download size in bytes (for the size shown before downloading and the storage check). */
    val downloadBytes: Long,
    /** Unpacked size in bytes (for the storage check). */
    val installedBytes: Long,
    /** The ONNX weights file, relative to the model directory. */
    val modelFile: String,
    /** The token table, relative to the model directory. */
    val tokensFile: String,
    /** The phonemiser data directory, relative to the model directory, or null when the model needs none. */
    val dataDir: String?,
) {
    /** Files that must be on disk for the engine to start. */
    fun requiredFiles(): List<String> = listOfNotNull(modelFile, tokensFile)

    /**
     * True when every required file is present. [exists] is asked for each path relative to the
     * model directory (disk I/O lives in the caller, so this stays pure and testable).
     */
    fun isInstalled(exists: (relativePath: String) -> Boolean): Boolean = requiredFiles().all(exists)

    companion object {
        /**
         * English (US), first language. A VITS-style model: ONNX weights, a token table and an
         * espeak-ng data directory for phonemisation.
         *
         * TODO: publish the archive and fill in its real SHA-256 and byte sizes. Until then the
         * checksum is blank, which [NeuralVoiceStore] treats as "not publishable yet" so it refuses
         * to install (better than trusting an unverified download). The placeholder sizes are only
         * used for the pre-download storage estimate.
         */
        val EN_US = NeuralVoiceModel(
            id = "en-us-neural",
            displayName = "English (US)",
            language = "en-US",
            archiveFileName = "en-us-neural.zip",
            archiveSha256 = "", // TODO: real SHA-256 once the archive is published.
            downloadBytes = 30_000_000L, // TODO: real size.
            installedBytes = 90_000_000L, // TODO: real size.
            modelFile = "model.onnx",
            tokensFile = "tokens.txt",
            dataDir = "espeak-ng-data",
        )

        /** Every model the app knows how to download. English first; more languages are added here. */
        val entries: List<NeuralVoiceModel> = listOf(EN_US)

        /** The model for a BCP-47 language tag (prefix match on the language subtag), or null when none fits. */
        fun forLanguage(tag: String): NeuralVoiceModel? {
            val lang = tag.substringBefore('-').lowercase()
            return entries.firstOrNull { it.language.substringBefore('-').lowercase() == lang }
        }

        fun byId(id: String?): NeuralVoiceModel? = entries.firstOrNull { it.id == id }
    }
}

/**
 * Where neural voice models are downloaded from. A config constant, like the pack and tile URLs in
 * settings/Settings, so it can be pointed at a self-hosted mirror.
 *
 * TODO: this points at the project's release assets by analogy with the pack feed. Confirm the real
 * host / release tag the voice archives are published under before shipping the neural voice; until
 * then [NeuralVoiceModel.EN_US] has no checksum and will not install.
 */
object NeuralVoiceConfig {
    /** Base URL the model archives live under (a trailing slash is added if missing by [archiveUrl]). */
    const val MODELS_BASE_URL = "https://github.com/namanwtf/orbit/releases/download/voices-latest/"

    /** The full URL of a model's archive. */
    fun archiveUrl(model: NeuralVoiceModel, baseUrl: String = MODELS_BASE_URL): String {
        val base = if (baseUrl.endsWith("/")) baseUrl else "$baseUrl/"
        return base + model.archiveFileName
    }

    /** A model is publishable (has a real, verifiable archive) once its checksum is filled in. */
    fun isPublished(model: NeuralVoiceModel): Boolean = model.archiveSha256.length == 64
}

/**
 * When the neural voice model may be downloaded. Pure, so it is unit-tested. The battery/offline
 * rule is firm: the model is fetched ahead of time like a region pack, never while a drive is in
 * progress (no network during navigation), and never in Private mode by itself — a download is only
 * ever an action the user explicitly started.
 */
object NeuralVoiceDownloadGate {
    /**
     * @param navigating a trip or free drive is in progress (the foreground drive is using the radio
     *   sparingly and must not compete with a model download).
     * @param userInitiated the user tapped "Download voice" (the only way a model download starts).
     */
    fun mayDownloadNow(navigating: Boolean, userInitiated: Boolean): Boolean = userInitiated && !navigating

    /** A short reason a download cannot start now, or null when it may. */
    fun blockedReason(navigating: Boolean, userInitiated: Boolean): String? = when {
        !userInitiated -> "Voice models are only downloaded when you ask."
        navigating -> "The voice downloads after your drive, to keep navigation smooth."
        else -> null
    }
}
