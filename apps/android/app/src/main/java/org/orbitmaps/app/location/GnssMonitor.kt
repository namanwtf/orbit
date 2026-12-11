package org.orbitmaps.app.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.GnssStatus
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import java.util.concurrent.Executor

/**
 * Satellite systems as reported by [GnssStatus.getConstellationType], with the
 * satellite panel's colour for each (the web prototype's: NavIC orange, GPS blue,
 * Galileo violet, BeiDou red, GLONASS green).
 */
enum class Constellation(val label: String, val color: Long) {
    GPS("GPS", 0xFF60A5FA),
    GALILEO("Galileo", 0xFFA78BFA),
    GLONASS("GLONASS", 0xFF34D399),
    BEIDOU("BeiDou", 0xFFF87171),
    QZSS("QZSS", 0xFFEC4899),
    NAVIC("NavIC", 0xFFF97316),
    SBAS("SBAS", 0xFF94A3B8),
    OTHER("Other", 0xFF64748B);

    companion object {
        fun fromType(type: Int): Constellation = when (type) {
            GnssStatus.CONSTELLATION_GPS -> GPS
            GnssStatus.CONSTELLATION_GALILEO -> GALILEO
            GnssStatus.CONSTELLATION_GLONASS -> GLONASS
            GnssStatus.CONSTELLATION_BEIDOU -> BEIDOU
            GnssStatus.CONSTELLATION_QZSS -> QZSS
            GnssStatus.CONSTELLATION_IRNSS -> NAVIC
            GnssStatus.CONSTELLATION_SBAS -> SBAS
            else -> OTHER
        }
    }
}

/** One satellite in view. Elevation and azimuth in degrees, signal (C/N0) in dB-Hz. */
data class Satellite(
    val constellation: Constellation,
    val svid: Int,
    val cn0DbHz: Float,
    val elevationDeg: Float,
    val azimuthDeg: Float,
    val usedInFix: Boolean,
    /** Carrier frequency in MHz when the chip reports it (dual-band phones show L1 and L5 as two entries). */
    val carrierMHz: Float?,
)

data class ConstellationCount(val constellation: Constellation, val inView: Int, val used: Int)

data class GnssSnapshot(val satellites: List<Satellite>) {
    val used: Int get() = satellites.count { it.usedInFix }
    val inView: Int get() = satellites.size

    /**
     * Constellations ordered by satellites in view (then in use), never by
     * one country's system: in Delhi NavIC may lead, in Tokyo QZSS, in
     * Amsterdam GPS or Galileo, simply because more of them are overhead.
     */
    val constellations: List<ConstellationCount>
        get() = satellites.groupBy { it.constellation }
            .map { (c, list) -> ConstellationCount(c, list.size, list.count { it.usedInFix }) }
            .sortedWith(compareByDescending<ConstellationCount> { it.inView }.thenByDescending { it.used }.thenBy { it.constellation.ordinal })

    /** The strongest satellites, those in use first. */
    fun strongest(n: Int): List<Satellite> =
        satellites.sortedWith(compareByDescending<Satellite> { it.usedInFix }.thenByDescending { it.cn0DbHz }).take(n)

    /**
     * Signal strength as bars 0..4 for the compact GPS pill, from the C/N0 of
     * the satellites actually used in the fix — the quality of the position,
     * not merely how many dots are in the sky. 0 means no fix (nothing used).
     * A fix carried by very few satellites is capped however strong each one
     * is, so the bars never overstate a fragile fix. Pure; unit-tested.
     */
    fun signalLevel(): Int {
        val used = satellites.filter { it.usedInFix }
        if (used.isEmpty()) return 0
        val avg = used.sortedByDescending { it.cn0DbHz }.take(4).map { it.cn0DbHz }.average()
        val bySignal = when {
            avg >= 38.0 -> 4
            avg >= 30.0 -> 3
            avg >= 22.0 -> 2
            else -> 1
        }
        val byCount = when {
            used.size >= 5 -> 4
            used.size == 4 -> 3
            used.size >= 2 -> 2
            else -> 1
        }
        return minOf(bySignal, byCount)
    }
}

/**
 * Satellite status straight from the platform (android.location.GnssStatus), the
 * [StatusSource] of [SatelliteFeed]: the callback is registered only while the feed
 * is collected (the drive screen on a real trip) and adds no positioning work: the
 * GNSS chip is already running for navigation, this only reads its status. From
 * Android 11 the status is read on the platform's own callback thread, so a status
 * that changes nothing on screen never wakes the main thread.
 */
class GnssMonitor(private val context: Context) : StatusSource {
    private val manager: LocationManager? = context.getSystemService(LocationManager::class.java)

    override fun register(onStatus: (StatusReading) -> Unit): AutoCloseable? {
        val lm = manager ?: return null
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return null
        }
        val callback = object : GnssStatus.Callback() {
            override fun onSatelliteStatusChanged(status: GnssStatus) {
                onStatus(Reading(status))
            }
        }
        val registered = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                lm.registerGnssStatusCallback(Executor(Runnable::run), callback)
            } else {
                lm.registerGnssStatusCallback(callback, Handler(Looper.getMainLooper()))
            }
        } catch (e: SecurityException) {
            false
        }
        if (!registered) return null
        return AutoCloseable { lm.unregisterGnssStatusCallback(callback) }
    }

    /** The platform's status read in place; the per-satellite snapshot is built only when asked. */
    private class Reading(private val status: GnssStatus) : StatusReading {
        override val satelliteCount: Int get() = status.satelliteCount
        override fun usedInFix(index: Int): Boolean = status.usedInFix(index)
        override fun snapshot(): GnssSnapshot = GnssMonitor.snapshot(status)
    }

    companion object {
        fun snapshot(status: GnssStatus): GnssSnapshot = GnssSnapshot(
            (0 until status.satelliteCount).map { i ->
                Satellite(
                    constellation = Constellation.fromType(status.getConstellationType(i)),
                    svid = status.getSvid(i),
                    cn0DbHz = status.getCn0DbHz(i),
                    elevationDeg = status.getElevationDegrees(i),
                    azimuthDeg = status.getAzimuthDegrees(i),
                    usedInFix = status.usedInFix(i),
                    carrierMHz = if (status.hasCarrierFrequencyHz(i)) status.getCarrierFrequencyHz(i) / 1_000_000f else null,
                )
            },
        )
    }
}
