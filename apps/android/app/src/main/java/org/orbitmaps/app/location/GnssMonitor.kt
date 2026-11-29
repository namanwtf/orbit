package org.orbitmaps.app.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.GnssStatus
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emptyFlow

/** Satellite systems as reported by [GnssStatus.getConstellationType]. */
enum class Constellation(val label: String, val color: Long) {
    GPS("GPS", 0xFF3B82F6),
    GALILEO("Galileo", 0xFF8B5CF6),
    GLONASS("GLONASS", 0xFFEF4444),
    BEIDOU("BeiDou", 0xFFF59E0B),
    QZSS("QZSS", 0xFFEC4899),
    NAVIC("NavIC", 0xFF22C55E),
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
}

/**
 * Satellite status straight from the platform (android.location.GnssStatus),
 * for the satellite panel. The callback is registered only while something
 * collects [updates] (the panel is open) and adds no positioning work: the
 * GNSS chip is already running for navigation, this only reads its status.
 */
class GnssMonitor(private val context: Context) {
    private val manager: LocationManager? = context.getSystemService(LocationManager::class.java)

    fun updates(): Flow<GnssSnapshot> {
        val lm = manager ?: return emptyFlow()
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return emptyFlow()
        }
        return callbackFlow {
            val callback = object : GnssStatus.Callback() {
                override fun onSatelliteStatusChanged(status: GnssStatus) {
                    trySend(snapshot(status))
                }
            }
            try {
                lm.registerGnssStatusCallback(callback, Handler(Looper.getMainLooper()))
            } catch (e: SecurityException) {
                close(e)
            }
            awaitClose { lm.unregisterGnssStatusCallback(callback) }
        }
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
