package org.orbitmaps.app.tile

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DriveTileStateTest {
    @Test
    fun onOnlyWhileTheFreeDriveServiceRuns() {
        assertTrue(DriveTileState.active(freeDrive = true, serviceRunning = true))
        // Android refused the service (a start from the car in the background): not shown as running.
        assertFalse(DriveTileState.active(freeDrive = true, serviceRunning = false))
        // Guided navigation runs the same service, but the tile is the free-drive one.
        assertFalse(DriveTileState.active(freeDrive = false, serviceRunning = true))
        assertFalse(DriveTileState.active(freeDrive = false, serviceRunning = false))
    }
}
