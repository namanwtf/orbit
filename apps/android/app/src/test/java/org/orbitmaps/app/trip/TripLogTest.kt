package org.orbitmaps.app.trip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset

class TripLogTest {
    private val utc: ZoneId = ZoneOffset.UTC

    private fun ms(y: Int, m: Int, d: Int, h: Int = 9) = LocalDateTime.of(y, m, d, h, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun trip(
        id: String,
        start: Long,
        km: Double = 10.0,
        minutes: Double = 20.0,
        cost: Double? = 100.0,
        from: String = "Home",
        to: String = "Office",
        line: List<LngLat>? = null,
    ) = TripRecord(id, start, start + (minutes * 60_000).toLong(), from, to, km * 1000, minutes * 60, "DRIVE", cost, if (cost != null) "₹" else "", line)

    @Test
    fun aRecordSurvivesItsDiaryLine() {
        val line = listOf(LngLat(77.1, 28.6), LngLat(77.2, 28.7), LngLat(77.3, 28.9))
        val r = trip("a", ms(2026, 12, 1), km = 12.4, cost = 123.456, line = line)
        val back = TripLog.decode(TripLog.encode(r))!!
        assertEquals("a", back.id)
        assertEquals(r.startMs, back.startMs)
        assertEquals("Home", back.from)
        assertEquals(12_400.0, back.distanceM, 0.5)
        assertEquals(123.46, back.cost!!, 1e-9)
        assertEquals("₹", back.symbol)
        assertEquals(3, back.line!!.size)
        assertEquals(77.2, back.line!![1].lon, 1e-5)
        assertEquals(28.7, back.line!![1].lat, 1e-5)
    }

    @Test
    fun aRecordWithoutCostOrLineStaysSmall() {
        val r = trip("b", ms(2026, 12, 1), cost = null)
        val text = TripLog.encode(r)
        assertFalse(text.contains("\"c\"") || text.contains("\"l\""))
        val back = TripLog.decode(text)!!
        assertNull(back.cost)
        assertNull(back.line)
    }

    @Test
    fun namesWithQuotesAndLineBreaksSurvive() {
        val r = trip("c", 1_000L, from = "Joe's \"Place\"\nAnnex", to = "Straße, 5")
        val text = TripLog.encode(r)
        val back = TripLog.decode(text)!!
        assertEquals(r.from, back.from)
        assertEquals(r.to, back.to)
        assertEquals(1, text.lines().size)
    }

    @Test
    fun aDamagedLineIsSkippedNotFatal() {
        val good = TripLog.encode(trip("a", 1_000L))
        val parsed = TripLog.parse(good + "\n{not json\n\n" + "{\"id\":\"x\"}\n" + good.replace("\"a\"", "\"b\"") + "\n")
        assertEquals(listOf("a", "b"), parsed.map { it.id })
    }

    @Test
    fun monthsAreNewestFirstWithTotals() {
        val trips = listOf(
            trip("nov", ms(2026, 11, 20), km = 5.0, minutes = 10.0, cost = 50.0),
            trip("dec1", ms(2026, 12, 1), km = 10.0, minutes = 20.0, cost = 100.0),
            trip("dec2", ms(2026, 12, 3), km = 20.0, minutes = 30.0, cost = 200.0),
            trip("dec3", ms(2026, 12, 2), km = 2.0, minutes = 5.0, cost = null),
        )
        val groups = TripLog.groupByMonth(trips, utc)
        assertEquals(listOf(YearMonth.of(2026, 12), YearMonth.of(2026, 11)), groups.map { it.month })
        assertEquals(listOf("dec2", "dec3", "dec1"), groups[0].trips.map { it.id })
        val t = groups[0].totals
        assertEquals(3, t.count)
        assertEquals(32_000.0, t.distanceM, 1e-6)
        assertEquals(55 * 60.0, t.durationS, 1e-6)
        assertEquals(300.0, t.cost!!, 1e-9)
        assertEquals("₹", t.symbol)
    }

    @Test
    fun monthFollowsTheTimeZone() {
        // 23:30 UTC on 30 Nov is already December in Tokyo.
        val late = trip("x", LocalDateTime.of(2026, 11, 30, 23, 30).toInstant(ZoneOffset.UTC).toEpochMilli())
        assertEquals(YearMonth.of(2026, 11), TripLog.groupByMonth(listOf(late), utc)[0].month)
        assertEquals(YearMonth.of(2026, 12), TripLog.groupByMonth(listOf(late), ZoneId.of("Asia/Tokyo"))[0].month)
    }

    @Test
    fun totalsInDifferentCurrenciesAreKeptApart() {
        val home = trip("a", 1L, cost = 100.0)
        val abroad = trip("b", 2L, cost = 12.0).copy(symbol = "€")
        val more = trip("c", 3L, cost = 50.0)
        val t = TripLog.totals(listOf(home, abroad, more))
        assertEquals(listOf(CostTotal("₹", 150.0), CostTotal("€", 12.0)), t.costs)
        // No single figure when they mix: never "₹162".
        assertNull(t.cost)
        assertEquals("", t.symbol)
        val one = TripLog.totals(listOf(home, more))
        assertEquals(150.0, one.cost!!, 1e-9)
        assertEquals("₹", one.symbol)
    }

    @Test
    fun totalsOfTripsWithoutCostHaveNoCost() {
        val t = TripLog.totals(listOf(trip("a", 1L, cost = null)))
        assertNull(t.cost)
        assertTrue(t.costs.isEmpty())
        assertEquals(1, t.count)
        assertEquals(0, TripLog.totals(emptyList()).count)
    }

    @Test
    fun csvQuotesCommasQuotesAndLineBreaks() {
        assertEquals("plain", TripLog.csvField("plain"))
        assertEquals("\"a,b\"", TripLog.csvField("a,b"))
        assertEquals("\"say \"\"hi\"\"\"", TripLog.csvField("say \"hi\""))
        assertEquals("\"two\nlines\"", TripLog.csvField("two\nlines"))
        assertEquals("\"a\rb\"", TripLog.csvField("a\rb"))
        assertEquals("", TripLog.csvField(""))
    }

    @Test
    fun csvDoesNotLetNamesRunAsSpreadsheetFormulas() {
        assertEquals("'=SUM(A1)", TripLog.csvField("=SUM(A1)"))
        assertEquals("'+91 98", TripLog.csvField("+91 98"))
        assertEquals("'@home", TripLog.csvField("@home"))
        assertEquals("-12.5", TripLog.csvField("-12.5"))
    }

    @Test
    fun csvHasTheClaimColumnsOldestFirst() {
        val csv = TripLog.toCsv(
            listOf(
                trip("2", ms(2026, 12, 2, 10), km = 8.04, minutes = 14.6, cost = 64.5, from = "Home, Delhi", to = "Client \"A\""),
                trip("1", ms(2026, 12, 1, 9), km = 3.0, minutes = 6.0, cost = null),
            ),
            utc,
        )
        val lines = csv.trimEnd().split("\r\n")
        assertEquals("date,from,to,km,minutes,cost", lines[0])
        assertEquals("2026-12-01 09:00,Home,Office,3.0,6,", lines[1])
        assertEquals("2026-12-02 10:00,\"Home, Delhi\",\"Client \"\"A\"\"\",8.0,15,64.50", lines[2])
        assertEquals(3, lines.size)
    }

    @Test
    fun douglasPeuckerDropsStraightRunsAndKeepsCorners() {
        // An L shape with many points on each leg (about 111 m per 0.001 degree).
        val line = (0..50).map { LngLat(0.0, it * 0.001) } + (1..50).map { LngLat(it * 0.001, 0.05) }
        val s = TripLog.simplify(line)
        assertEquals(3, s.size)
        assertEquals(line.first(), s.first())
        assertEquals(line.last(), s.last())
        assertEquals(LngLat(0.0, 0.05), s[1])
    }

    @Test
    fun simplifyCapsThePointCountAndKeepsTheEnds() {
        val wiggly = (0..2000).map { LngLat(it * 0.0005, if (it % 2 == 0) 0.0 else 0.0004) }
        val s = TripLog.simplify(wiggly, toleranceM = 1.0, maxPoints = 100)
        assertTrue(s.size <= 100)
        assertEquals(wiggly.first(), s.first())
        assertEquals(wiggly.last(), s.last())
    }

    @Test
    fun shortLinesAreLeftAlone() {
        val two = listOf(LngLat(0.0, 0.0), LngLat(1.0, 1.0))
        assertEquals(two, TripLog.simplify(two))
        assertTrue(TripLog.simplify(emptyList()).isEmpty())
    }

    @Test
    fun rotationDropsTheOldestAndOldLines() {
        val line = listOf(LngLat(0.0, 0.0), LngLat(0.1, 0.1))
        val all = (0 until TripLog.MAX_TRIPS + 5).map { trip("t$it", it.toLong(), line = line) }
        val r = TripLog.rotate(all)
        assertEquals(TripLog.MAX_TRIPS, r.size)
        assertEquals("t5", r.first().id)
        assertEquals("t${TripLog.MAX_TRIPS + 4}", r.last().id)
        assertEquals(TripLog.MAX_LINES, r.count { it.line != null })
        assertNotNull(r.last().line)
        assertNull(r.first().line)
    }

    @Test
    fun smallDiariesAreNotChanged() {
        val all = listOf(trip("a", 1L), trip("b", 2L))
        assertEquals(all, TripLog.rotate(all))
    }

    @Test
    fun gpxHasATrackPerTripThatKeptItsRoute() {
        val withLine = trip("a", ms(2026, 12, 1), from = "A & B", to = "C <D>", line = listOf(LngLat(77.0, 28.0), LngLat(77.5, 28.5)))
        val gpx = TripLog.toGpx(listOf(withLine, trip("b", ms(2026, 12, 2))), utc)
        assertEquals(1, Regex("<trk>").findAll(gpx).count())
        assertTrue(gpx.contains("A &amp; B to C &lt;D&gt;"))
        assertTrue(gpx.contains("lat=\"28.00000\" lon=\"77.00000\""))
    }

    @Test
    fun theDiaryRecordsOnlyRealTripsThatTheUserAllowed() {
        assertTrue(DiaryPolicy.shouldRecord(enabled = true, privateMode = false, simulating = false, drivenM = 5_000.0))
        assertFalse(DiaryPolicy.shouldRecord(enabled = false, privateMode = false, simulating = false, drivenM = 5_000.0))
        assertFalse(DiaryPolicy.shouldRecord(enabled = true, privateMode = true, simulating = false, drivenM = 5_000.0))
        assertFalse(DiaryPolicy.shouldRecord(enabled = true, privateMode = false, simulating = true, drivenM = 5_000.0))
        assertFalse(DiaryPolicy.shouldRecord(enabled = true, privateMode = false, simulating = false, drivenM = 50.0))
        assertFalse(DiaryPolicy.shouldRecord(enabled = true, privateMode = false, simulating = false, drivenM = Double.NaN))
    }
}
