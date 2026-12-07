package org.orbitmaps.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * A one-time note on the route sheet for phones that limit Orbit's battery use: several makers'
 * Android versions stop a background app's foreground service after a while, which ends voice
 * guidance with the screen off and nothing on screen says why. Shown once, the first time routes
 * show while Android optimises Orbit's battery use (read with PowerManager, no permission), with a
 * link to the system's battery optimisation list where the user can let Orbit run. Nothing changes
 * by itself and nothing is asked again.
 */
object BatteryHint {
    const val TEXT = "Some phones stop navigation in the background to save battery."
    const val ACTION = "Let Orbit run in the background"

    /** Offered on this sheet: not shown before ([seen]) and Android limits the app's battery use ([limited]; null when unknown). */
    fun offered(seen: Boolean, limited: Boolean?): Boolean = !seen && limited == true

    /** On screen when [offered], routes are on the sheet and the sheet's other one-time hint ([otherHint]) is not. */
    fun visible(offered: Boolean, routesShown: Boolean, otherHint: Boolean): Boolean = offered && routesShown && !otherHint

    /** Whether Android optimises (limits) the app's battery use, null when it cannot say. */
    fun limited(context: Context): Boolean? =
        context.getSystemService(PowerManager::class.java)?.let { !it.isIgnoringBatteryOptimizations(context.packageName) }

    /** The battery optimisation list; the app's own settings page where a phone has no such list. */
    fun openSettings(context: Context) {
        try {
            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            try {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
            } catch (_: ActivityNotFoundException) {
            }
        }
    }
}

/** Whether the battery hint was shown, in its own preferences file on the phone. */
class BatteryHintPrefs(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences(FILE, Context.MODE_PRIVATE))

    val seen: Boolean get() = prefs.getBoolean(KEY_SEEN, false)

    fun markSeen() {
        prefs.edit().putBoolean(KEY_SEEN, true).apply()
    }

    companion object {
        const val FILE = "orbit_hints"
        const val KEY_SEEN = "battery_hint_seen"
    }
}

/**
 * The route sheet's battery note: [BatteryHint.visible] decides, read once per sheet (so it stays
 * on screen while the sheet is open and is gone the next time), and marked seen when it shows.
 */
@Composable
fun BatteryHintNote(routesShown: Boolean, otherHint: Boolean) {
    val context = LocalContext.current
    val prefs = remember { BatteryHintPrefs(context) }
    val offered = remember { BatteryHint.offered(prefs.seen, BatteryHint.limited(context)) }
    val visible = BatteryHint.visible(offered, routesShown, otherHint)
    LaunchedEffect(visible) { if (visible) prefs.markSeen() }
    if (!visible) return
    val colors = LocalOrbitColors.current
    Column(Modifier.padding(top = 6.dp)) {
        Text(BatteryHint.TEXT, color = colors.muted, fontSize = 12.sp)
        Text(
            BatteryHint.ACTION,
            color = colors.accentInk,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.minTouchHeight().clickable(role = Role.Button) { BatteryHint.openSettings(context) },
        )
    }
}
