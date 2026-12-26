package org.orbitmaps.app.e2e

import android.graphics.Rect
import android.graphics.RectF
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.uiautomator.By
import org.maplibre.android.style.layers.BackgroundLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.orbitmaps.app.map.Borders
import java.util.Locale

/**
 * Street and place names drawn on the navigation screen's day map: the
 * labels' grey ([LabelInk]) where MapLibre placed a name. The drive's map has
 * more dark grey than the browse map (the route's casing, bridge shadows, the
 * car, the compass ring around it, the dark turn card), so a pixel of ink
 * counts only when
 *  - no view of the app that shows a text or a description is over it (turn
 *    card, speed, signs, trip pill, map buttons), and it is outside the
 *    square of the compass ring around the car (NavHud's 150 dp ring);
 *  - its cell is not part of a dark panel ([panelCells]: the turn card's glass
 *    reaches past its accessibility node);
 *  - its cell ([CELL_DP] square) holds a placed symbol of the map style (a
 *    street, place, water or POI name; not one of the app's `orbit-` layers)
 *    and nothing of the app's layers (the route, its casing and chevrons, the
 *    car). MapLibre answers these queries for the frame it last drew, which
 *    is the frame on screen even when frames come slowly.
 * Names placed but not drawn (the emulator's older OpenGL ES translator)
 * leave no ink in their cells.
 */
