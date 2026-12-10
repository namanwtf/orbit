package org.orbitmaps.app.e2e

import org.maplibre.android.style.layers.BackgroundLayer

/**
 * Which theme the map's live style is in, read back from MapLibre rather
 * than from the screen: the luminance of the style's background layer
 * (Orbit day #f4f2ec, Orbit night #121826, assets/styles). It changes as soon
 * as the app's new style has loaded, however slowly frames reach the screen,
 * so a check on it measures the app, and a check on the pixels measures the
 * drawing too.
 */
object StyleTheme {
    /** The background layer of the Orbit styles. */
    const val BACKGROUND = "background"

    /** Luminance (0 to 1) of an opaque ARGB colour. */
    fun luminance(argb: Int): Double =
        (0.2126 * ((argb shr 16) and 0xFF) + 0.7152 * ((argb shr 8) and 0xFF) + 0.0722 * (argb and 0xFF)) / 255.0

    /** The luminance of the live style's background; null while there is no fully loaded style or no background layer. */
    fun backgroundLuminance(frames: MapFrames): Double? {
        var result: Double? = null
        Device.instrumentation.runOnMainSync {
            val style = frames.map?.style ?: return@runOnMainSync
            if (!style.isFullyLoaded) return@runOnMainSync
            val layer = style.getLayer(BACKGROUND) as? BackgroundLayer ?: return@runOnMainSync
            result = runCatching { luminance(layer.backgroundColorAsInt) }.getOrNull()
        }
        return result
    }
}
