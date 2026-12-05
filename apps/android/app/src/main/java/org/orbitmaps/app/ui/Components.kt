package org.orbitmaps.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * The shared design language of the frosted-glass UI, lifted from the drive
 * HUD (ui/NavHud, ui/Frost, ui/theme/OrbitTheme) so the browse map, search and
 * the rest of the app read as the same product rather than an invented look.
 *
 * The HUD's building blocks already live elsewhere and stay the source of
 * truth: [Frosted] (the translucent card with its 1 dp rim and top highlight),
 * [Panel] (a full-width frosted card over the blurred map), [RoundButton],
 * [PrimaryButton]/[SecondaryButton]/[DangerButton], [GlyphIcon], [CategoryIcon]
 * and [PlaceGlyphIcon]. This file adds the small pieces that were being
 * hand-rolled in each screen — the corner-radius scale and the leading
 * tinted-disc icon — so every surface matches the HUD's radii, tinted discs
 * and spacing exactly.
 */

/**
 * The corner-radius scale the frosted surfaces use, named by role so every
 * screen rounds the same way the HUD does. Matches the values the drive HUD
 * draws: the turn card at [card], the trip/overview sheets and browse panels at
 * [panel], chips, home/work and map buttons at [pill], and small inset controls
 * at [control].
 */
object OrbitRadii {
    /** The headline frosted card (the HUD turn card). */
    val card: Dp = 22.dp

    /** Browse panels, search results, bottom sheets. */
    val panel: Dp = 20.dp

    /** Chips, pills, home/work and map buttons. */
    val pill: Dp = 16.dp

    /** Small inset controls, dividers' neighbours, tags. */
    val control: Dp = 14.dp

    /** The leading tinted-disc icon that fronts a card or list row. */
    val disc: Dp = 38.dp
}

/**
 * A leading tinted disc holding an icon, the HUD's signature mark (the exit
 * tab, the speed ring, the saved-role glyph): a round, softly tinted plate that
 * lifts the icon off the card and gives each row a confident anchor. The fill
 * defaults to the accent at 16 % — the same translucent-accent-over-glass the
 * saved-role mark uses, which clears WCAG AA for an accent-ink icon on both the
 * day and night maps (ui/theme/OrbitContrastTest). The icon is supplied by the
 * caller, normally in [org.orbitmaps.app.ui.theme.OrbitColors.accentInk], a
 * category glyph or a place glyph.
 *
 * Decorative by itself: the row around it carries the semantics.
 */
@Composable
fun LeadingDisc(
    modifier: Modifier = Modifier,
    size: Dp = OrbitRadii.disc,
    tint: Color = LocalOrbitColors.current.accent.copy(alpha = 0.16f),
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier.size(size).clip(CircleShape).background(tint),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

/**
 * A section header over a group of rows on a frosted panel or a full page: an
 * uppercase accent title in the HUD's label style (the one the Settings
 * sections and the junction "JUNCTION" tag use — bold, tracked, [accentInk]),
 * with an optional muted trailing note. A heading for TalkBack, so the list is
 * navigable by section. Layout only; the rows under it are the caller's.
 *
 * An optional trailing [action] renders a tappable accent label (its own ≥48 dp
 * target) at the end — the "Clear" / "Update all" affordance list screens put
 * beside a heading — described to TalkBack by [actionDescription] when given.
 */
@Composable
fun SectionLabel(
    title: String,
    modifier: Modifier = Modifier,
    trailing: String? = null,
    action: String? = null,
    actionDescription: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val c = LocalOrbitColors.current
    val hasAction = action != null && onAction != null
    Row(
        modifier.fillMaxWidth().padding(start = 14.dp, end = if (hasAction) 6.dp else 14.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title.uppercase(),
            color = c.accentInk,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            Text(trailing, color = c.muted, fontSize = 12.sp)
        }
        if (hasAction) {
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier
                    .minTouchSize()
                    .clip(RoundedCornerShape(OrbitRadii.control))
                    .clickable(role = Role.Button, onClick = onAction!!)
                    .semantics { contentDescription = actionDescription ?: action!! },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    action!!,
                    color = c.accentInk,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
        }
    }
}

/**
 * Switch colours from the Orbit tokens (not Material's defaults, whose night
 * thumb is a dark violet on the blue track): a white thumb on the accent fill
 * when on, a muted thumb and rim on the inset surface when off, the same in
 * day and night.
 */
@Composable
fun orbitSwitchColors(): SwitchColors {
    val c = LocalOrbitColors.current
    return SwitchDefaults.colors(
        checkedThumbColor = Color.White,
        checkedTrackColor = c.accentFill,
        checkedBorderColor = c.accentFill,
        checkedIconColor = c.accentFill,
        uncheckedThumbColor = c.muted,
        uncheckedTrackColor = c.inset,
        uncheckedBorderColor = c.muted,
        uncheckedIconColor = c.inset,
    )
}