data class DriveLabelInk(
    /** Pixels read (every second one in both directions) of the map not covered by the app's views or the ring. */
    val open: Int,
    /** Of those, in the labels' grey anywhere. */
    val ink: Int,
    /** Of those, in a cell with a placed name and none of the app's layers. */
    val inNames: Int,
    /** Cells with such ink. */
    val cells: Int,
    /** Mean luminance (0 black to 1 white) of the open map: the labels' grey means names only on the light day map. */
    val light: Double,
    /** Cells left out as a dark panel ([panelCells]). */
    val panelCells: Int = 0,
    /** Luminance of the live style's background ([StyleTheme]); null when unread. */
    val styleLight: Double? = null,
) {
    /** Share (0 to 1) of the open map that is label ink inside placed names. */
    val share: Double get() = if (open == 0) 0.0 else inNames.toDouble() / open

    /**
     * The day map is on screen, so the grey can be names: the live style is the day style (its
     * background at least [DAY_LIGHT], the theme checks' light limit) and the screen no longer shows
     * the night map (open map above [NIGHT_DARK], the theme checks' dark limit). The style says which
     * map the app shows; the screen says whether it has been drawn yet (a slow renderer can keep the
     * night map, grey all over, on screen well after the switch). The screen's mean alone does not
     * tell: a day map over a lot of water (Amsterdam's canals on CI) reads 0.58, the night map 0.12 to 0.19.
     */
    val dayMap: Boolean get() = styleLight != null && styleLight >= DAY_LIGHT && light > NIGHT_DARK

    fun describe(): String = String.format(
        Locale.ROOT, "%.3f %% label ink inside placed names (%d cells); %.3f %% of the open map in the labels' grey anywhere; open map luminance %.2f; style background luminance %s; %d cells left out as dark panels",
        share * 100, cells, if (open == 0) 0.0 else ink * 100.0 / open, light, styleLight?.let { String.format(Locale.ROOT, "%.2f", it) } ?: "unread", panelCells,
    )

    companion object {
        /** Side of the cells the ink is grouped in before MapLibre is asked what is placed there. */
        const val CELL_DP = 12f

        /** Half the side of the square kept out around the car: NavHud's compass ring is 150 dp. */
        const val RING_HALF_DP = 85f

        /** Style background luminance from which it is the day style (the theme checks' light limit). */
        const val DAY_LIGHT = 0.6

        /** Open map luminance at or below which the night map is still on screen (the theme checks' dark limit). */
        const val NIGHT_DARK = 0.3

        /** The cells with the most ink that are asked about (each is two queries on the main thread). */
        private const val MAX_CELLS = 400

        /** One of the app's own layers (route, car, pins), not the map style's. */
        fun appLayer(id: String): Boolean = Borders.templateId(id).startsWith("orbit-")

        /** Read now from the screen and [frames]' map; null while there is no map, style or screenshot. */
        fun now(frames: MapFrames): DriveLabelInk? {
            val at = IntArray(2)
            var density = 0f
            var ring: Rect? = null
            Device.instrumentation.runOnMainSync {
                val map = frames.map ?: return@runOnMainSync
                frames.view.getLocationOnScreen(at)
                density = frames.view.resources.displayMetrics.density
                // The follow camera's focal point is the car, which the ring circles.
                val car = map.cameraPosition.target?.let { map.projection.toScreenLocation(it) } ?: return@runOnMainSync
                val half = RING_HALF_DP * density
                ring = Rect((at[0] + car.x - half).toInt(), (at[1] + car.y - half).toInt(), (at[0] + car.x + half).toInt(), (at[1] + car.y + half).toInt())
            }
            if (density == 0f) return null
            val covered = appViews(4 * density) + listOfNotNull(ring)
            val cell = maxOf(8, (CELL_DP * density).toInt())
            var open = 0
            var ink = 0
            var lum = 0.0
            val shot = ScreenColours.grab() ?: return null
            val gw = shot.width / cell + 1
            val gh = shot.height / cell + 1
            // Per cell: samples read and samples of ink.
            val openGrid = IntArray(gw * gh)
            val inkGrid = IntArray(gw * gh)
            try {
                val w = shot.width
                val h = shot.height
                // The map view, below the status bar and above the navigation bar.
                val area = Rect(at[0], at[1], at[0] + frames.view.width, at[1] + frames.view.height)
                if (!area.intersect(0, (h * 0.04).toInt(), w, (h * 0.93).toInt())) return null
                val row = IntArray(area.width())
                var y = area.top
                while (y < area.bottom) {
                    shot.getPixels(row, 0, area.width(), area.left, y, area.width(), 1)
                    val inRow = covered.filter { y >= it.top && y < it.bottom }
                    var x = area.left
                    while (x < area.right) {
                        if (inRow.none { x >= it.left && x < it.right }) {
                            open++
                            val i = (y / cell) * gw + x / cell
                            openGrid[i]++
                            val p = ScreenColours.shown(row[x - area.left])
                            val r = ((p shr 16) and 0xFF) / 255.0
                            val g = ((p shr 8) and 0xFF) / 255.0
                            val b = (p and 0xFF) / 255.0
                            lum += 0.2126 * r + 0.7152 * g + 0.0722 * b
                            if (LabelInk.isInk(r, g, b)) {
                                ink++
                                inkGrid[i]++
                            }
                        }
                        x += 2
                    }
                    y += 2
                }
            } finally {
                shot.recycle()
            }
            val panel = panelCells(openGrid, inkGrid, gw, gh)
            // Two samples at least: a lone dark pixel is an edge, not a letter.
            val candidates = (0 until gw * gh).filter { !panel[it] && inkGrid[it] >= 2 }.sortedByDescending { inkGrid[it] }.take(MAX_CELLS)
            var inNames = 0
            var cells = 0
            var read = false
            var styleLight: Double? = null
            Device.instrumentation.runOnMainSync {
                val map = frames.map ?: return@runOnMainSync
                val style = map.style ?: return@runOnMainSync
                read = true
                styleLight = (style.getLayer(StyleTheme.BACKGROUND) as? BackgroundLayer)
                    ?.let { runCatching { StyleTheme.luminance(it.backgroundColorAsInt) }.getOrNull() }
                val names = style.layers.filterIsInstance<SymbolLayer>()
                    .filter { it.visibility.value != "none" && !appLayer(it.id) }.map { it.id }.toTypedArray()
                val own = style.layers.filter { appLayer(it.id) }.map { it.id }.toTypedArray()
                // Without layer ids a query asks every layer: no names, nothing to find.
                if (names.isEmpty()) return@runOnMainSync
                for (i in candidates) {
                    val cx = (i % gw) * cell - at[0]
                    val cy = (i / gw) * cell - at[1]
                    val r = RectF(cx.toFloat(), cy.toFloat(), (cx + cell).toFloat(), (cy + cell).toFloat())
                    if (map.queryRenderedFeatures(r, *names).isEmpty()) continue
                    if (own.isNotEmpty() && map.queryRenderedFeatures(r, *own).isNotEmpty()) continue
                    inNames += inkGrid[i]
                    cells++
                }
            }
            return if (read) DriveLabelInk(open, ink, inNames, cells, if (open == 0) 0.0 else lum / open, panel.count { it }, styleLight) else null
        }

        /**
         * Cells of a dark panel rather than letters: at least half of a cell's
         * samples (and 8 or more read) in the labels' grey, and every cell next
         * to one. A name's letters with their white halo fill well under half a
         * [CELL_DP] cell; the turn card's frosted dark glass, whose
         * accessibility node covers its text only, fills all of it (the white
         * text inside is next to such cells). [openGrid] and [inkGrid] hold the
         * samples read and the samples of ink of a [gw] × [gh] grid, row by row.
         */
        fun panelCells(openGrid: IntArray, inkGrid: IntArray, gw: Int, gh: Int): BooleanArray {
            val dark = BooleanArray(gw * gh) { openGrid[it] >= 8 && inkGrid[it] * 2 >= openGrid[it] }
            val out = BooleanArray(gw * gh)
            for (cy in 0 until gh) for (cx in 0 until gw) {
                if (!dark[cy * gw + cx]) continue
                for (y in maxOf(0, cy - 1)..minOf(gh - 1, cy + 1)) for (x in maxOf(0, cx - 1)..minOf(gw - 1, cx + 1)) out[y * gw + x] = true
            }
            return out
        }

        /**
         * Screen bounds of the app's views that show a text or a description,
         * each [pad] px larger; none covering half the screen or more (the map
         * view and the screen's containers).
         */
        private fun appViews(pad: Float): List<Rect> {
            val root = Device.instrumentation.uiAutomation.rootInActiveWindow ?: return emptyList()
            val all = Rect()
            root.getBoundsInScreen(all)
            val half = all.width().toLong() * all.height() / 2
            val out = ArrayList<Rect>()
            fun walk(n: AccessibilityNodeInfo, depth: Int) {
                val r = Rect()
                n.getBoundsInScreen(r)
                val says = !n.text.isNullOrBlank() || !n.contentDescription.isNullOrBlank()
                if (says && n.isVisibleToUser && r.width().toLong() * r.height() < half) {
                    r.inset(-pad.toInt(), -pad.toInt())
                    out += r
                }
                if (depth < 60) for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, depth + 1) }
            }
            walk(root, 0)
            return out
        }
    }
}

