package org.orbitmaps.guidance

import org.orbitmaps.guidance.speed.RoadClass
import org.orbitmaps.guidance.speed.SpeedLimitOrigin
import org.orbitmaps.guidance.speed.SpeedLimits
import org.orbitmaps.guidance.speed.TravelDirection
import org.orbitmaps.guidance.speed.inferSpeedLimit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpeedLimitsTest {
    private val required = listOf(
        "NL", "DE", "FR", "GB", "US", "CA", "MX", "BR", "AR", "JP", "KR", "CN", "IN", "ID", "TH", "AU", "NZ",
        "ZA", "NG", "KE", "EG", "TR", "RU", "IT", "ES", "PL", "SE", "CH", "AT", "BE",
    )

    @Test
    fun coversAtLeastThirtyCountriesOnEveryContinent() {
        val supported = SpeedLimits.supportedCountries
        assertTrue(supported.size >= 30, "only ${supported.size} countries")
        val missing = required.filterNot { it in supported }
        assertTrue(missing.isEmpty(), "missing $missing")
    }

    @Test
    fun everyCountryGivesSaneValuesForEveryRoadClass() {
        for (cc in SpeedLimits.supportedCountries) {
            val rule = SpeedLimits.ruleFor(cc)!!
            assertTrue(rule.source.isNotBlank(), "$cc has no source note")
            assertEquals(Countries.speedUnit(cc), rule.unit, "$cc unit")
            for (rc in RoadClass.entries) for (urban in listOf(true, false)) {
                val l = inferSpeedLimit(cc, rc, urban)
                assertEquals(SpeedLimitOrigin.INFERRED, l.origin)
                assertTrue(l.confidence in 0.05..0.95, "$cc $rc conf ${l.confidence}")
                if (l.unlimited) {
                    assertEquals(RoadClass.MOTORWAY, rc, "$cc: only motorways may be unlimited")
                    continue
                }
                val kmh = l.kmh ?: error("$cc $rc urban=$urban has no value")
                assertTrue(kmh in 4.0..140.5, "$cc $rc urban=$urban $kmh km/h")
            }
            // Ordering sanity: a motorway is never slower than a residential street.
            val res = inferSpeedLimit(cc, RoadClass.RESIDENTIAL, true).kmh!!
            val mw = inferSpeedLimit(cc, RoadClass.MOTORWAY, false)
            if (!mw.unlimited) assertTrue(mw.kmh!! >= res, "$cc motorway ${mw.kmh} < residential $res")
            val ruralPrimary = inferSpeedLimit(cc, RoadClass.PRIMARY, false).kmh!!
            assertTrue(ruralPrimary >= res, "$cc rural primary $ruralPrimary < urban residential $res")
        }
    }

    @Test
    fun netherlands() {
        val urban = inferSpeedLimit("NL", RoadClass.RESIDENTIAL, true)
        assertEquals(50, urban.value)
        assertEquals(SpeedUnit.KMH, urban.unit)
        assertTrue(urban.isInferred)
        assertFalse(urban.isExplicit)
        assertEquals("NL:urban", urban.rule)
        assertEquals(80, inferSpeedLimit("NL", RoadClass.SECONDARY, false).value)
        assertEquals(100, inferSpeedLimit("NL", RoadClass.MOTORWAY, false).value)
        assertEquals(15, inferSpeedLimit("NL", RoadClass.LIVING_STREET, true).value)
        assertEquals(100, inferSpeedLimit("NL", RoadClass.TRUNK, false, mapOf("motorroad" to "yes")).value)
    }

    @Test
    fun germanyAutobahnHasNoGeneralLimit() {
        val a = inferSpeedLimit("DE", RoadClass.MOTORWAY, false)
        assertTrue(a.unlimited)
        assertNull(a.value)
        assertEquals(130, a.advisory)
        assertEquals(100, inferSpeedLimit("DE", RoadClass.PRIMARY, false).value)
        assertEquals(50, inferSpeedLimit("DE", RoadClass.PRIMARY, true).value)
        assertEquals(7, inferSpeedLimit("DE", RoadClass.LIVING_STREET, true).value)
        // Kraftfahrstraße inside a built-up area: the urban default, not 100.
        assertEquals(50, inferSpeedLimit("DE", RoadClass.TRUNK, true, mapOf("motorroad" to "yes")).value)
    }

    @Test
    fun britainUsesMphAndWalesIsTwenty() {
        val urban = inferSpeedLimit("GB", RoadClass.RESIDENTIAL, true)
        assertEquals(30, urban.value)
        assertEquals(SpeedUnit.MPH, urban.unit)
        assertEquals(48, urban.valueIn(SpeedUnit.KMH))
        assertEquals(60, inferSpeedLimit("GB", RoadClass.PRIMARY, false).value)
        assertEquals(70, inferSpeedLimit("GB", RoadClass.TRUNK, false, mapOf("oneway" to "yes")).value)
        assertEquals(70, inferSpeedLimit("GB", RoadClass.MOTORWAY, false).value)
        assertEquals(20, inferSpeedLimit("GB-WLS", RoadClass.RESIDENTIAL, true).value)
        assertEquals(60, inferSpeedLimit("GB-WLS", RoadClass.PRIMARY, false).value)
    }

    @Test
    fun unitedStatesIsFlaggedApproximate() {
        val l = inferSpeedLimit("US", RoadClass.RESIDENTIAL, true)
        assertEquals(25, l.value)
        assertEquals(SpeedUnit.MPH, l.unit)
        assertTrue(l.approximate)
        assertTrue(l.confidence < 0.5)
        assertEquals(65, inferSpeedLimit("US", RoadClass.MOTORWAY, false).value)
    }

    @Test
    fun indiaIsLowConfidenceAndUsesTheMorthCeilingsOutsideCities() {
        assertEquals(100, inferSpeedLimit("IN", RoadClass.TRUNK, false, mapOf("oneway" to "yes")).value)
        assertEquals(70, inferSpeedLimit("IN", RoadClass.PRIMARY, false).value)
        val delhi = inferSpeedLimit("IN", RoadClass.PRIMARY, true)
        assertEquals(50, delhi.value)
        assertTrue(delhi.confidence < 0.5)
    }

    @Test
    fun indianExpresswaysAndHighwaysGetTheirCommonPostedValuesNotTheCityDefault() {
        // Expressways: the common posted 100 for cars (120 is the rarely signed ceiling),
        // 80 on city stretches; never the 50 of an urban street.
        assertEquals(100, inferSpeedLimit("IN", RoadClass.MOTORWAY, false).value)
        assertEquals(80, inferSpeedLimit("IN", RoadClass.MOTORWAY, true).value)
        // National highways through a city: 60, under the 70 municipal ceiling.
        assertEquals(60, inferSpeedLimit("IN", RoadClass.TRUNK, true).value)
        assertEquals(60, inferSpeedLimit("IN", RoadClass.TRUNK, true, mapOf("oneway" to "yes")).value)
        // Single-carriageway national highways outside towns: the 70 of "other roads".
        assertEquals(70, inferSpeedLimit("IN", RoadClass.TRUNK, false).value)
        // Residential streets stay low.
        assertEquals(30, inferSpeedLimit("IN", RoadClass.RESIDENTIAL, true).value)
        for (rc in RoadClass.entries) {
            for (urban in listOf(true, false)) {
                val v = inferSpeedLimit("IN", rc, urban).value!!
                assertTrue(v <= 120, "$rc urban=$urban: $v is over the MoRTH ceiling")
            }
        }
    }

    @Test
    fun indianMinorRoadsNeverGetTheOpenRoadSeventy() {
        // A residential street in Kondli, East Delhi, estimated at 70: the "rural" 70 must not
        // reach minor roads, in town or out of it.
        for (urban in listOf(true, false)) {
            assertEquals(30, inferSpeedLimit("IN", RoadClass.RESIDENTIAL, urban).value, "residential urban=$urban")
            assertEquals(20, inferSpeedLimit("IN", RoadClass.SERVICE, urban).value, "service urban=$urban")
            assertEquals(20, inferSpeedLimit("IN", RoadClass.LIVING_STREET, urban).value, "living street urban=$urban")
            assertTrue(inferSpeedLimit("IN", RoadClass.UNCLASSIFIED, urban).value!! <= 40, "unclassified urban=$urban")
            assertTrue(inferSpeedLimit("IN", RoadClass.TERTIARY, urban).value!! <= 50, "tertiary urban=$urban")
        }
        assertEquals(30, inferSpeedLimit("IN", RoadClass.UNCLASSIFIED, true).value)
        assertEquals(50, inferSpeedLimit("IN", RoadClass.TERTIARY, true).value)
        // Main roads outside towns keep the MoRTH "other roads" value.
        assertEquals(70, inferSpeedLimit("IN", RoadClass.SECONDARY, false).value)
    }

    @Test
    fun franceDependsOnCarriagewayAndLanes() {
        assertEquals(80, inferSpeedLimit("FR", RoadClass.PRIMARY, false).value)
        assertEquals(90, inferSpeedLimit("FR", RoadClass.PRIMARY, false, mapOf("lanes:forward" to "2", "lanes" to "3")).value)
        assertEquals(110, inferSpeedLimit("FR", RoadClass.TRUNK, false, mapOf("dual_carriageway" to "yes")).value)
        assertEquals(130, inferSpeedLimit("FR", RoadClass.MOTORWAY, false).value)
        assertEquals(20, inferSpeedLimit("FR", RoadClass.LIVING_STREET, true).value)
    }

    @Test
    fun spainUrbanSingleLaneIsThirty() {
        assertEquals(30, inferSpeedLimit("ES", RoadClass.SECONDARY, true, mapOf("lanes" to "2")).value)
        assertEquals(50, inferSpeedLimit("ES", RoadClass.SECONDARY, true, mapOf("lanes" to "2", "oneway" to "yes")).value)
        assertEquals(30, inferSpeedLimit("ES", RoadClass.RESIDENTIAL, true).value)
        assertEquals(120, inferSpeedLimit("ES", RoadClass.MOTORWAY, false).value)
    }

    @Test
    fun japanResidentialRoadsDefaultToThirty() {
        assertEquals(30, inferSpeedLimit("JP", RoadClass.RESIDENTIAL, true).value)
        assertEquals(60, inferSpeedLimit("JP", RoadClass.PRIMARY, true).value)
        assertEquals(100, inferSpeedLimit("JP", RoadClass.MOTORWAY, false).value)
    }

    @Test
    fun subdivisionsResolveRegionalRules() {
        val be = inferSpeedLimit("BE", RoadClass.SECONDARY, false)
        val wal = inferSpeedLimit("BE-WAL", RoadClass.SECONDARY, false)
        assertEquals(70, be.value)
        assertEquals(90, wal.value)
        assertTrue(wal.confidence > be.confidence)
        assertEquals(30, inferSpeedLimit("BE-BRU", RoadClass.PRIMARY, true).value)
        assertEquals(110, inferSpeedLimit("AU-WA", RoadClass.PRIMARY, false).value)
        assertEquals(100, inferSpeedLimit("AU-NSW", RoadClass.PRIMARY, false).value)
        assertEquals(90, inferSpeedLimit("CA-QC", RoadClass.PRIMARY, false).value)
    }

    @Test
    fun explicitTagsWin() {
        val l = inferSpeedLimit("NL", RoadClass.PRIMARY, true, mapOf("maxspeed" to "70"))
        assertEquals(70, l.value)
        assertTrue(l.isExplicit)
        assertTrue(l.confidence >= 0.9)
        assertEquals("maxspeed=70", l.rule)

        val mph = inferSpeedLimit("GB", RoadClass.PRIMARY, true, mapOf("maxspeed" to "40 mph"))
        assertEquals(40, mph.value)
        assertEquals(SpeedUnit.MPH, mph.unit)

        // OSM: a bare number is km/h, even in Britain.
        val bare = inferSpeedLimit("GB", RoadClass.PRIMARY, true, mapOf("maxspeed" to "50"))
        assertEquals(SpeedUnit.KMH, bare.unit)
        assertEquals(31, bare.valueIn(SpeedUnit.MPH))

        val tags = mapOf("maxspeed:forward" to "80", "maxspeed:backward" to "60", "maxspeed" to "70")
        assertEquals(80, inferSpeedLimit("DE", RoadClass.PRIMARY, false, tags).value)
        assertEquals(60, inferSpeedLimit("DE", RoadClass.PRIMARY, false, tags, TravelDirection.BACKWARD).value)

        val none = inferSpeedLimit("DE", RoadClass.MOTORWAY, false, mapOf("maxspeed" to "none"))
        assertTrue(none.unlimited && none.isExplicit)
        assertEquals(130, none.advisory)

        val walk = inferSpeedLimit("DE", RoadClass.LIVING_STREET, true, mapOf("maxspeed" to "walk"))
        assertEquals(7, walk.value)

        val signals = inferSpeedLimit("NL", RoadClass.MOTORWAY, false, mapOf("maxspeed" to "signals"))
        assertTrue(signals.variable)
        assertEquals(100, signals.value)
        assertTrue(signals.confidence < 0.7)

        val advisory = inferSpeedLimit("US", RoadClass.PRIMARY, false, mapOf("maxspeed" to "55 mph", "maxspeed:advisory" to "35 mph"))
        assertEquals(35, advisory.advisory)
    }

    @Test
    fun taggedRulesUseTheTable() {
        // The tag says rural even though our urban guess said otherwise.
        val de = inferSpeedLimit("DE", RoadClass.SECONDARY, true, mapOf("maxspeed" to "DE:rural"))
        assertEquals(100, de.value)
        assertEquals(SpeedLimitOrigin.TAGGED_RULE, de.origin)
        assertEquals("DE:rural", de.rule)
        assertEquals(60, inferSpeedLimit("RU", RoadClass.PRIMARY, false, mapOf("maxspeed" to "RU:urban")).value)
        assertEquals(30, inferSpeedLimit("DE", RoadClass.RESIDENTIAL, true, mapOf("maxspeed" to "DE:zone30")).value)
        assertEquals(30, inferSpeedLimit("DE", RoadClass.RESIDENTIAL, true, mapOf("maxspeed" to "DE:zone:30")).value)
        val nsl = inferSpeedLimit("GB", RoadClass.PRIMARY, true, mapOf("maxspeed" to "GB:nsl_single"))
        assertEquals(60, nsl.value)
        assertEquals(SpeedUnit.MPH, nsl.unit)
        assertEquals(70, inferSpeedLimit("GB", RoadClass.PRIMARY, false, mapOf("maxspeed" to "UK:nsl_dual")).value)
        val type = inferSpeedLimit("FR", RoadClass.PRIMARY, false, mapOf("maxspeed:type" to "FR:urban"))
        assertEquals(50, type.value)
        assertEquals(SpeedLimitOrigin.TAGGED_RULE, type.origin)
        val zone = inferSpeedLimit("BE", RoadClass.SECONDARY, false, mapOf("zone:maxspeed" to "BE-WAL:rural"))
        assertEquals(90, zone.value)
        assertTrue(zone.confidence >= 0.85)
    }

    @Test
    fun unparseableTagsFallBackToInference() {
        val knots = inferSpeedLimit("NL", RoadClass.PRIMARY, true, mapOf("maxspeed" to "10 knots"))
        assertTrue(knots.isInferred)
        assertEquals(50, knots.value)
        assertTrue(inferSpeedLimit("NL", RoadClass.PRIMARY, true, mapOf("maxspeed" to "fast")).isInferred)
    }

    @Test
    fun unknownCountriesGetALowConfidenceFallbackInTheirUnit() {
        val zz = inferSpeedLimit("AQ", RoadClass.PRIMARY, true)
        assertEquals(50, zz.value)
        assertTrue(zz.approximate)
        assertTrue(zz.confidence <= 0.2)
        val lr = inferSpeedLimit("LR", RoadClass.PRIMARY, true)
        assertEquals(SpeedUnit.MPH, lr.unit)
        assertEquals(30, lr.value)
        assertEquals(50, inferSpeedLimit("LR", RoadClass.PRIMARY, false).value)
    }

    @Test
    fun linksAndServiceRoadsAreLessCertain() {
        val main = inferSpeedLimit("NL", RoadClass.MOTORWAY, false)
        val link = inferSpeedLimit("NL", RoadClass.MOTORWAY, false, mapOf("highway" to "motorway_link"))
        assertTrue(link.confidence < main.confidence)
        val service = inferSpeedLimit("NL", RoadClass.SERVICE, true)
        assertTrue(service.confidence < inferSpeedLimit("NL", RoadClass.RESIDENTIAL, true).confidence)
    }

    @Test
    fun roadClassParsing() {
        assertEquals(RoadClass.MOTORWAY, RoadClass.fromHighway("motorway_link"))
        assertTrue(RoadClass.parse("trunk_link")!!.isLink)
        assertEquals(RoadClass.UNCLASSIFIED, RoadClass.fromHighway("road"))
        assertNull(RoadClass.fromHighway("footway"))
        assertNull(RoadClass.fromHighway("residential_link"))
    }
}
