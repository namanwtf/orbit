package org.orbitmaps.app.ui.theme

import android.content.ContentResolver
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext

/**
 * The system "Remove animations" setting (Accessibility, or the developer
 * options' transition and animator scales set to 0). With it on, Orbit
 * draws no pulses or fades and moves the map camera in one step.
 */
object ReduceMotion {
    /** The global settings that "Remove animations" sets to 0. */
    val KEYS = listOf(Settings.Global.TRANSITION_ANIMATION_SCALE, Settings.Global.ANIMATOR_DURATION_SCALE)

    /** Reduced when either scale is 0 (a missing setting reads as 1, the default). */
    fun fromScales(transitionScale: Float, animatorScale: Float): Boolean = transitionScale == 0f || animatorScale == 0f

    fun read(resolver: ContentResolver): Boolean = runCatching {
        fromScales(
            Settings.Global.getFloat(resolver, Settings.Global.TRANSITION_ANIMATION_SCALE, 1f),
            Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f),
        )
    }.getOrDefault(false)

    /**
     * Duration of an animated camera move: [ms], or 1 ms (one frame: MapLibre
     * refuses 0 for an animated move) when motion is reduced.
     */
    fun cameraMs(ms: Int, reduced: Boolean): Int = if (reduced) 1 else ms

    /** Duration of a camera fit, where 0 means "move at once". */
    fun fitMs(ms: Int, reduced: Boolean): Int = if (reduced) 0 else ms

    /** Duration of a UI fade or tween. */
    fun tweenMs(ms: Int, reduced: Boolean): Int = if (reduced) 0 else ms
}

/** True while the system asks for no animations (see [ReduceMotion]). */
val LocalReduceMotion = staticCompositionLocalOf { false }

/**
 * The current [ReduceMotion] state, updated when the user changes the
 * setting (a content observer, no polling).
 */
@Composable
fun rememberReduceMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    var reduced by remember(resolver) { mutableStateOf(ReduceMotion.read(resolver)) }
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                reduced = ReduceMotion.read(resolver)
            }
        }
        for (key in ReduceMotion.KEYS) {
            runCatching { resolver.registerContentObserver(Settings.Global.getUriFor(key), false, observer) }
        }
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return reduced
}
