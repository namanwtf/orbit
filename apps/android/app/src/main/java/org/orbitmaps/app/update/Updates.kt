package org.orbitmaps.app.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.orbitmaps.app.BuildConfig
import org.orbitmaps.app.OrbitApp
import org.orbitmaps.app.settings.OnlineAccess
import org.orbitmaps.app.settings.SettingsStore
import java.io.File
import java.io.IOException

enum class UpdatePhase { IDLE, CHECKING, DOWNLOADING, READY, INSTALLING }

/** A newer build: update.json and, when there is one for this phone's CPU, its APK. */
data class UpdateOffer(val manifest: UpdateManifest, val abi: String?, val apk: ApkEntry?)

data class UpdateUi(
    /** This build has the updater (every release build); everything below is hidden otherwise. */
    val built: Boolean = false,
    val installedCode: Int = 0,
    val offer: UpdateOffer? = null,
    /** "Later" was tapped for this versionCode (and every older one). */
    val laterCode: Int = 0,
    val phase: UpdatePhase = UpdatePhase.IDLE,
    val doneBytes: Long = 0,
    val lastCheckMs: Long = 0,
    /** The result of the last Check now, for Settings. */
    val status: String? = null,
    /** What went wrong with the download or install, for the update dialog. */
    val error: String? = null,
    val dialog: Boolean = false,
    /** Android's "install unknown apps" permission is missing: the dialog explains it and opens Settings. */
    val needsPermission: Boolean = false,
) {
    val bannerWanted: Boolean get() = built && UpdatePolicy.showBanner(offer?.manifest?.versionCode, installedCode, laterCode)
}

/**
 * The in-app updater of release builds (official and test channel), process-wide. At app start and whenever
 * the app comes to the foreground ([onForeground]) it asks [UpdatePolicy]
 * whether a check is due (at most once a day, "Check for updates" on, not in
 * Private mode, not while navigating) and then GETs update.json. A newer
 * versionCode becomes an [UpdateOffer]: the map's banner and the Settings row.
 * Update downloads this phone's APK into the cache, checks its size and
 * SHA-256, and hands it to the system installer ([ApkInstaller]).
 *
 * Kept on the phone in its own preferences file: the time of the last check,
 * the offer, and the version "Later" was tapped for. A finished, checked APK
 * is kept while it is still the version on offer (so it installs after a
 * restart without a second download); it and any other download are deleted
 * once the offer changes or the installed build is as new.
 */
class Updates private constructor(private val app: Context, private val settings: SettingsStore, private val client: UpdateClient) {
    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val dir = File(app.cacheDir, DIR)
    private val _ui = MutableStateFlow(UpdateUi(built = BuildConfig.UPDATER, installedCode = INSTALLED_CODE))
    val ui: StateFlow<UpdateUi> = _ui.asStateFlow()

    private var work: Job? = null
    private var ready: File? = null

    /** A PackageInstaller session was committed and will report back ([onInstallResult]). */
    @Volatile private var sessionLive = false

    /** SHA-256 digests of this app's signing certificates (empty when Android did not say), read once. */
    @Volatile private var installedCerts: Set<String> = emptySet()

    /** Checks and downloads: all stopped when Private mode goes on (a download keeps its partial file, as Cancel does). */
    private val online = UpdaterWork(scope)

    init {
        if (BuildConfig.UPDATER) online.stopWhenOn(settings.settings.map { it.privateMode })
    }

    /** Reads the stored state and deletes old downloads, off the main thread; everything else waits for it. */
    private val loaded: Job = scope.launch {
        if (!BuildConfig.UPDATER) return@launch
        val (last, later, offer) = withContext(Dispatchers.IO) {
            installedCerts = runCatching { ApkInstaller.installedCerts(app) }.getOrDefault(emptySet())
            val stored = prefs.getString(K_OFFER, null)?.let { runCatching { UpdateManifest.parse(it) }.getOrNull() }
                ?.takeIf { UpdatePolicy.offerable(it, INSTALLED_CODE, app.packageName, installedCerts) }
            val o = stored?.let(::offerFor)
            prune(o)
            // A download finished before Orbit was closed: ready again once its size and SHA-256 still match.
            ready = o?.apk?.let { apk -> File(dir, UpdatePolicy.apkFileName(o.manifest.versionCode, o.abi!!)).takeIf { complete(apk, it) } }
            if (stored == null) prefs.edit().remove(K_OFFER).apply()
            Triple(prefs.getLong(K_LAST, 0L), prefs.getInt(K_LATER, 0), o)
        }
        _ui.update { it.copy(lastCheckMs = last, laterCode = later, offer = offer, phase = if (ready != null && offer != null) UpdatePhase.READY else it.phase) }
    }

