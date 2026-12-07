package org.orbitmaps.app.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.orbitmaps.app.search.SearchReading
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * In place of an empty result list while the region's place index is still
 * being read: one plain line, "Reading places in Amsterdam…", on the same
 * frosted panel as "No matches offline". Static (no spinner); the results
 * replace it by themselves once the index is read.
 */
@Composable
fun SearchReadingPanel(region: String) {
    val colors = LocalOrbitColors.current
    Panel {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LeadingDisc { GlyphIcon(Glyph.SEARCH, colors.accentInk, 20.dp) }
            Spacer(Modifier.width(12.dp))
            Text(SearchReading.line(region), color = colors.text, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
