package org.orbitmaps.app.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Which layers count as the map's names in the drive's labels check (DriveLabels), its share, and which reads of the map it judges. */
@RunWith(AndroidJUnit4::class)
@SmallTest
class DriveLabelsTest {
    @Test
    fun theAppsLayersAreNotTheMapsNames() {
        assertTrue(DriveLabelInk.appLayer("orbit-route-chevrons"))
        assertTrue(DriveLabelInk.appLayer("orbit-puck"))
        // A pack's layers carry their source as a prefix.
        assertTrue(DriveLabelInk.appLayer("pack/orbit-route-raised-chevrons"))
        assertFalse(DriveLabelInk.appLayer("road-label"))
        assertFalse(DriveLabelInk.appLayer("amsterdam/poi-z15"))
        assertFalse(DriveLabelInk.appLayer("place-major"))
    }

    @Test
    fun shareIsInkInsideNamesOverTheOpenMap() {
        assertEquals(0.0, DriveLabelInk(0, 0, 0, 0, 0.0).share, 1e-12)
        assertEquals(0.001, DriveLabelInk(10_000, 40, 10, 2, 0.85).share, 1e-12)
        // Grey outside the names (the route's casing, a bridge shadow) does not count.
        assertEquals(0.0, DriveLabelInk(10_000, 500, 0, 0, 0.85).share, 1e-12)
    }

    @Test
    fun aDarkPanelAndItsNeighboursAreLeftOutLettersAreNot() {
        // 5 × 3 cells of 100 samples: a panel cell (90 of ink) at (1, 1), a name's letters (30) at (4, 1).
        val gw = 5
        val gh = 3
        val open = IntArray(gw * gh) { 100 }
        val ink = IntArray(gw * gh)
        ink[1 * gw + 1] = 90
        ink[1 * gw + 4] = 30
        val panel = DriveLabelInk.panelCells(open, ink, gw, gh)
        for (y in 0 until gh) for (x in 0 until gw) assertEquals("cell $x,$y", x <= 2, panel[y * gw + x])
        // Too few samples read (a cell cut by a view's mask) is not a panel.
        val few = IntArray(gw * gh) { 4 }
        assertFalse(DriveLabelInk.panelCells(few, IntArray(gw * gh) { 4 }, gw, gh).any { it })
    }

    @Test
    fun theStylesBackgroundTellsDayFromNight() {
        // Orbit day #f4f2ec and Orbit night #121826 (assets/styles), as the drive's style check reads them.
        assertTrue(StyleTheme.luminance(0xFFF4F2EC.toInt()) >= 0.6)
        assertTrue(StyleTheme.luminance(0xFF121826.toInt()) <= 0.3)
    }

    @Test
    fun aFrameIsJudgedOnceItsStreetNamesWerePlacedInAnEarlierFrame() {
        val earlier = setOf("Weesperstraat", "Nieuwe Kerkstraat", "Muiderstraat", "Roetersstraat")
        val same = setOf("Weesperstraat", "Muiderstraat", "Nieuwe Kerkstraat", "Sarphatistraat")
        // The earlier read ended at 1 000 ms with 7 frames finished; this one starts at 11 000 ms with 8.
        fun settled(before: Set<String>?, now: Set<String>, startMs: Long = 11_000, frames: Int = 8) =
            DriveLabels.settled(before, 1_000, 7, now, startMs, frames)
        // The first read has nothing to compare with.
        assertFalse(settled(null, earlier))
        // Seen on CI right after a turn: the new view's first frame has no street name placed.
        assertFalse(settled(earlier, emptySet()))
        // Only two of its names were placed before: most are new, still fading in.
        assertFalse(settled(earlier, setOf("Weesperstraat", "Muiderstraat", "Sarphatistraat", "Plantage Middenlaan")))
        assertTrue(settled(earlier, same))
        // No frame finished since the earlier read: it is the same frame read again.
        assertFalse(settled(earlier, same, frames = 7))
        // Closer than MapLibre's fade (a fast phone): the earlier read's names may still be fading in.
        assertFalse(settled(earlier, same, startMs = 1_000 + DriveLabels.FADE_MS - 1))
        assertTrue(settled(earlier, same, startMs = 1_000 + DriveLabels.FADE_MS))
    }

