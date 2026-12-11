package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import org.orbitmaps.app.nav.SpeedBreakerWatch

class SpeedBreakerTextTest {
    @Test
    fun theChipSaysTheDistanceThenAhead() {
        assertEquals("Speed breaker in 150 m", SpeedBreakerText.line(SpeedBreakerWatch.Sign(150.0, several = false), "150 m"))
        assertEquals("Speed breakers in 200 m", SpeedBreakerText.line(SpeedBreakerWatch.Sign(200.0, several = true), "200 m"))
        assertEquals("Speed breaker ahead", SpeedBreakerText.line(SpeedBreakerWatch.Sign(50.0, several = false), "50 m"))
        assertEquals("Speed breakers ahead", SpeedBreakerText.line(SpeedBreakerWatch.Sign(0.0, several = true), "0 m"))
    }
}
