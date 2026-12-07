package org.orbitmaps.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The one-time battery note on the route sheet: only while Android limits the app, once, never with the fuel hint. */
class BatteryHintTest {
    @Test
    fun offeredOnlyWhenLimitedAndNotSeen() {
        assertTrue(BatteryHint.offered(seen = false, limited = true))
        assertFalse(BatteryHint.offered(seen = true, limited = true))
        assertFalse(BatteryHint.offered(seen = false, limited = false))
        assertFalse(BatteryHint.offered(seen = false, limited = null))
    }

    @Test
    fun visibleWithRoutesAndNotBesideTheOtherHint() {
        assertTrue(BatteryHint.visible(offered = true, routesShown = true, otherHint = false))
        assertFalse(BatteryHint.visible(offered = true, routesShown = false, otherHint = false))
        assertFalse(BatteryHint.visible(offered = true, routesShown = true, otherHint = true))
        assertFalse(BatteryHint.visible(offered = false, routesShown = true, otherHint = false))
    }
}
