package org.orbitmaps.app.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Whose "isn't responding" dialog is on screen (SystemDialogs): another app's is closed, Orbit's never. */
@RunWith(AndroidJUnit4::class)
@SmallTest
class SystemDialogsTest {
    private val pkg = "org.orbitmaps.app.debug"

    @Test
    fun theTitleNamesTheApp() {
        assertEquals("Quickstep", SystemDialogs.appOf("Quickstep isn't responding"))
        assertEquals("System UI", SystemDialogs.appOf(" System UI isn't responding "))
        assertEquals("Orbit", SystemDialogs.appOf("Orbit isn't responding"))
        assertNull(SystemDialogs.appOf("Orbit keeps stopping"))
        assertNull(SystemDialogs.appOf(" isn't responding"))
        assertNull(SystemDialogs.appOf("Wait"))
    }

    @Test
    fun theWindowManagerNamesTheProcess() {
        val dump = """
            mCurrentFocus=Window{4f2c1a0 u0 Application Not Responding: com.android.launcher3}
            Window #3 Window{4f2c1a0 u0 Application Not Responding: com.android.launcher3}:
            Window #4 Window{9a0b2c1 u0 org.orbitmaps.app.debug/org.orbitmaps.app.MainActivity}:
        """.trimIndent()
        assertEquals(listOf("com.android.launcher3"), SystemDialogs.anrProcesses(dump))
        assertEquals(listOf(pkg), SystemDialogs.anrProcesses("Window{1 u0 Application Not Responding: $pkg}"))
        assertTrue(SystemDialogs.anrProcesses("mCurrentFocus=Window{1 u0 org.orbitmaps.app.debug/org.orbitmaps.app.MainActivity}").isEmpty())
    }

    @Test
    fun anotherAppsDialogIsNotOrbits() {
        assertFalse(SystemDialogs.isOwn("Quickstep isn't responding", listOf("com.android.launcher3"), pkg, "Orbit"))
        assertFalse(SystemDialogs.isOwn("Quickstep isn't responding", emptyList(), pkg, "Orbit"))
        // A package that only starts like Orbit's is another app.
        assertFalse(SystemDialogs.isOwn("Other isn't responding", listOf("$pkg.extra"), pkg, "Orbit"))
    }

    @Test
    fun orbitsDialogIsOrbits() {
        // By process, whatever the title says (a translated title, a changed label) …
        assertTrue(SystemDialogs.isOwn("Quickstep isn't responding", listOf("com.android.launcher3", pkg), pkg, "Orbit"))
        assertTrue(SystemDialogs.isOwn("…", listOf("$pkg:guidance"), pkg, "Orbit"))
        // … or by the app's name in the title when the window manager lists none.
        assertTrue(SystemDialogs.isOwn("Orbit isn't responding", emptyList(), pkg, "Orbit"))
        assertTrue(SystemDialogs.isOwn("orbit isn't responding", emptyList(), pkg, "Orbit"))
    }
}
