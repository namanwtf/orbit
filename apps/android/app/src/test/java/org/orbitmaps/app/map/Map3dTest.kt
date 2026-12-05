package org.orbitmaps.app.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.settings.OrbitSettings
import org.orbitmaps.app.ui.map3dHint

/** The 3D map switch: the lean with the zoom, which buildings show, the camera modes and the lean on rest. */
class Map3dTest {
    private val eps = 1e-9

    @Test
    fun `a fresh install starts in 3D, flat only in battery saver`() {
        assertTrue(Map3d.DEFAULT)
        assertTrue(OrbitSettings().map3d)
        // The drive's 3D buildings keep their own default.
        assertTrue(OrbitSettings().buildings3d)
        // Browse buildings stay up by default, as before the switch existed.
        val s = OrbitSettings()
        assertTrue(Map3d.buildings(browsing = true, map3d = Map3d.shown(s.map3d, batterySaver = false), buildings3d = true))
        assertFalse(Map3d.shown(s.map3d, batterySaver = true))
        assertEquals(Map3d.Mode.FLAT, Map3d.mode(browsing = true, on = Map3d.shown(s.map3d, batterySaver = true), routePreview = false))
    }

    @Test
    fun `the map is flat until zoomed in close, then leans in moderately`() {
        assertEquals(0.0, Map3d.pitchAt(3.0), eps)
        assertEquals(0.0, Map3d.pitchAt(15.0), eps)
        assertEquals(0.0, Map3d.pitchAt(Map3d.TILT_FROM), eps)
        assertEquals(Map3d.MAX_PITCH, Map3d.pitchAt(Map3d.TILT_FULL), eps)
        assertEquals(Map3d.MAX_PITCH, Map3d.pitchAt(20.0), eps)
        assertEquals(Map3d.MAX_PITCH / 2, Map3d.pitchAt((Map3d.TILT_FROM + Map3d.TILT_FULL) / 2), eps)
        assertTrue(Map3d.pitchAt(17.0) in 45.0..55.0)
        assertEquals(0.0, Map3d.pitchAt(Double.NaN), eps)
        // Under MapLibre's cap (MapController sets 60).
        assertTrue(Map3d.MAX_PITCH <= 60.0)
    }

    @Test
    fun `the lean rises smoothly and never goes back while zooming in`() {
        var last = -1.0
        var z = 14.0
        while (z <= 18.0) {
            val p = Map3d.pitchAt(z)
            assertTrue("pitch at $z", p >= last)
            assertTrue(p in 0.0..Map3d.MAX_PITCH)
            last = p
            z += 0.05
        }
        // Smooth at both ends: a small step past the start or before the full lean moves it only a little.
        assertTrue(Map3d.pitchAt(Map3d.TILT_FROM + 0.05) < 1.0)
        assertTrue(Map3d.MAX_PITCH - Map3d.pitchAt(Map3d.TILT_FULL - 0.05) < 1.0)
    }

    @Test
    fun `battery saver turns the 3D map off`() {
        assertTrue(Map3d.shown(setting = true, batterySaver = false))
        assertFalse(Map3d.shown(setting = true, batterySaver = true))
        assertFalse(Map3d.shown(setting = false, batterySaver = false))
        assertFalse(Map3d.shown(setting = false, batterySaver = true))
    }

    @Test
    fun `browse buildings follow the 3D map, the drive's follow 3D buildings`() {
        assertTrue(Map3d.buildings(browsing = true, map3d = true, buildings3d = false))
        assertFalse(Map3d.buildings(browsing = true, map3d = false, buildings3d = true))
        assertTrue(Map3d.buildings(browsing = false, map3d = false, buildings3d = true))
        assertFalse(Map3d.buildings(browsing = false, map3d = true, buildings3d = false))
    }

    @Test
    fun `the drive camera and a route preview keep their own tilt`() {
        assertEquals(Map3d.Mode.FREE, Map3d.mode(browsing = false, on = true, routePreview = false))
        assertEquals(Map3d.Mode.FREE, Map3d.mode(browsing = false, on = false, routePreview = false))
        assertEquals(Map3d.Mode.FREE, Map3d.mode(browsing = true, on = true, routePreview = true))
        assertEquals(Map3d.Mode.LEAN, Map3d.mode(browsing = true, on = true, routePreview = false))
        // 3D off is flat over a route preview too.
        assertEquals(Map3d.Mode.FLAT, Map3d.mode(browsing = true, on = false, routePreview = true))
        assertEquals(Map3d.Mode.FLAT, Map3d.mode(browsing = true, on = false, routePreview = false))
    }

    @Test
    fun `the tilt gesture is off only on the flat browse map`() {
        assertFalse(Map3d.tiltGestures(Map3d.Mode.FLAT))
        assertTrue(Map3d.tiltGestures(Map3d.Mode.LEAN))
        assertTrue(Map3d.tiltGestures(Map3d.Mode.FREE))
    }

