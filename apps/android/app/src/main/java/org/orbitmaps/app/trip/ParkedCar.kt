package org.orbitmaps.app.trip

import org.orbitmaps.app.nav.TravelMode
import java.util.Locale

/**
 * Where the car was left: one slot, overwritten by the next. [manual] is set
 * when the user dropped it ("Parked here") instead of the end of a drive.
 */
data class ParkedCar(val lat: Double, val lon: Double, val atMs: Long, val manual: Boolean = false) {
    /** One line for the phone's private preferences: `lat;lon;atMs;manual`. */
    fun encode(): String = String.format(Locale.ROOT, "%.6f;%.6f;%d;%d", lat, lon, atMs, if (manual) 1 else 0)

    companion object {
        /** The car of [stored], or null for nothing saved or a damaged value. */
        fun decode(stored: String?): ParkedCar? {
            val p = stored?.split(';') ?: return null
            if (p.size != 4) return null
            val lat = p[0].toDoubleOrNull() ?: return null
            val lon = p[1].toDoubleOrNull() ?: return null
            val at = p[2].toLongOrNull() ?: return null
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0 || at <= 0) return null
            return ParkedCar(lat, lon, at, p[3] == "1")
        }
    }
}

/**
 * When a finished trip leaves the car somewhere worth remembering. Pure, so
 * the rules are tested without a phone: only a real drive (not a walk, a
 * bike ride or a simulated one), only when the user wants it saved and is not
 * in Private mode, and only at the end of the trip: arrived, or ended by the
 * user close to the destination after driving a little.
 */
object ParkingPolicy {
    /** Ending the trip this close to the destination counts as having arrived. */
    const val NEAR_DESTINATION_M = 250.0

    /** A trip shorter than this is not a drive worth remembering a parking spot for. */
    const val MIN_DRIVEN_M = 300.0

    fun shouldSave(
        mode: TravelMode,
        simulating: Boolean,
        privateMode: Boolean,
        autoSave: Boolean,
        arrived: Boolean,
        remainingM: Double?,
        drivenM: Double,
    ): Boolean {
        if (mode != TravelMode.DRIVE || simulating || privateMode || !autoSave) return false
        if (arrived) return true
        val left = remainingM ?: return false
        return left <= NEAR_DESTINATION_M && drivenM >= MIN_DRIVEN_M
    }

    /**
     * Whether [car] is still shown when the app starts. A spot saved by itself at the end of a drive
     * goes while automatic saving is off (it may have been a taxi); one the user saved with
     * "Parked here" always stays.
     */
    fun keepOnStart(car: ParkedCar?, autoSave: Boolean): Boolean = car == null || car.manual || autoSave
}

/** The words of the "Your car" chip. */
object ParkedText {
    private const val MIN = 60_000L
    private const val HOUR = 60 * MIN
    private const val DAY = 24 * HOUR

    /** "Parked just now", "Parked 12 min ago", "Parked 2 h 05 min ago", "Parked 3 days ago". */
    fun ago(nowMs: Long, atMs: Long): String {
        val d = (nowMs - atMs).coerceAtLeast(0)
        return when {
            d < MIN -> "Parked just now"
            d < HOUR -> "Parked ${d / MIN} min ago"
            d < DAY -> "Parked ${d / HOUR} h ${"%02d".format(Locale.ROOT, (d % HOUR) / MIN)} min ago"
            d < 2 * DAY -> "Parked 1 day ago"
            else -> "Parked ${d / DAY} days ago"
        }
    }

    /** Milliseconds until the words change (the next minute, hour or day boundary of the age), at least a second. */
    fun msUntilChange(nowMs: Long, atMs: Long): Long {
        val d = (nowMs - atMs).coerceAtLeast(0)
        val step = when {
            d < HOUR -> MIN
            d < DAY -> MIN
            else -> DAY
        }
        return (step - d % step).coerceAtLeast(1_000L)
    }
}
