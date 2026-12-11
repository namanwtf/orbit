package org.orbitmaps.app.update

import org.orbitmaps.app.settings.OnlineAccess
import org.orbitmaps.app.settings.OrbitSettings

/** What a tap on Check now may do. */
sealed interface ManualCheck {
    data class Go(val url: String) : ManualCheck

    /** Private mode is on: nothing goes online, the updater included. */
    data object PrivateMode : ManualCheck

    /** The update server setting is empty. */
    data object NoServer : ManualCheck

    /** A build without the updater (a debug build; every release build, official or test channel, has it). */
    data object NotThisBuild : ManualCheck
}

/**
 * The rules of the in-app updater, plain Kotlin so they are unit-tested:
 * when a check may go online (through [OnlineAccess], so Private mode and a
 * blank address close it), how often, which version counts as newer, and when
 * the map shows the banner. Nothing about the phone or the installed version
 * is sent: the check is a plain GET of update.json and every decision is
 * made here, on the phone.
 */
object UpdatePolicy {
    /** At most one automatic check per day. */
    const val INTERVAL_MS = 24L * 60 * 60 * 1000

    /** Both are base codes (VersionCodes): update.json's "versionCode" and BuildConfig.BASE_VERSION_CODE. */
    fun isNewer(remoteVersionCode: Int, installedVersionCode: Int): Boolean = remoteVersionCode > installedVersionCode

    /**
     * Whether a manifest is for this app at all: its "package" is the running applicationId,
     * or it names none (an older file; the install-time InstallRules check still applies).
     * A different one (the beta feed's APKs for the official app) is never offered.
     */
    fun forThisApp(manifestPackage: String?, ownPackage: String): Boolean =
        manifestPackage == null || manifestPackage == ownPackage

    /**
     * Whether a manifest's APKs are signed with the key of the app on the phone: its "signer"
     * (SHA-256 of the signing certificate) is one of [installedCerts]. A file without a signer
     * (the test channel, an older official file) or a phone that did not say ([installedCerts]
     * empty) is let through: the install-time check ([InstallRules]) and Android still decide.
     * A copy of Orbit signed with another key (one built from source) is then never offered
     * the official APKs, which Android would refuse after the whole download.
     */
    fun sameSigner(manifestSigner: String?, installedCerts: Set<String>): Boolean =
        manifestSigner == null || installedCerts.isEmpty() || installedCerts.any { it.equals(manifestSigner, ignoreCase = true) }

    /** A newer build that is also for this app, and signed with its key when both are known. */
    fun offerable(m: UpdateManifest, installedVersionCode: Int, ownPackage: String, installedCerts: Set<String> = emptySet()): Boolean =
        isNewer(m.versionCode, installedVersionCode) && forThisApp(m.packageName, ownPackage) && sameSigner(m.signer, installedCerts)

    /**
     * A day since the last check. A last check "in the future" (the clock was
     * set back) counts as due, so a wrong clock cannot stop the checks for good.
     */
    fun due(nowMs: Long, lastCheckMs: Long): Boolean =
        lastCheckMs <= 0 || nowMs < lastCheckMs || nowMs - lastCheckMs >= INTERVAL_MS

    /**
     * The URL to check now, at app start or when the app comes to the
     * foreground, or null: not in a build without the updater, not in Private
     * mode or with no server ([OnlineAccess.updates] is null then), not with
     * "Check for updates automatically" off (the default), not while navigating, not before the first-run
     * onboarding was finished or skipped ([firstRunDone]: Private mode can be
     * chosen there, before anything goes online), and not before a day has
     * passed since the last check.
     */
    fun autoCheckUrl(
        settings: OrbitSettings,
        access: OnlineAccess,
        updaterBuilt: Boolean,
        navigating: Boolean,
        nowMs: Long,
        lastCheckMs: Long,
        firstRunDone: Boolean = true,
    ): String? {
        // "Check for updates automatically" (off by default) through privacy/OnlinePolicy, as every online service.
        if (!updaterBuilt || !settings.checkUpdates || !access.autoUpdates || navigating || !firstRunDone) return null
        val url = access.updates ?: return null
        return url.takeIf { due(nowMs, lastCheckMs) }
    }

    /** Check now: works with the daily check off, never in Private mode. */
    fun manualCheck(settings: OrbitSettings, access: OnlineAccess, updaterBuilt: Boolean): ManualCheck = when {
        !updaterBuilt -> ManualCheck.NotThisBuild
        settings.privateMode -> ManualCheck.PrivateMode
        else -> access.updates?.let { ManualCheck.Go(it) } ?: ManualCheck.NoServer
    }

    /**
     * The map's "Orbit update available" banner: for a version newer than the
     * installed one that "Later" was not tapped for. Later hides one version;
     * the next newer version shows the banner again.
     */
    fun showBanner(availableVersionCode: Int?, installedVersionCode: Int, laterVersionCode: Int): Boolean =
        availableVersionCode != null && isNewer(availableVersionCode, installedVersionCode) && availableVersionCode > laterVersionCode

    /** File name of the download for one version and ABI (partial: + ".part"). */
    fun apkFileName(versionCode: Int, abi: String): String = "orbit-$versionCode-$abi.apk"

    /**
     * The files of the version still on offer for this phone's [abi]: its finished APK (so a
     * download that was done before Orbit was closed is not fetched again) and its partial
     * download (which resumes). Nothing once there is no offer or the installed build is as
     * new as it.
     */
    fun keptFiles(offerVersionCode: Int?, abi: String?, installedVersionCode: Int): Set<String> {
        if (offerVersionCode == null || abi == null || !isNewer(offerVersionCode, installedVersionCode)) return emptySet()
        val name = apkFileName(offerVersionCode, abi)
        return setOf(name, name + UpdateClient.PART)
    }

    /**
     * Files in the update folder to delete at app start and when the offer changes: everything
     * but [keep] ([keptFiles]): APKs that were installed or are not on offer any more, and their
     * partial downloads.
     */
    fun staleFiles(names: Collection<String>, keep: Set<String>): List<String> =
        names.filter { it !in keep }.sorted()

    /**
     * The phase once the system installer has been opened without a session (the fallback,
     * which never reports back), or when Orbit is in front again: INSTALLING ends then unless
     * a session is still to report its result ([sessionLive]). Back to READY while the checked
     * file is still there ([fileReady]), so Install works again; IDLE otherwise.
     */
    fun settleInstalling(phase: UpdatePhase, sessionLive: Boolean, fileReady: Boolean): UpdatePhase = when {
        phase != UpdatePhase.INSTALLING || sessionLive -> phase
        fileReady -> UpdatePhase.READY
        else -> UpdatePhase.IDLE
    }

    /** "Orbit update available · 39 MB" (no size when this phone's CPU has no APK in the file). */
    fun bannerText(bytes: Long?): String =
        if (bytes == null) "Orbit update available" else "Orbit update available · ${megabytes(bytes)}"

    fun megabytes(bytes: Long): String = "${((bytes + 500_000) / 1_000_000).coerceAtLeast(1)} MB"

    /**
     * What TalkBack hears about a running download: it changes only at the start and
     * every quarter ("Downloading the update, 25 percent"), not with every megabyte the
     * text on screen counts. The end is said by what replaces it (ready, or the error).
     */
    fun progressSaid(doneBytes: Long, totalBytes: Long): String {
        val percent = if (totalBytes <= 0) 0 else (doneBytes.coerceIn(0, totalBytes) * 100 / totalBytes).toInt()
        val step = percent / 25 * 25
        return if (step == 0) "Downloading the update" else "Downloading the update, $step percent"
    }
}
