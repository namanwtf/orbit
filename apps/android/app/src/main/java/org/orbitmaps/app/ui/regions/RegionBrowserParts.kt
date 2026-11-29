package org.orbitmaps.app.ui.regions

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.orbitmaps.app.packs.BrowseRow
import org.orbitmaps.app.ui.Glyph
import org.orbitmaps.app.ui.GlyphIcon
import org.orbitmaps.app.ui.PrimaryButton
import org.orbitmaps.app.ui.minTouchSize
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/** Placeholder and TalkBack label of the region search. */
const val REGION_SEARCH_HINT = "Search countries and regions"

/**
 * The search field of Offline regions. Matching runs on the phone against the
 * region list it already has (packs/RegionCatalog): nothing typed here is sent.
 */
@Composable
fun RegionSearchField(query: String, onQuery: (String) -> Unit, modifier: Modifier = Modifier) {
    val colors = LocalOrbitColors.current
    val focus = LocalFocusManager.current
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(colors.inset)
            .padding(start = 14.dp, end = if (query.isEmpty()) 14.dp else 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlyphIcon(Glyph.SEARCH, colors.muted, 20.dp)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f).padding(vertical = 13.dp)) {
            if (query.isEmpty()) Text(REGION_SEARCH_HINT, color = colors.muted, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicTextField(
                value = query,
                onValueChange = onQuery,
                singleLine = true,
                textStyle = TextStyle(color = colors.text, fontSize = 16.sp),
                cursorBrush = SolidColor(colors.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = REGION_SEARCH_HINT },
            )
        }
        if (query.isNotEmpty()) {
            Box(
                Modifier
                    .minTouchSize()
                    .clip(RoundedCornerShape(24.dp))
                    .clickable(role = Role.Button) {
                        onQuery("")
                        focus.clearFocus()
                    }
                    .semantics { contentDescription = "Clear region search" },
                contentAlignment = Alignment.Center,
            ) { GlyphIcon(Glyph.CLOSE, colors.muted, 18.dp) }
        }
    }
}

/** "Europe · 12 countries · 140 regions", opens and closes its countries. */
@Composable
fun ContinentHeader(row: BrowseRow.Continent, onToggle: () -> Unit) {
    val colors = LocalOrbitColors.current
    val counts = buildList {
        if (row.countries > 1) add("${row.countries} countries")
        add(if (row.regions == 1) "1 region" else "${row.regions} regions")
    }.joinToString(" · ")
    GroupHeader(
        title = row.name,
        detail = counts,
        open = row.open,
        titleSize = 17,
        indent = 0,
        background = colors.inset,
        onToggle = onToggle,
    )
}

/** "Germany · 16 regions" inside its continent; opens and closes its regions. */
@Composable
fun CountryHeader(row: BrowseRow.Country, onToggle: () -> Unit) {
    val colors = LocalOrbitColors.current
    GroupHeader(
        title = row.name,
        detail = "${row.regions} regions",
        open = row.open,
        titleSize = 16,
        indent = 12,
        background = colors.inset.copy(alpha = colors.inset.alpha * 0.6f),
        onToggle = onToggle,
    )
}

@Composable
private fun GroupHeader(
    title: String,
    detail: String,
    open: Boolean,
    titleSize: Int,
    indent: Int,
    background: androidx.compose.ui.graphics.Color,
    onToggle: () -> Unit,
) {
    val colors = LocalOrbitColors.current
    Row(
        Modifier
            .padding(start = indent.dp)
            .fillMaxWidth()
            .minTouchSize()
            .clip(RoundedCornerShape(14.dp))
            .background(background)
            .clickable(onClickLabel = if (open) "Close $title" else "Open $title", role = Role.Button, onClick = onToggle)
            .semantics(mergeDescendants = true) {
                heading()
                stateDescription = if (open) "Expanded" else "Collapsed"
            }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = colors.text, fontSize = titleSize.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(detail, color = colors.muted, fontSize = 13.sp)
        }
        Spacer(Modifier.width(8.dp))
        // The back chevron turned to point down (open) or right (closed).
        GlyphIcon(Glyph.BACK, colors.muted, 20.dp, Modifier.rotate(if (open) -90f else 180f))
    }
}

/**
 * The "On this phone" heading: how many regions and the space they take, and
 * "Update all" when the manifest has newer versions of some of them.
 */
@Composable
fun OnPhoneHeader(
    regions: Int,
    usedBytes: Long?,
    updates: Int,
    updateBytes: Long,
    formatBytes: (Long) -> String,
    onUpdateAll: () -> Unit,
    /** Installed regions replaced by smaller ones, which Update all leaves alone (SwitchTexts.replacedLine); null when none. */
    replaced: String? = null,
) {
    val colors = LocalOrbitColors.current
    Column(Modifier.fillMaxWidth().padding(top = 6.dp, start = 4.dp)) {
        val detail = buildList {
            add(if (regions == 1) "1 region" else "$regions regions")
            usedBytes?.takeIf { it > 0 }?.let { add(formatBytes(it)) }
        }.joinToString(" · ")
        Text(
            "On this phone · $detail",
            color = colors.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.semantics { heading() },
        )
        if (updates > 0) {
            Spacer(Modifier.padding(top = 8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    (if (updates == 1) "1 update" else "$updates updates") + " · ${formatBytes(updateBytes)} to download",
                    color = colors.warningInk, fontSize = 13.sp, modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(10.dp))
                PrimaryButton("Update all", onClick = onUpdateAll)
            }
        }
        if (replaced != null) {
            Spacer(Modifier.padding(top = 4.dp))
            Text(replaced, color = colors.muted, fontSize = 13.sp)
        }
    }
}
