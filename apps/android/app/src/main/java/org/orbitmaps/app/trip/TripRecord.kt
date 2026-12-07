package org.orbitmaps.app.trip

import org.json.JSONArray
import org.json.JSONObject
import org.orbitmaps.app.geo.LngLat
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.cos
import kotlin.math.hypot

/**
 * One finished trip in the trip diary. [line] is the driven route, simplified,
 * and only there when the user chose to keep trip routes. [cost] is the
 * estimated fuel cost when the vehicle was set up (in the currency [symbol]).
 */
data class TripRecord(
    val id: String,
    val startMs: Long,
    val endMs: Long,
    val from: String,
    val to: String,
    val distanceM: Double,
    val durationS: Double,
    /** A [org.orbitmaps.app.nav.TravelMode] name. */
    val mode: String,
    val cost: Double? = null,
    val symbol: String = "",
    val line: List<LngLat>? = null,
) {
    val km: Double get() = distanceM / 1000.0
    val minutes: Double get() = durationS / 60.0
}

/** One currency's share of a cost total: [amount] in the currency [symbol] ("" for trips saved without one). */
data class CostTotal(val symbol: String, val amount: Double)

/**
 * Totals of a set of trips. [costs] sums only the trips that have one, one sum per currency
 * (trips priced in different currencies are never added together); it is empty when none has.
 */
data class TripTotals(val count: Int, val distanceM: Double, val durationS: Double, val costs: List<CostTotal>) {
    /** The cost total when every trip with a cost was in one currency; null when none has a cost or they mix currencies. */
    val cost: Double? get() = costs.singleOrNull()?.amount

    /** The currency of [cost]. */
    val symbol: String get() = costs.singleOrNull()?.symbol.orEmpty()
}

/** The trips of one calendar month, newest first. */
data class MonthGroup(val month: YearMonth, val trips: List<TripRecord>, val totals: TripTotals)

/** Which finished trips are written to the diary. */
object DiaryPolicy {
    /** A trip shorter than this is a mis-tap, not a trip. */
    const val MIN_DISTANCE_M = 200.0

    fun shouldRecord(enabled: Boolean, privateMode: Boolean, simulating: Boolean, drivenM: Double): Boolean =
        enabled && !privateMode && !simulating && drivenM.isFinite() && drivenM >= MIN_DISTANCE_M
}

/** Reading, grouping, totalling and exporting trip records. Pure, so it is tested without a phone. */
object TripLog {
    /** The diary keeps this many trips; the oldest go first. */
    const val MAX_TRIPS = 2000

    /** Only this many of the newest trips keep their route line; older ones keep the numbers only. */
    const val MAX_LINES = 300

    // ---- One line of the diary file --------------------------------------------

    fun encode(r: TripRecord): String {
        val o = JSONObject()
        o.put("id", r.id)
        o.put("s", r.startMs)
        o.put("e", r.endMs)
        o.put("from", r.from)
        o.put("to", r.to)
        o.put("d", Math.round(r.distanceM))
        o.put("t", Math.round(r.durationS))
        o.put("m", r.mode)
        if (r.cost != null && r.cost.isFinite()) o.put("c", Math.round(r.cost * 100) / 100.0)
        if (r.symbol.isNotEmpty()) o.put("y", r.symbol)
        r.line?.takeIf { it.size >= 2 }?.let { line ->
            val a = JSONArray()
            for (p in line) {
                a.put(Math.round(p.lon * 1e5) / 1e5)
                a.put(Math.round(p.lat * 1e5) / 1e5)
            }
            o.put("l", a)
        }
        return o.toString()
    }

    /** The record of one diary line; null for a damaged line, so one bad line never loses the others. */
    fun decode(line: String): TripRecord? = runCatching {
        val o = JSONObject(line)
        val flat = o.optJSONArray("l")
        val pts = if (flat != null && flat.length() >= 4) {
            (0 until flat.length() / 2).map { LngLat(flat.getDouble(it * 2), flat.getDouble(it * 2 + 1)) }
        } else {
            null
        }
        TripRecord(
            id = o.getString("id"),
            startMs = o.getLong("s"),
            endMs = o.getLong("e"),
            from = o.optString("from"),
            to = o.optString("to"),
            distanceM = o.getDouble("d"),
            durationS = o.getDouble("t"),
            mode = o.optString("m", "DRIVE"),
            cost = if (o.has("c")) o.getDouble("c") else null,
            symbol = o.optString("y"),
            line = pts,
        )
    }.getOrNull()

    /** The records of a whole diary file's text, oldest first as written; damaged lines are skipped. */
    fun parse(text: String): List<TripRecord> = text.lineSequence().filter { it.isNotBlank() }.mapNotNull(::decode).toList()

    /** [records] (oldest first) cut to the caps: the oldest dropped past [MAX_TRIPS], lines kept for the newest [MAX_LINES] only. */
    fun rotate(records: List<TripRecord>): List<TripRecord> {
        val kept = if (records.size > MAX_TRIPS) records.takeLast(MAX_TRIPS) else records
        val firstWithLine = (kept.size - MAX_LINES).coerceAtLeast(0)
        return kept.mapIndexed { i, r -> if (i < firstWithLine && r.line != null) r.copy(line = null) else r }
    }

    // ---- Months and totals ------------------------------------------------------