/**
 * Which reads of the map's street names the drive's labels check keeps, and
 * which one it judges ([DriveLabels]). Pure (DriveLabelsTest).
 *
 * MapLibre answers a query on its render thread between two frames: on the CI
 * emulator a query made while a frame is being drawn waits for that frame. A
 * read therefore cannot tell exactly which frame it saw, only a range: at
 * least [low] (the frames finished when it began, one more when a frame was
 * already under way then: the read waits for that one), at most [high] (the
 * frames finished once it is done). Two reads are of different frames when
 * the later one's [low] is past the earlier one's [high]. A read is never
 * dropped because a frame finished during it (the first version of this check
 * dropped every one: 0 reads in 77 and 96 frames).
 *
 * Each read is judged against the latest earlier read surely of an older
 * frame, not only the one before it: on the CI emulator, frames 10 to 20 s
 * apart, reads one frame apart then pair up every frame instead of every
 * other (PR #280's and #289's runs: 2 and 1 read in 60 s, each read of every
 * symbol layer spanning two or three frames, with a frame newer than its end
 * awaited before the next).
 */
class FramePairs {
    private class Read(val startMs: Long, val low: Int, val names: Set<String>, val doneMs: Long, val high: Int)

    /** The latest reads, oldest first. */
    private val history = ArrayDeque<Read>()

    /** Reads taken so far. */
    var reads = 0
        private set

    /** What a read found: [kept] of its street names the earlier read had (null: no earlier read to compare with), and whether it is judged. */
    data class Outcome(val kept: Int?, val settled: Boolean)

    /**
     * Whether to read at [nowMs], when a read would be of frame [low] or newer: the first read, or
     * one surely of a newer frame than the latest read and [DriveLabels.FADE_MS] after it ended, so
     * that the two can pair up. On the CI emulator that wait is free: the read waits for the frame
     * under way anyway.
     */
    fun wantsRead(low: Int, nowMs: Long): Boolean {
        val last = history.lastOrNull() ?: return true
        return low > last.low && nowMs - last.doneMs >= DriveLabels.FADE_MS
    }