    @Test
    fun aFrameWhoseNamesAreStillArrivingIsNotJudged() {
        // Job 150790734713 (PR #300): after the drag 1, then 18, then 53 street names a frame. The frame with 53
        // kept the 18 of the frame before and was judged; 35 of its names were placed in it for the first time,
        // and its screen had the ink of next to none (3 cells).
        fun names(n: Int) = (1..n).map { "Street $it" }.toSet()
        val pairs = FramePairs()
        assertEquals(FramePairs.Outcome(null, false), pairs.read(0, 1, names(1), 600, 1))
        assertEquals(FramePairs.Outcome(1, false), pairs.read(1_200, 2, names(18), 2_100, 2))
        assertEquals(FramePairs.Outcome(18, false), pairs.read(3_800, 3, names(53), 4_900, 3))
        // The next frame, its names no longer arriving: judged.
        assertEquals(FramePairs.Outcome(53, true), pairs.read(5_400, 4, names(54), 6_300, 4))
        // Main's run on the same code: 17, then 16 of them; judged at once.
        val main = FramePairs()
        main.read(200, 1, names(17), 600, 1)
        assertEquals(FramePairs.Outcome(16, true), main.read(1_100, 2, names(16), 1_600, 2))
        // A quarter new at most: 3 of 4 kept is judged (the earlier test), 22 of 44 is not.
        assertFalse(DriveLabels.settled(names(22), 1_000, 1, names(44), 2_000, 2))
        assertTrue(DriveLabels.settled(names(33), 1_000, 1, names(44), 2_000, 2))
        assertFalse(DriveLabels.settled(names(32), 1_000, 1, names(44), 2_000, 2))
    }

    @Test
    fun theInkIsReadOnAFrameBegunAfterTheNamesFadedIn() {
        // The judged read ended at 4 900 ms. The frame on screen then began before it: names placed in it are not drawn yet.
        assertFalse(DriveLabels.fadedIn(4_200, 4_900))
        // Begun right after the read, within MapLibre's fade: a name the read found placed can still be fading in.
        assertFalse(DriveLabels.fadedIn(4_900 + DriveLabels.FADE_MS - 1, 4_900))
        assertTrue(DriveLabels.fadedIn(4_900 + DriveLabels.FADE_MS, 4_900))
        // No frame drawn yet at all.
        assertFalse(DriveLabels.fadedIn(0, 4_900))
    }

    private data class Run(val reads: Int, val kept: Int?, val judgedMs: Long?)

    /**
     * The CI emulator with the map held still: a frame finishes every [frameMs] and the next one
     * begins at once (the car moves), and a read waits for the frame under way, plus [extraFrames]
     * more (a read of every symbol layer, a query per layer, spanned two or three frames on PR #280's
     * and #289's runs). Reads at the check's 250 ms polls, from 0.3 s after the drag, for [limitMs].
     */
    private fun simulate(frameMs: Long, namesAt: (frame: Int) -> Set<String>, extraFrames: Int = 0, limitMs: Long = DriveLabels.LIMIT_MS): Run {
        val pairs = FramePairs()
        fun frames(t: Long) = (t / frameMs).toInt()
        var t = 300L
        while (t < limitMs) {
            val low = DriveLabels.lowFrame(frames(t), underWay = true)
            if (pairs.wantsRead(low, t)) {
                val done = (low + extraFrames) * frameMs
                val r = pairs.read(t, low, namesAt(frames(done)), done, frames(done))
                if (r.settled) return Run(pairs.reads, r.kept, done)
                t = done
            }
            t += 250
        }
        return Run(pairs.reads, null, null)
    }

    private val street = setOf("Weesperstraat", "Nieuwe Kerkstraat", "Muiderstraat", "Roetersstraat")

    @Test
    fun aSlowRendererIsJudgedOnTheSecondFrame() {
        // PR #289's run: about 18 s a frame, "6 frame(s) drawn, 1 read" in 60 s. One query a read: reads one frame apart pair up.
        val run = simulate(18_000, { street })
        assertEquals(2, run.reads)
        assertEquals(4, run.kept)
        assertEquals(36_000L, run.judgedMs)
    }

    @Test
    fun aFreshViewIsJudgedOneFrameLater() {
        // PR #280's run: the frame after the drag had 2 street names placed, the next ones 41.
        val run = simulate(18_000, { f -> if (f <= 1) setOf("Weesperstraat", "Muiderstraat") else street })
        assertEquals(3, run.reads)
        assertEquals(4, run.kept)
        assertEquals(54_000L, run.judgedMs)
        assertTrue(run.judgedMs!! <= DriveLabels.LIMIT_MS)
    }

