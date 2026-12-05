package org.orbitmaps.app.drive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The shortcuts, the widget and the tile reach the app through the non-exported alias, and nothing else does. */
class LaunchEntryWiringTest {
    private fun source(path: String): String =
        listOf(File("src/main/$path"), File("app/src/main/$path")).first { it.isFile }.readText()

    @Test
    fun theAliasIsNotExported() {
        val manifest = source("AndroidManifest.xml")
        val alias = Regex("<activity-alias[^>]*>", RegexOption.DOT_MATCHES_ALL).findAll(manifest).map { it.value }
            .single { it.contains("android:name=\".LaunchEntry\"") }
        assertTrue(alias, alias.contains("android:exported=\"false\""))
        assertTrue(alias, alias.contains("android:targetActivity=\".MainActivity\""))
        assertEquals(LaunchRouting.ENTRY_CLASS, "org.orbitmaps.app" + ".LaunchEntry")
    }

    @Test
    fun everyShortcutTargetsTheAlias() {
        val shortcuts = source("res/xml/shortcuts.xml")
        val targets = Regex("android:targetClass=\"([^\"]+)\"").findAll(shortcuts).map { it.groupValues[1] }.toList()
        assertEquals(LaunchAction.entries.size, targets.size)
        assertTrue(targets.toString(), targets.all { it == LaunchRouting.ENTRY_CLASS })
    }

    @Test
    fun theWidgetAndTheTileTargetTheAlias() {
        for (path in listOf("java/org/orbitmaps/app/widget/DriveWidgetProvider.kt", "java/org/orbitmaps/app/tile/DriveTileService.kt")) {
            val code = source(path)
            assertTrue(path, code.contains("setClassName(") && code.contains("LaunchRouting.ENTRY_CLASS"))
            assertFalse(path, code.contains("Intent(context, MainActivity::class.java)") || code.contains("Intent(this, MainActivity::class.java)"))
        }
    }
}