    /** Deletes every file in the update folder but the finished and partial download of [offer] (UpdatePolicy.keptFiles). */
    private fun prune(offer: UpdateOffer?) {
        val keep = UpdatePolicy.keptFiles(offer?.manifest?.versionCode?.takeIf { offer.apk != null }, offer?.abi, INSTALLED_CODE)
        dir.list()?.let { names -> UpdatePolicy.staleFiles(names.toList(), keep).forEach { File(dir, it).delete() } }
    }

    private fun complete(apk: ApkEntry, file: File): Boolean =
        file.isFile && file.length() == apk.bytes && runCatching { UpdateClient.sha256(file) == apk.sha256 }.getOrDefault(false)

    /**
     * App start or back in the foreground. [navigating]: no check during a trip. [firstRunDone]: the
     * first-run onboarding was closed; no check before (Private mode can still be turned on there).
     */
    fun onForeground(navigating: Boolean, firstRunDone: Boolean) {
        if (!BuildConfig.UPDATER) return
        // Back from the fallback installer (it never reports back): Install works again.
        _ui.update { it.copy(phase = UpdatePolicy.settleInstalling(it.phase, sessionLive, ready?.isFile == true)) }
        online.launch {
            loaded.join()
            // Back from Android's "install unknown apps" page.
            if (_ui.value.needsPermission && ApkInstaller.canInstall(app)) _ui.update { it.copy(needsPermission = false) }
            val s = settings.value
            val url = UpdatePolicy.autoCheckUrl(s, OnlineAccess.of(s), BuildConfig.UPDATER, navigating, System.currentTimeMillis(), _ui.value.lastCheckMs, firstRunDone)
                ?: return@launch
            check(url, manual = false)
        }
    }

    /** Settings › Updates › Check now: also with the daily check off; not in Private mode. */
    fun checkNow() {
        online.launch {
            loaded.join()
            val s = settings.value
            when (val gate = UpdatePolicy.manualCheck(s, OnlineAccess.of(s), BuildConfig.UPDATER)) {
                is ManualCheck.Go -> check(gate.url, manual = true)
                ManualCheck.PrivateMode -> _ui.update { it.copy(status = "Private mode is on, so Orbit does not check for updates. Turn it off to check.") }
                ManualCheck.NoServer -> _ui.update { it.copy(status = "No update server is set.") }
                ManualCheck.NotThisBuild -> _ui.update { it.copy(status = "This build is not updated from inside the app.") }
            }
        }
    }

    private suspend fun check(url: String, manual: Boolean) {
        val now = _ui.value
        if (now.phase != UpdatePhase.IDLE && now.phase != UpdatePhase.READY) return
        try {
            checkOnline(url, manual)
        } catch (e: CancellationException) {
            // Stopped (Private mode turned on): no check is in progress any more.
            _ui.update { it.copy(phase = if (it.phase == UpdatePhase.CHECKING) idleOrReady(it) else it.phase, status = if (manual) "Private mode is on, so Orbit does not check for updates. Turn it off to check." else it.status) }
            throw e
        }
    }

    private suspend fun checkOnline(url: String, manual: Boolean) {
        val t = System.currentTimeMillis()
        prefs.edit().putLong(K_LAST, t).apply()
        _ui.update { it.copy(phase = if (it.phase == UpdatePhase.READY) it.phase else UpdatePhase.CHECKING, lastCheckMs = t, status = if (manual) "Checking…" else it.status) }
        val result = runCatching { client.fetchManifest(url) }
        val m = result.getOrNull()
        if (m == null) {
            val e = result.exceptionOrNull()
            if (e is CancellationException) throw e
            _ui.update { it.copy(phase = idleOrReady(it), status = if (manual) "Could not check for updates: ${describe(e)}" else it.status) }
            return
        }
        val installed = INSTALLED_CODE
        val offer = if (UpdatePolicy.offerable(m, installed, app.packageName, installedCerts)) offerFor(m) else null
        val changed = _ui.value.offer?.manifest?.versionCode != offer?.manifest?.versionCode
        withContext(Dispatchers.IO) {
            if (offer != null) prefs.edit().putString(K_OFFER, m.toJson()).apply() else prefs.edit().remove(K_OFFER).apply()
            // A download of the version that was on offer before is not wanted any more.
            if (changed && _ui.value.phase != UpdatePhase.DOWNLOADING) prune(offer)
        }
        _ui.update { u ->
            val sameOffer = u.offer?.manifest?.versionCode == offer?.manifest?.versionCode
            u.copy(
                offer = offer,
                phase = if (sameOffer) idleOrReady(u) else UpdatePhase.IDLE,
                status = when {
                    !manual -> u.status
                    offer == null -> "Orbit is up to date (build $installed)."
                    offer.apk == null -> "Orbit ${m.versionName} is out, but not for this phone's processor (${Build.SUPPORTED_ABIS.joinToString()})."
                    else -> "Update available: Orbit ${m.versionName} (build ${m.versionCode})."
                },
            )
        }
        if (offer == null || _ui.value.phase == UpdatePhase.IDLE) ready = null
    }

