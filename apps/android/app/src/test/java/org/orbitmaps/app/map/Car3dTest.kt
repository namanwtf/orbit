package org.orbitmaps.app.map

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.settings.OrbitSettings

/** The raised 3D car: on by the setting, flattened by battery saver (map/Car3d), like 3D buildings. */
class Car3dTest {
    @Test
    fun `the 3D car is on by default and drawn when the setting is on and saver is off`() {
        assertTrue("a fresh install keeps the 3D car", OrbitSettings().car3d)
        assertTrue(Car3d.shown(setting = true, batterySaver = false))
    }

    @Test
    fun `battery saver flattens the car whatever the setting`() {
        assertFalse("saver draws the flat car even with the setting on", Car3d.shown(setting = true, batterySaver = true))
        assertFalse(Car3d.shown(setting = false, batterySaver = true))
    }

    @Test
    fun `the setting off keeps the car flat with saver off`() {
        assertFalse(Car3d.shown(setting = false, batterySaver = false))
    }

    @Test
    fun `it matches 3D buildings and the 3D map so the whole view flattens together in saver`() {
        // One rule for every expensive 3D layer: the user's setting, dropped in battery saver.
        for (setting in listOf(true, false)) for (saver in listOf(true, false)) {
            assertTrue(Car3d.shown(setting, saver) == Buildings.shown(setting, saver))
            assertTrue(Car3d.shown(setting, saver) == Map3d.shown(setting, saver))
        }
    }
}
