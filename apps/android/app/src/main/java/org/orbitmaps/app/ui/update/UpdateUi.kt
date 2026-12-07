package org.orbitmaps.app.ui.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import org.orbitmaps.app.ui.OrbitDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.orbitmaps.app.BuildConfig
import org.orbitmaps.app.settings.OrbitSettings
import org.orbitmaps.app.ui.Glyph
import org.orbitmaps.app.ui.GlyphIcon
import org.orbitmaps.app.ui.Panel
import org.orbitmaps.app.ui.PrimaryButton
import org.orbitmaps.app.ui.ReportContentChange
import org.orbitmaps.app.ui.SecondaryButton
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import org.orbitmaps.app.update.UpdatePhase
import org.orbitmaps.app.update.UpdatePolicy
import org.orbitmaps.app.update.Updates

/**
 * "Orbit update available · 39 MB  [Update]  [Later]" at the bottom of the
 * browse map (never during navigation: the browse overlay is not drawn then).
 * Release builds only (the updater); hidden in Private mode, after Later for that version, and
 * while [panelOpen] (search, place card, route sheet, first-start card).
 */
@Composable
fun UpdateBannerHost(settings: OrbitSettings, panelOpen: Boolean) {
    if (!BuildConfig.UPDATER) return
    val context = LocalContext.current
    val updates = remember(context) { Updates.get(context) }
    val ui by updates.ui.collectAsStateWithLifecycle()
    val show = ui.bannerWanted && !panelOpen && !settings.privateMode && !ui.dialog
    ReportContentChange(if (show) ui.offer?.manifest?.versionCode else null)
    if (!show) return
    val colors = LocalOrbitColors.current
    val offer = ui.offer ?: return
    Panel(Modifier.padding(bottom = 8.dp)) {
        Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            GlyphIcon(Glyph.CHECK, colors.accentInk, 20.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                Text(UpdatePolicy.bannerText(offer.apk?.bytes), color = colors.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("Build ${offer.manifest.versionCode}", color = colors.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            PrimaryButton("Update") { updates.openDialog() }
            Spacer(Modifier.width(6.dp))
            SecondaryButton("Later") { updates.later() }
        }
    }
}

/** The update dialog: what's new, the download with progress, then Install. */
@Composable
fun UpdateDialogHost() {
    if (!BuildConfig.UPDATER) return
    val context = LocalContext.current
    val updates = remember(context) { Updates.get(context) }
    val ui by updates.ui.collectAsStateWithLifecycle()
    if (!ui.built || !ui.dialog) return
    val offer = ui.offer
    val colors = LocalOrbitColors.current
    val m = offer?.manifest
    val apk = offer?.apk
    OrbitDialog(
        onDismissRequest = { if (ui.phase != UpdatePhase.DOWNLOADING) updates.closeDialog() },
        title = { Text(if (m != null) "Orbit ${m.versionName}" else "Orbit update") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (m == null) {
                    Text("Orbit is up to date.")
                } else {
                    val published = m.published.take(10).takeIf { it.isNotEmpty() }?.let { ", published $it" } ?: ""
                    Text("Build ${m.versionCode}$published. You have build ${ui.installedCode}.", color = colors.muted, fontSize = 13.sp)
                    if (m.notes.isNotEmpty()) {
                        Text("What's new", fontWeight = FontWeight.SemiBold)
                        Text(m.notes, fontSize = 14.sp)
                    }
                    if (apk == null) {
                        Text("There is no APK for this phone's processor in this build.", color = colors.dangerInk)
                    } else {
                        Text("Download: ${UpdatePolicy.megabytes(apk.bytes)} (${offer.abi}), checked by SHA-256 before it is installed.", fontSize = 13.sp)
                    }
                    val total = apk?.bytes ?: 1L
                    if (ui.phase == UpdatePhase.DOWNLOADING) {
                        LinearProgressIndicator(progress = { (ui.doneBytes.toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth(), color = colors.accent, trackColor = colors.line)
                    }
                    val status = when (ui.phase) {
                        UpdatePhase.DOWNLOADING -> "${UpdatePolicy.megabytes(ui.doneBytes)} of ${UpdatePolicy.megabytes(total)}"
                        UpdatePhase.READY -> "Downloaded and checked. Android asks you to confirm the install; your regions and settings stay."
                        UpdatePhase.INSTALLING -> "Opening the installer…"
                        else -> null
                    }
                    // One polite live region for the download: the text counts every megabyte, but TalkBack
                    // hears only the start, each quarter and the end (the progress bar reads the exact figure).
                    if (status != null) {
                        val said = if (ui.phase == UpdatePhase.DOWNLOADING) UpdatePolicy.progressSaid(ui.doneBytes, total) else status
                        Text(
                            status,
                            fontSize = 13.sp,
                            modifier = Modifier.clearAndSetSemantics {
                                contentDescription = said
                                liveRegion = LiveRegionMode.Polite
                            },
                        )
                    }
                    if (ui.needsPermission) {
                        Text(
                            "Android needs your permission for Orbit to install apps: turn on Allow from this source on the next screen, then come back and tap Install.",
                            fontSize = 14.sp,
                        )
                    }
                    ui.error?.let { Text(it, color = colors.dangerInk, fontSize = 14.sp, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                }
            }
        },
        confirmButton = {
            when {
                m == null || apk == null -> Unit
                ui.needsPermission -> TextButton(onClick = { updates.openPermissionSettings(context) }) { Text("Open settings", color = colors.accentInk) }
                ui.phase == UpdatePhase.READY -> TextButton(onClick = { updates.install(context) }) { Text("Install", color = colors.accentInk) }
                ui.phase == UpdatePhase.IDLE -> TextButton(onClick = { updates.download() }) { Text("Download and install", color = colors.accentInk) }
                else -> Unit
            }
        },
        dismissButton = {
            when (ui.phase) {
                UpdatePhase.DOWNLOADING -> TextButton(onClick = { updates.cancelDownload() }) { Text("Cancel download", color = colors.text) }
                else -> Row {
                    if (m != null && !ui.bannerHiddenByLater()) TextButton(onClick = { updates.later() }) { Text("Later", color = colors.text) }
                    TextButton(onClick = { updates.closeDialog() }) { Text("Close", color = colors.text) }
                }
            }
        },
    )
}

private fun org.orbitmaps.app.update.UpdateUi.bannerHiddenByLater(): Boolean =
    (offer?.manifest?.versionCode ?: 0) <= laterCode
