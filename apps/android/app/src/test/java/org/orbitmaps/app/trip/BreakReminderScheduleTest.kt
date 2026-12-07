package org.orbitmaps.app.trip

import android.content.SharedPreferences
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Delay
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.settings.BreakReminder
import org.orbitmaps.app.settings.OrbitSettings
import java.util.PriorityQueue
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resume

/**
 * Drives the real [TripSafety] and [BreakTimer] on a virtual clock: the break
 * prompt's single wake-up must not spin when the boundary falls inside a long stop.
 */
@OptIn(InternalCoroutinesApi::class)
class BreakReminderScheduleTest {
    /** A one-thread dispatcher on a made-up clock; [advanceTo] runs everything due, with a step budget. */
    private class VirtualTime : CoroutineDispatcher(), Delay {
        var now = 0L
            private set
        var steps = 0
            private set
        private var seq = 0L
        private val queue = PriorityQueue<Triple<Long, Long, Runnable>>(compareBy({ it.first }, { it.second }))

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            queue += Triple(now, seq++, block)
        }

        override fun scheduleResumeAfterDelay(timeMillis: Long, continuation: CancellableContinuation<Unit>) {
            queue += Triple(now + timeMillis, seq++, Runnable { continuation.resume(Unit) })
        }

        /** Runs every task due by [t]; fails when more than [budget] run (a busy loop). */
        fun advanceTo(t: Long, budget: Int = 1_000) {
            var ran = 0
            while (true) {
                val next = queue.peek() ?: break
                if (next.first > t) break
                queue.poll()
                now = maxOf(now, next.first)
                next.third.run()
                steps++
                if (++ran > budget) throw AssertionError("more than $budget tasks by t=$t: the break timer is spinning")
            }
            now = maxOf(now, t)
        }
    }

    private class MemoryPrefs : SharedPreferences {
        val values = HashMap<String, Any?>()
        override fun getAll(): Map<String, *> = HashMap(values)
        override fun getString(key: String, defValue: String?): String? = values[key] as String? ?: defValue
        override fun getStringSet(key: String, defValues: Set<String>?): Set<String>? = defValues
        override fun getInt(key: String, defValue: Int): Int = defValue
        override fun getLong(key: String, defValue: Long): Long = defValue
        override fun getFloat(key: String, defValue: Float): Float = defValue
        override fun getBoolean(key: String, defValue: Boolean): Boolean = defValue
        override fun contains(key: String): Boolean = key in values
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            override fun putString(key: String, value: String?) = apply { values[key] = value }
            override fun putStringSet(key: String, values: Set<String>?) = this
            override fun putInt(key: String, value: Int) = this
            override fun putLong(key: String, value: Long) = this
            override fun putFloat(key: String, value: Float) = this
            override fun putBoolean(key: String, value: Boolean) = this
            override fun remove(key: String) = apply { values.remove(key) }
            override fun clear() = apply { values.clear() }
            override fun commit() = true
            override fun apply() {}
        }
    }

    private val time = VirtualTime()
    private val scope = CoroutineScope(SupervisorJob() + time)
    private var reminder = BreakReminder.TWO_HOURS
    private var settingsReads = 0
    private val spoken = mutableListOf<String>()

    private val safety = TripSafety(
        scope = scope,
        store = ParkedCarStore(MemoryPrefs()),
        settings = { settingsReads++; OrbitSettings(breakReminder = reminder) },
        units = { Units(UnitSystem.METRIC) },
        speak = { spoken += it },
        notice = {},
        routeFeatures = { emptyList() },
        travelled = { null },
        places = { null },
        origin = { null },
        elapsedMs = { time.now },
        clockMs = { time.now },
    )

    @After
    fun tearDown() = scope.cancel()

    private val min = 60_000L
    private val hour = 60 * min

    /** One fix a minute from now until [until], moving or stopped. */
    private fun drive(until: Long, moving: Boolean) {
        var t = time.now
        while (t < until) {
            t = minOf(t + min, until)
            time.advanceTo(t)
            safety.onFix(if (moving) 20.0 else 0.0, simulating = false)
        }
    }

    @Test
    fun aLongStopAtTheBoundaryDoesNotSpinAndTheReminderComesAfterDrivingResumes() {
        safety.onTripStart(simulating = false)
        drive(until = 1 * hour + 40 * min, moving = true)
        assertTrue(spoken.isEmpty())

        // Stopped at a service area from 1:40; the 2 h mark arrives 20 minutes into the stop.
        val readsBefore = settingsReads
        val stepsBefore = time.steps
        drive(until = 2 * hour + 10 * min, moving = false)
        assertTrue("no prompt in the middle of a long stop", spoken.isEmpty())
        // The wake-up at 2:00 runs once and plans nothing more: a handful of tasks, not millions.
        assertTrue("tasks run: ${time.steps - stepsBefore}", time.steps - stepsBefore <= 4)
        assertTrue("settings read ${settingsReads - readsBefore} times", settingsReads - readsBefore <= 4)

        // Driving again restarts the count; the next reminder is two hours of driving later.
        drive(until = 2 * hour + 11 * min, moving = true)
        drive(until = 4 * hour + 10 * min, moving = true)
        assertTrue(spoken.isEmpty())
        drive(until = 4 * hour + 12 * min, moving = true)
        assertEquals(1, spoken.size)
        assertTrue(spoken.single().startsWith("You've been driving for 2 hours."))
    }

    @Test
    fun changingTheSettingDuringALongStopPastTheBoundaryPlansNothing() {
        safety.onTripStart(simulating = false)
        drive(until = 1 * hour + 40 * min, moving = true)
        drive(until = 2 * hour + 30 * min, moving = false)
        // Settings -> 3 h while still parked (the view model calls scheduleBreak), then back to 2 h.
        val stepsBefore = time.steps
        reminder = BreakReminder.THREE_HOURS
        safety.scheduleBreak()
        drive(until = 3 * hour + 10 * min, moving = false)
        reminder = BreakReminder.TWO_HOURS
        safety.scheduleBreak()
        drive(until = 3 * hour + 30 * min, moving = false)
        assertTrue("tasks run: ${time.steps - stepsBefore}", time.steps - stepsBefore <= 6)
        assertTrue(spoken.isEmpty())
    }

    @Test
    fun aShortStopAtTheBoundaryStillPrompts() {
        safety.onTripStart(simulating = false)
        drive(until = 1 * hour + 55 * min, moving = true)
        drive(until = 2 * hour + 2 * min, moving = false)
        assertEquals(1, spoken.size)
    }

    @Test
    fun wakeAtIsNullForAPassedBoundaryInALongStop() {
        val t = BreakTimer()
        val limit = 2 * hour
        t.start(0)
        assertEquals(limit, t.wakeAt(0, limit))
        t.onMotion(100 * min, moving = false)
        // 20 minutes stopped at the 2 h mark: nothing to wake for.
        assertNull(t.wakeAt(2 * hour, limit))
        // Only 5 minutes stopped when the mark passed: due now.
        val u = BreakTimer()
        u.start(0)
        u.onMotion(115 * min, moving = false)
        assertEquals(limit, u.wakeAt(2 * hour, limit))
        // Before the boundary the stop does not matter.
        assertEquals(limit, t.wakeAt(110 * min, limit))
        assertNull(t.wakeAt(0, 0))
    }
}
