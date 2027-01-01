package org.orbitmaps.app.nav

import java.util.Locale

/**
 * What this rider's own pace looks like, learned on the phone from the GPS speeds navigation already
 * reads — never a live-traffic feed, never the network, no new sensor and no new permission.
 *
 * Orbit routes on the device with no traffic data, so the router's durations assume every road runs
 * near its tagged or typical speed. A given rider is steadily a little quicker or slower than that,
 * and differently so on a 30 km/h lane than on a 100 km/h expressway. This keeps, **per
 * [TravelMode]** and **per expected-speed band**, one number: the ratio of how fast the rider
 * actually moves to how fast the road was planned (observed ÷ expected). [AdaptiveEta] reads those
 * ratios to bend the shown arrival time toward how THIS rider drives, on the preview and while
 * navigating.
 *
 * The model is immutable and pure — every update returns a new profile — so it is fully unit-tested
 * off a device. The phone keeps the one live copy and persists it as a compact line
 * ([serialize] / [parse]); nothing here reaches disk or the network.
 *
 * It is deliberately cautious, so a learned pace can only ever nudge the estimate, never distort it:
 *  - **Per mode, per band.** A scooter in city traffic and a car on a motorway learn apart, so one
 *    never colours the other. "Rider" (a two-wheeler) is its own mode.
 *  - **Sample rejection** ([accepts]). Standing at a light, GPS noise, a tunnel/teleport jump and
 *    absurd speeds are thrown out before they can move a band, so a red light never teaches "slow".
 *  - **Clamp** ([MIN_RATIO]..[MAX_RATIO]). A band's ratio is held to a sane ±50 % so one wild stretch
 *    cannot swing the estimate.
 *  - **Converging average** ([observe]). The first sample in a band sets it; later ones ease in
 *    through a count-weighted EWMA that floors at [MIN_ALPHA], so the number settles quickly from a
 *    cold start yet keeps adapting forever.
 *
 * Cold start (no history) leaves every band at [NEUTRAL] = 1.0, so the shown ETA is exactly the
 * router's until data accrues.
 */