    /**
     * A read that started at [startMs], of frame [low] or newer, found [names]
     * placed, and ended at [doneMs] with [high] frames finished.
     */
    fun read(startMs: Long, low: Int, names: Set<String>, doneMs: Long, high: Int): Outcome {
        reads++
        val before = history.lastOrNull { DriveLabels.apart(it.doneMs, it.high, startMs, low) }
        history.addLast(Read(startMs, low, names, doneMs, high))
        while (history.size > KEEP) history.removeFirst()
        return Outcome(
            before?.names?.count { it in names },
            before != null && DriveLabels.settled(before.names, before.doneMs, before.high, names, startMs, low),
        )
    }

    private companion object {
        /** Enough for a fast phone's reads at the check's 250 ms polls to reach one [DriveLabels.FADE_MS] back. */
        const val KEEP = 16
    }
}

/**
 * Names on the map while navigating by day ([what] names the moment in the
 * report): at street zoom ([STREET_ZOOM] or closer), the map style's names
 * placed ([LabelsDrawn], the route chevrons and the car not counted) and
 * drawn ([DriveLabelInk]).
 *
 * The map is held still for the check, as a driver does by dragging it (the
 * follow camera lets go; "Re-center" brings it back afterwards). On the CI
 * emulator a frame of the moving drive takes 10 s or more and the next one
 * begins at once, so with the follow camera moving, MapLibre's answers and the
 * screenshot come from frames hundreds of metres apart, and the first frame of
 * a new view has its street names not yet laid out or faded in. With the
 * camera still, frames differ only in the car, and the check judges the first
 * frame whose street names were, nearly all, placed in an earlier frame too
 * ([settled]). The names' ink is then read from the screen once a frame begun
 * [FADE_MS] after that read has been drawn ([fadedIn]): MapLibre draws a name
 * at no opacity in the frame that first places it and fades it in from there.
 */
object DriveLabels {
    /** The follow camera's zoom at the simulator's 4× speed is 15 (nav/CameraModel); closer in town. */
    const val STREET_ZOOM = 14.5

    /** Names of the map style placed in view (central Amsterdam has dozens at zoom 15). */
    const val NAMES_PLACED = 5

    /**
     * Cells ([DriveLabelInk.CELL_DP]) with label ink inside a placed name. A
     * count, not a share of the map: at a close zoom the 3D buildings hide most
     * names and the share is small (0.021 % with 14 cells on CI), while a map
     * whose names are placed but not drawn has next to none.
     */
    const val NAME_CELLS = 5

    /** Street names ([LabelsDrawn.STREET_LAYERS]) placed in both reads of a pair for the later one to be judged. */
    const val STREET_NAMES_KEPT = 3

    /**
     * At most this share of the later read's street names may be new (not placed in the earlier read)
     * for it to be judged: its names have stopped arriving. On CI (job 150790734713) the names were
     * still coming in after the drag, 1, then 18, then 53 street names a frame; the frame with 53, 35
     * of them placed for the first time in it, was judged on its 18 kept, and its screen showed the
     * ink of next to none (3 cells; 59 on main's run, 16 of 16 kept).
     */
    const val NEW_NAMES_SHARE = 0.25

    /**
     * MapLibre fades a placed name in over 300 ms: the later of two reads of a pair starts at least
     * this long after the earlier one ended.
     */
    const val FADE_MS = 400L

    /**
     * How long frames are read for a settled pair, by default: a few of the CI
     * emulator's frames. Without one the names check fails (street names never
     * stayed placed from one frame to the next), with the frame on screen at
     * the end in the report. The caller passes a longer budget on the slow
     * ANGLE emulator ([check]'s limitMs, E2eArgs.navLabelsLimitMs): there a map
     * frame can take many seconds, so a fixed minute leaves too few frames read
     * for the names to settle (they arrive over the first frames after the
     * drag), while a quick renderer still settles in the first few and returns
     * at once. The thresholds below (names, cells, kept, churn) are unchanged;
     * only how long the check keeps reading frames before giving up is.
     */
    const val LIMIT_MS = 60_000L

    /** The navigation screen's button that brings the follow camera back. */
    const val RECENTER = "Re-center on your position"

    /** The following car at the camera's focal point (ui/MainScreen: "Your position", dimmed "Your estimated position"). */
    private val FOLLOWING_CAR = java.util.regex.Pattern.compile("Your (estimated )?position")

    /** How long the follow may take to hand the position back to the following car (map/FollowHandover.MAX_MS, and slow frames). */
    private const val RECENTRE_MS = 8_000L

    /** With no frame finished for this long and none under way, the check asks MapLibre for one: a still map with a still car draws none. */
    const val REPAINT_QUIET_MS = 2_000L

