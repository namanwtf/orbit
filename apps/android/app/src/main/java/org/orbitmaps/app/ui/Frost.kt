package org.orbitmaps.app.ui

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.orbitmaps.app.ui.theme.LocalFrost
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import org.orbitmaps.app.ui.theme.LocalReduceMotion
import org.orbitmaps.app.ui.theme.ReduceMotion
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * A small, downscaled copy of the still map, so frosted panels can blur what
 * is behind them. MapLibre draws into its own GL surface, which Compose
 * cannot sample, so the map is read back once when it comes to rest (camera
 * idle, new route or style) and never while it moves or while navigating.
 */
@Stable
class MapBackdrop {
    /** The map at 1/[SCALE] size, or null when there is none (moving, navigating, blur off). */
    var image: ImageBitmap? by mutableStateOf(null)
        private set

    /** False while the map moves under a still image: panels fade to their plain fill. */
    var live: Boolean by mutableStateOf(false)

    fun set(small: Bitmap?) {
        image = small?.asImageBitmap()
        live = small != null
    }

    fun clear() {
        image = null
        live = false
    }

    companion object {
        /** Downscale factor of the copy: 1/8 keeps it ~50 KB and is soft before any blur. */
        const val SCALE = 8

        /**
         * Whether a copy matches the theme it is for. At night the map is dark, so a copy whose mean
         * luminance is above [NIGHT_MAX_LUMINANCE] is a day map still on screen. By day every look's map
         * is light, so a copy under [DAY_MIN_LUMINANCE] is a night map still on screen, or a map not
         * drawn yet: behind the white day glass it would turn the panels grey. Neither is used.
         */
        fun fits(small: Bitmap, night: Boolean): Boolean = fits(meanLuminance(small), night)

        /** [fits] for a copy of mean luminance [luminance]. */
        fun fits(luminance: Double, night: Boolean): Boolean =
            if (night) luminance <= NIGHT_MAX_LUMINANCE else luminance >= DAY_MIN_LUMINANCE

        /** Mean luminance (0 black to 1 white) of a small bitmap, sampled on a grid of at most 32×32. */
        fun meanLuminance(b: Bitmap): Double {
            val sx = maxOf(1, b.width / 32)
            val sy = maxOf(1, b.height / 32)
            var sum = 0.0
            var n = 0
            var y = 0
            while (y < b.height) {
                var x = 0
                while (x < b.width) {
                    sum += luminance(b.getPixel(x, y))
                    n++
                    x += sx
                }
                y += sy
            }
            return if (n == 0) 0.0 else sum / n
        }

        /** Luminance of an ARGB pixel (Rec. 709 weights, no gamma), 0 to 1. */
        fun luminance(argb: Int): Double =
            (0.2126 * ((argb shr 16) and 0xFF) + 0.7152 * ((argb shr 8) and 0xFF) + 0.0722 * (argb and 0xFF)) / 255.0

        /** The night map is dark navy with small bright symbols; a day map is far above this. */
        const val NIGHT_MAX_LUMINANCE = 0.4

        /** Every day look's land is above this, every night look's land and water below (MapBackdropFitTest). A copy refused by mistake only leaves the plain fill. */
        const val DAY_MIN_LUMINANCE = 0.45

        /** Downscale a full map snapshot; the full-size bitmap is released. */
        fun shrink(full: Bitmap): Bitmap {
            val w = (full.width / SCALE).coerceAtLeast(1)
            val h = (full.height / SCALE).coerceAtLeast(1)
            val small = Bitmap.createScaledBitmap(full, w, h, true)
            if (small !== full) full.recycle()
            return small
        }
    }
}

val LocalMapBackdrop = staticCompositionLocalOf<MapBackdrop?> { null }

/**
 * Frosted-glass surface, the Android version of the web app's `.sheet` /
 * `.turn-card` glass: a translucent fill, a 1 dp rim and a top highlight.
 *
 * With [backdrop] (sheets over a still map) on Android 12+ and outside
 * battery saver, the blurred map copy from [LocalMapBackdrop] is drawn under
 * the fill (RenderEffect blur of a 1/8-size image: cheap, and only redrawn
 * when the map comes to rest). Otherwise, and in the moving HUD, the fill is
 * more opaque instead. [tint] replaces the default glass fill (turn card).
 */
@Composable
fun Frosted(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(18.dp),
    tint: Color? = null,
    backdrop: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val c = LocalOrbitColors.current
    val frost = LocalFrost.current
    val source = if (backdrop && frost.blur) LocalMapBackdrop.current else null
    val image = source?.image
    // 0 = plain fill, 1 = glass over the blurred map. Animated so panning
    // the map fades between the two instead of flashing.
    // No fade when the system removes animations.
    val k by animateFloatAsState(if (image != null && source.live) 1f else 0f, tween(ReduceMotion.tweenMs(220, LocalReduceMotion.current)), label = "frost")
    val solid = tint ?: c.glassSolid
    val glass = tint?.let { it.copy(alpha = (it.alpha - 0.15f).coerceAtLeast(0.55f)) } ?: c.glass
    val highlight = c.glassHighlight
    Box(
        modifier
            .clip(shape)
            .border(1.dp, c.glassEdge, shape)
            .drawWithContent {
                drawContent()
                // Top inner highlight, like `inset 0 1px 0` in the web styles.
                drawLine(highlight, Offset(size.height.coerceAtMost(24.dp.toPx()) / 2, 1.dp.toPx()), Offset(size.width - size.height.coerceAtMost(24.dp.toPx()) / 2, 1.dp.toPx()), 1.dp.toPx())
            },
    ) {
        if (image != null) BackdropLayer(image, alpha = { k })
        Spacer(Modifier.matchParentSize().drawBehind { drawRect(lerp(solid, glass, k)) })
        content()
    }
}

/** The blurred map copy, aligned with what is really under this panel. */
@Composable
private fun BoxScope.BackdropLayer(image: ImageBitmap, alpha: () -> Float, blur: Dp = 14.dp) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    Spacer(
        Modifier
            .matchParentSize()
            .onGloballyPositioned { origin = it.positionInRoot() }
            .graphicsLayer {
                this.alpha = alpha()
                val r = blur.toPx()
                renderEffect = BlurEffect(r, r, TileMode.Clamp)
            }
            .drawBehind {
                val k = MapBackdrop.SCALE.toFloat()
                val sx = (origin.x / k).roundToInt().coerceIn(0, image.width - 1)
                val sy = (origin.y / k).roundToInt().coerceIn(0, image.height - 1)
                val sw = ceil(size.width / k).toInt().coerceIn(1, image.width - sx)
                val sh = ceil(size.height / k).toInt().coerceIn(1, image.height - sy)
                drawImage(
                    image,
                    srcOffset = IntOffset(sx, sy),
                    srcSize = IntSize(sw, sh),
                    dstSize = IntSize((sw * k).roundToInt(), (sh * k).roundToInt()),
                    filterQuality = FilterQuality.Low,
                )
            },
    )
}
