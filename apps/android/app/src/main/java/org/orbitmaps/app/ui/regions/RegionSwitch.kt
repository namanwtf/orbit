package org.orbitmaps.app.ui.regions

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.orbitmaps.app.packs.PackDownloads
import org.orbitmaps.app.packs.RegionPack
import org.orbitmaps.app.packs.StorageCheck
import org.orbitmaps.app.packs.StorageVerdict
import org.orbitmaps.app.packs.SwitchPart
import org.orbitmaps.app.packs.SwitchPlan
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/** The words of Switch, for an installed region the manifest marks superseded (plain Kotlin, unit-tested). */
object SwitchTexts {
    const val NOTE = "Replaced by smaller regions"
    const val SWITCH = "Switch"

    /** "2 of 12 on this phone" under [NOTE]; null before any part is installed or queued. */
    fun progress(plan: SwitchPlan): String? {
        val on = plan.onPhone.size
        val total = plan.parts.size
        return when {
            plan.busy && on == 0 -> "Downloading its smaller regions"
            plan.busy -> "$on of $total on this phone · downloading more"
            on > 0 -> "$on of $total on this phone"
            else -> null
        }
    }

    /** "Remove Netherlands": offered once the chosen parts are in ([SwitchPlan.canRemoveOld]). */
    fun removeLabel(plan: SwitchPlan): String = "Remove ${plan.old.name}"

    /** The text of the dialog that lists the parts. */
    fun intro(plan: SwitchPlan): String =
        "${plan.old.name} is now ${plan.parts.size} smaller regions, each quicker to download and update. " +
            "Pick the ones you need; ${plan.old.name} keeps working until you remove it."

    /** "3 regions · 320 MB to download, 640 MB on your phone"; "Pick at least one region" with none ticked. */
    fun total(plan: SwitchPlan, selected: Set<String>): String {
        val n = plan.chosen(selected).size
        if (n == 0) return "Pick at least one region"
        val what = if (n == 1) "1 region" else "$n regions"
        return "$what · ${PackDownloads.formatSize(plan.downloadBytes(selected))} to download, " +
            "${PackDownloads.formatSize(plan.installedBytes(selected))} on your phone"
    }

    /** The confirmation before the old region goes: what is freed and what stops working offline. */
    fun removeBody(plan: SwitchPlan, frees: Long?): String = buildString {
        frees?.let { append("Frees ").append(PackDownloads.formatSize(it)).append(". ") }
        if (plan.complete) {
            append("All ${plan.parts.size} regions that replace it are on this phone, so nothing stops working offline.")
        } else {
            append("On this phone: ").append(RouteRegions.names(plan.onPhone)).append(". ")
            append("Elsewhere in ${plan.old.name} the map, search and directions stop working offline until you download those regions.")
        }
    }

    /** "Netherlands is replaced by smaller regions" under Update all (never updated). */
    fun replacedLine(replaced: List<RegionPack>): String? = when (replaced.size) {
        0 -> null
        1 -> "${replaced[0].name}: replaced by smaller regions, not updated"
        else -> "${replaced.size} regions replaced by smaller regions, not updated"
    }
}

/**
 * Switch: the parts of a split region with their sizes, the ones holding
 * the position or the user's places ticked ([SwitchPlan.preselected]).
 * Download sends the ticked ones through the usual checks (storage, then
 * Wi-Fi only), the old region stays until the user removes it.
 */
@Composable
fun SwitchDialog(plan: SwitchPlan, freeBytes: Long?, wifiOnly: Boolean, onDownload: (List<RegionPack>) -> Unit, onDismiss: () -> Unit) {
    val colors = LocalOrbitColors.current
    var selected by remember(plan.old.id) { mutableStateOf(plan.preselected) }
    val chosen = plan.chosen(selected)
    val summary = RouteRegionsSummary(chosen, plan.downloadBytes(selected), plan.installedBytes(selected))
    val verdict = summary.storage(freeBytes)
    val canDownload = chosen.isNotEmpty() && verdict is StorageVerdict.Enough
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Switch to smaller regions") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(SwitchTexts.intro(plan), fontSize = 14.sp)
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                    plan.parts.forEach { part ->
                        PartRow(part, checked = part.region.id in selected && part.selectable) { on ->
                            selected = if (on) selected + part.region.id else selected - part.region.id
                        }
                    }
                }
                Text(SwitchTexts.total(plan, selected), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                if (verdict is StorageVerdict.NotEnough) {
                    Text(StorageCheck.message(if (chosen.size == 1) chosen[0].name else "these ${chosen.size} regions", verdict, PackDownloads::formatSize), color = colors.dangerInk, fontSize = 13.sp)
                } else if (wifiOnly && chosen.size > 1) {
                    Text("On mobile data, large regions wait for Wi-Fi (Wi-Fi only is on).", color = colors.muted, fontSize = 13.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onDownload(chosen) }, enabled = canDownload) {
                Text("Download", color = if (canDownload) colors.accentInk else colors.muted)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Not now", color = colors.text) } },
        containerColor = colors.panelSolid,
        titleContentColor = colors.text,
        textContentColor = colors.text,
    )
}

@Composable
private fun PartRow(part: SwitchPart, checked: Boolean, onChange: (Boolean) -> Unit) {
    val colors = LocalOrbitColors.current
    // One control for TalkBack: the row toggles, the box only shows the state.
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .toggleable(value = checked, enabled = part.selectable, role = Role.Checkbox, onValueChange = onChange)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = checked || part.onPhone,
            onCheckedChange = null,
            enabled = part.selectable,
            colors = CheckboxDefaults.colors(checkedColor = colors.accent),
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(part.region.name, color = colors.text, fontSize = 15.sp)
            val detail = when {
                part.onPhone -> "On this phone"
                part.busy -> "Downloading"
                else -> PackDownloads.formatSize(part.downloadBytes)
            }
            Text(detail, color = colors.muted, fontSize = 12.sp)
        }
        part.reason?.takeIf { part.selectable }?.let {
            Spacer(Modifier.width(6.dp))
            Text(
                it, color = colors.accentInk, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(colors.accentInk.copy(alpha = 0.14f)).padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
    }
}

/** "Remove Netherlands?": one tap from the row, then this; the old region is deleted only on Remove. */
@Composable
fun RemoveOldDialog(plan: SwitchPlan, frees: Long?, onRemove: () -> Unit, onKeep: () -> Unit) {
    val colors = LocalOrbitColors.current
    AlertDialog(
        onDismissRequest = onKeep,
        title = { Text("Remove ${plan.old.name}?") },
        text = { Text(SwitchTexts.removeBody(plan, frees)) },
        confirmButton = { TextButton(onClick = onRemove) { Text("Remove", color = colors.dangerInk) } },
        dismissButton = { TextButton(onClick = onKeep) { Text("Keep", color = colors.text) } },
        containerColor = colors.panelSolid,
        titleContentColor = colors.text,
        textContentColor = colors.text,
    )
}