    /**
     * Once the names are judged settled, how long to keep reading their ink across the fade-in frames,
     * keeping the most name cells seen. MapLibre fades a placed name in over [FADE_MS], and on the slow
     * emulator one name's ink can reach the screen a frame or two behind the rest, so the first frame
     * after the fade-in can show fewer cells than the map settles to (a run read 4 cells while 5 street
     * names were placed). The read is polled over this short window, not taken once, and the reading
     * with the most cells is kept. This waits for the names' ink to catch up; it does not change
     * [NAME_CELLS] or any other threshold. The check runs far from the destination, so the extra frames
     * do not bear on the arrival. It resolves at once when the first fade-in frame already has the cells.
     */
    const val INK_SETTLE_MS = 20_000L

    /**
     * Two reads are of different frames, the later one after the names of the earlier one faded in:
     * the earlier read ended at [beforeDoneMs] with [beforeFrames] frames finished (the newest frame
     * it can have seen), the later one started at [nowStartMs] (at least [FADE_MS] after) and is of
     * frame [nowFrames] or newer ([FramePairs]), more than [beforeFrames].
     */
    fun apart(beforeDoneMs: Long, beforeFrames: Int, nowStartMs: Long, nowFrames: Int): Boolean =
        nowFrames > beforeFrames && nowStartMs - beforeDoneMs >= FADE_MS

    /**
     * A read of the map that started at [nowStartMs], of frame [nowFrames] or newer, with [now]
     * street names placed, shows names faded in on laid-out tiles: an earlier read of an older
     * frame ([apart]: it ended at [beforeDoneMs] with [beforeFrames] frames finished) had
     * [STREET_NAMES_KEPT] or more of the same names placed ([before]; null: no earlier read), and
     * no more than [NEW_NAMES_SHARE] of [now] are new: the names have stopped arriving.
     */
    fun settled(before: Set<String>?, beforeDoneMs: Long, beforeFrames: Int, now: Set<String>, nowStartMs: Long, nowFrames: Int): Boolean {
        if (before == null || !apart(beforeDoneMs, beforeFrames, nowStartMs, nowFrames)) return false
        val kept = before.count { it in now }
        return kept >= STREET_NAMES_KEPT && now.size - kept <= now.size * NEW_NAMES_SHARE
    }

    /**
     * The frame drawn last began at [frameStartMs] ([MapFrames.lastDoneFrameStart]), at least
     * [FADE_MS] after the judged read ended at [readDoneMs]: MapLibre placed and faded its symbols
     * in that frame after the read, so a name the read found placed, and still placed then, is
     * drawn faded in on the screen of that frame (the frame that first places a name draws it at
     * no opacity).
     */
    fun fadedIn(frameStartMs: Long, readDoneMs: Long): Boolean = frameStartMs >= readDoneMs + FADE_MS

    /**
     * The frame a read made now is of, at least: the frames finished, one more when a frame is
     * under way (the read waits for it, [FramePairs]). [finished] and [underWay] are read at the
     * same moment on the main thread, after it has passed on MapLibre's frame callbacks.
     */
    fun lowFrame(finished: Int, underWay: Boolean): Int = if (underWay) finished + 1 else finished

