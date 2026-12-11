package org.orbitmaps.app.ui.regions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.packs.PackFile
import org.orbitmaps.app.packs.PackKind
import org.orbitmaps.app.packs.RegionLocator
import org.orbitmaps.app.packs.RegionPack
import org.orbitmaps.app.routing.OnlineRouting
import org.orbitmaps.app.settings.OnlineAccess
import org.orbitmaps.app.settings.OrbitSettings

/** When no offline route is possible: the regions to download (an honest estimate) and the online route on a tap. */
class OfflineRouteChoicesTest {
    private val mb = 1_000_000L

    private fun region(id: String, name: String, bbox: List<Double>, mapMb: Long) = RegionPack(
        id = id, name = name, bbox = bbox,
        center = listOf((bbox[0] + bbox[2]) / 2, (bbox[1] + bbox[3]) / 2),
        version = "1",
        files = mapOf(PackKind.MAP to PackFile("$id.pmtiles", mapMb * mb, "b".repeat(64))),
    )

    private val delhi = region("delhi", "Delhi NCR", listOf(76.8, 28.2, 77.6, 28.9), 100)
    private val haryana = region("haryana-south", "South Haryana", listOf(76.0, 27.6, 76.8, 28.2), 50)
    private val jaipur = region("jaipur", "Jaipur", listOf(75.5, 26.6, 76.0, 27.6), 70)
    private val munich = region("munich", "Munich", listOf(11.3, 47.9, 11.9, 48.3), 80)
    private val locator = RegionLocator(listOf(delhi, haryana, jaipur, munich))

    private val delhiPoint = LngLat(77.22, 28.63)
    private val jaipurPoint = LngLat(75.79, 26.91)

    @Test
    fun theStraightLineBetweenStartAndDestinationIsAnHonestEstimate() {
        val trip = RouteRegions.tripLine(null, delhiPoint, jaipurPoint)
        assertEquals(RouteRegions.Basis.STRAIGHT_LINE, trip.basis)
        val s = RouteRegions.missing(trip.line, locator, emptyList(), emptySet(), trip.stepM)
        assertEquals(listOf("delhi", "haryana-south", "jaipur"), s.regions.map { it.id })
        assertEquals(220 * mb, s.downloadBytes)
        assertEquals("Download maps along the route · ${org.orbitmaps.app.packs.PackDownloads.formatSize(220 * mb)}", RouteRegions.alongTitle(s))
        assertEquals("Delhi NCR, South Haryana and Jaipur", RouteRegions.names(s.regions))
        assertTrue(RouteRegions.estimateNote(trip.basis)!!.contains("Estimated"))
        // Delhi on the phone: only what is missing.
        assertEquals(listOf("haryana-south", "jaipur"), RouteRegions.missing(trip.line, locator, listOf(delhi), emptySet(), trip.stepM).regions.map { it.id })
    }

    @Test
    fun aFarTripListsOnlyItsTwoEndsAndSaysSo() {
        val trip = RouteRegions.tripLine(null, delhiPoint, LngLat(11.57, 48.14))
        assertEquals(RouteRegions.Basis.ENDS, trip.basis)
        val s = RouteRegions.missing(trip.line, locator, emptyList(), emptySet(), trip.stepM)
        assertEquals(listOf("delhi", "munich"), s.regions.map { it.id })
        assertTrue(RouteRegions.estimateNote(trip.basis)!!.contains("may need more"))
    }

    @Test
    fun aRouteFoundIsFollowedAsItIs() {
        val route = listOf(delhiPoint, LngLat(76.6, 28.0), jaipurPoint)
        val trip = RouteRegions.tripLine(route, delhiPoint, jaipurPoint)
        assertEquals(RouteRegions.Basis.ROUTE, trip.basis)
        assertEquals(route, trip.line)
        assertNull(RouteRegions.estimateNote(trip.basis))
        assertTrue(RouteRegions.tripLine(null, null, jaipurPoint).line.isEmpty())
    }

    @Test
    fun getThisRouteOnlineIsOfferedOnlyWhenItWouldHelpAndSaysWhereItGoes() {
        val defaults = OnlineAccess.of(OrbitSettings())
        assertTrue(RouteOnlineOffer.shows(loading = false, error = "No region", hasRoutes = false, hasDestination = true, access = defaults, asked = false))
        // Not while loading, with routes, with no error, once asked, automatic, or in Private mode.
        assertFalse(RouteOnlineOffer.shows(true, "x", false, true, defaults, false))
        assertFalse(RouteOnlineOffer.shows(false, "x", true, true, defaults, false))
        assertFalse(RouteOnlineOffer.shows(false, null, false, true, defaults, false))
        assertFalse(RouteOnlineOffer.shows(false, "x", false, true, defaults, asked = true))
        assertFalse(RouteOnlineOffer.shows(false, "x", false, true, OnlineAccess.of(OrbitSettings(autoOnlineRouting = true)), false))
        assertFalse(RouteOnlineOffer.shows(false, "x", false, true, OnlineAccess.of(OrbitSettings(privateMode = true)), false))
        assertFalse(RouteOnlineOffer.shows(false, "x", false, true, OnlineAccess.of(OrbitSettings(valhallaUrl = "")), false))
        assertEquals("Sends your start and destination to valhalla1.openstreetmap.de", RouteOnlineOffer.disclosure("valhalla1.openstreetmap.de"))
    }

    @Test
    fun theRouteProviderGoesOnlineOnlyAfterATapOrWithTheAutomaticSwitch() {
        // Default: no tap, no server for the route provider (offline routes only, reroutes included).
        assertNull(OnlineRouting.serverFor(OnlineAccess.of(OrbitSettings()), asked = false))
        // "Get this route online" tapped: this trip may use it, reroutes too.
        assertEquals(OrbitSettings.DEFAULT_VALHALLA_URL, OnlineRouting.serverFor(OnlineAccess.of(OrbitSettings()), asked = true))
        assertEquals(OrbitSettings.DEFAULT_VALHALLA_URL, OnlineRouting.serverFor(OnlineAccess.of(OrbitSettings(autoOnlineRouting = true)), asked = false))
        // Private mode wins over the tap and the switch.
        assertNull(OnlineRouting.serverFor(OnlineAccess.of(OrbitSettings(privateMode = true, autoOnlineRouting = true)), asked = true))
    }
}