    @Test
    fun `a fly-to lands leaning in only on the 3D browse map`() {
        assertEquals(Map3d.MAX_PITCH, Map3d.flyPitch(Map3d.Mode.LEAN, 17.0), eps)
        assertEquals(0.0, Map3d.flyPitch(Map3d.Mode.LEAN, 15.0), eps)
        assertEquals(0.0, Map3d.flyPitch(Map3d.Mode.FLAT, 17.0), eps)
        assertEquals(0.0, Map3d.flyPitch(Map3d.Mode.FREE, 17.0), eps)
    }

    private fun leaning(zoom: Double = 14.0, pitch: Double = 0.0): BrowseTilt =
        BrowseTilt().also { t ->
            assertNull(t.setMode(Map3d.Mode.FLAT, zoom, 0.0))
            t.setMode(Map3d.Mode.LEAN, zoom, pitch)
        }

    @Test
    fun `zooming in leans the camera in, zooming out lays it flat again`() {
        val t = leaning()
        assertEquals(Map3d.MAX_PITCH, t.onRest(17.0, 0.0)!!, eps)
        // Its own ease lands on the target: no further move, no loop.
        assertNull(t.onRest(17.0, Map3d.MAX_PITCH))
        assertNull(t.onRest(18.0, Map3d.MAX_PITCH))
        assertEquals(0.0, t.onRest(14.0, Map3d.MAX_PITCH)!!, eps)
        assertNull(t.onRest(14.0, 0.0))
    }

    @Test
    fun `a two-finger tilt stays until the zoom moves the lean on`() {
        val t = leaning()
        assertEquals(Map3d.MAX_PITCH, t.onRest(17.0, 0.0)!!, eps)
        // The user tilts by hand to 20 degrees, then pans and nudges the zoom: kept.
        assertNull(t.onRest(17.0, 20.0))
        assertNull(t.onRest(17.3, 20.0))
        // Tilted by hand while zoomed out: kept while the lean stays flat.
        assertEquals(0.0, t.onRest(12.0, 20.0)!!, eps)
        assertNull(t.onRest(12.0, 35.0))
        assertNull(t.onRest(13.5, 35.0))
        // Zooming in close takes it over again.
        assertEquals(Map3d.MAX_PITCH, t.onRest(16.8, 35.0)!!, eps)
    }

    @Test
    fun `part way up the ramp the camera leans part way`() {
        val t = leaning()
        val mid = (Map3d.TILT_FROM + Map3d.TILT_FULL) / 2
        assertEquals(Map3d.MAX_PITCH / 2, t.onRest(mid, 0.0)!!, eps)
    }

    @Test
    fun `turning 3D off lays the camera flat at once, turning it on leans in at once`() {
        val t = leaning()
        assertEquals(Map3d.MAX_PITCH, t.onRest(17.0, 0.0)!!, eps)
        assertEquals(0.0, t.setMode(Map3d.Mode.FLAT, 17.0, Map3d.MAX_PITCH)!!, eps)
        assertEquals(Map3d.MAX_PITCH, t.setMode(Map3d.Mode.LEAN, 17.0, 0.0)!!, eps)
        // The same mode again changes nothing.
        assertNull(t.setMode(Map3d.Mode.LEAN, 17.0, 0.0))
    }

    @Test
    fun `the flat map never stays tilted`() {
        val t = BrowseTilt()
        t.setMode(Map3d.Mode.LEAN, 14.0, 0.0)
        t.setMode(Map3d.Mode.FLAT, 14.0, 0.0)
        assertEquals(0.0, t.onRest(17.0, 30.0)!!, eps)
        assertNull(t.onRest(17.0, 0.0))
        assertNull(t.onRest(17.0, 0.3))
    }

    @Test
    fun `the drive camera's tilt is never touched`() {
        val t = BrowseTilt()
        assertEquals(Map3d.Mode.FREE, t.mode)
        assertNull(t.onRest(17.0, 45.0))
        t.setMode(Map3d.Mode.LEAN, 14.0, 0.0)
        assertNull(t.setMode(Map3d.Mode.FREE, 17.0, 45.0))
        assertNull(t.onRest(17.0, 60.0))
        assertNull(t.onRest(12.0, 45.0))
    }

    @Test
    fun `leaving the drive waits for the fly back to rest before leaning`() {
        val t = BrowseTilt()
        // The drive ends tilted at 45 degrees; the fly back to the map is on its way, not cut short.
        assertNull(t.setMode(Map3d.Mode.LEAN, 17.0, 45.0))
        // It lands flat at zoom 16 (the fly's tilt was decided before the switch): the lean follows.
        assertEquals(Map3d.pitchAt(16.0), t.onRest(16.0, 0.0)!!, eps)

        val flat = BrowseTilt()
        assertNull(flat.setMode(Map3d.Mode.FLAT, 17.0, 45.0))
        assertEquals(0.0, flat.onRest(16.0, 45.0)!!, eps)
    }

    @Test
    fun `the hint says when battery saver keeps the map flat`() {
        assertEquals("Flat now: battery saver is on.", map3dHint(on = true, saver = true, short = true))
        assertNull(map3dHint(on = true, saver = false, short = true))
        assertNull(map3dHint(on = false, saver = true, short = true))
        assertNotNull(map3dHint(on = false, saver = false, short = false))
    }
}