    @Test
    fun namesArrivingOverSeveralFramesAreJudgedOnceTheyStop() {
        // The emulator after the drag (PR #300's run): tiles and their names arriving over three frames.
        val arriving = listOf(1, 18, 53, 54)
        val run = simulate(1_500, { f -> (1..arriving[minOf(f, arriving.size - 1)]).map { "Street $it" }.toSet() })
        assertEquals(53, run.kept)
        assertEquals(4_500L, run.judgedMs)
    }

    @Test
    fun readsSpanningFramesStillPairUp() {
        // A read that waits two frames: PR #274 dropped every read during which a newer frame finished ("77 frame(s) drawn, 0 read").
        val run = simulate(12_000, { street }, extraFrames = 1)
        assertEquals(2, run.reads)
        assertEquals(4, run.kept)
        assertEquals(48_000L, run.judgedMs)
    }

    @Test
    fun aMovingViewIsReadButNeverJudged() {
        // The follow camera moving: each frame read shows other streets, so no pair settles, but frames are read.
        val run = simulate(12_000, { f -> setOf("a$f", "b$f", "c$f", "d$f") })
        assertTrue(run.reads >= 4)
        assertEquals(null, run.kept)
        assertEquals(null, run.judgedMs)
    }

    @Test
    fun theSameFrameIsNotReadTwice() {
        val pairs = FramePairs()
        val names = setOf("Weesperstraat", "Nieuwe Kerkstraat", "Muiderstraat")
        assertTrue(pairs.wantsRead(3, 0))
        assertEquals(FramePairs.Outcome(null, false), pairs.read(0, 3, names, 26_000, 5))
        // Frames 3 to 5 may all be in that read: it was of frame 3 at least, the next read waits for frame 4.
        assertFalse(pairs.wantsRead(3, 30_000))
        // And for MapLibre's fade after that read ended.
        assertFalse(pairs.wantsRead(6, 26_000 + DriveLabels.FADE_MS - 1))
        assertTrue(pairs.wantsRead(4, 26_000 + DriveLabels.FADE_MS))
        // Of frame 4 or newer, but frame 5 may be the one read before: not judged, no earlier frame to compare with.
        assertEquals(FramePairs.Outcome(null, false), pairs.read(26_000 + DriveLabels.FADE_MS, 4, names, 40_000, 6))
        // Of frame 6 or newer: the first read (frame 5 at most) is of an older frame; the second (6 at most) may be the same one.
        assertEquals(FramePairs.Outcome(3, true), pairs.read(40_000 + DriveLabels.FADE_MS, 6, names, 50_000, 7))
    }

    @Test
    fun eachReadIsComparedWithTheLatestReadOfAnOlderFrame() {
        val pairs = FramePairs()
        val fresh = setOf("Weesperstraat", "Muiderstraat")
        assertEquals(FramePairs.Outcome(null, false), pairs.read(0, 1, fresh, 18_000, 1))
        assertEquals(FramePairs.Outcome(2, false), pairs.read(18_500, 2, street, 36_000, 2))
        // Compared with the read just before (frame 2), not with the first one, which had 2 of these names only.
        assertEquals(FramePairs.Outcome(4, true), pairs.read(36_500, 3, street, 54_000, 3))
        // A moving view: the latest older read had none of these names, an older one all of them; not judged.
        val moving = FramePairs()
        moving.read(0, 1, street, 18_000, 1)
        moving.read(18_500, 2, setOf("a", "b", "c"), 36_000, 2)
        assertEquals(FramePairs.Outcome(0, false), moving.read(36_500, 3, street, 54_000, 3))
    }

    @Test
    fun aReadWaitsForTheFrameUnderWay() {
        assertEquals(6, DriveLabels.lowFrame(5, underWay = true))
        assertEquals(5, DriveLabels.lowFrame(5, underWay = false))
    }

    @Test
    fun onlyTheLightDayMapCounts() {
        // Seen on CI: the night map still on screen is grey all over, inside names too.
        // The style has already switched to day (background 0.95) but the night map is still drawn.
        assertFalse(DriveLabelInk(10_000, 961, 228, 62, 0.19, styleLight = 0.95).dayMap)
        assertTrue(DriveLabelInk(10_000, 40, 10, 2, 0.85, styleLight = 0.95).dayMap)
        // Seen on CI: the day map over Amsterdam's canals, a lot of water on screen.
        assertTrue(DriveLabelInk(10_000, 3_939, 14, 55, 0.58, styleLight = 0.95).dayMap)
        // The night style, or no style read: never the day map, however light the screen.
        assertFalse(DriveLabelInk(10_000, 40, 10, 2, 0.85, styleLight = 0.07).dayMap)
        assertFalse(DriveLabelInk(10_000, 40, 10, 2, 0.85).dayMap)
    }
}
