package org.orbitmaps.app.e2e

import android.graphics.Point
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** When a tap on the parking callout's "+N" that opened no list missed it ([MoreTap.missed]). */
@RunWith(AndroidJUnit4::class)
@SmallTest
class ParkingMoreTapTest {
    private val tapped = Point(172, 1690)

    @Test
    fun goneOrMovedRightAfterTheTapIsAMiss() {
        // The callout gave way to the speed pill or a note: no "+N" on screen right after the tap.
        assertTrue(MoreTap.missed(tapped, null))
        // The callout moved (lifted above the car's ring, or narrowed beside it).
        assertTrue(MoreTap.missed(tapped, Point(172, 1400)))
        assertTrue(MoreTap.missed(tapped, Point(172 + MoreTap.SAME_PX + 1, 1690)))
    }

    @Test
    fun stillInPlaceRightAfterTheTapIsNotAMiss() {
        // The tap was on "+N" and no list came: the app ignored it, the check fails without another tap.
        assertFalse(MoreTap.missed(tapped, Point(172, 1690)))
        // The same bounds read again round to within a pixel or two.
        assertFalse(MoreTap.missed(tapped, Point(172 + MoreTap.SAME_PX, 1690 - MoreTap.SAME_PX)))
    }
}
