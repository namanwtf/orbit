package org.orbitmaps.app.location

import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.location.fusion.CompassReading
import org.orbitmaps.app.location.fusion.HeadingArbiter
import kotlin.math.abs
import kotlin.math.atan2

/**
 * The phone's heading from the rotation-vector sensor, the last resort of the
 * heading arbiter. The sensor is registered only while [updates] is
 * collected — the view model does that only while navigating with the screen
 * on and nothing better than the compass, or on foot, where it shows which way
 * the walker faces (see `HeadingArbiter.wantsCompass`) — and sampled every [SAMPLING_PERIOD_US] (slower than `SENSOR_DELAY_UI`), with
 * batching allowed, so the sensor hub can sleep between reports.
 *
 * Heading is converted to true north with the local magnetic declination
 * (`GeomagneticField`, a model computed on the phone: no network). In a car
 * mount the phone stands upright and the heading is that of its back (where
 * the car is going); lying flat in portrait it is that of its top edge. Lying
 * flat in landscape, and while the sensor reports itself unreliable, no
 * reading is given at all.
 */
class RotationHeadingSensor(context: Context) {
    private val sensors: SensorManager? = context.getSystemService(SensorManager::class.java)

    fun available(): Boolean = sensors?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) != null

    /**
     * @param where a recent position, for the declination (none: magnetic north is used).
     * @param landscape whether the screen is in landscape now.
     */
    fun updates(where: () -> LngLat?, landscape: () -> Boolean): Flow<CompassReading> {
        val sm = sensors ?: return emptyFlow()
        val sensor = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) ?: return emptyFlow()
        return callbackFlow {
            val r = FloatArray(9)
            var declination: Double? = null
            var reliable = true
            val listener = object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) {
                    if (!reliable) return
                    SensorManager.getRotationMatrixFromVector(r, event.values)
                    val deg = headingFromRotation(r, landscape()) ?: return
                    if (declination == null) {
                        declination = where()?.let { p ->
                            GeomagneticField(p.lat.toFloat(), p.lon.toFloat(), 0f, System.currentTimeMillis()).declination.toDouble()
                        }
                    }
                    // values[4]: estimated heading accuracy in radians (-1 or absent when unknown).
                    val acc = event.values.getOrNull(4)?.takeIf { it > 0 }?.let { Math.toDegrees(it.toDouble()) }
                    trySend(CompassReading(HeadingArbiter.norm(deg + (declination ?: 0.0)), acc, System.currentTimeMillis()))
                }

                override fun onAccuracyChanged(s: Sensor?, accuracy: Int) {
                    reliable = accuracy != SensorManager.SENSOR_STATUS_UNRELIABLE
                }
            }
            sm.registerListener(listener, sensor, SAMPLING_PERIOD_US, MAX_REPORT_LATENCY_US)
            awaitClose { sm.unregisterListener(listener) }
        }
    }

    /**
     * This sensor as a [CompassSensor] for [CompassLifecycle]: each start
     * collects [updates] in [scope] (registering the listener), each close
     * cancels the collection (unregistering it).
     */
    fun asCompassSensor(scope: CoroutineScope, where: () -> LngLat?, landscape: () -> Boolean): CompassSensor = object : CompassSensor {
        override fun available(): Boolean = this@RotationHeadingSensor.available()

        override fun start(onReading: (CompassReading) -> Unit): AutoCloseable {
            val job = scope.launch { updates(where, landscape).collect { onReading(it) } }
            return AutoCloseable { job.cancel() }
        }
    }

    companion object {
        /** 5 Hz: slower than SENSOR_DELAY_UI (≈16 Hz); the heading is only used at the 1 Hz fix rate. */
        const val SAMPLING_PERIOD_US = 200_000

        /** Let the sensor hub batch reports for up to half a second. */
        const val MAX_REPORT_LATENCY_US = 500_000

        /**
         * Magnetic heading (degrees) from a rotation matrix (device → east/north/up,
         * row-major as `SensorManager` fills it), or null when the pose gives none.
         */
        fun headingFromRotation(r: FloatArray, landscape: Boolean): Double? {
            // Up-component of the device z axis (out of the screen): ~±1 flat, ~0 upright.
            val zUp = r[8]
            return if (abs(zUp) < UPRIGHT_Z) {
                // Upright (car mount): the back of the phone (-z) points where the car goes,
                // whatever the screen rotation.
                deg(atan2(-r[2].toDouble(), -r[5].toDouble()))
            } else {
                if (landscape) return null
                // Flat in portrait: the top edge (+y).
                deg(atan2(r[1].toDouble(), r[4].toDouble()))
            }
        }

        private const val UPRIGHT_Z = 0.7f

        private fun deg(rad: Double): Double = HeadingArbiter.norm(Math.toDegrees(rad))
    }
}
