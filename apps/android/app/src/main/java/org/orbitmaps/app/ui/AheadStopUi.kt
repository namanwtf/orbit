package org.orbitmaps.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.stops.AheadChoice
import org.orbitmaps.app.stops.AheadDetour
import org.orbitmaps.app.stops.AheadStop
import org.orbitmaps.app.stops.AheadUndo
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/** The detour line of the choice, as shown (and read by TalkBack). */
internal fun aheadDetourLine(d: AheadDetour, name: String, units: Units): String = when (d) {
    AheadDetour.Working -> AheadStop.WORKING_OUT
    is AheadDetour.Ready -> "Detour: ${AheadStop.detour(d.extraS, d.extraM, units)}"
    AheadDetour.NoRoute -> AheadStop.noDetour(name)
    is AheadDetour.Refused -> d.note
    AheadDetour.Online -> AheadStop.ONLINE_ROUTING
}

/**
 * The compact choice for a place on the road ahead, over the drive screen (guidance carries on):
 * its name, how far ahead and on which side, the detour worked out on the phone (with a spinner
 * meanwhile), then Add as stop, Show on map, the full list (from the card) and Cancel. Drawn on the
 * theme's solid panel, like Orbit's dialogs, so nothing behind it reads through. Back and a tap
 * outside cancel.
 */
@Composable
fun AheadStopChoice(
    choice: AheadChoice,
    units: Units,
    onAdd: () -> Unit,
    onShowOnMap: (() -> Unit)?,
    onAllAhead: (() -> Unit)?,
    onCancel: () -> Unit,
) {
    val c = LocalOrbitColors.current
    val cancel by rememberUpdatedState(onCancel)
    BackHandler(onBack = onCancel)
    val where = AheadStop.where(choice.aheadM, choice.side, units)
    val detour = aheadDetourLine(choice.detour, choice.place.name, units)
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x66000000))
            .pointerInput(Unit) { detectTapGestures { cancel() } }
            .semantics { paneTitle = choice.place.name },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Frosted(
            Modifier
                .systemBarsPadding()
                .padding(12.dp)
                .widthIn(max = 480.dp)
                .fillMaxWidth()
                // Taps on the card itself must not reach the scrim behind it.
                .pointerInput(Unit) { detectTapGestures { } },
            RoundedCornerShape(OrbitRadii.card),
            tint = c.panelSolid,
        ) {
            Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 14.dp)) {
                Text(
                    choice.place.name,
                    color = c.text,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
                Spacer(Modifier.height(4.dp))
                Text(where, color = c.muted, fontSize = 14.sp)
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(c.inset)
                        .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (choice.detour == AheadDetour.Working) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = c.accentInk)
                        Spacer(Modifier.width(10.dp))
                    }
                    Text(detour, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(14.dp))
                if (choice.canAdd) {
                    PrimaryButton("Add as stop", Modifier.fillMaxWidth(), onClick = onAdd)
                    Spacer(Modifier.height(8.dp))
                }
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (onShowOnMap != null) SecondaryButton("Show on map", Modifier.weight(1f), singleLine = true, onClick = onShowOnMap)
                    if (onAllAhead != null) SecondaryButton("All places ahead", Modifier.weight(1f), singleLine = true, onClick = onAllAhead)
                    SecondaryButton("Cancel", Modifier.weight(1f), singleLine = true, onClick = onCancel)
                }
            }
        }
    }
}

/**
 * "Stop added: …" with Undo, over the bottom of the drive screen for [AheadStop.UNDO_MS], or as long
 * as the phone's accessibility "Time to take action" setting asks for (WCAG 2.2.1, as Material's
 * snackbars do). Undo is a real 48 dp button; the line is a polite live region, so TalkBack reads it once.
 */
@Composable
fun AheadUndoChip(undo: AheadUndo, onUndo: () -> Unit, onGone: (AheadUndo) -> Unit) {
    val c = LocalOrbitColors.current
    val gone by rememberUpdatedState(onGone)
    val a11y = LocalAccessibilityManager.current
    LaunchedEffect(undo) {
        delay(a11y?.calculateRecommendedTimeoutMillis(AheadStop.UNDO_MS, containsIcons = true, containsText = true, containsControls = true) ?: AheadStop.UNDO_MS)
        gone(undo)
    }
    Box(Modifier.fillMaxSize().systemBarsPadding().padding(start = 12.dp, end = 12.dp, bottom = 96.dp), contentAlignment = Alignment.BottomCenter) {
        val shape = RoundedCornerShape(OrbitRadii.pill)
        Row(
            Modifier
                .widthIn(max = 420.dp)
                .clip(shape)
                .background(c.panelSolid)
                .border(1.dp, c.glassEdge, shape)
                .padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlyphIcon(Glyph.CHECK, c.goodInk, 18.dp)
            Spacer(Modifier.width(8.dp))
            Text(
                undo.text,
                color = c.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false).semantics { liveRegion = LiveRegionMode.Polite },
            )
            Spacer(Modifier.width(6.dp))
            Box(
                Modifier
                    .minTouchSize()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button, onClick = onUndo)
                    .clearAndSetSemantics {
                        contentDescription = "Undo: remove ${undo.place.name}"
                    }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("Undo", color = c.accentInk, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/** The "Add stop" chip on a place row of the highway sheet: says the row can be tapped (the row takes the tap). */
@Composable
fun AddStopChip(modifier: Modifier = Modifier) {
    val c = LocalOrbitColors.current
    Row(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(c.inset)
            .border(1.dp, c.accentInk.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
            .clearAndSetSemantics {}
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlyphIcon(Glyph.PLUS, c.accentInk, 14.dp)
        Spacer(Modifier.width(4.dp))
        Text("Add stop", color = c.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}
