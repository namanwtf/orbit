package org.orbitmaps.app.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import java.io.File
import java.security.MessageDigest

/**
 * Hands a downloaded, checked APK to the system installer. The installer
 * always shows its own confirmation; Orbit never installs silently.
 *
 * Preferred: a PackageInstaller session (the APK is copied into the session,
 * the result comes back to [InstallResultReceiver]). Fallback, when a session
 * cannot be opened: ACTION_VIEW on a FileProvider content URI of the cache
 * file. Both need REQUEST_INSTALL_PACKAGES (release builds only,
 * src/updater/AndroidManifest.xml) and the user's "install unknown apps"
 * permission for Orbit ([canInstall], [permissionIntent]).
 */
object ApkInstaller {
    fun canInstall(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    /** Android's "Install unknown apps" page for Orbit. */
    fun permissionIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))

    /** SHA-256 digests of the installed app's signing certificates; empty when Android does not say. */
    fun installedCerts(context: Context): Set<String> =
        certs(runCatching { installedInfo(context.packageManager, context.packageName) }.getOrNull())

    /** Same package and signing key as the installed app? */
    fun match(context: Context, apk: File): Pair<SignatureMatch, String?> {
        val pm = context.packageManager
        val installed = installedCerts(context)
        val archive = runCatching { archiveInfo(pm, apk, signing = true) }.getOrNull()
        var apkCerts = certs(archive)
        // Some Android versions leave the signing info of an APK file empty for one of the two flags.
        if (apkCerts.isEmpty()) apkCerts = certs(runCatching { archiveInfo(pm, apk, signing = false) }.getOrNull())
        val apkPackage = archive?.packageName
        return InstallRules.compare(context.packageName, installed, apkPackage, apkCerts) to apkPackage
    }

    /** Opens a session, writes the APK into it and commits it; the result goes to [InstallResultReceiver]. */
    fun installWithSession(context: Context, apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
        }
        val id = installer.createSession(params)
        val session = installer.openSession(id)
        try {
            session.openWrite("orbit.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out, 64 * 1024) }
                session.fsync(out)
            }
            val result = Intent(context, InstallResultReceiver::class.java).setPackage(context.packageName)
            // Mutable: the system adds the status extras. The intent is explicit (this app's receiver).
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pending = PendingIntent.getBroadcast(context, id, result, flags)
            session.commit(pending.intentSender)
        } catch (e: Exception) {
            runCatching { session.abandon() }
            throw e
        } finally {
            runCatching { session.close() }
        }
    }

    /** The fallback: the system installer reads the APK through a content URI of this app's FileProvider. */
    fun installWithView(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(view)
    }

    @Suppress("DEPRECATION")
    private fun installedInfo(pm: PackageManager, pkg: String): PackageInfo =
        pm.getPackageInfo(pkg, if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES)

    @Suppress("DEPRECATION")
    private fun archiveInfo(pm: PackageManager, apk: File, signing: Boolean): PackageInfo? {
        val flags = if (signing && Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        return pm.getPackageArchiveInfo(apk.path, flags)
    }

    @Suppress("DEPRECATION")
    private fun certs(info: PackageInfo?): Set<String> {
        if (info == null) return emptySet()
        val signing = if (Build.VERSION.SDK_INT >= 28) info.signingInfo else null
        val sigs: Array<Signature>? = when {
            signing == null -> info.signatures
            signing.hasMultipleSigners() -> signing.apkContentsSigners
            else -> signing.signingCertificateHistory
        }
        return sigs.orEmpty().map { sha256(it.toByteArray()) }.toSet()
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}

/**
 * The PackageInstaller session's result. "Waiting for you": the system's
 * confirmation screen is opened; anything else goes to [Updates].
 * Not exported: only the system, through this app's own PendingIntent, sends it.
 */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val updates = Updates.get(context)
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
            if (confirm == null) {
                updates.onInstallResult(PackageInstaller.STATUS_FAILURE, "no confirmation screen")
                return
            }
            try {
                context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) {
                updates.onInstallResult(PackageInstaller.STATUS_FAILURE, e.message)
            }
            return
        }
        updates.onInstallResult(status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
    }
}
