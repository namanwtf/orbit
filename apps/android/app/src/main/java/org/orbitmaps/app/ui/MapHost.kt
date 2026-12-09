package org.orbitmaps.app.ui

import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.orbitmaps.app.map.MapController
import org.orbitmaps.app.map.MapViewLifecycle

/**
 * MapLibre's MapView inside Compose, driven by the screen's lifecycle
 * ([MapViewLifecycle]): onStart/onResume/onPause/onStop/onDestroy follow the
 * activity, onLowMemory follows the system's memory callbacks. While the
 * screen is stopped MapLibre's render thread is paused and the controller's
 * changes wait (MapGate), so the map draws nothing in the background.
 */
@Composable
fun MapHost(modifier: Modifier = Modifier, onReady: (MapController) -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember {
        val options = MapLibreMapOptions.createFromAttributes(context)
            .textureMode(false)
            .attributionEnabled(false)
            .logoEnabled(false)
            .compassEnabled(false)
        MapView(context, options).apply {
            onCreate(null)
            opaqueSurface(this)
        }
    }
    val driver = remember(mapView) {
        MapViewLifecycle(
            object : MapViewLifecycle.Target {
                override fun onStart() = mapView.onStart()
                override fun onResume() = mapView.onResume()
                override fun onPause() = mapView.onPause()
                override fun onStop() = mapView.onStop()
                override fun onDestroy() = mapView.onDestroy()
                override fun onLowMemory() = mapView.onLowMemory()
            },
        ).also { d -> mapView.getMapAsync { map -> if (!d.destroyed) onReady(MapController(context, mapView, map, d.gate)) } }
    }
    // Destroyed when the map leaves the composition (registered first, so disposed last).
    DisposableEffect(driver) {
        val app = context.applicationContext
        val memory = object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                if (MapViewLifecycle.releasesMemory(level)) driver.lowMemory()
            }

            override fun onConfigurationChanged(newConfig: Configuration) = Unit

            @Deprecated("Deprecated in Java")
            override fun onLowMemory() = driver.lowMemory()
        }
        app.registerComponentCallbacks(memory)
        onDispose {
            app.unregisterComponentCallbacks(memory)
            driver.destroy()
        }
    }
    DisposableEffect(lifecycle, driver) {
        // Added late, the observer is first given the events it missed (ON_START, ON_RESUME).
        val observer = LifecycleEventObserver { _, event -> driver.handle(event) }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            // A different lifecycle owner catches up again from ON_START.
            driver.stop()
        }
    }
    AndroidView(factory = { mapView }, modifier = modifier)
}

/**
 * Makes the map's drawing surface (a [SurfaceView] under [view]) opaque.
 * MapLibre creates it see-through (PixelFormat.TRANSPARENT), so wherever a
 * frame leaves the alpha under 1 the display shows the black behind the
 * surface instead of the map: the light worlds' ground past the tiles' edge,
 * and every frosted panel over such a spot, came out black or grey on the
 * test emulator although their colours were right. Nothing is meant to show
 * through the map, so its alpha is ignored. Set before the surface exists
 * (right after the map view is made), so nothing is created twice.
 */
internal fun opaqueSurface(view: View) {
    when (view) {
        is SurfaceView -> view.holder.setFormat(PixelFormat.OPAQUE)
        is ViewGroup -> for (i in 0 until view.childCount) opaqueSurface(view.getChildAt(i))
    }
}
