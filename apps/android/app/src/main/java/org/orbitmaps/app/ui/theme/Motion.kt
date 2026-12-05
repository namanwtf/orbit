package org.orbitmaps.app.ui.theme

import android.content.ContentResolver
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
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

/**
 * The one easing and duration all of Orbit's signature one-shot motion shares
 * — the arrival moment, the reroute cue, and any future eased touch — so they
 * read as one hand. A gentle "emphasised decelerate": it sets off at pace and
 * eases softly to rest. Every use is a single tween that runs once and then
 * stays put; nothing here loops or runs per frame, keeping the 0-idle-frame
 * battery stance. With "Remove animations" on it collapses to no duration, so
 * the motion becomes a static state (see [ReduceMotion]).
 */
object OrbitMotion {
    /** How long a signature ease runs, in milliseconds. */
    const val DURATION_MS = 420

    /** The shared easing curve (a decelerate: fast in, soft to settle). */
    val Easing: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /**
     * A one-shot tween with the shared curve and duration, or an instant
     * ([ReduceMotion.tweenMs] = 0) snap when motion is reduced. Used for the
     * single `animate*AsState`/transition each signature touch runs.
     */
    fun <T> spec(reduced: Boolean): TweenSpec<T> = tween(ReduceMotion.tweenMs(DURATION_MS, reduced), easing = Easing)
}

/**
 * The springs of the browse surfaces (sheets, cards, settings groups), read
 * from the theme's [androidx.compose.material3.MotionScheme] so every moving
 * part shares one physics: *spatial* specs for anything that changes size or
 * position (they may overshoot a touch), *effects* specs for alpha and colour
 * (critically damped, never wobble). With "Remove animations" on, each one
 * is a [snap]: the state changes in one frame (see [ReduceMotion]).
 */
object OrbitSprings {
    @Composable
    fun <T> spatial(): FiniteAnimationSpec<T> = if (LocalReduceMotion.current) snap() else MaterialTheme.motionScheme.defaultSpatialSpec()

    @Composable
    fun <T> fastSpatial(): FiniteAnimationSpec<T> = if (LocalReduceMotion.current) snap() else MaterialTheme.motionScheme.fastSpatialSpec()

    @Composable
    fun <T> effects(): FiniteAnimationSpec<T> = if (LocalReduceMotion.current) snap() else MaterialTheme.motionScheme.defaultEffectsSpec()

    @Composable
    fun <T> fastEffects(): FiniteAnimationSpec<T> = if (LocalReduceMotion.current) snap() else MaterialTheme.motionScheme.fastEffectsSpec()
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
