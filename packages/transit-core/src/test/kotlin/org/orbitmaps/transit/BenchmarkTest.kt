package org.orbitmaps.transit

import java.io.File
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Opt-in timing run on a real or synthetic pack (not part of the normal suite):
 *
 *   python -m orbit_transit.synth /tmp/synth && python -m orbit_transit build -o /tmp/synth.bin /tmp/synth
 *   ./gradlew test --tests '*BenchmarkTest*' -PbenchPack=/tmp/synth.bin
 *
 * Prints load time, heap growth and plan() latency percentiles for random
 * stop-to-stop queries on weekday daytimes. JVM numbers on a desktop; a
 * mid-range phone is roughly 3-5x slower.
 */
class BenchmarkTest {
    @Test
    fun `plan latency on a pack`() {
        val path = System.getProperty("orbit.transit.benchPack") ?: return
        val bytes = File(path).readBytes()
        val rt = Runtime.getRuntime()
        repeat(3) { TransitPack.read(bytes) } // warm up the decoder
        System.gc()
        val heap0 = rt.totalMemory() - rt.freeMemory()
        var t = System.nanoTime()
        val pack = TransitPack.read(bytes)
        val loadMs = (System.nanoTime() - t) / 1e6
        val router = TransitRouter(pack)
        System.gc()
        val heap1 = rt.totalMemory() - rt.freeMemory()

        val rnd = Random(1)
        var day = pack.firstServiceDay
        while (day.dayOfWeek.value > 5) day = day.plusDays(1)
        fun query(): Long {
            val a = pack.stop(rnd.nextInt(pack.stopCount))
            val b = pack.stop(rnd.nextInt(pack.stopCount))
            val at = day.atTime(rnd.nextInt(7, 20), rnd.nextInt(60)).atZone(pack.timeZone).toEpochSecond()
            val s = System.nanoTime()
            router.plan(LatLon(a.lat, a.lon), LatLon(b.lat, b.lon), at)
            return System.nanoTime() - s
        }
        repeat(50) { query() }
        val times = LongArray(300) { query() }.sorted()
        fun ms(q: Double) = times[((times.size - 1) * q).toInt()] / 1e6
        t = System.nanoTime()
        var found = 0
        repeat(100) {
            val a = pack.stop(rnd.nextInt(pack.stopCount))
            val b = pack.stop(rnd.nextInt(pack.stopCount))
            val at = day.atTime(8, 30).atZone(pack.timeZone).toEpochSecond()
            if (router.plan(LatLon(a.lat, a.lon), LatLon(b.lat, b.lon), at).any { it.rides.isNotEmpty() }) found++
        }
        println(
            "pack $path: ${bytes.size / 1024} KiB, ${pack.stopCount} stops, ${pack.patternCount} patterns, ${pack.tripCount} trips\n" +
                "load %.1f ms, heap +%.1f MiB\n".format(loadMs, (heap1 - heap0) / 1048576.0) +
                "plan() p50 %.2f ms, p95 %.2f ms, max %.2f ms (3 departures each)\n".format(ms(0.5), ms(0.95), ms(1.0)) +
                "$found/100 random 08:30 queries found a transit itinerary",
        )
        assertTrue(times.isNotEmpty())
    }
}
