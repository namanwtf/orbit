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

    @Test
    fun packCountryComesBeforeTheModemAndLocale() {
        // A Canadian SIM roaming in the US network, inside a pack that declares MX: the pack wins.
        assertEquals("MX", RoadSigns.signCountry("MX", "us", "ca", "CA"))
        assertEquals(SpeedSignStyle.ROUND, RoadSigns.speedSign(RoadSigns.signCountry("MX", "us", "ca", "CA")))
        // Outside any declared region: network, then SIM, then locale.
        assertEquals("US", RoadSigns.signCountry(null, "us", "ca", "CA"))
        assertEquals("CA", RoadSigns.signCountry(null, "", "ca", "US"))
        assertEquals("IN", RoadSigns.signCountry("", null, null, "IN"))
        assertNull(RoadSigns.signCountry(null, null, null, null))
    }
}
