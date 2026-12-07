package org.orbitmaps.app.features

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.drive.FreeAhead
import org.orbitmaps.app.geo.LngLat

/**
 * A synthetic dual carriageway near Delhi: two one-way ways 2 km long along a meridian, the
 * northbound one at lon 77.2 and the southbound one 0.00015° (about 14.7 m) east of it. Traffic
 * keeps left in India, so the southbound carriageway is on the northbound driver's right.
 */
class CameraFitTest {
    private val west = 77.2
    private val east = 77.20015
    private val north = listOf(LngLat(west, 28.6), LngLat(west, 28.609), LngLat(west, 28.618))
    private val south = listOf(LngLat(east, 28.618), LngLat(east, 28.609), LngLat(east, 28.6))

    private fun cam(lon: Double, lat: Double, extra: String = "") = RoadFeature("camera", LngLat(lon, lat), "", extra)

    private fun cameras(line: List<LngLat>, lht: Boolean?, vararg rows: RoadFeature): List<RoadFeature> =
        RoadFeatures(rows.toList()).matchRoute(line, lht).ahead.filter { it.feature.kind == "camera" }.map { it.feature }

    // One camera on each carriageway, 600 m apart so they never merge as one gantry.
    private val northCam = cam(west, 28.603, "maxspeed=80")
    private val southCam = cam(east, 28.612, "maxspeed=60")

    @Test
    fun eachCarriagewayGetsOnlyItsOwnCamera() {
        assertEquals(listOf(northCam), cameras(north, lht = true, northCam, southCam))
        assertEquals(listOf(southCam), cameras(south, lht = true, northCam, southCam))
    }

    @Test
    fun theOtherCarriagewaysCameraAloneIsNotAnnounced() {
        val ahead = RoadFeatures(listOf(southCam)).matchRoute(north, true).ahead
        assertNull(RoadFeatures.next(ahead, 0.0, setOf("camera"), 5_000.0))
    }

    @Test
    fun whereTrafficKeepsRightTheSidesSwap() {
        // The same ways where traffic keeps right: northbound now drives the east way, southbound the west.
        val northRht = north.map { LngLat(east, it.lat) }
        val southRht = south.map { LngLat(west, it.lat) }
        val nCam = cam(east, 28.603)
        val sCam = cam(west, 28.612)
        assertEquals(listOf(nCam), cameras(northRht, lht = false, nCam, sCam))
        assertEquals(listOf(sCam), cameras(southRht, lht = false, nCam, sCam))
    }

    @Test
    fun aRoadsidePoleOnTheKerbSideStays() {
        // 0.00012° west of the northbound way: about 11.7 m out, on the left verge.
        val pole = cam(west - 0.00012, 28.605)
        assertEquals(listOf(pole), cameras(north, lht = true, pole))
    }

    @Test
    fun aCameraOnOrRightBesideTheLineStaysWhicheverSide() {
        // 0.00005° east (about 4.9 m): the median of a dual carriageway, or the far lane of a two-way road.
        val median = cam(west + 0.00005, 28.605)
        assertEquals(listOf(median), cameras(north, lht = true, median))
    }

    @Test
    fun withoutTheDrivingSideNothingChanges() {
        // Older behaviour: distance alone, so the other carriageway's camera still counts.
        assertEquals(listOf(southCam), cameras(north, lht = null, southCam))
    }

    @Test
    fun aDirectionTagDecides() {
        // On the northbound way itself but checking southbound traffic: not for this route.
        val againstOnLine = cam(west, 28.604, "maxspeed=80;direction=180")
        assertTrue(cameras(north, lht = true, againstOnLine).isEmpty())
        // On the far side but tagged for northbound traffic: for this route.
        val alongFar = cam(east, 28.606, "direction=10")
        assertEquals(listOf(alongFar), cameras(north, lht = true, alongFar))
        // The limit is still read with a direction after it.
        assertEquals(80, againstOnLine.cameraLimit)
    }

    @Test
    fun directionParsingAndTolerance() {
        assertEquals(180.0, CameraFit.direction("maxspeed=80;direction=180")!!, 0.0)
        assertEquals(0.0, CameraFit.direction("direction=0")!!, 0.0)
        assertNull(CameraFit.direction("maxspeed=80"))
        assertNull(CameraFit.direction("direction=400"))
        assertNull(CameraFit.direction("camera:direction=90"))
        assertTrue(CameraFit.facesAlong("direction=10", 350.0))
        assertTrue(CameraFit.facesAlong("direction=90", 0.0))
        assertFalse(CameraFit.facesAlong("direction=91", 0.0))
        assertFalse(CameraFit.facesAlong("direction=180", 0.0))
        assertTrue(CameraFit.facesAlong("", 0.0))
        assertTrue(CameraFit.facesAlong("direction=180", Double.NaN))
    }

    @Test
    fun freeDriveSkipsACameraTaggedForTheOtherWay() {
        val here = LngLat(west, 28.6)
        val along = cam(west, 28.603, "direction=0")
        val against = cam(west, 28.605, "direction=180")
        val untagged = cam(west, 28.607)
        val found = FreeAhead.select(listOf(along, against, untagged), here, 0.0).map { it.feature }
        assertEquals(listOf(along, untagged), found)
    }
}
