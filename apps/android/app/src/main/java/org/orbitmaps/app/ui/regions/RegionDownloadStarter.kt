package org.orbitmaps.app.ui.regions

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.packs.RegionPack

/**
 * Starts region downloads from outside Offline regions (the map banner, the
 * route sheet) the way that screen does: on Android 13+ the notification that
 * shows download progress is asked for once first, and the download starts
 * either way. The storage and Wi-Fi checks run in packs/DownloadRequests; their
 * question or refusal shows in the main screen's DownloadPromptHost.
 */
class RegionDownloadStarter internal constructor(
    private val ask: () -> Boolean,
    private val launch: (List<RegionPack>) -> Unit,
    private val vm: AppViewModel,
) {
    /** One region: the full checks, with the mobile-data question when it applies. */
    fun one(region: RegionPack) {
        if (ask()) launch(listOf(region)) else vm.download(region)
    }

    /** Several regions in a row (regions on a route): large ones on mobile data wait for Wi-Fi with "Wi-Fi only" on. */
    fun all(regions: List<RegionPack>) {
        if (regions.isEmpty()) return
        if (ask()) launch(regions) else vm.updateAll(regions)
    }
}

@Composable
fun rememberRegionDownloadStarter(vm: AppViewModel): RegionDownloadStarter {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<List<RegionPack>>(emptyList()) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        val regions = pending
        pending = emptyList()
        when (regions.size) {
            0 -> Unit
            1 -> vm.download(regions[0])
            else -> vm.updateAll(regions)
        }
    }
    return remember(vm, permission) {
        RegionDownloadStarter(
            ask = {
                val prefs = vm.downloads.prefs
                val needsAsk = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                    !prefs.notificationsAsked
                if (needsAsk) prefs.markNotificationsAsked()
                needsAsk
            },
            launch = { regions ->
                pending = regions
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            },
            vm = vm,
        )
    }
}
