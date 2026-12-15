package org.orbitmaps.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * The message chip ([AlertChip]) with a button under its text, and a short [note] under the button:
 * the waiting-for-GPS message with "Use Wi-Fi & mobile network" (location/NetworkFix). The same
 * panel, rim, text and polite live region as [AlertChip]; the button is the primary blue pill, with
 * a 48 dp touch target.
 */
@Composable
fun ActionAlertChip(text: String, action: String, note: String?, onAction: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalOrbitColors.current
    val shape = RoundedCornerShape(OrbitRadii.control)
    Column(
        modifier
            .widthIn(max = 300.dp)
            .clip(shape)
            .background(c.panel)
            .border(1.dp, c.glassEdge, shape)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Text(text, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        Box(
            Modifier
                .minTouchHeight()
                .clip(RoundedCornerShape(999.dp))
                .clickable(role = Role.Button, onClick = onAction),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                action,
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(c.accentFill)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
        if (note != null) {
            Spacer(Modifier.height(4.dp))
            Text(note, color = c.muted, fontSize = 12.sp, lineHeight = 16.sp)
        }
    }
}
