package org.orbitmaps.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.Screen
import org.orbitmaps.app.packs.InstalledRegion
import org.orbitmaps.app.packs.PackKind
import org.orbitmaps.app.packs.RegionPack
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import java.util.Locale

/** "26.7 MB" — sizes as the pack manifest states them. */
fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> String.format(Locale.ROOT, "%.2f GB", bytes / 1e9)
    bytes >= 1_000_000 -> String.format(Locale.ROOT, "%.1f MB", bytes / 1e6)
    bytes >= 1_000 -> String.format(Locale.ROOT, "%.0f kB", bytes / 1e3)
    else -> "$bytes B"
}

/**
 * Offline regions: what the pack server offers (packs.json) and what is on
 * the device, with sizes, download progress, updates and delete.
 */
@Composable
fun PacksScreen(vm: AppViewModel) {
    val colors = LocalOrbitColors.current
    val ui by vm.packs.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val active by vm.activeRegion.collectAsStateWithLifecycle()

    val remote = ui.manifest?.regions.orEmpty()
    val installedById = ui.installed.associateBy { it.pack.id }
    val ids = (remote.map { it.id } + ui.installed.map { it.pack.id }).distinct()

    Column(Modifier.fillMaxSize().background(colors.panelSolid).systemBarsPadding()) {
        TopBar("Offline regions", onBack = { vm.show(Screen.MAP) }) {
            Box(Modifier.clip(RoundedCornerShape(12.dp)).clickable { vm.refreshManifest() }.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text("Refresh", color = colors.accent, fontWeight = FontWeight.SemiBold)
            }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text("From ${settings.packsBaseUrl}", color = colors.muted, fontSize = 13.sp)
                if (ui.loading) {
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.padding(end = 10.dp).width(20.dp).height(20.dp), strokeWidth = 2.dp, color = colors.accent)
                        Text("Loading the region list…", color = colors.muted)
                    }
                }
                ui.error?.let {
                    Spacer(Modifier.height(10.dp))
                    Text(it, color = colors.danger, fontSize = 14.sp)
                }
            }
            items(ids, key = { it }) { id ->
                RegionRow(
                    remote = remote.firstOrNull { it.id == id },
                    installed = installedById[id],
                    progress = ui.progress[id],
                    isActive = active?.pack?.id == id,
                    onDownload = { r -> vm.download(r) },
                    onDelete = { vm.delete(id) },
                    onUse = { vm.activate(id) },
                )
            }
            item {
                val total = ui.installed.sumOf { it.bytesOnDisk() }
                Spacer(Modifier.height(4.dp))
                Text("On this device: ${formatBytes(total)}", color = colors.muted, fontSize = 13.sp)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Each region has its map, place search and road alerts (speed cameras, tolls, services). Every file is checked " +
                        "against the SHA-256 in the manifest before use. Once downloaded, the map and search need no network.",
                    color = colors.muted, fontSize = 13.sp,
                )
            }
        }
    }
}

@Composable
private fun RegionRow(
    remote: RegionPack?,
    installed: InstalledRegion?,
    progress: Float?,
    isActive: Boolean,
    onDownload: (RegionPack) -> Unit,
    onDelete: () -> Unit,
    onUse: () -> Unit,
) {
    val colors = LocalOrbitColors.current
    val pack = remote ?: installed?.pack ?: return
    val size = remote?.bytesFor(PackKind.DEFAULT) ?: installed?.bytesOnDisk() ?: 0
    val updateAvailable = remote != null && installed != null &&
        PackKind.DEFAULT.any { k -> remote.files[k]?.sha256 != null && remote.files[k]?.sha256 != installed.pack.files[k]?.sha256 }
    Panel {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(pack.name, color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    val status = when {
                        progress != null -> "Downloading… ${(progress * 100).toInt()} %"
                        installed != null && updateAvailable -> "Installed ${installed.pack.version} · update ${remote?.version} available"
                        installed != null -> "Installed ${installed.pack.version}" + if (isActive) " · on the map" else ""
                        else -> "Not downloaded"
                    }
                    Text("${formatBytes(size)} · $status", color = if (updateAvailable) colors.warning else colors.muted, fontSize = 13.sp)
                }
                if (installed != null && progress == null) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(onClick = onDelete)
                            .padding(8.dp)
                            .semantics { contentDescription = "Delete ${pack.name}" },
                    ) { GlyphIcon(Glyph.TRASH, colors.muted) }
                }
            }
            if (progress != null) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = colors.accent, trackColor = colors.line)
            } else {
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (remote != null && (installed == null || updateAvailable)) {
                        PrimaryButton(if (installed == null) "Download" else "Update") { onDownload(remote) }
                    }
                    if (installed != null && !isActive) SecondaryButton("Show on map", onClick = onUse)
                }
            }
        }
    }
}

@Composable
fun TopBar(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    val colors = LocalOrbitColors.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .clip(RoundedCornerShape(24.dp))
                .clickable(onClick = onBack)
                .padding(12.dp)
                .semantics { contentDescription = "Back" },
        ) { GlyphIcon(Glyph.BACK, colors.text) }
        Text(title, color = colors.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        actions()
    }
}
