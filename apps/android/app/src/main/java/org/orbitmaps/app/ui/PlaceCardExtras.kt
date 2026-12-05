package org.orbitmaps.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.orbitmaps.app.places.PlusCode
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * Small additions to the place card (ui/PlaceCard): the street address a
 * pack's search index carries, and the place's plus code (Open Location Code),
 * computed on the phone, that copies to the clipboard when tapped.
 */

/** "Plus code 7JWVJ675+HJ": tap to copy (the clipboard needs no permission). Nothing for a point that has no code. */
@Composable
fun PlusCodeLine(lat: Double, lon: Double, modifier: Modifier = Modifier) {
    val code = PlusCode.encode(lat, lon) ?: return
    val c = LocalOrbitColors.current
    val context = LocalContext.current
    Text(
        "Plus code $code",
        color = c.accentInk,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        textDecoration = TextDecoration.Underline,
        // Two lines at most: at a large font size the code wraps under "Plus code" instead of being cut.
        maxLines = 2,
        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        modifier = modifier
            .clickable(onClickLabel = "Copy plus code", role = Role.Button) { copyPlusCode(context, code) }
            .semantics { contentDescription = "Plus code $code. Tap to copy" }
            .minTouchHeight(),
    )
}

/** The place's address on one line, under its hours. */
@Composable
fun AddressLine(address: String) {
    val c = LocalOrbitColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(OrbitRadii.control))
            .background(c.inset)
            .semantics(mergeDescendants = true) { contentDescription = "Address: $address" }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlaceGlyphIcon(PlaceGlyph.PIN, c.accentInk, 18.dp)
        Spacer(Modifier.width(10.dp))
        Text(address, color = c.text, fontSize = 14.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

private fun copyPlusCode(context: Context, code: String) {
    runCatching {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Plus code", code))
        // Android 13+ confirms a copy itself.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) Toast.makeText(context, "Plus code copied", Toast.LENGTH_SHORT).show()
    }
}
