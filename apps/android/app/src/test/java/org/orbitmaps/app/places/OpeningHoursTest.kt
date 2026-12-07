package org.orbitmaps.app.places

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Deterministic tests for the pure [OpeningHours] reader. A fixed no-DST zone
 * (Asia/Kolkata, +05:30) and explicit instants keep every case reproducible.
 * The reference week starts Monday 2024-01-01, so 2024-01-03 is a Wednesday,
 * 2024-01-06 a Saturday and 2024-01-07 a Sunday.
 */
class OpeningHoursTest {
    private val zone: ZoneId = ZoneId.of("Asia/Kolkata")

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    private fun zdt(year: Int, month: Int, day: Int, hour: Int, minute: Int): ZonedDateTime =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone)

    private fun status(raw: String, hour: Int, minute: Int, day: Int = 3) =
        OpeningHours.statusAt(raw, at(2024, 1, day, hour, minute), zone)

    @Test
    fun alwaysOpenIs24by7() {
        assertTrue(status("24/7", 3, 0) is OpeningHours.Status.Open)
        assertTrue(status("24/7", 12, 0) is OpeningHours.Status.Open)
        assertTrue(status("24/7", 23, 59) is OpeningHours.Status.Open)
    }

    @Test
    fun weekdayRuleOpenMiddayWednesday() {
        assertTrue(status("Mo-Fr 09:00-17:00", 12, 0) is OpeningHours.Status.Open)
    }

    @Test
    fun weekdayRuleClosedOnSunday() {
        val s = status("Mo-Fr 09:00-17:00", 12, 0, day = 7)
        assertTrue(s is OpeningHours.Status.Closed)
        // Next opening is Monday 2024-01-08 at 09:00.
        assertEquals(zdt(2024, 1, 8, 9, 0), (s as OpeningHours.Status.Closed).nextOpen)
    }

    @Test
    fun weekdayRuleClosedAfterHoursShowsNextMorning() {
        val s = status("Mo-Fr 09:00-17:00", 20, 0)
        assertTrue(s is OpeningHours.Status.Closed)
        // Closed Wednesday evening; opens Thursday 2024-01-04 at 09:00.
        assertEquals(zdt(2024, 1, 4, 9, 0), (s as OpeningHours.Status.Closed).nextOpen)
    }

    @Test
    fun exactCloseMinuteIsClosed() {
        assertTrue(status("Mo-Fr 09:00-17:00", 17, 0) is OpeningHours.Status.Closed)
    }

    @Test
    fun splitRangeOpenEitherSideClosedInTheGap() {
        val rule = "08:00-12:00,13:00-18:00"
        assertTrue(status(rule, 10, 0) is OpeningHours.Status.Open)
        assertTrue(status(rule, 13, 30) is OpeningHours.Status.Open)
        val gap = status(rule, 12, 30)
        assertTrue(gap is OpeningHours.Status.Closed)
        assertEquals(zdt(2024, 1, 3, 13, 0), (gap as OpeningHours.Status.Closed).nextOpen)
    }

    @Test
    fun splitRangeToleratesSpacesAroundCommas() {
        assertTrue(status("Mo-Fr 08:00-12:00, 13:00-18:00", 10, 0) is OpeningHours.Status.Open)
    }

    @Test
    fun acrossMidnightOpenLateAndEarly() {
        val rule = "22:00-02:00"
        assertTrue(status(rule, 23, 30) is OpeningHours.Status.Open)
        // 01:00 Thursday is still inside Wednesday night's interval that spilled over.
        assertTrue(status(rule, 1, 0, day = 4) is OpeningHours.Status.Open)
        assertTrue(status(rule, 3, 0, day = 4) is OpeningHours.Status.Closed)
    }

    @Test
    fun dayListOpensOnlyOnListedDays() {
        val rule = "Mo,We,Fr 09:00-17:00"
        assertTrue(status(rule, 12, 0, day = 3) is OpeningHours.Status.Open) // Wednesday
        val tue = status(rule, 12, 0, day = 2) // Tuesday
        assertTrue(tue is OpeningHours.Status.Closed)
        assertEquals(zdt(2024, 1, 3, 9, 0), (tue as OpeningHours.Status.Closed).nextOpen)
    }

    @Test
    fun wrapAroundWeekdayRange() {
        // Fr-Mo covers Friday, Saturday, Sunday, Monday.
        val rule = "Fr-Mo 10:00-14:00"
        assertTrue(status(rule, 12, 0, day = 6) is OpeningHours.Status.Open) // Saturday
        assertTrue(status(rule, 12, 0, day = 3) is OpeningHours.Status.Closed) // Wednesday
    }

    @Test
    fun publicHolidayOffDoesNotBreakANormalRule() {
        val rule = "Mo-Fr 09:00-17:00; PH off"
        assertTrue(status(rule, 12, 0) is OpeningHours.Status.Open)
        assertTrue(status(rule, 20, 0) is OpeningHours.Status.Closed)
    }

    @Test
    fun laterRuleOverridesEarlierForNamedDays() {
        // Sunday is explicitly closed by a later rule.
        val rule = "Mo-Su 09:00-17:00; Su off"
        assertTrue(status(rule, 12, 0, day = 6) is OpeningHours.Status.Open) // Saturday still open
        assertTrue(status(rule, 12, 0, day = 7) is OpeningHours.Status.Closed) // Sunday off
    }

    @Test
    fun saturdaySundayRange() {
        val rule = "Sa-Su 10:00-16:00"
        assertTrue(status(rule, 12, 0, day = 6) is OpeningHours.Status.Open)
        assertTrue(status(rule, 12, 0, day = 7) is OpeningHours.Status.Open)
        assertTrue(status(rule, 12, 0, day = 1) is OpeningHours.Status.Closed)
    }

    @Test
    fun monthSelectorIsUnknown() {
        assertEquals(OpeningHours.Status.Unknown, status("Jan-Mar Mo-Fr 09:00-17:00", 12, 0))
    }

    @Test
    fun sunriseSunsetIsUnknown() {
        assertEquals(OpeningHours.Status.Unknown, status("Mo-Fr sunrise-sunset", 12, 0))
    }

    @Test
    fun quotedCommentIsUnknown() {
        assertEquals(OpeningHours.Status.Unknown, status("\"by appointment\"", 12, 0))
    }

    @Test
    fun garbageIsUnknown() {
        assertEquals(OpeningHours.Status.Unknown, status("whenever we feel like it", 12, 0))
    }

    @Test
    fun emptyIsUnknown() {
        assertEquals(OpeningHours.Status.Unknown, status("   ", 12, 0))
    }

    @Test
    fun holidayWithAddedHoursIsUnknown() {
        // PH that would ADD open time on a holiday cannot be modelled correctly.
        assertEquals(OpeningHours.Status.Unknown, status("PH 09:00-17:00", 12, 0))
    }

    @Test
    fun holidayOffAloneIsUnknown() {
        // No weekday schedule at all: nothing to report rather than "closed forever".
        assertEquals(OpeningHours.Status.Unknown, status("PH off", 12, 0))
    }

    @Test
    fun singleTimePointIsUnknown() {
        assertEquals(OpeningHours.Status.Unknown, status("Mo-Fr 09:00", 12, 0))
    }

    @Test
    fun aScheduleThatNeverOpensIsUnknownNotClosedForever() {
        // "closed every modelled day" tells us nothing about when it is open, so we stay quiet.
        assertEquals(OpeningHours.Status.Unknown, status("Mo-Fr off", 12, 0))
    }

    @Test
    fun aDayAfterATimeInOneRuleIsUnknown() {
        // A missing ";": which hours belong to Saturday cannot be told (report: Saturday read as 09:00-17:00 too).
        assertEquals(OpeningHours.Status.Unknown, status("Mo-Fr 09:00-17:00 Sa 10:00-14:00", 16, 0, day = 6))
        assertEquals(OpeningHours.Status.Unknown, status("Mo-Fr 09:00-17:00 Sa off", 12, 0))
        // With the ";" it reads as before.
        assertEquals(OpeningHours.Status.Open, status("Mo-Fr 09:00-17:00; Sa 10:00-14:00", 12, 0, day = 6))
        assertTrue(status("Mo-Fr 09:00-17:00; Sa 10:00-14:00", 16, 0, day = 6) is OpeningHours.Status.Closed)
    }

    @Test
    fun theNextChangeIsTheNextOpeningOrClosing() {
        fun next(raw: String, hour: Int, minute: Int, day: Int = 3) = OpeningHours.nextChange(raw, at(2024, 1, day, hour, minute), zone)
        // Open on Wednesday at noon: it next changes when it closes.
        assertEquals(zdt(2024, 1, 3, 17, 0), next("Mo-Fr 09:00-17:00", 12, 0))
        // Closed in the evening: when it opens on Thursday.
        assertEquals(zdt(2024, 1, 4, 9, 0), next("Mo-Fr 09:00-17:00", 18, 0))
        // Friday evening: Monday morning.
        assertEquals(zdt(2024, 1, 8, 9, 0), next("Mo-Fr 09:00-17:00", 18, 0, day = 5))
        // A lunch break, and a night that spills past midnight from the day before.
        assertEquals(zdt(2024, 1, 3, 12, 0), next("08:00-12:00,13:00-18:00", 10, 0))
        assertEquals(zdt(2024, 1, 3, 2, 0), next("22:00-02:00", 1, 0))
        assertEquals(null, next("Jan-Mar Mo-Fr 09:00-17:00", 12, 0))
    }
}
