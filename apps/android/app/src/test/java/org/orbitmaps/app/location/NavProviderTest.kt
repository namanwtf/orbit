package org.orbitmaps.app.location

import android.location.LocationManager
import android.os.Build
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The navigation stream prefers the device's sensor-fused provider where the phone offers one, so it
 * rides through brief GPS dropouts; everywhere else it stays on the raw GPS provider, exactly as before.
 *
 * A pure test of [GpsLocationProvider.navProvider]: the provider names and API codes are compile-time
 * constants, so nothing here touches the platform at runtime.
 */
class NavProviderTest {
    private val fused = LocationManager.FUSED_PROVIDER
    private val gps = LocationManager.GPS_PROVIDER

    @Test
    fun belowApi31StaysOnGps() {
        // The public fused provider only exists from API 31; older phones keep raw GPS even if "fused" is somehow listed.
        assertEquals(gps, GpsLocationProvider.navProvider(Build.VERSION_CODES.R, setOf(fused, gps)))
        assertEquals(gps, GpsLocationProvider.navProvider(26, setOf(fused, gps, "network")))
    }

    @Test
    fun api31PlusWithFusedPrefersFused() {
        assertEquals(fused, GpsLocationProvider.navProvider(Build.VERSION_CODES.S, setOf(gps, fused, "network")))
        assertEquals(fused, GpsLocationProvider.navProvider(36, setOf(fused, gps)))
    }

    @Test
    fun api31PlusWithoutFusedFallsBackToGps() {
        assertEquals(gps, GpsLocationProvider.navProvider(Build.VERSION_CODES.S, setOf(gps, "network", "passive")))
        assertEquals(gps, GpsLocationProvider.navProvider(36, emptySet()))
    }
}
