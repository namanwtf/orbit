package org.orbitmaps.app.ui

/** An axis-aligned box in the HUD's coordinate space (px, or dp in tests). */
data class Slot(val x: Float, val y: Float, val w: Float, val h: Float) {
    val right: Float get() = x + w
    val bottom: Float get() = y + h
    val isEmpty: Boolean get() = w <= 0f || h <= 0f

    fun overlaps(o: Slot): Boolean = !isEmpty && !o.isEmpty && x < o.right && o.x < right && y < o.bottom && o.y < bottom

    fun inside(width: Float, height: Float, tolerance: Float = 0.5f): Boolean =
        x >= -tolerance && y >= -tolerance && right <= width + tolerance && bottom <= height + tolerance
}

/**
 * Where every part of the navigation HUD goes. Built only by [HudLayout],
 * whose rules guarantee that none of these overlap.
 */
data class HudFrame(
    val landscape: Boolean,
    /** Turn card (top, or top of the left column in landscape). */
    val turn: Slot,
    /** Trip pill (bottom, or bottom of the left column). */
    val pill: Slot,
    /** OpenStreetMap credit under the pill. */
    val attribution: Slot,
    /** Trip rail on the right edge; null when the screen is too short for it. */
    val rail: Slot?,
    /** Current speed and the posted limit; null when it does not fit. */
    val speed: Slot?,
    /** Map buttons (overview, re-center) left of the rail; null when they do not fit. */
    val buttons: Slot?,
    /** Column for alerts and panels (camera, satellites, junction, highway, parking). */
    val stack: Slot,
    /** The map area no panel covers: the overview camera fits the route into it. */
    val free: Slot,
) {
    val slots: List<Slot> get() = listOfNotNull(turn, pill, attribution, rail, speed, buttons, stack).filterNot { it.isEmpty }
}

/**
 * Layout rules of the navigation HUD, kept as plain math so they can be unit
 * tested for every screen size without a device.
 *
 * Portrait: turn card on top, pill at the bottom, and between them the trip
 * rail on the right edge, map buttons left of the rail at the bottom, the
 * speed bubble bottom-left and the alert column above it.
 *
 * Landscape (wider than tall and at least 480 dp): turn card, alert column
 * and pill share a left column; the rail runs the full height on the right,
 * the speed bubble sits at the top of the free map area so it never covers
 * the car, which drives in the lower part of the screen.
 *
 * Every constant is in dp and multiplied by [dp] (the density in px per dp).
 */
class HudLayout(private val dp: Float = 1f) {
    val margin = 12f * dp
    val gap = 8f * dp
    val railWidth = 28f * dp
    val minRail = 96f * dp
    val attributionHeight = 14f * dp
    private val pillToAttribution = 2f * dp

    fun isLandscape(width: Float, height: Float): Boolean = width > height && width >= 480f * dp

    /** Width of the turn card and the pill. */
    fun columnWidth(width: Float, height: Float): Float =
        if (isLandscape(width, height)) {
            (width * 0.42f).coerceIn(280f * dp, 440f * dp).coerceAtMost(width / 2 - margin)
        } else {
            (width - 2 * margin).coerceAtLeast(0f)
        }

    /** Tallest the turn card may be, given the measured pill. */
    fun turnMaxHeight(width: Float, height: Float, pillHeight: Float): Float {
        val room = height - 2 * margin - pillHeight - attributionHeight - pillToAttribution - gap
        val cap = if (isLandscape(width, height)) room else minOf(room, height * 0.45f)
        return cap.coerceAtLeast(0f)
    }

    fun frame(
        width: Float,
        height: Float,
        turnHeight: Float,
        pillHeight: Float,
        speedWidth: Float,
        speedHeight: Float,
        buttonsWidth: Float,
        buttonsHeight: Float,
        wideStack: Boolean = false,
    ): HudFrame {
        val landscape = isLandscape(width, height)
        val col = columnWidth(width, height)
        val turnH = turnHeight.coerceIn(0f, turnMaxHeight(width, height, pillHeight))
        val turn = Slot(margin, margin, col, turnH)
        val attribution = Slot(margin, height - attributionHeight, col, attributionHeight)
        val pill = Slot(margin, attribution.y - pillToAttribution - pillHeight, col, pillHeight)
        return if (landscape) {
            landscapeFrame(width, height, col, turn, pill, attribution, speedWidth, speedHeight, buttonsWidth, buttonsHeight)
        } else {
            portraitFrame(width, turn, pill, attribution, speedWidth, speedHeight, buttonsWidth, buttonsHeight, wideStack)
        }
    }

