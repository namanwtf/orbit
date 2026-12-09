package org.orbitmaps.app.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.trip.FuelType
import org.orbitmaps.app.trip.Vehicle
import java.io.File

class SettingsResetTest {
    @Test
    fun resetRestoresTheSettingsKeptOutsideTheMainOnes() {
        var vehicle = Vehicle(FuelType.CNG, 5.0, 80.0, "Rs")
        var diary = DiaryPrefs(enabled = true, keepRoutes = true)
        var terrain = false
        var updates = true
        SettingsReset.others({ vehicle = it }, { diary = it }, { terrain = it }, { updates = it })
        assertEquals(Vehicle(), vehicle)
        // The trip diary goes back to its privacy defaults: off, no route lines.
        assertFalse(diary.enabled)
        assertFalse(diary.keepRoutes)
        assertTrue(terrain)
        assertFalse(updates)
    }

    @Test
    fun theResetButtonResetsThem() {
        val src = listOf(File("src/main/java/org/orbitmaps/app/ui/SettingsScreen.kt"), File("app/src/main/java/org/orbitmaps/app/ui/SettingsScreen.kt"))
            .first { it.isFile }.readText()
        val reset = src.substringAfter("private fun resetToDefaults(").substringBefore("\n}\n")
        assertTrue(reset.contains("SettingsReset.others("))
        assertTrue(reset.contains("MapUpdateScheduler.sync(context, it)"))
        assertTrue(reset.contains("setEv = vm::setEvCar"))
    }
}
