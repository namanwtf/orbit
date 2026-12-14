package org.orbitmaps.app.tracks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.location.AltitudeSample
import org.orbitmaps.app.location.GpsLocationProvider
import org.orbitmaps.app.map.TrackLine
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory

/** Segments after a gap, simulated positions kept out, elevation carried through, GPX segments. */
class TrackSegmentsTest {
    private fun recording() = Recording(RecordState.RECORDING, 0)

    @Test
    fun aGapStartsANewSegmentAndIsNotCounted() {
        val a = TrackPoint(52.3700, 4.8900, null, 0)
        val b = TrackPoint(52.3705, 4.8905, null, 5_000)
        // Orbit was closed for 10 minutes and the car moved 2 km meanwhile.
        val c = TrackPoint(52.3880, 4.8905, null, 605_000)
        val d = TrackPoint(52.3885, 4.8910, null, 610_000)
        val r = recording().offer(a).offer(b).offer(c).offer(d)
        assertEquals(4, r.pointCount)
        assertEquals(listOf(false, false, true, false), r.points.map { it.segStart })
        val expected = haversine(a.position, b.position) + haversine(c.position, d.position)
        assertEquals(expected, r.lengthM, 1e-6)
        assertEquals(2, TrackSegments.split(r.points).size)
        assertEquals(listOf(2, 2), TrackSegments.lines(r.points).map { it.size })
    }

    @Test
    fun standingStillOrAShortPauseIsNotAGap() {
        val a = TrackPoint(52.3700, 4.8900, null, 0)
        // Five minutes at a level crossing, then 30 m on.
        val b = TrackPoint(52.37027, 4.8900, null, 300_000)
        assertFalse(TrackGap.isGap(a, b))
        // A 20 s GPS pause at 100 km/h (about 560 m).
        val c = TrackPoint(52.3750, 4.8900, null, 20_000)
        assertFalse(TrackGap.isGap(a, c))
        // A jump of 5 km in 5 s is.
        assertTrue(TrackGap.isGap(a, TrackPoint(52.4150, 4.8900, null, 5_000)))
        // Imported points with no times: never.
        assertFalse(TrackGap.isGap(TrackPoint(1.0, 1.0), TrackPoint(2.0, 2.0)))
    }

    @Test
    fun resumedRecordingBreaksOnceAndStopsCapturingWhenStopped() {
        val r = recording().offer(TrackPoint(1.0, 1.0, null, 0)).offer(TrackPoint(1.001, 1.0, null, 5_000)).stopped()
        assertEquals(r, r.offer(TrackPoint(1.002, 1.0, null, 10_000)))
        val resumed = r.resumed()
        assertEquals(RecordState.RECORDING, resumed.state)
        assertTrue(resumed.breakNext)
        val next = resumed.offer(TrackPoint(1.0015, 1.0, null, 15_000)).offer(TrackPoint(1.0025, 1.0, null, 20_000))
        assertEquals(listOf(false, false, true, false), next.points.map { it.segStart })
        assertFalse(next.breakNext)
    }

    @Test
    fun segmentsSurviveTheTracksFile() {
        val t = Track("a", "Drive", 1, listOf(TrackPoint(1.0, 1.0), TrackPoint(1.1, 1.0), TrackPoint(2.0, 2.0, segStart = true), TrackPoint(2.1, 2.0)))
        val back = TracksJson.decode(TracksJson.encode(TracksData(listOf(t))))
        assertEquals(t, back.tracks.single())
        assertEquals(2, back.tracks.single().segments.size)
    }

    @Test
    fun gpxExportWritesOneTrksegPerSegmentAndReadsBack() {
        val pts = listOf(
            TrackPoint(52.3731, 4.8922, 3.5, 1_764_300_000_000),
            TrackPoint(52.3740, 4.8930, 4.0, 1_764_300_005_000),
            TrackPoint(52.4000, 4.9000, 6.0, 1_764_300_900_000, segStart = true),
            TrackPoint(52.4010, 4.9010, null, 1_764_300_905_000),
        )
        val gpx = GpxWriter.toGpx(Track("a", "Two parts", 1_764_300_000_000, pts))
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(InputSource(StringReader(gpx)))
        val segs = doc.getElementsByTagName("trkseg")
        assertEquals(2, segs.length)
        assertEquals(2, (segs.item(0) as org.w3c.dom.Element).getElementsByTagName("trkpt").length)
        assertEquals(2, (segs.item(1) as org.w3c.dom.Element).getElementsByTagName("trkpt").length)
        assertTrue(gpx.contains("<ele>6</ele>"))
        val back = TrackParser.parse(gpx, 0L) { "b" }.single()
        assertEquals(listOf(false, false, true, false), back.points.map { it.segStart })
        assertEquals(Track("a", "x", 0, pts).lengthM, back.lengthM, 1e-6)
    }

    @Test
    fun oneSegmentStillWritesOneTrkseg() {
        val gpx = GpxWriter.toGpx(Track("a", "One", 1, listOf(TrackPoint(1.0, 1.0), TrackPoint(1.1, 1.1))))
        assertEquals(1, Regex("<trkseg>").findAll(gpx).count())
    }