    fun check(report: E2eReport, frames: MapFrames, what: String, limitMs: Long = LIMIT_MS) {
        var labels: LabelsDrawn? = null
        var ink: DriveLabelInk? = null
        var zoom = Double.NaN
        fun names(l: LabelsDrawn) = l.byLayer.filter { !DriveLabelInk.appLayer(it.first) }.sumOf { it.second }
        fun readZoom() = Device.instrumentation.runOnMainSync { frames.map?.let { zoom = it.cameraPosition.zoom } }
        // Frames finished, and whether one is under way, once the main thread has passed on MapLibre's frame callbacks.
        var underWay = false
        fun finished(): Int {
            var n = 0
            Device.instrumentation.runOnMainSync {
                n = frames.frames.get()
                underWay = frames.frameUnderWay()
            }
            return n
        }

        val held = holdStill(frames)
        report.metric("${what}_map_held", if (held) "the map dragged a little: the follow camera let go (\"$RECENTER\" shown)" else "the drag did not stop the follow camera (no \"$RECENTER\")")
        val began = SystemClock.uptimeMillis()
        val framesBefore = finished()
        val pairs = FramePairs()
        var judgedAt = -1L
        // When the judged read ended, and when the frame whose screen the ink is read from began (uptime).
        var judgedDoneMs = -1L
        var inkFrameStart = -1L
        var inkRead = false
        // The newest fade-in frame whose ink has been read, and when the settle window ([INK_SETTLE_MS]) ends.
        var lastInkFrameStart = -1L
        var inkSettleUntil = -1L
        var kept = 0
        var judgedNames = 0
        var repaints = 0
        // Per read: when it started, the frame it is of at least, its street names placed, how many the earlier read had, how long it took.
        val reads = ArrayList<String>()
        fun repaintWhenQuiet() {
            if (!underWay && frames.quietMs() >= REPAINT_QUIET_MS) {
                Device.instrumentation.runOnMainSync { frames.map?.triggerRepaint() }
                repaints++
            }
        }
        // The ink, on the frames drawn after the judged one; then every symbol layer for the names count.
        // The reading with the most name cells is kept across the fade-in frames (a name's ink can lag a
        // frame on the slow emulator), so a frame that caught fewer cells does not stand as the result.
        fun readInk() {
            inkRead = true
            val frameStart = frames.lastDoneFrameStart()
            readZoom()
            val now = DriveLabelInk.now(frames)
            val lab = LabelsDrawn.read(frames)
            if (ink == null || (now != null && now.cells > (ink?.cells ?: -1))) {
                ink = now ?: ink
                labels = lab
                inkFrameStart = frameStart
            }
        }
        Device.waitFor(limitMs, 250) {
            val finishedNow = finished()
            if (judgedAt >= 0) {
                val frameStart = frames.lastDoneFrameStart()
                // Judged: read the ink on each new frame begun after the read's names faded in, keeping the
                // most name cells seen. Stop at NAME_CELLS, or when the short settle window has passed with
                // the best reading so far (the names are placed; their ink is given a moment to catch up).
                if (fadedIn(frameStart, judgedDoneMs) && frameStart > lastInkFrameStart) {
                    lastInkFrameStart = frameStart
                    readInk()
                    if (inkSettleUntil < 0) inkSettleUntil = SystemClock.uptimeMillis() + INK_SETTLE_MS
                    if ((ink?.cells ?: 0) >= NAME_CELLS) return@waitFor true
                }
                if (inkSettleUntil in 0..SystemClock.uptimeMillis()) return@waitFor true
                repaintWhenQuiet()
                return@waitFor false
            }
            val low = lowFrame(finishedNow, underWay)
            if (!pairs.wantsRead(low, SystemClock.uptimeMillis())) {
                repaintWhenQuiet()
                return@waitFor false
            }
            val startMs = SystemClock.uptimeMillis()
            val names = LabelsDrawn.streetNames(frames) ?: return@waitFor false
            val doneMs = SystemClock.uptimeMillis()
            val r = pairs.read(startMs, low, names, doneMs, finished())
            reads += String.format(
                Locale.ROOT, "%+.1f s, frame %d: %d street name(s), %s kept, %.1f s",
                (startMs - began) / 1000.0, low - framesBefore, names.size, r.kept?.toString() ?: "none", (doneMs - startMs) / 1000.0,
            )
            // Keep distinct frames coming: with the map held still a quiet renderer draws none, so the next
            // read would have no newer frame to be of. A repaint when quiet (as after a skipped read) asks
            // for one, so reads keep pace with the limit instead of stalling.
            if (!r.settled) {
                repaintWhenQuiet()
                return@waitFor false
            }
            kept = r.kept ?: 0
            judgedNames = names.size
            judgedAt = SystemClock.uptimeMillis() - began
            judgedDoneMs = doneMs
            false
        }
        val judged = judgedAt >= 0
        // Judged, but no frame drawn after it within the limit: the ink of the frame on screen, said so in the report.
        val inkLate = judged && !inkRead
        if (inkLate) readInk()
        // No settled pair within the limit: the check fails; the frame on screen goes in the report.
        if (!judged) {
            labels = LabelsDrawn.read(frames)
            readZoom()
            ink = DriveLabelInk.now(frames)
        }
        // What MapLibre did while the names were read (frames, partial ones, tiles), for the report.
        val events = frames.describeEvents(frames.eventsBetween(began, SystemClock.uptimeMillis()), began, max = 40)
        if (held && Device.find(By.desc(RECENTER), 2_000)?.also { it.click() } != null) {
            // Re-centred: the map car marks the position until the camera is back on it, then the following
            // car takes over (map/FollowHandover). The picture after this check shows the follow as driven.
            val asked = SystemClock.uptimeMillis()
            val back = Device.find(By.desc(FOLLOWING_CAR), RECENTRE_MS) != null
            report.metric(
                "${what}_recentre_car_ms",
                if (back) "${SystemClock.uptimeMillis() - asked}" else "the following car not back within ${RECENTRE_MS / 1000} s",
            )
        }
        val drawnFrames = finished() - framesBefore
        val frameNote = if (judged) {
            String.format(Locale.ROOT, "judged on the frame read after %.1f s (read %d): %d of its %d street names placed in an earlier frame read too", judgedAt / 1000.0, pairs.reads, kept, judgedNames) +
                if (inkLate) {
                    String.format(Locale.ROOT, "; no frame begun %d ms after that read was drawn within the limit, the names' ink read on the frame on screen", FADE_MS)
                } else {
                    String.format(Locale.ROOT, "; the names' ink read on the frame begun %.1f s after that read", (inkFrameStart - judgedDoneMs) / 1000.0)
                }
        } else {
            String.format(Locale.ROOT, "failed: within %d s no frame read had %d or more of its street names, and all but %.0f %% at most, placed in the frame read before too (%d frame(s) drawn, %d read); the values are the frame on screen at the end", limitMs / 1000, STREET_NAMES_KEPT, NEW_NAMES_SHARE * 100, drawnFrames, pairs.reads)
        }
        report.metric(
            "${what}_label_frames",
            "$frameNote; $drawnFrames frame(s) drawn during the check, $repaints repaint(s) asked for; reads (started, relative to the check): ${reads.takeLast(12).joinToString("; ").ifEmpty { "none" }}" +
                if (judged) "; names counted in every symbol layer right after the ink" else "",
        )
        report.metric("${what}_label_map_events", events)
        val l = labels
        val chevrons = l?.byLayer?.filter { it.first.contains("chevrons") }?.sumOf { it.second } ?: 0
        report.metric("${what}_zoom", String.format(Locale.ROOT, "%.2f", zoom))
        report.metric("${what}_labels", l?.describe())
        report.check(
            "ui", String.format(Locale.ROOT, "%s, zoom %.1f: street and place names placed", what, zoom),
            l != null && names(l) >= NAMES_PLACED && zoom >= STREET_ZOOM, l?.let { "${names(it)} name(s) placed" } ?: "no style",
            "≥ $NAMES_PLACED at zoom ≥ $STREET_ZOOM",
            "MapLibre's rendered symbol features of the map style; the app's own (route chevrons, car) not counted: $chevrons route chevron(s) placed; $frameNote",
        )
        // Only on the day map: on a dark map everything is the labels' grey.
        val i = ink
        report.metric("${what}_label_ink", i?.describe() ?: "unread")
        report.check(
            "ui", "$what: the names drawn on screen", judged && i != null && i.dayMap && i.cells >= NAME_CELLS,
            i?.let { String.format(Locale.ROOT, "%d cells on a map of luminance %.2f", it.cells, it.light) } ?: "unread",
            String.format(Locale.ROOT, "≥ %d cells with name ink, on the day map (style background ≥ %.1f, screen above %.1f)", NAME_CELLS, DriveLabelInk.DAY_LIGHT, DriveLabelInk.NIGHT_DARK),
            "the labels' grey inside placed names, off the app's panels, the car's ring and the route (DriveLabelInk)" +
                (i?.let { "; " + it.describe() } ?: "") + "; $frameNote",
        )
    }

    /**
     * Drags the map a little with one finger, slowly (no fling), where no
     * panel is: the follow camera lets go and the map stays where it is.
     * True when the navigation screen then offers [RECENTER].
     */
    private fun holdStill(frames: MapFrames): Boolean {
        val at = IntArray(2)
        var w = 0
        var h = 0
        Device.instrumentation.runOnMainSync {
            frames.view.getLocationOnScreen(at)
            w = frames.view.width
            h = frames.view.height
        }
        if (w == 0 || h == 0) return false
        // Left of the map buttons, below the turn card, right of the speed pill (top-left) and above the car.
        val x = at[0] + (w * 0.3).toInt()
        val y = at[1] + (h * 0.55).toInt()
        Device.ui.swipe(x, y, x, y + (h * 0.04).toInt(), 150)
        return Device.find(By.desc(RECENTER), 10_000) != null
    }
}
