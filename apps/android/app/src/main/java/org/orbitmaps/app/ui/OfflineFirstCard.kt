package org.orbitmaps.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.BuildConfig
import org.orbitmaps.app.OrbitApp
import org.orbitmaps.app.settings.OfflineFirstUpgrade
import org.orbitmaps.app.settings.OnlineBefore
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/** The words of the one-time card (pure, unit-tested). */
object OfflineFirstText {
    const val TITLE = "Orbit now stays offline unless you ask"
    const val BODY = "From this version nothing goes online unless you tap something that says it does, like Search online or " +
        "Get this route online. These used to go online by themselves and are now off. Turn any of them back on here or later " +
        "in Settings › Privacy."
    const val KEEP = "Keep them on as before"
    const val DONE = "Done"
}

/**
 * The one-time card for an existing install on the first start of the
 * offline-first version ([OfflineFirstUpgrade]): what used to go online by
 * itself, each with its switch, now off. "Keep them on as before" turns
 * every one of them back on in one tap; Done keeps what the switches show.
 * Either closes it for good. A new install never sees it (the onboarding
 * says it in one line instead), and it waits while the onboarding is open.
 */
@Composable
fun OfflineFirstCardHost(vm: AppViewModel, onboardingSeen: Boolean) {
    val notice = (LocalContext.current.applicationContext as OrbitApp).settings.offlineFirst
    val pending by notice.pending.collectAsStateWithLifecycle()
    if (!OfflineFirstUpgrade.showCard(pending, onboardingSeen)) return
    val before = pending ?: return
    OfflineFirstCard(vm, before, keep = {
        vm.updateSettings { before.restore(it) }
        notice.close()
    }, done = notice::close)
}

@Composable
private fun OfflineFirstCard(vm: AppViewModel, before: OnlineBefore, keep: () -> Unit, done: () -> Unit) {
    val colors = LocalOrbitColors.current
    val s by vm.settings.collectAsStateWithLifecycle()
    OrbitDialog(
        // Back keeps what the switches show, as Done does: the card was seen.
        onDismissRequest = done,
        title = { Text(OfflineFirstText.TITLE) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(OfflineFirstText.BODY, color = colors.muted, fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                if (before.onlineMap) {
                    Toggle(OnlineSwitchText.MAP, s.onlineMap) { v -> vm.updateSettings { it.copy(onlineMap = v) } }
                    Hint(OnlineSwitchText.mapHint(s))
                }
                if (before.searchAsYouType) {
                    Toggle(OnlineSwitchText.SEARCH, s.searchAsYouType) { v -> vm.updateSettings { it.copy(searchAsYouType = v) } }
                    Hint(OnlineSwitchText.searchHint(s))
                }
                if (before.autoRouting) {
                    Toggle(OnlineSwitchText.ROUTING, s.autoOnlineRouting) { v -> vm.updateSettings { it.copy(autoOnlineRouting = v) } }
                    Hint(OnlineSwitchText.routingHint(s))
                }
                if (before.autoUpdateCheck && BuildConfig.UPDATER) {
                    Toggle(OnlineSwitchText.UPDATES, s.checkUpdates) { v -> vm.updateSettings { it.copy(checkUpdates = v) } }
                    Hint(OnlineSwitchText.updatesHint(s))
                }
            }
        },
        dismissButton = { TextButton(onClick = keep) { Text(OfflineFirstText.KEEP, color = colors.text) } },
        confirmButton = { TextButton(onClick = done) { Text(OfflineFirstText.DONE, color = colors.accentInk) } },
    )
}