    private fun portraitFrame(
        width: Float,
        turn: Slot,
        pill: Slot,
        attribution: Slot,
        speedW: Float,
        speedH: Float,
        buttonsW: Float,
        buttonsH: Float,
        wideStack: Boolean,
    ): HudFrame {
        val top = turn.bottom + gap
        val bottom = pill.y - gap
        val midH = (bottom - top).coerceAtLeast(0f)
        val rail = if (midH >= minRail) Slot(width - margin - railWidth, top, railWidth, midH) else null
        val rightEdge = rail?.let { it.x - gap } ?: (width - margin)
        val buttons = if (buttonsH in 0.1f..midH && rightEdge - buttonsW >= margin) {
            Slot(rightEdge - buttonsW, bottom - buttonsH, buttonsW, buttonsH)
        } else {
            null
        }
        val leftLimit = (buttons?.x ?: rightEdge) - gap
        val speed = if (speedH in 0.1f..midH && margin + speedW <= leftLimit) Slot(margin, bottom - speedH, speedW, speedH) else null
        val stackBottom = speed?.let { it.y - gap } ?: bottom
        // The satellite panel is shown edge to edge under the turn card, over the rail and
        // buttons for the few seconds it is open; otherwise the column stops left of them.
        val stackW = if (wideStack) (width - 2 * margin).coerceAtLeast(0f) else (leftLimit - margin).coerceAtLeast(0f)
        val stack = Slot(margin, top, stackW, (stackBottom - top).coerceAtLeast(0f))
        val free = Slot(margin, top, (rightEdge - margin).coerceAtLeast(0f), midH)
        return HudFrame(false, turn, pill, attribution, rail, speed, buttons, stack, free)
    }

    private fun landscapeFrame(
        width: Float,
        height: Float,
        col: Float,
        turn: Slot,
        pill: Slot,
        attribution: Slot,
        speedW: Float,
        speedH: Float,
        buttonsW: Float,
        buttonsH: Float,
    ): HudFrame {
        val stackTop = turn.bottom + gap
        val stack = Slot(margin, stackTop, col, (pill.y - gap - stackTop).coerceAtLeast(0f))
        val fullH = height - 2 * margin
        val rail = if (fullH >= minRail) Slot(width - margin - railWidth, margin, railWidth, fullH) else null
        val rightEdge = rail?.let { it.x - gap } ?: (width - margin)
        val freeX = margin + col + gap
        val buttons = if (buttonsH in 0.1f..fullH && rightEdge - buttonsW >= freeX) {
            Slot(rightEdge - buttonsW, height - margin - buttonsH, buttonsW, buttonsH)
        } else {
            null
        }
        val speedFits = speedH in 0.1f..fullH && freeX + speedW <= rightEdge &&
            (buttons == null || margin + speedH + gap <= buttons.y || freeX + speedW + gap <= buttons.x)
        val speed = if (speedFits) Slot(freeX, margin, speedW, speedH) else null
        val free = Slot(freeX, margin, (rightEdge - freeX).coerceAtLeast(0f), fullH)
        return HudFrame(true, turn, pill, attribution, rail, speed, buttons, stack, free)
    }
}

/**
 * Which panels of the alert column to show when they do not all fit: the
 * most important ones (lowest priority number) win, the rest wait until
 * there is room. The shown ones keep their order on screen.
 */
object PriorityFit {
    fun pick(heights: List<Int>, priorities: List<Int>, available: Int, gap: Int): Set<Int> {
        val keep = HashSet<Int>()
        var used = 0
        for (i in heights.indices.sortedWith(compareBy({ priorities.getOrElse(it) { Int.MAX_VALUE } }, { it }))) {
            val add = heights[i] + if (keep.isEmpty()) 0 else gap
            if (heights[i] <= 0) continue
            if (used + add <= available) {
                keep.add(i)
                used += add
            }
        }
        return keep
    }
}
