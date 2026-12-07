package org.orbitmaps.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * Orbit's one dialog: the questions and small forms of every screen (Reset
 * settings, Delete region, Download on mobile data, Rename…). The same slots
 * as the Material alert dialog, drawn as [OrbitDialogCard] in the theme's
 * colours, so a dialog always matches the screen and the day or night theme
 * under it instead of the platform's light or dark default.
 *
 * Back and a tap outside call [onDismissRequest]. The buttons sit at the end
 * of the last row, [dismissButton] before [confirmButton], and wrap onto a
 * second row when the font is large.
 */
@Composable
fun OrbitDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    properties: DialogProperties = DialogProperties(),
) {
    Dialog(onDismissRequest = onDismissRequest, properties = properties) {
        OrbitDialogCard(
            // TalkBack: a dialog pane, like the platform's own dialogs.
            modifier = modifier.semantics { paneTitle = "Dialog" },
            title = title,
            text = text,
            buttons = {
                dismissButton?.invoke()
                confirmButton()
            },
        )
    }
}

/**
 * The card every Orbit dialog is drawn on: a solid panel in the theme's
 * colours with the card radius ([OrbitRadii.card]) and the frosted rim, a
 * bold title (a heading for TalkBack), the body text and the buttons at the
 * end. [OrbitDialog] puts it in a dialog window; the drive screen's "End
 * navigation?" shows it over the live map instead (ui/NavigationOverlay).
 */
@Composable
fun OrbitDialogCard(
    title: (@Composable () -> Unit)?,
    text: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier,
    buttons: @Composable FlowRowScope.() -> Unit,
) {
    val colors = LocalOrbitColors.current
    Frosted(
        modifier.widthIn(min = 280.dp, max = 560.dp),
        RoundedCornerShape(OrbitRadii.card),
        tint = colors.panelSolid,
    ) {
        Column(Modifier.padding(start = 22.dp, end = 22.dp, top = 22.dp, bottom = 16.dp)) {
            CompositionLocalProvider(LocalContentColor provides colors.text) {
                if (title != null) {
                    ProvideTextStyle(TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold)) {
                        Box(Modifier.semantics { heading() }) { title() }
                    }
                    Spacer(Modifier.height(if (text != null) 10.dp else 18.dp))
                }
                if (text != null) {
                    // Long bodies give way (and scroll, where the body scrolls) so the buttons stay on screen.
                    Box(Modifier.weight(1f, fill = false)) {
                        ProvideTextStyle(TextStyle(fontSize = 15.sp, lineHeight = 21.sp)) { text() }
                    }
                    Spacer(Modifier.height(18.dp))
                }
                FlowRow(
                    Modifier.fillMaxWidth().align(Alignment.End),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    content = buttons,
                )
            }
        }
    }
}

/**
 * Colours for a dialog's text button: [content] (the blue text ink by default)
 * while it can be tapped, and faded while disabled. Set here rather than on
 * the button's Text, which would keep the colour when disabled, so a disabled
 * Save looked like it could be tapped.
 */
@Composable
fun dialogButtonColors(content: Color = LocalOrbitColors.current.accentInk): ButtonColors =
    ButtonDefaults.textButtonColors(contentColor = content, disabledContentColor = LocalOrbitColors.current.muted.copy(alpha = 0.5f))