    private fun idleOrReady(u: UpdateUi) = if (ready?.isFile == true && u.offer != null) UpdatePhase.READY else UpdatePhase.IDLE

    private fun offerFor(m: UpdateManifest): UpdateOffer {
        val pick = m.apkFor(Build.SUPPORTED_ABIS.toList())
        return UpdateOffer(m, pick?.first, pick?.second)
    }

    /** "Later": no banner for this version; a newer one shows it again. */
    fun later() {
        val code = _ui.value.offer?.manifest?.versionCode ?: return
        prefs.edit().putInt(K_LATER, code).apply()
        _ui.update { it.copy(laterCode = code, dialog = false) }
    }

    fun openDialog() = _ui.update { it.copy(dialog = true, error = null) }

    fun closeDialog() = _ui.update { it.copy(dialog = false) }

    /** Update: download this phone's APK into the cache, with progress, then check it. */
    fun download() {
        val u = _ui.value
        val offer = u.offer ?: return
        val apk = offer.apk ?: return
        if (u.phase == UpdatePhase.DOWNLOADING || u.phase == UpdatePhase.INSTALLING) return
        if (settings.value.privateMode) {
            _ui.update { it.copy(error = "Private mode is on, so Orbit does not download updates. Turn it off to update.") }
            return
        }
        val target = File(dir, UpdatePolicy.apkFileName(offer.manifest.versionCode, offer.abi!!))
        work = online.launch {
            _ui.update { it.copy(phase = UpdatePhase.DOWNLOADING, doneBytes = 0, error = null) }
            try {
                var shown = -1L
                val fetch: suspend (ApkEntry, File) -> File = { entry, file ->
                    val free = withContext(Dispatchers.IO) { dir.mkdirs(); dir.usableSpace }
                    if (free < entry.bytes + MARGIN_BYTES) throw IOException("not enough storage (${UpdatePolicy.megabytes(entry.bytes)} needed)")
                    shown = -1L
                    client.download(entry, file) { done, total ->
                        val step = done * 100 / total
                        if (step != shown) {
                            shown = step
                            _ui.update { it.copy(doneBytes = done) }
                        }
                    }
                }
                // When the file is not the offered one (the test channel's rolling URL) or its link is gone, update.json is read again once.
                val recheck: suspend () -> UpdateManifest? = {
                    val s = settings.value
                    OnlineAccess.of(s).updates?.takeIf { !s.privateMode }?.let { client.fetchManifest(it) }
                }
                val result = UpdateDownload(fetch, recheck) { m ->
                    if (!UpdatePolicy.offerable(m, INSTALLED_CODE, app.packageName, installedCerts)) {
                        null
                    } else {
                        offerFor(m).let { o -> o.apk?.let { a -> a to File(dir, UpdatePolicy.apkFileName(m.versionCode, o.abi!!)) } }
                    }
                }.run(offer.manifest.versionCode, apk, target)
                result.newer?.let { m ->
                    withContext(Dispatchers.IO) { prefs.edit().putString(K_OFFER, m.toJson()).apply() }
                    _ui.update { it.copy(offer = offerFor(m)) }
                }
                ready = result.file
                _ui.update { it.copy(phase = UpdatePhase.READY, doneBytes = result.file.length()) }
            } catch (e: CancellationException) {
                val why = if (settings.value.privateMode) "Private mode is on, so Orbit stopped the download. Turn it off to update." else null
                _ui.update { it.copy(phase = UpdatePhase.IDLE, doneBytes = 0, error = why ?: it.error) }
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(phase = UpdatePhase.IDLE, error = "Download failed: ${describe(e)}") }
            }
        }
    }

    fun cancelDownload() {
        work?.cancel()
    }

    /** Install: the system installer takes over (and asks you). [context]: the activity. */
    fun install(context: Context) {
        val file = ready?.takeIf { it.isFile }
        if (file == null) {
            _ui.update { it.copy(phase = UpdatePhase.IDLE) }
            download()
            return
        }
        if (!ApkInstaller.canInstall(context)) {
            _ui.update { it.copy(needsPermission = true, error = null) }
            return
        }
        scope.launch {
            _ui.update { it.copy(phase = UpdatePhase.INSTALLING, error = null, needsPermission = false) }
            val (match, apkPackage) = withContext(Dispatchers.IO) { ApkInstaller.match(app, file) }
            InstallRules.refusal(match, app.packageName, apkPackage)?.let { why ->
                _ui.update { it.copy(phase = UpdatePhase.READY, error = why) }
                return@launch
            }
            // Set before the commit: its result can arrive before this coroutine resumes.
            sessionLive = true
            val viaSession = withContext(Dispatchers.IO) { runCatching { ApkInstaller.installWithSession(app, file) } }
            if (viaSession.isFailure) sessionLive = false
            if (viaSession.isFailure) {
                // No session (some systems refuse one): the installer reads the file through the FileProvider.
                val viaView = runCatching { ApkInstaller.installWithView(context, file) }
                if (viaView.isFailure) {
                    _ui.update { it.copy(phase = UpdatePhase.READY, error = "Could not open the installer: ${describe(viaSession.exceptionOrNull())}") }
                } else {
                    // That installer never reports back: if the update goes in, Android restarts Orbit;
                    // if it is cancelled, Install has to work again.
                    _ui.update { it.copy(phase = UpdatePolicy.settleInstalling(it.phase, sessionLive = false, fileReady = file.isFile)) }
                }
            }
        }
    }

    /** From [InstallResultReceiver]. */
    fun onInstallResult(status: Int, message: String?) {
        sessionLive = false
        if (status == PackageInstaller.STATUS_SUCCESS) {
            // Android normally stops the app while it replaces it; if it did not, tidy up here.
            ready?.delete()
            ready = null
            _ui.update { it.copy(phase = UpdatePhase.IDLE, dialog = false) }
            return
        }
        _ui.update { it.copy(phase = if (ready?.isFile == true) UpdatePhase.READY else UpdatePhase.IDLE, error = InstallRules.failureMessage(status, message), dialog = true) }
    }

    /** Opens Android's "install unknown apps" page for Orbit. */
    fun openPermissionSettings(context: Context) {
        runCatching { context.startActivity(ApkInstaller.permissionIntent(context).addFlags(if (context is android.app.Activity) 0 else Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { e -> _ui.update { it.copy(error = "Could not open Settings: ${describe(e)}") } }
    }

    private fun describe(e: Throwable?): String = when (e) {
        null -> "unknown error"
        is UpdateHttpException -> if (e.code == 404) "the server has no update file (HTTP 404)" else "HTTP ${e.code}"
        is UpdateIntegrityException -> "the file did not match its checksum, so it was deleted"
        is UpdateFormatException -> e.message ?: "unreadable update file"
        is java.net.UnknownHostException -> "no connection"
        is java.net.SocketTimeoutException -> "the connection timed out"
        else -> e.message ?: e.javaClass.simpleName
    }

    companion object {
        private const val PREFS = "orbit_updates"
        private const val DIR = "updates"
        private const val K_LAST = "last_check_ms"
        private const val K_LATER = "later_version_code"
        private const val K_OFFER = "offer"
        /**
         * The installed release's base versionCode, what update.json's "versionCode" is compared
         * with. Not the installed APK's own code, which is base * 10 + its ABI's digit (VersionCodes).
         */
        const val INSTALLED_CODE = BuildConfig.BASE_VERSION_CODE
        /** Free space kept besides the APK in the cache. */
        private const val MARGIN_BYTES = 20_000_000L

        @Volatile private var instance: Updates? = null

        fun get(context: Context): Updates = instance ?: synchronized(this) {
            instance ?: run {
                val orbit = context.applicationContext as OrbitApp
                Updates(orbit, orbit.settings, UpdateClient(orbit.http)).also { instance = it }
            }
        }
    }
}
