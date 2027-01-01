package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.nav.TravelMode
import java.io.File

/**
 * The route sheet's travel modes can be told apart without guessing: every tab is named, a pedal
 * bicycle is never called "Bike" (a motorbike to many), and a saved choice still loads.
 */
class ModeTabsTest {
    @Test
    fun everyModeHasAPlainName() {
        assertEquals(listOf("Car", "EV", "2-wheeler", "Bicycle", "Walk"), TravelMode.entries.map { it.tabLabel })
        assertEquals("Bicycle", TravelMode.BIKE.label)
        assertEquals("Two-wheeler: scooter or motorbike", TravelMode.TWO_WHEELER.spokenLabel)
        for (m in TravelMode.entries) {
            assertTrue(m.name, (m.label + " " + m.tabLabel + " " + m.spokenLabel).split(' ', ':').none { it == "Bike" || it == "bike" })
        }
    }

    @Test
    fun aSavedBicycleChoiceStillLoads() {
        // Stored by the enum's name, which did not change with the label.
        assertEquals(TravelMode.BIKE, TravelMode.parse("BIKE"))
        assertEquals(TravelMode.TWO_WHEELER, TravelMode.parse("TWO_WHEELER"))
    }

    @Test
    fun everyNameFitsItsTabOnA360DpPhoneAtLargeFont() {
        val room = ModeTabs.textRoomDp(360f)
        for (m in TravelMode.entries) {
            assertTrue("${m.tabLabel}: ${ModeTabs.labelDp(m.tabLabel)} dp in $room dp", ModeTabs.labelDp(m.tabLabel) <= room)
        }
    }

    @Test
    fun theSelectorNamesEveryTabNotOnlyTheChosenOne() {
        val src = listOf(File("src/main/java/org/orbitmaps/app/ui/RouteSheet.kt"), File("app/src/main/java/org/orbitmaps/app/ui/RouteSheet.kt")).first { it.isFile }.readText()
        val start = src.indexOf("private fun ModePicker(")
        val picker = src.substring(start, src.indexOf("\n}\n", start))
        assertTrue(picker.contains("contentDescription = m.spokenLabel"))
        val name = picker.indexOf("m.tabLabel,")
        assertTrue(name > 0)
        // Drawn for every tab: not inside a condition on the chosen one.
        assertTrue(picker.substring(picker.indexOf("ModeIcon(m"), name).lines().none { it.trim().startsWith("if (") })
    }

    @Test
    fun theTwoWheelerNotePromisesNoMotorways() {
        // motor_scooter never takes motorways: the line under the routes says so, and nothing says expressway.
        assertTrue(ModeTags.note(TravelMode.TWO_WHEELER).contains("keep off motorways"))
        assertTrue(TravelMode.entries.none { ModeTags.note(it).contains("xpressway") })
    }
}
