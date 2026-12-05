package org.orbitmaps.app.e2e

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import kotlin.math.cos
import kotlin.math.sin

/** QA-only: timed touch gestures injected through UiAutomation, and screen recording around them. */
object Gestures {
    private const val STEP_MS = 16L

    data class Pt(val x: Float, val y: Float)

    private fun inject(e: MotionEvent) {
        Device.instrumentation.uiAutomation.injectInputEvent(e, true)
        e.recycle()
    }

    private fun event(down: Long, action: Int, pts: List<Pt>): MotionEvent {
        val props = Array(pts.size) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        val coords = Array(pts.size) { i -> MotionEvent.PointerCoords().apply { x = pts[i].x; y = pts[i].y; pressure = 1f; size = 1f } }
        return MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, pts.size, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
    }

    /**
     * One finger along [path] segments: each (target, durationMs); a segment to the same point holds still.
     */
    fun drag(start: Pt, segments: List<Pair<Pt, Long>>) {
        val down = SystemClock.uptimeMillis()
        Log.i("PuckProbe", "t=$down TEST finger down ${start.x},${start.y}")
        inject(event(down, MotionEvent.ACTION_DOWN, listOf(start)))
        var at = start
        for ((to, ms) in segments) {
            val steps = (ms / STEP_MS).coerceAtLeast(1)
            for (i in 1..steps) {
                val f = i.toFloat() / steps
                val p = Pt(at.x + (to.x - at.x) * f, at.y + (to.y - at.y) * f)
                SystemClock.sleep(STEP_MS)
                inject(event(down, MotionEvent.ACTION_MOVE, listOf(p)))
            }
            at = to
            Log.i("PuckProbe", "t=${SystemClock.uptimeMillis()} TEST finger at ${at.x},${at.y}")
        }
        inject(event(down, MotionEvent.ACTION_UP, listOf(at)))
        Log.i("PuckProbe", "t=${SystemClock.uptimeMillis()} TEST finger up")
    }

    /**
     * Two fingers about [center]: from radius [r0] at angle [a0] to radius [r1] at angle [a1] (degrees),
     * the pair's centre moving by ([dx],[dy]) (a two-finger tilt is dy with no turn or spread), over [ms].
     */
    fun twoFinger(center: Pt, r0: Float, r1: Float, a0: Double, a1: Double, ms: Long, dx: Float = 0f, dy: Float = 0f) {
        fun pts(f: Float): List<Pt> {
            val r = r0 + (r1 - r0) * f
            val a = Math.toRadians(a0 + (a1 - a0) * f)
            val cx = center.x + dx * f
            val cy = center.y + dy * f
            return listOf(
                Pt((cx + r * cos(a)).toFloat(), (cy + r * sin(a)).toFloat()),
                Pt((cx - r * cos(a)).toFloat(), (cy - r * sin(a)).toFloat()),
            )
        }
        val down = SystemClock.uptimeMillis()
        Log.i("PuckProbe", "t=$down TEST two fingers down")
        val p0 = pts(0f)
        inject(event(down, MotionEvent.ACTION_DOWN, listOf(p0[0])))
        SystemClock.sleep(STEP_MS)
        inject(event(down, MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), p0))
        val steps = (ms / STEP_MS).coerceAtLeast(1)
        var last = p0
        for (i in 1..steps) {
            SystemClock.sleep(STEP_MS)
            last = pts(i.toFloat() / steps)
            inject(event(down, MotionEvent.ACTION_MOVE, last))
        }
        SystemClock.sleep(STEP_MS)
        inject(event(down, MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), last))
        inject(event(down, MotionEvent.ACTION_UP, listOf(last[0])))
        Log.i("PuckProbe", "t=${SystemClock.uptimeMillis()} TEST two fingers up")
    }

    /** Starts `screenrecord` for [seconds] into [path]; close the returned handle after it ends. */
    fun record(path: String, seconds: Int): ParcelFileDescriptor {
        Log.i("PuckProbe", "t=${SystemClock.uptimeMillis()} TEST record $path")
        return Device.instrumentation.uiAutomation.executeShellCommand("screenrecord --time-limit $seconds --size 540x1200 --bit-rate 8000000 $path")
    }
}
