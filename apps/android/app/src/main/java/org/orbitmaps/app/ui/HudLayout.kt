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
    /**
     * Current speed circle (it grows downward when over the limit). Portrait: top-left, directly
     * below the alert column's content (the panels sit above it); landscape: top of the free map
     * area. Null when it does not fit.
     */
    val speed: Slot?,
    /** The limit sign with the road name (and the next-limit callout), above the trip pill; null when it does not fit. */
    val roadLimit: Slot?,
    /** Map buttons (overview, re-center) left of the rail; null when they do not fit. */
    val buttons: Slot?,
    /**
     * Column for alerts and panels (camera, satellites, junction, parking): in portrait only the
     * part its content really covers (under the turn card, above the speed circle).
     */
    val stack: Slot,
    /** The part of the column pinned to the bottom (the highway card), above the limit pill; null when empty or in landscape. */
    val stackLow: Slot?,
    /** Everything the column may use (its measuring box); the speed circle sits inside it, below the content. */
    val stackBox: Slot,
    /** The map area no panel covers: the overview camera fits the route into it. */
    val free: Slot,
) {
    val slots: List<Slot> get() = listOfNotNull(turn, pill, attribution, rail, speed, roadLimit, buttons, stack, stackLow).filterNot { it.isEmpty }
}

/**
 * Layout rules of the navigation HUD, kept as plain math so they can be unit
 * tested for every screen size without a device.
 *
 * Portrait: turn card on top, pill at the bottom, and between them the trip
 * rail on the right edge, map buttons left of the rail at the bottom, the
 * alert column (satellites, junction, camera, highway) right under the
 * turn card, the speed circle top-left directly below that column's
 * content, and the limit and road pill just above the trip pill. The column
 * is measured first (its content height is given to [frame]) and the speed
 * circle follows it; a panel pinned to the bottom (the highway card) stays
 * above the limit pill, below the circle.
 *
 * Landscape (wider than tall and at least 480 dp): turn card, alert column
 * and pill share a left column; the rail runs the full height on the right,
 * the speed circle sits at the top of the free map area and the limit and
 * road pill at its bottom, so neither covers the car, which drives in the
 * middle of the screen.
 *
 * Every constant is in dp and multiplied by [dp] (the density in px per dp).
 */