    @Test
    fun simulatedPositionsAreNotRecorded() {
        assertNull(RecordFeed.point(1.0, 2.0, false, 0.0, 1_000, RecordFeed.SIMULATED_PROVIDER, simulating = false))
        assertNull(RecordFeed.point(1.0, 2.0, false, 0.0, 1_000, RecordFeed.PROVIDER, simulating = true))
        assertEquals(RecordFeed.SIMULATED_PROVIDER, RecordFeed.provider(simulated = true))
        val real = RecordFeed.point(1.0, 2.0, false, 0.0, 1_000, RecordFeed.provider(simulated = false), simulating = false)
        assertEquals(TrackPoint(1.0, 2.0, null, 1_000), real)
    }

    @Test
    fun positionsFromAnotherAppsOrACachedFixAreNotRecorded() {
        // Indoors the map may show a fix heard passively or read from the cache: coarse or old, never a track point.
        assertNull(RecordFeed.point(1.0, 2.0, false, 0.0, 1_000, RecordFeed.CACHED_PROVIDER, simulating = false))
    }

    @Test
    fun altitudeOfTheRealFixReachesTheTrack() {
        // The shown position gets the altitude of the GPS fix it was built from…
        val sample = AltitudeSample(10_000, 42.5)
        assertEquals(42.5, AltitudeSample.near(sample, 10_000)!!, 1e-9)
        assertEquals(42.5, AltitudeSample.near(sample, 13_000)!!, 1e-9)
        assertNull(AltitudeSample.near(sample, 10_000 + AltitudeSample.MAX_AGE_MS + 1))
        assertNull(AltitudeSample.near(null, 10_000))
        assertNull(AltitudeSample.near(AltitudeSample(10_000, Double.NaN), 10_000))
        // …the recorder takes it as the point's elevation…
        val p = RecordFeed.point(1.0, 2.0, true, 42.5, 10_000, RecordFeed.PROVIDER, simulating = false)
        assertNotNull(p)
        assertEquals(42.5, p!!.ele!!, 1e-9)
        assertNull(RecordFeed.point(1.0, 2.0, false, 42.5, 10_000, RecordFeed.PROVIDER, simulating = false)!!.ele)
        // …and the GPX export writes it.
        val r = recording().offer(p).offer(TrackPoint(1.001, 2.0, 43.0, 15_000))
        val gpx = GpxWriter.toGpx(Track("a", "Up", 1, r.points))
        assertTrue(gpx.contains("<ele>42.5</ele>"))
        assertTrue(gpx.contains("<ele>43</ele>"))
    }

    @Test
    fun mapDrawsSegmentsApart() {
        val one = TrackLine.lines(listOf(listOf(org.orbitmaps.app.geo.LngLat(1.0, 1.0), org.orbitmaps.app.geo.LngLat(2.0, 2.0))))
        assertTrue(one.contains("\"LineString\""))
        val two = TrackLine.lines(
            listOf(
                listOf(org.orbitmaps.app.geo.LngLat(1.0, 1.0), org.orbitmaps.app.geo.LngLat(2.0, 2.0)),
                listOf(org.orbitmaps.app.geo.LngLat(5.0, 5.0)),
                listOf(org.orbitmaps.app.geo.LngLat(3.0, 3.0), org.orbitmaps.app.geo.LngLat(4.0, 4.0)),
            ),
        )
        assertTrue(two.contains("\"MultiLineString\""))
        assertTrue(two.contains("[[1.000000,1.000000],[2.000000,2.000000]],[[3.000000,3.000000],[4.000000,4.000000]]"))
        assertEquals(TrackLine.EMPTY, TrackLine.lines(null))
        assertEquals(TrackLine.EMPTY, TrackLine.lines(listOf(listOf(org.orbitmaps.app.geo.LngLat(1.0, 1.0)))))
    }

    @Test
    fun recordingKeepsTheGpsInTheBackgroundOnlyWhileCapturing() {
        assertTrue(GpsLocationProvider.browseWanted(foreground = false, navigating = false, hasPermission = true, capturing = true))
        assertFalse(GpsLocationProvider.browseWanted(foreground = false, navigating = false, hasPermission = true, recording = true, capturing = false))
        assertFalse(GpsLocationProvider.browseWanted(foreground = false, navigating = false, hasPermission = false, capturing = true))
        // Guidance has its own stream and service.
        assertFalse(GpsLocationProvider.browseWanted(foreground = false, navigating = true, hasPermission = true, capturing = true))
    }

    @Test
    fun recordingServiceRunsOnlyWhenGuidanceDoesNot() {
        assertTrue(RecordingKeepAlive.wanted(capturing = true, guidanceRunning = false, hasPermission = true))
        assertFalse(RecordingKeepAlive.wanted(capturing = true, guidanceRunning = true, hasPermission = true))
        assertFalse(RecordingKeepAlive.wanted(capturing = false, guidanceRunning = false, hasPermission = true))
        assertFalse(RecordingKeepAlive.wanted(capturing = true, guidanceRunning = false, hasPermission = false))
    }
}
