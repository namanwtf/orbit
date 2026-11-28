package org.orbitmaps.app.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.location.fusion.CompassReading

class CompassLifecycleTest {
    /** Counts registrations like SensorManager would: one listener at a time. */
    private class FakeSensor(var present: Boolean = true) : CompassSensor {
        var registrations = 0
        var unregistrations = 0
        var listener: ((CompassReading) -> Unit)? = null
        val registered: Boolean get() = listener != null

        override fun available() = present

        override fun start(onReading: (CompassReading) -> Unit): AutoCloseable {
            check(listener == null) { "registered twice" }
            registrations++
            listener = onReading
            return AutoCloseable {
                if (listener != null) unregistrations++
                listener = null
            }
        }

        fun emit(deg: Double) = listener?.invoke(CompassReading(deg, 5.0, 0L))
    }

    /** A manual clock and timer: tasks run only when [advance] passes their time. */
    private class FakeTime : Timer {
        var now = 1_000L
        private val tasks = mutableListOf<Triple<Long, () -> Unit, BooleanArray>>()

        override fun schedule(delayMs: Long, block: () -> Unit): AutoCloseable {
            val cancelled = BooleanArray(1)
            tasks += Triple(now + delayMs, block, cancelled)
            return AutoCloseable { cancelled[0] = true }
        }

        fun advance(ms: Long) {
            val end = now + ms
            while (true) {
                val next = tasks.filter { !it.third[0] && it.first <= end }.minByOrNull { it.first } ?: break
                tasks.remove(next)
                now = next.first
                next.second()
            }
            now = end
        }

        val pending: Int get() = tasks.count { !it.third[0] }
    }

    private val sensor = FakeSensor()
    private val time = FakeTime()
    private val compass = CompassLifecycle(sensor, time, clock = { time.now })

    /** One navigation fix a second for [seconds], with [wanted] each time. */
    private fun fixes(seconds: Int, wanted: Boolean, active: Boolean = true) {
        repeat(seconds) {
            compass.update(active, wanted)
            time.advance(1_000)
        }
    }

    @Test
    fun notRegisteredUntilPositioningWantsIt() {
        fixes(30, wanted = false)
        assertEquals(0, sensor.registrations)
        assertFalse(compass.registered)
    }

    @Test
    fun registeredOnceWhileWantedAndLingersAfter() {
        fixes(20, wanted = true)
        assertEquals(1, sensor.registrations)
        assertTrue(sensor.registered)
        // No longer wanted: kept for the linger, then released.
        fixes(5, wanted = false)
        assertTrue(sensor.registered)
        fixes(6, wanted = false)
        assertFalse(sensor.registered)
        assertEquals(1, sensor.unregistrations)
        assertEquals(1, sensor.registrations)
    }

    @Test
    fun lingerEndsWithoutAnyFurtherFix() {
        // GPS gone quiet (no more fixes, so no more update calls): the timer releases the sensor.
        compass.update(active = true, wanted = true)
        assertTrue(sensor.registered)
        time.advance(9_999)
        assertTrue(sensor.registered)
        time.advance(2)
        assertFalse(sensor.registered)
        assertEquals(0, time.pending)
    }

    @Test
    fun renewedWantKeepsItRegisteredPastTheFirstLinger() {
        compass.update(active = true, wanted = true)
        time.advance(8_000)
        compass.update(active = true, wanted = true)
        time.advance(8_000) // 16 s after the first want, 8 s after the last
        assertTrue(sensor.registered)
        time.advance(2_001)
        assertFalse(sensor.registered)
        assertEquals(1, sensor.registrations)
    }

    @Test
    fun everyEndOfNavigationReleasesAtOnce() {
        // Arrival, End from the notification, ending in the app, app to background:
        // the view model passes active = false or calls release(); both unregister now.
        for (end in listOf<(CompassLifecycle) -> Unit>({ it.update(active = false, wanted = true) }, { it.release() })) {
            compass.update(active = true, wanted = true)
            sensor.emit(90.0)
            assertTrue(sensor.registered)
            assertNotNull(compass.reading())
            end(compass)
            assertFalse(sensor.registered)
            assertNull("the last reading is forgotten", compass.reading())
            // Nothing comes back on its own: no timer left, no registration after the linger.
            time.advance(60_000)
            assertFalse(sensor.registered)
            assertEquals(0, time.pending)
        }
        assertEquals(2, sensor.registrations)
        assertEquals(2, sensor.unregistrations)
    }

    @Test
    fun aReleasedWantDoesNotComeBackOnResume() {
        compass.update(active = true, wanted = true)
        compass.update(active = false, wanted = true) // background
        time.advance(2_000)
        // Back in the foreground: the old want does not register it again; a new one does.
        compass.update(active = true, wanted = false)
        assertFalse(sensor.registered)
        compass.update(active = true, wanted = true)
        assertTrue(sensor.registered)
    }

    @Test
    fun readingsAreFreshOrNothing() {
        compass.update(active = true, wanted = true)
        sensor.emit(123.0)
        assertEquals(123.0, compass.reading()!!.degrees, 0.0)
        time.advance(CompassLifecycle.MAX_AGE_MS + 1)
        assertNull(compass.reading())
    }

    @Test
    fun noSensorNoRegistration() {
        sensor.present = false
        fixes(5, wanted = true)
        assertEquals(0, sensor.registrations)
        assertFalse(compass.registered)
    }
}
