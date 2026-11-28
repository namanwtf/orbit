package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RoadSignsTest {
    @Test
    fun rectangularSignsOnlyInTheUsAndCanada() {
        assertEquals(SpeedSignStyle.US, RoadSigns.speedSign("US"))
        assertEquals(SpeedSignStyle.US, RoadSigns.speedSign("pr"))
        assertEquals(SpeedSignStyle.CANADA, RoadSigns.speedSign("CA"))
        // Countries a lat/lon box north of 24.5° and west of -50° used to catch by mistake.
        assertEquals(SpeedSignStyle.ROUND, RoadSigns.speedSign("MX"))
        assertEquals(SpeedSignStyle.ROUND, RoadSigns.speedSign("GL"))
        assertEquals(SpeedSignStyle.ROUND, RoadSigns.speedSign("BS"))
        assertEquals(SpeedSignStyle.ROUND, RoadSigns.speedSign("CU"))
        // mph countries outside North America still use the round sign.
        assertEquals(SpeedSignStyle.ROUND, RoadSigns.speedSign("GB"))
        assertEquals(SpeedSignStyle.ROUND, RoadSigns.speedSign("NL"))
        assertEquals(SpeedSignStyle.ROUND, RoadSigns.speedSign("IN"))
        assertEquals(SpeedSignStyle.ROUND, RoadSigns.speedSign(null))
    }

    @Test
    fun countryPicksTheFirstValidCode() {
        assertEquals("IN", RoadSigns.pickCountry(null, "in", "us", "GB"))
        assertEquals("NL", RoadSigns.pickCountry("", "  ", "nl"))
        assertEquals("BR", RoadSigns.pickCountry("310", "br"))
        assertNull(RoadSigns.pickCountry(null, "", "419"))
    }
}
