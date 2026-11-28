package org.orbitmaps.transit

import java.time.LocalDateTime
import java.time.ZoneId

/**
 * The fixture pack is built from infra/packs/transit/fixtures/gtfs-mini by the
 * Python builder (CI checks it is up to date). It is a made-up city in the
 * Africa/Nairobi time zone (UTC+3, no DST):
 *
 *   M1 metro   A - B - C1 - D, every 10 min 06:00-24:20 weekdays, every 30 min weekends
 *   22 bus     C2 - E - F, every 15 min daily (wheelchair accessible), plus an 08:02 express that
 *              overtakes and is marked not accessible
 *   T3 tram    B2 - G - F, every 20 min weekdays
 *   X4 bus     A - B - F (B pick-up only), 07:00-09:00 weekdays every 30 min
 *   C1/C2 are platforms of station "Central" (min change 120 s); B2 is 144 m from B.
 *   2026-05-01 is a holiday: the weekend timetable runs.
 */
object Fixture {
    val pack: TransitPack by lazy {
        val stream = Fixture::class.java.getResourceAsStream("/fixture-transit.bin") ?: error("fixture pack missing")
        stream.use { TransitPack.read(it) }
    }

    val zone: ZoneId = ZoneId.of("Africa/Nairobi")

    fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int = 0): Long =
        LocalDateTime.of(y, mo, d, h, mi, s).atZone(zone).toEpochSecond()

    fun stop(gtfs: String): Int = (0 until pack.stopCount).first { pack.stop(it).gtfsId == "gtfs-mini:$gtfs" }

    fun coord(gtfs: String): LatLon = pack.stop(stop(gtfs)).let { LatLon(it.lat, it.lon) }

    /** Offset a coordinate by metres north/east. */
    fun offset(p: LatLon, north: Double, east: Double): LatLon =
        LatLon(p.lat + north / 111_195.0, p.lon + east / (111_195.0 * Math.cos(Math.toRadians(p.lat))))
}
