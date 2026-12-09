package org.orbitmaps.app.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** The `dumpsys location` reading behind the browsing GPS check ([SystemState.locationIntervalsMs]), on recorded lines. */
@RunWith(AndroidJUnit4::class)
@SmallTest
class LocationRequestsTest {
    @Test
    fun readsDurations() {
        assertEquals(5_000L, SystemState.durationMs("5s0ms"))
        assertEquals(1_000L, SystemState.durationMs("1s0ms"))
        assertEquals(60_000L, SystemState.durationMs("1m0s0ms"))
        assertEquals(500L, SystemState.durationMs("500ms"))
        assertEquals(3_723_004L, SystemState.durationMs("1h2m3s4ms"))
        assertNull(SystemState.durationMs(""))
        assertNull(SystemState.durationMs("5x"))
    }

    @Test
    fun readsTheAppsRequestIntervals() {
        val dump = """
            gps provider:
              user 0:
                last location=Location[gps 52.377430,4.900960 hAcc=4.0 et=+1h2m3s rand]
              service: ProviderRequest[@+1s0ms HIGH_ACCURACY, WorkSource{10123 org.orbitmaps.app, 10045 com.example.other}]
              listeners:
                10123/org.orbitmaps.app/7d1f2a Request[@+5s0ms HIGH_ACCURACY minUpdateDistance=5.0] (registered 12s ago)
                10045/com.example.other/11aa Request[@+1s0ms HIGH_ACCURACY]
              Event Log:
                12-09 20:01:02.345: gps provider +registration 10123/org.orbitmaps.app/91c0 -> Request[@+1s0ms HIGH_ACCURACY]
                12-09 20:03:04.567: gps provider -registration 10123/org.orbitmaps.app/91c0
            passive provider:
                10123/org.orbitmaps.app/22bb Request[PASSIVE]
        """.trimIndent()
        assertEquals(listOf(5_000L), SystemState.locationIntervalsMs(dump, "org.orbitmaps.app"))
        assertEquals(listOf(1_000L), SystemState.locationIntervalsMs(dump, "com.example.other"))
        assertEquals(emptyList<Long>(), SystemState.locationIntervalsMs(dump, "org.nothing"))
    }
}