    fun totals(trips: List<TripRecord>): TripTotals {
        // One sum per currency, in the order the currencies first appear.
        val byCurrency = LinkedHashMap<String, Double>()
        for (t in trips) {
            val c = t.cost?.takeIf { it.isFinite() } ?: continue
            val key = t.symbol.trim()
            byCurrency[key] = (byCurrency[key] ?: 0.0) + c
        }
        val costs = byCurrency.map { (symbol, amount) -> CostTotal(symbol, amount) }
        return TripTotals(trips.size, trips.sumOf { it.distanceM }, trips.sumOf { it.durationS }, costs)
    }

    /** Trips grouped by the month they started in (in [zone]), newest month and newest trip first. */
    fun groupByMonth(trips: List<TripRecord>, zone: ZoneId = ZoneId.systemDefault()): List<MonthGroup> =
        trips.sortedByDescending { it.startMs }
            .groupBy { YearMonth.from(Instant.ofEpochMilli(it.startMs).atZone(zone)) }
            .map { (m, list) -> MonthGroup(m, list, totals(list)) }
            .sortedByDescending { it.month }

    // ---- Simplifying a recorded line --------------------------------------------

    /** Most points a kept line has. */
    const val MAX_LINE_POINTS = 150

    /**
     * Douglas-Peucker with [toleranceM], then a coarser one until the line is
     * at most [maxPoints] points, so a long drive stays a few kilobytes.
     * The ends are always kept.
     */
    fun simplify(line: List<LngLat>, toleranceM: Double = 12.0, maxPoints: Int = MAX_LINE_POINTS): List<LngLat> {
        if (line.size <= 2) return line
        var tol = toleranceM
        var out = douglasPeucker(line, tol)
        while (out.size > maxPoints && tol < 100_000) {
            tol *= 1.6
            out = douglasPeucker(line, tol)
        }
        return out
    }

    internal fun douglasPeucker(line: List<LngLat>, toleranceM: Double): List<LngLat> {
        val n = line.size
        if (n <= 2) return line
        // Local flat metres around the line's mean latitude: exact enough for a trip.
        val lat0 = line.sumOf { it.lat } / n
        val kx = 111_320.0 * cos(Math.toRadians(lat0))
        val ky = 110_540.0
        val x = DoubleArray(n) { line[it].lon * kx }
        val y = DoubleArray(n) { line[it].lat * ky }
        val keep = BooleanArray(n)
        keep[0] = true
        keep[n - 1] = true
        val stack = ArrayDeque<IntArray>()
        stack.addLast(intArrayOf(0, n - 1))
        while (stack.isNotEmpty()) {
            val (a, b) = stack.removeLast()
            var far = -1
            var farD = toleranceM
            for (i in a + 1 until b) {
                val d = segmentDistance(x[i], y[i], x[a], y[a], x[b], y[b])
                if (d > farD) {
                    farD = d
                    far = i
                }
            }
            if (far >= 0) {
                keep[far] = true
                stack.addLast(intArrayOf(a, far))
                stack.addLast(intArrayOf(far, b))
            }
        }
        return line.filterIndexed { i, _ -> keep[i] }
    }

    private fun segmentDistance(px: Double, py: Double, ax: Double, ay: Double, bx: Double, by: Double): Double {
        val dx = bx - ax
        val dy = by - ay
        val len2 = dx * dx + dy * dy
        if (len2 == 0.0) return hypot(px - ax, py - ay)
        val t = (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0.0, 1.0)
        return hypot(px - (ax + t * dx), py - (ay + t * dy))
    }

    // ---- Export -------------------------------------------------------------------

    private val STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)

    /** One CSV field: quoted when it holds a comma, quote or line break (quotes doubled). */
    fun csvField(value: String): String {
        val safe = if (value.isNotEmpty() && value[0] in "=+-@\t\r" && value.toDoubleOrNull() == null) "'$value" else value
        return if (safe.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
    }

    /** CSV for expense claims: date, from, to, km, minutes, cost (a plain number in the trip's currency; empty when none). */
    fun toCsv(trips: List<TripRecord>, zone: ZoneId = ZoneId.systemDefault()): String {
        val sb = StringBuilder("date,from,to,km,minutes,cost\r\n")
        for (t in trips.sortedBy { it.startMs }) {
            sb.append(csvField(STAMP.format(Instant.ofEpochMilli(t.startMs).atZone(zone)))).append(',')
                .append(csvField(t.from)).append(',')
                .append(csvField(t.to)).append(',')
                .append(String.format(Locale.ROOT, "%.1f", t.km)).append(',')
                .append(Math.round(t.minutes)).append(',')
                .append(t.cost?.let { String.format(Locale.ROOT, "%.2f", it) }.orEmpty())
                .append("\r\n")
        }
        return sb.toString()
    }

    /** GPX of the trips that kept their route: one track per trip, named by date and places. */
    fun toGpx(trips: List<TripRecord>, zone: ZoneId = ZoneId.systemDefault()): String {
        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        sb.append("""<gpx version="1.1" creator="Orbit" xmlns="http://www.topografix.com/GPX/1/1">""").append('\n')
        for (t in trips.sortedBy { it.startMs }) {
            val line = t.line ?: continue
            val name = STAMP.format(Instant.ofEpochMilli(t.startMs).atZone(zone)) + " " + t.from + " to " + t.to
            sb.append("  <trk>\n    <name>").append(xml(name)).append("</name>\n    <trkseg>\n")
            for (p in line) {
                sb.append("      <trkpt lat=\"").append(String.format(Locale.ROOT, "%.5f", p.lat))
                    .append("\" lon=\"").append(String.format(Locale.ROOT, "%.5f", p.lon)).append("\"/>\n")
            }
            sb.append("    </trkseg>\n  </trk>\n")
        }
        sb.append("</gpx>\n")
        return sb.toString()
    }

    private fun xml(s: String): String = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}
