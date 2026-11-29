package org.orbitmaps.app.location

import android.location.Location
import com.stadiamaps.ferrostar.core.location.NavigationLocationProviding
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.orbitmaps.app.location.fusion.DeadReckoner
import org.orbitmaps.app.nav.SwitchingLocationProvider
import org.orbitmaps.app.nav.TravelMode

class NavigationFixIntervalTest {
    /** Remembers the interval each subscription asked for. */
    private class RecordingProvider : NavigationLocationProviding {
        val asked = mutableListOf<Long>()
        override suspend fun lastLocation(): Location? = null
        override fun locationUpdates(intervalMillis: Long): Flow<Location> {
            asked += intervalMillis
            return emptyFlow()
        }
    }

    @Test
    fun theTripsModeIntervalReachesTheGps() = runBlocking {
        val gps = RecordingProvider()
        val switching = SwitchingLocationProvider(gps)
        // Ferrostar subscribes with its default 1 s; on foot the GPS is asked for 2 s.
        switching.fixIntervalMs = TravelMode.WALK.navigationFixIntervalMs
        switching.locationUpdates(1_000L).toList()
        // Through the outage bridge too (the stream Ferrostar follows in the app).
        val bridged = DeadReckoningProvider(gps, route = { null })
        SwitchingLocationProvider(bridged).apply { fixIntervalMs = 2_000L }.locationUpdates(1_000L).toList()
        // Without an override (simulation, after the trip), Ferrostar's own interval.
        switching.fixIntervalMs = null
        switching.locationUpdates(1_000L).toList()
        assertEquals(listOf(2_000L, 2_000L, 1_000L), gps.asked)
    }

    @Test
    fun everyModeHasItsInterval() {
        assertEquals(2_000L, TravelMode.WALK.navigationFixIntervalMs)
        for (m in listOf(TravelMode.DRIVE, TravelMode.TWO_WHEELER, TravelMode.BIKE)) assertEquals(1_000L, m.navigationFixIntervalMs)
    }

    @Test
    fun aSlowerIntervalWaitsLongerBeforeBridging() {
        val base = DeadReckoner.OUTAGE_AFTER_MS
        assertEquals(2_500L, DeadReckoningProvider.outageAfterMs(base, 1_000L))
        // On foot: one late 2 s fix is not an outage; two missed fixes and a bit are.
        assertEquals(4_500L, DeadReckoningProvider.outageAfterMs(base, 2_000L))
    }
}