data class RiderSpeedProfile(
    /** Per mode, the learned bands by index ([bandOf]); a missing mode or band reads as [NEUTRAL]. */
    val bands: Map<TravelMode, Map<Int, Band>> = emptyMap(),
) {
    /** One expected-speed band's learned state: its ratio (observed ÷ expected) and how many samples shaped it. */
    data class Band(val ratio: Double, val count: Int)

    /** The learned speed ratio for [mode] at an expected [expectedKmh]; 1.0 (no change) where nothing is known. */
    fun ratioFor(mode: TravelMode, expectedKmh: Double): Double =
        bands[mode]?.get(bandOf(expectedKmh))?.ratio ?: NEUTRAL

    /**
     * This profile with one fix folded in, or unchanged when the sample is not trustworthy ([accepts]).
     * [expectedKmh] is the road's planned speed where the rider was, [observedMps] the rider's measured
     * ground speed, [distanceM] and [dtS] how far and how long that fix covered (both guard against
     * reading a pace from almost nothing). The fresh reading (observed ÷ expected) is clamped to
     * [MIN_RATIO]..[MAX_RATIO] and eased into the band.
     */
    fun observe(mode: TravelMode, expectedKmh: Double, observedMps: Double, distanceM: Double, dtS: Double): RiderSpeedProfile {
        if (!accepts(expectedKmh, observedMps, distanceM, dtS)) return this
        val expectedMps = expectedKmh / 3.6
        val reading = (observedMps / expectedMps).coerceIn(MIN_RATIO, MAX_RATIO)
        val index = bandOf(expectedKmh)
        val current = bands[mode]?.get(index)
        val updated = if (current == null) {
            Band(reading, 1)
        } else {
            val alpha = alphaFor(current.count)
            Band((current.ratio + alpha * (reading - current.ratio)).coerceIn(MIN_RATIO, MAX_RATIO), minOf(current.count + 1, COUNT_CAP))
        }
        val forMode = (bands[mode] ?: emptyMap()) + (index to updated)
        return copy(bands = bands + (mode to forMode))
    }

    /** A compact one-line form for the phone's private preferences: `MODE:idx=ratio@count,…;MODE:…`. */
    fun serialize(): String = bands.entries
        .filter { it.value.isNotEmpty() }
        .sortedBy { it.key.name }
        .joinToString(";") { (mode, modeBands) ->
            mode.name + ":" + modeBands.entries.sortedBy { it.key }.joinToString(",") { (idx, b) ->
                String.format(Locale.ROOT, "%d=%.4f@%d", idx, b.ratio, b.count)
            }
        }

    companion object {
        /** No change: the shown time is exactly the router's. */
        const val NEUTRAL = 1.0

        /** A band's ratio never leaves ±50 %, so one stretch cannot distort the estimate. */
        const val MIN_RATIO = 0.5
        const val MAX_RATIO = 1.5

        /** The EWMA weight floors here, so a well-learned band keeps adapting but never whipsaws. */
        const val MIN_ALPHA = 0.05

        /** Samples counted per band stop here, so [alphaFor] holds at [MIN_ALPHA] and the band stays live. */
        const val COUNT_CAP = 40

        /** Below this the road's planned speed is too low to read a ratio from (a standstill segment). */
        const val MIN_EXPECTED_MPS = 0.8

        /** A fix slower than this share of the expected speed is a stop or crawl (a red light), not a pace. */
        const val STOP_FRACTION = 0.15

        /** …and never below this absolute floor, so a stationary fix on any road is thrown out. */
        const val MIN_OBSERVED_MPS = 0.3

        /** Faster than this (≈ 252 km/h) is a GPS glitch, not a rider. */
        const val MAX_OBSERVED_MPS = 70.0

        /** Faster than this multiple of the expected speed is a teleport (a tunnel exit, a lost fix), not a pace. */
        const val TELEPORT_FACTOR = 3.0

        /** A fix covering less than this distance or time reads too little to mean anything. */
        const val MIN_SAMPLE_M = 8.0
        const val MIN_SAMPLE_S = 1.0

        val EMPTY = RiderSpeedProfile()

        /**
         * The expected-speed band for [kmh]. The boundaries match the route line's speed colours
         * (nav/RouteInfo.SpeedRun), plus a high band for motorways, so a band is a stretch that already
         * reads as one pace on screen.
         */
        fun bandOf(kmh: Double): Int = when {
            !kmh.isFinite() || kmh < 25 -> 0
            kmh < 40 -> 1
            kmh < 60 -> 2
            kmh < 90 -> 3
            else -> 4
        }

        /** Count-weighted EWMA weight: 1.0 for the first sample (set it), easing down to [MIN_ALPHA]. */
        fun alphaFor(count: Int): Double = maxOf(MIN_ALPHA, 1.0 / (count + 1.0))

        /**
         * Whether a fix is a trustworthy pace sample: a real road speed, the rider genuinely moving (not
         * stopped at a light, STOP_FRACTION of the road's speed), no GPS glitch or teleport, and enough
         * distance and time to read from. Kept public so the rejection rules are unit-tested directly.
         */
        fun accepts(expectedKmh: Double, observedMps: Double, distanceM: Double, dtS: Double): Boolean {
            if (!expectedKmh.isFinite() || !observedMps.isFinite() || !distanceM.isFinite() || !dtS.isFinite()) return false
            val expectedMps = expectedKmh / 3.6
            if (expectedMps < MIN_EXPECTED_MPS) return false
            if (distanceM < MIN_SAMPLE_M || dtS < MIN_SAMPLE_S) return false
            if (observedMps < MIN_OBSERVED_MPS || observedMps < STOP_FRACTION * expectedMps) return false
            if (observedMps > MAX_OBSERVED_MPS || observedMps > TELEPORT_FACTOR * expectedMps) return false
            return true
        }

        /** The profile stored in [serialize]'s form; anything missing or damaged reads as [EMPTY]. */
        fun parse(stored: String?): RiderSpeedProfile {
            if (stored.isNullOrBlank()) return EMPTY
            val out = HashMap<TravelMode, MutableMap<Int, Band>>()
            for (part in stored.split(';')) {
                if (part.isBlank()) continue
                val colon = part.indexOf(':')
                if (colon <= 0) continue
                val mode = TravelMode.entries.firstOrNull { it.name == part.substring(0, colon) } ?: continue
                val modeBands = out.getOrPut(mode) { HashMap() }
                for (entry in part.substring(colon + 1).split(',')) {
                    val eq = entry.indexOf('=')
                    val at = entry.indexOf('@')
                    if (eq <= 0 || at <= eq) continue
                    val idx = entry.substring(0, eq).toIntOrNull() ?: continue
                    val ratio = entry.substring(eq + 1, at).toDoubleOrNull() ?: continue
                    val count = entry.substring(at + 1).toIntOrNull() ?: continue
                    if (!ratio.isFinite() || count < 0) continue
                    modeBands[idx] = Band(ratio.coerceIn(MIN_RATIO, MAX_RATIO), minOf(count, COUNT_CAP))
                }
            }
            return RiderSpeedProfile(out.mapValues { it.value.toMap() }.filterValues { it.isNotEmpty() })
        }
    }
}