class HudLayout(
    private val dp: Float = 1f,
    /** Whether the trip rail runs down the right edge; without it the map buttons sit at the edge. */
    private val rail: Boolean = true,
) {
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

    /**
     * Width of the turn card: anchored to the top edge, it spans the whole width in portrait; in
     * landscape it heads the left column ([columnWidth]).
     */
    fun turnWidth(width: Float, height: Float): Float =
        if (isLandscape(width, height)) columnWidth(width, height) else width.coerceAtLeast(0f)

    /** Where the turn card goes: at the top edge (under the status bar), edge to edge in portrait. */
    fun turnSlot(width: Float, height: Float, turnHeight: Float): Slot =
        Slot(if (isLandscape(width, height)) margin else 0f, 0f, turnWidth(width, height), turnHeight)

    /**
     * Tallest the turn card may be, given the measured pill. With the [junction] picture hanging
     * under it the card may take the picture's height more: the room the separate junction card
     * used to take from the column below.
     */
    fun turnMaxHeight(width: Float, height: Float, pillHeight: Float, junction: Boolean = false): Float {
        val room = height - 2 * margin - pillHeight - attributionHeight - pillToAttribution - gap
        val extra = if (junction) TurnCardFit.JUNCTION_DP * dp else 0f
        val cap = if (isLandscape(width, height)) room else minOf(room, height * 0.45f + extra)
        return cap.coerceAtLeast(0f)
    }

    /**
     * Widest the limit and road pill may be: it shares the bottom row with the
     * map buttons and the rail, so it stops short of them (a conservative
     * figure that does not need the frame).
     */
    fun roadLimitMaxWidth(width: Float, height: Float, buttonsWidth: Float): Float {
        val buttons = if (buttonsWidth > 0.1f) buttonsWidth + gap else 0f
        val railRoom = if (rail) railWidth + gap else 0f
        val limit = if (isLandscape(width, height)) {
            width - margin - railRoom - buttons - (margin + columnWidth(width, height) + gap)
        } else {
            width - 2 * margin - railRoom - buttons
        }
        return limit.coerceAtLeast(0f)
    }

    /**
     * Tallest the speed circle may grow (it expands downward over the limit):
     * from under the turn card down to the limit pill, or to the trip pill
     * when there is none. This is the cap with an empty alert column; the
     * column's own content (measured first) takes its share. Measured
     * with the turn card's and the pill's real heights.
     */
    fun speedMaxHeight(width: Float, height: Float, turnHeight: Float, pillHeight: Float, roadLimitHeight: Float): Float {
        val hasLimit = roadLimitHeight > 0.1f
        if (isLandscape(width, height)) {
            val limitY = if (hasLimit) height - margin - roadLimitHeight - gap else height - margin
            return (limitY - margin).coerceAtLeast(0f)
        }
        val turnH = turnHeight.coerceIn(0f, turnMaxHeight(width, height, pillHeight))
        val pillY = height - attributionHeight - pillToAttribution - pillHeight
        val limitY = if (hasLimit) pillY - gap - roadLimitHeight - gap else pillY - gap
        return (limitY - (margin + turnH + gap)).coerceAtLeast(0f)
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
        roadLimitWidth: Float = 0f,
        roadLimitHeight: Float = 0f,
        wideStack: Boolean = false,
        /** Portrait: height of the alert column's content at the top (0 when empty). */
        stackContentHeight: Float = 0f,
        /** Portrait: height of the part of the column pinned to the bottom (0 when none). */
        stackLowHeight: Float = 0f,
    ): HudFrame {
        val landscape = isLandscape(width, height)
        val col = columnWidth(width, height)
        val turnH = turnHeight.coerceIn(0f, turnMaxHeight(width, height, pillHeight))
        val turn = turnSlot(width, height, turnH)
        val attribution = Slot(margin, height - attributionHeight, col, attributionHeight)
        val pill = Slot(margin, attribution.y - pillToAttribution - pillHeight, col, pillHeight)
        return if (landscape) {
            landscapeFrame(width, height, col, turn, pill, attribution, speedWidth, speedHeight, buttonsWidth, buttonsHeight, roadLimitWidth, roadLimitHeight)
        } else {
            portraitFrame(width, turn, pill, attribution, speedWidth, speedHeight, buttonsWidth, buttonsHeight, roadLimitWidth, roadLimitHeight, wideStack, stackContentHeight, stackLowHeight)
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
        roadLimitW: Float,
        roadLimitH: Float,
        wideStack: Boolean,
        stackContentH: Float,
        stackLowH: Float,
    ): HudFrame {
        val top = turn.bottom + gap
        val bottom = pill.y - gap
        val midH = (bottom - top).coerceAtLeast(0f)
        val rail = if (rail && midH >= minRail) Slot(width - margin - railWidth, top, railWidth, midH) else null
        val rightEdge = rail?.let { it.x - gap } ?: (width - margin)
        val buttons = if (buttonsH in 0.1f..midH && rightEdge - buttonsW >= margin) {
            Slot(rightEdge - buttonsW, bottom - buttonsH, buttonsW, buttonsH)
        } else {
            null
        }
        val leftLimit = (buttons?.x ?: rightEdge) - gap
        // The limit and road pill: bottom-left, just above the trip pill, left of the buttons.
        val roadLimit = if (roadLimitH in 0.1f..midH && margin + roadLimitW <= leftLimit) {
            Slot(margin, bottom - roadLimitH, roadLimitW, roadLimitH)
        } else {
            null
        }
        // The alert column runs from under the turn card down to the limit pill. The satellite
        // panel is shown edge to edge under the turn card, over the rail and buttons for the few
        // seconds it is open; otherwise the column stops left of them.
        val boxBottom = roadLimit?.let { it.y - gap } ?: bottom
        val stackW = if (wideStack) (width - 2 * margin).coerceAtLeast(0f) else (leftLimit - margin).coerceAtLeast(0f)
        val boxH = (boxBottom - top).coerceAtLeast(0f)
        val stackBox = Slot(margin, top, stackW, boxH)
        val contentH = stackContentH.coerceIn(0f, boxH)
        val lowH = stackLowH.coerceIn(0f, (boxH - contentH).coerceAtLeast(0f))
        val stack = Slot(margin, top, stackW, contentH)
        val stackLow = if (lowH > 0.1f) Slot(margin, boxBottom - lowH, stackW, lowH) else null
        // The speed circle: top-left, directly below the column's content (or under the turn card
        // when the column is empty). It must end above the bottom-pinned panel and the limit pill
        // (and clear of the buttons when it reaches their height); on a screen too short for it, it waits.
        val speedY = if (contentH > 0.1f) top + contentH + gap else top
        val speedBottomLimit = stackLow?.let { it.y - gap } ?: boxBottom
        val speedFits = speedH in 0.1f..midH && speedY + speedH <= speedBottomLimit && margin + speedW <= leftLimit &&
            (buttons == null || speedY + speedH + gap <= buttons.y || margin + speedW + gap <= buttons.x)
        val speed = if (speedFits) Slot(margin, speedY, speedW, speedH) else null
        val free = Slot(margin, top, (rightEdge - margin).coerceAtLeast(0f), midH)
        return HudFrame(false, turn, pill, attribution, rail, speed, roadLimit, buttons, stack, stackLow, stackBox, free)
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
        roadLimitW: Float,
        roadLimitH: Float,
    ): HudFrame {
        val stackTop = turn.bottom + gap
        val stack = Slot(margin, stackTop, col, (pill.y - gap - stackTop).coerceAtLeast(0f))
        val fullH = height - 2 * margin
        val rail = if (rail && fullH >= minRail) Slot(width - margin - railWidth, margin, railWidth, fullH) else null
        val rightEdge = rail?.let { it.x - gap } ?: (width - margin)
        val freeX = margin + col + gap
        val buttons = if (buttonsH in 0.1f..fullH && rightEdge - buttonsW >= freeX) {
            Slot(rightEdge - buttonsW, height - margin - buttonsH, buttonsW, buttonsH)
        } else {
            null
        }
        // The limit and road pill: bottom of the free map area, left of the buttons.
        val roadLimit = if (roadLimitH in 0.1f..fullH && freeX + roadLimitW <= (buttons?.x?.minus(gap) ?: rightEdge)) {
            Slot(freeX, height - margin - roadLimitH, roadLimitW, roadLimitH)
        } else {
            null
        }
        // The speed circle: top of the free map area, ending above the limit pill and clear of the buttons.
        val speedBottomLimit = roadLimit?.let { it.y - gap } ?: (height - margin)
        val speedFits = speedH in 0.1f..fullH && freeX + speedW <= rightEdge && margin + speedH <= speedBottomLimit &&
            (buttons == null || margin + speedH + gap <= buttons.y || freeX + speedW + gap <= buttons.x)
        val speed = if (speedFits) Slot(freeX, margin, speedW, speedH) else null
        val free = Slot(freeX, margin, (rightEdge - freeX).coerceAtLeast(0f), fullH)
        return HudFrame(true, turn, pill, attribution, rail, speed, roadLimit, buttons, stack, null, stack, free)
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

    /** The least room a [plan] child that takes the room it is given (the satellite panel) is shown in, dp. */
    const val MIN_FILL_DP = 120

    /**
     * [pick] for a column where some children take the room they are given
     * instead of a fixed height (a null in [heights]): the satellite panel the
     * user opened, whose details scroll when they do not all fit. Such a child
     * is never left out only for being taller than the room: in priority order
     * it gets what the more important children leave, and [fill] (index, room)
     * returns the height it really takes there (at most that room). It needs at
     * least [minFill]; when what is left after [reserve] (room kept for the
     * speed circle below the column) is less, it may use that reserve too, and
     * the circle waits below it as on a screen too short for it. Fixed-height
     * children are chosen as in [pick] within [box] minus [reserve]. Returns
     * each shown child's index and height.
     */
    fun plan(
        heights: List<Int?>,
        priorities: List<Int>,
        box: Int,
        reserve: Int,
        gap: Int,
        minFill: Int,
        fill: (index: Int, room: Int) -> Int,
    ): Map<Int, Int> {
        val shown = LinkedHashMap<Int, Int>()
        var used = 0
        var available = (box - reserve.coerceAtLeast(0)).coerceAtLeast(0)
        for (i in heights.indices.sortedWith(compareBy({ priorities.getOrElse(it) { Int.MAX_VALUE } }, { it }))) {
            val lead = if (shown.isEmpty()) 0 else gap
            val h = heights[i]
            if (h != null) {
                if (h > 0 && used + lead + h <= available) {
                    shown[i] = h
                    used += lead + h
                }
                continue
            }
            val kept = available - used - lead
            // Short of the minimum beside the speed circle's room: offered that room too. Only what the
            // child really takes of it is used; the circle waits while it is taken.
            val room = if (kept >= minFill) kept else box - used - lead
            if (room < minFill) continue
            val took = fill(i, room).coerceAtMost(room)
            if (took > 0) {
                shown[i] = took
                used += lead + took
                if (took > kept) available = box.coerceAtLeast(0)
            }
        }
        return shown
    }
}

/**
 * What the turn card shows when the room [HudLayout.turnMaxHeight] gives it is
 * short with large text: rather than being cut at the bottom, it leaves out
 * its lower-priority parts, first the "Then" pill, then the service-area
 * notice, then the lane strip, then the landmark or walk note (TalkBack still
 * reads that one: it is part of the card's description). The distance, the
 * maneuver and the road are never left out. Heights are estimated in dp from
 * the card's text sizes and the font scale. Up to [KEEP_ALL_FONT_SCALE] the
 * card keeps every part, as designed; above it a part goes only when the
 * estimate clearly overflows (by more than [CLEAR_OVERFLOW_DP]). Whenever what
 * is left could still overflow, [Shown.scroll] makes the card scroll, so
 * nothing is out of reach.
 */
object TurnCardFit {
    /**
     * [scroll]: the parts shown may not fit; the card scrolls rather than cuts them. [junction]: the
     * junction picture hangs under the card. [gps]: the GPS line, never left out.
     */
    data class Shown(
        val then: Boolean,
        val notice: Boolean,
        val lanes: Boolean,
        val sub: Boolean,
        val scroll: Boolean = false,
        val junction: Boolean = false,
        val gps: Boolean = false,
    )

    /** Up to this font scale (the normal sizes) nothing is left out. */
    const val KEEP_ALL_FONT_SCALE = 1.15f

    /** A part is left out only when the estimate is this much taller than the room. */
    const val CLEAR_OVERFLOW_DP = 12f

    /** The card scrolls when the estimate comes within this much of the room (it is only an estimate). */
    const val MAY_OVERFLOW_DP = 24f

    /** The card's top and bottom padding. */
    private const val PADDING_DP = 24f

    /** The junction picture under the card ([TurnCardJunction.HEIGHT_DP]). */
    const val JUNCTION_DP = TurnCardJunction.HEIGHT_DP.toFloat()

    /** The countdown bar with its spacer. */
    private const val COUNTDOWN_DP = 16f

    /** Default line height of small text (Material body text, 24 sp); it grows with the font. */
    private const val LINE_SP = 24f

    /** The lane row with its spacer (cells 40 dp tall, 5 dp padding). */
    const val LANES_DP = 60f

    private fun line(fontScale: Float) = LINE_SP * fontScale.coerceAtLeast(1f)

    /**
     * Distance, the small verb line and the road (one line each), and the sub-line when [sub]; at
     * least as tall as the arrow.
     */
    fun coreDp(fontScale: Float, road: Boolean, sub: Boolean): Float {
        val words = fontScale.coerceIn(1f, FontScaleCap.HUD_WORDS)
        var text = GlassTurnLayout.DISTANCE_SP * fontScale.coerceIn(1f, GlassTurnLayout.DISTANCE_CAP) +
            (GlassTurnLayout.ROAD_SP + 4f) * words
        if (road) text += 2f + (GlassTurnLayout.SMALL_SP + 5f) * words
        if (sub) text += line(fontScale)
        return PADDING_DP + maxOf(GlassTurnLayout.ARROW_DP.toFloat(), text) + COUNTDOWN_DP
    }

    /** The "Then" line with its spacer. */
    fun thenDp(fontScale: Float): Float = 8f + maxOf(22f, line(fontScale))

    /** The service-area notice with its spacer. */
    fun noticeDp(fontScale: Float): Float = 18f + maxOf(18f, line(fontScale))

    /** The GPS line with its spacer (at least a touch target tall). */
    fun gpsDp(fontScale: Float): Float = 8f + maxOf(48f, line(fontScale) + 8f)

    /** Estimated height of the card showing [s]. */
    fun heightDp(s: Shown, fontScale: Float, road: Boolean): Float = coreDp(fontScale, road, s.sub) +
        (if (s.lanes) LANES_DP else 0f) + (if (s.then) thenDp(fontScale) else 0f) + (if (s.notice) noticeDp(fontScale) else 0f) +
        (if (s.gps) gpsDp(fontScale) else 0f) + (if (s.junction) JUNCTION_DP else 0f)

    /**
     * The parts to show in [maxHeightDp] (infinite: all of them) for a card with
     * a road name ([road]), a sub-line ([sub]), [lanes], a [then] line, a [notice], a
     * [junction] picture and a [gps] line. The junction picture is left out whenever it would
     * not fit, at any text size: a picture to scroll to is no help.
     */
    fun shown(
        maxHeightDp: Float,
        fontScale: Float,
        road: Boolean,
        sub: Boolean,
        lanes: Boolean,
        then: Boolean,
        notice: Boolean,
        junction: Boolean = false,
        gps: Boolean = false,
    ): Shown {
        var s = Shown(then = then, notice = notice, lanes = lanes, sub = sub, junction = junction, gps = gps)
        if (s.junction && heightDp(s, fontScale, road) > maxHeightDp) s = s.copy(junction = false)
        if (fontScale > KEEP_ALL_FONT_SCALE) {
            // Lowest priority first.
            val drops = listOf<(Shown) -> Shown>({ it.copy(then = false) }, { it.copy(notice = false) }, { it.copy(lanes = false) }, { it.copy(sub = false) })
            for (drop in drops) {
                if (heightDp(s, fontScale, road) <= maxHeightDp + CLEAR_OVERFLOW_DP) break
                s = drop(s)
            }
        }
        return s.copy(scroll = heightDp(s, fontScale, road) > maxHeightDp - MAY_OVERFLOW_DP)
    }
}
