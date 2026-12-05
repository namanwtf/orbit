package org.orbitmaps.app.ui.regions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.OrbitApp
import org.orbitmaps.app.packs.DownloadJob
import org.orbitmaps.app.packs.InstalledRegion
import org.orbitmaps.app.packs.PackDownloads
import org.orbitmaps.app.packs.PackKind
import org.orbitmaps.app.packs.RegionPack
import org.orbitmaps.app.ui.SecondaryButton
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * The terrain line of an installed region on Offline regions: "Terrain: hillshade and contour lines, +41 MB"
 * with Download terrain, or, once installed, its size on the phone with Remove. Terrain is an optional part
 * of the region ([PackKind.TERRAIN_SET], from the Copernicus DEM, listed in the manifest only for regions
 * that were built with it): nothing shows for a region the server has none for.
 */
@Composable
fun TerrainRow(vm: AppViewModel, installed: InstalledRegion, remote: RegionPack?, job: DownloadJob?) {
    if (job != null) return
    val colors = LocalOrbitColors.current
    val app = LocalContext.current.applicationContext as OrbitApp
    val scope = rememberCoroutineScope()
    val dem = installed.file(PackKind.TERRAIN)
    val contours = installed.file(PackKind.CONTOURS)
    val has = dem != null && contours != null
    val offered = remote != null && PackKind.TERRAIN_SET.all { it in remote.files }
    if (!has && !offered) return
    Spacer(Modifier.height(6.dp))
    Column {
        if (has) {
            val bytes = (dem?.length() ?: 0L) + (contours?.length() ?: 0L)
            Text("Terrain installed · ${PackDownloads.formatSize(bytes)}", color = colors.muted, fontSize = 13.sp)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Remove terrain") {
                    scope.launch {
                        withContext(Dispatchers.IO) { app.packs.removeKinds(installed.pack.id, PackKind.TERRAIN_SET) }
                        vm.refreshRegions()
                    }
                }
            }
        } else if (remote != null) {
            val size = PackDownloads.formatSize(remote.downloadBytesFor(PackKind.TERRAIN_SET))
            Text("Terrain: hillshade and contour lines with heights · +$size", color = colors.muted, fontSize = 13.sp)
            Text("Heights © Copernicus DEM. Shown on the map under Settings → Map → Terrain.", color = colors.muted, fontSize = 12.sp)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Download terrain, +$size") {
                    // With the region's usual files, so an update that is waiting comes along instead of leaving it half new.
                    vm.downloads.request(remote, PackKind.DEFAULT + PackKind.TERRAIN_SET)
                }
            }
        }
    }
}
