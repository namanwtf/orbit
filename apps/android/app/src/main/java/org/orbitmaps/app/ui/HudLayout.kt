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
     * The speed pill, top-left. Portrait: directly below the alert column's content (or right under
     * the turn card when the column is empty), so it follows the turn card, lanes, junction picture and
     * panels as they grow and shrink; landscape: at the top of the free map area, beside the card
     * column (past the car's ring when a short screen leaves no room above it, [SpeedCorner]). Its
     * size is the shown size ([speedScale] applied). Null only when there is no pill.
     */
    val speed: Slot?,
    /** 1, or less when the room under the column is short: the pill compacts there, it is never left out. */
    val speedScale: Float,
    /** The hazard notes that fit with the speed pill (under it, else beside it), nearest first. */
    val notes: List<Slot>,
    /** Map buttons (overview, re-center) left of the rail; null when they do not fit. */
    val buttons: Slot?,
    /**
     * Column for alerts and panels (the satellite panel): in portrait only the part its content
     * really covers (under the turn card, above the speed pill).
     */
    val stack: Slot,
    /** Everything the column may use (its measuring box): it ends above the callout. */
    val stackBox: Slot,
    /**
     * The along-the-route callout (the highway card: next services, fuel, toll; on the final approach the car parks near the destination: [OnTheWay]), bottom-left just above
     * the trip pill, never over the follow car and its compass ring ([CalloutPlacement]); null when there
     * is none or it waits for room (the speed pill and the hazard notes come first).
     */
    val callout: Slot?,
    /** The follow car with its compass ring ([HudLayout.carKeepOut]), when given: the speed pill, the notes and the callout stay off it. */
    val car: Slot?,
    /** The map area no panel covers: the overview camera fits the route into it. */
    val free: Slot,
    /** Even compacted the pill did not fit under the column ([SpeedCorner.Placed.overflow]): it rose over the column's foot. */
    val speedOverflow: Boolean = false,
) {
    /** Everything placed; the speed pill overlaps the alert column only when [speedOverflow]. */
    val slots: List<Slot> get() = (listOfNotNull(turn, pill, attribution, rail, speed, buttons, stack, callout) + notes).filterNot { it.isEmpty }
}

/** A measured callout: its natural [width], and its height when given a width (it wraps when narrower). */
class CalloutSize(val width: Float, val heightAt: (Float) -> Float)

/**
 * Layout rules of the navigation HUD, kept as plain math so they can be unit
 * tested for every screen size without a device.
 *
 * Portrait: turn card on top, trip pill at the bottom, and between them the
 * trip rail on the right edge, map buttons left of the rail at the bottom,
 * the alert column (the satellite panel) right under the turn card, and the
 * speed pill top-left directly below that column's content, with the hazard
 * notes under it. The column is measured first (its content height is given
 * to [frame]) and the speed pill follows it. The bottom-left above the trip
 * pill holds the along-the-route callout (the highway card, or the car parks near the destination on the final approach), kept clear of
 * the follow car and its compass ring.
 *
 * Landscape (wider than tall and at least 480 dp): turn card, alert column,
 * callout and trip pill share a left column; the rail runs the full height on
 * the right and the speed pill sits at the top of the free map area, beside
 * the card column, clear of the car, which drives in the middle of the screen.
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

    /** The gap between the speed pill and the notes under it, and between the notes. */
    val noteGap = 6f * dp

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
     * Widest the speed pill's hazard notes (and the callout) may be: they stop short of the map
     * buttons and the rail (a conservative figure that does not need the frame).
     */
    fun cornerMaxWidth(width: Float, height: Float, buttonsWidth: Float): Float {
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
     * The follow car with its compass ring, in HUD coordinates: the square [COMPASS_RING_DP] across
     * (the ring holds the car sprite, at most [org.orbitmaps.app.nav.CarScale.MAX_DP]) round the spot
     * the drive camera puts the car on. Worked out with the same rules as the camera
     * ([org.orbitmaps.app.nav.CameraModel.headingUpFocalY] heading-up, else
     * [org.orbitmaps.app.nav.CameraModel.focalY]; [org.orbitmaps.app.map.FollowFocus.px]) from the
     * frame's [free] band, so it is exactly where the car is drawn. The map fills the window; the HUD
     * sits inside the system bars ([insetTop] etc., px).
     */
    fun carKeepOut(free: Slot, width: Float, height: Float, insetTop: Float, insetBottom: Float, insetLeft: Float, insetRight: Float, headingUp: Boolean): Slot {
        val mapH = insetTop + height + insetBottom
        val mapW = insetLeft + width + insetRight
        val top = (insetTop + free.y).toDouble()
        val bottom = (insetTop + free.bottom).toDouble()
        val focal = if (headingUp) {
            org.orbitmaps.app.nav.CameraModel.headingUpFocalY(top, bottom, mapH.toDouble(), org.orbitmaps.app.nav.CameraModel.CAR_CLEAR_DP * dp)
        } else {
            org.orbitmaps.app.nav.CameraModel.focalY(top, bottom, mapH.toDouble())
        }
        val carY = org.orbitmaps.app.map.FollowFocus.px(focal.toFloat(), mapH.toInt()) - insetTop
        val carX = mapW / 2 - insetLeft
        val half = COMPASS_RING_DP * dp / 2
        return Slot(carX - half, carY - half, 2 * half, 2 * half)
    }

    /**
     * The room (width to height, px) the map buttons are measured in, from the [free] band of a
     * frame laid out without them: the band's whole height (so a column that fits is never left
     * out as too tall, and in landscape it is not cut at half the screen), and in width a third of
     * the screen but no further left than the [car]'s ring, at least one button wide. The buttons
     * (ui/DriveButtonColumn) wrap into a second column only inside that width.
     */
    fun buttonsRoom(free: Slot, car: Slot?, width: Float): Pair<Float, Float> {
        val third = width / 3
        val beside = car?.let { free.right - (it.right + gap) } ?: third
        val w = beside.coerceAtMost(third).coerceAtLeast(DriveButtonStack.BUTTON_DP * dp)
        return w to free.h.coerceAtLeast(0f)
    }

    fun frame(
        width: Float,
        height: Float,
        turnHeight: Float,
        pillHeight: Float,
        /** The speed pill's natural size (it is never measured smaller; [HudFrame.speedScale] shrinks it). */
        speedWidth: Float,
        speedHeight: Float,
        buttonsWidth: Float,
        buttonsHeight: Float,
        wideStack: Boolean = false,
        /** Portrait: height of the alert column's content at the top (0 when empty). */
        stackContentHeight: Float = 0f,
        /** The hazard notes' measured sizes (width to height), nearest first. */
        notes: List<Pair<Float, Float>> = emptyList(),
        /** The along-the-route callout, when there is one. */
        callout: CalloutSize? = null,
        /**
         * The callout keeps its bottom-left place against the speed pill and its hazard notes: set on the
         * final approach, where the callout holds the car parks near the destination ([OnTheWay.Callout.parkingFirst]).
         * Then the speed pill and its notes stop above the callout rather than take its slot, so the
         * parking suggestion shows reliably from [RoadAhead.PARKING_APPROACH_M] instead of coming and going.
         * A note with no room below the pill still goes beside it, as before; nothing is dropped for the callout.
         */
        calloutPriority: Boolean = false,
        /** The follow car with its ring ([carKeepOut]); null leaves it out of the rules. */
        car: Slot? = null,
    ): HudFrame {
        val landscape = isLandscape(width, height)
        val col = columnWidth(width, height)
        val turnH = turnHeight.coerceIn(0f, turnMaxHeight(width, height, pillHeight))
        val turn = turnSlot(width, height, turnH)
        val attribution = Slot(margin, height - attributionHeight, col, attributionHeight)
        val pill = Slot(margin, attribution.y - pillToAttribution - pillHeight, col, pillHeight)
        val top = turn.bottom + gap
        val bottom = pill.y - gap
        val midH = (bottom - top).coerceAtLeast(0f)
        val fullH = height - 2 * margin
        val railSlot = if (landscape) {
            if (rail && fullH >= minRail) Slot(width - margin - railWidth, margin, railWidth, fullH) else null
        } else {
            if (rail && midH >= minRail) Slot(width - margin - railWidth, top, railWidth, midH) else null
        }
        val rightEdge = railSlot?.let { it.x - gap } ?: (width - margin)
        val freeX = if (landscape) margin + col + gap else margin
        val buttons = if (landscape) {
            if (buttonsHeight in 0.1f..fullH && rightEdge - buttonsWidth >= freeX) Slot(rightEdge - buttonsWidth, height - margin - buttonsHeight, buttonsWidth, buttonsHeight) else null
        } else {
            if (buttonsHeight in 0.1f..midH && rightEdge - buttonsWidth >= margin) Slot(rightEdge - buttonsWidth, bottom - buttonsHeight, buttonsWidth, buttonsHeight) else null
        }
        val leftLimit = (buttons?.x ?: rightEdge) - gap

        // The callout's column: bottom-left above the trip pill, left of the buttons (portrait), or the
        // bottom of the left column (landscape). It never covers the car and its ring.
        val calloutCol = if (landscape) Slot(margin, top, col, (pill.y - gap - top).coerceAtLeast(0f)) else Slot(margin, top, (leftLimit - margin).coerceAtLeast(0f), midH)
        var calloutSlot = callout?.let { CalloutPlacement.place(calloutCol, it.width, it.heightAt, car, gap, CalloutPlacement.MIN_BESIDE_DP * dp) }
        // With the satellite panel open the panel comes first: the callout waits unless the panel keeps its least room.
        if (wideStack && !landscape && calloutSlot != null && calloutSlot.y - gap - top - (speedHeight * SpeedCorner.MIN_SCALE + gap) < PriorityFit.MIN_FILL_DP * dp) calloutSlot = null
        val boxBottom = calloutSlot?.let { it.y - gap } ?: if (landscape) pill.y - gap else bottom

        val stackW = if (landscape) col else if (wideStack) (width - 2 * margin).coerceAtLeast(0f) else (leftLimit - margin).coerceAtLeast(0f)
        val boxH = (boxBottom - top).coerceAtLeast(0f)
        val stackBox = Slot(margin, top, stackW, boxH)
        val contentH = if (landscape) boxH else stackContentHeight.coerceIn(0f, boxH)
        val stack = Slot(margin, top, stackW, contentH)

        // The speed pill: top-left under the column's content (portrait), or at the top of the free map
        // area (landscape); it may use the room down to the trip pill (the callout gives way to it).
        // A priority callout (the car parks on the final approach) keeps its place: the pill and its notes
        // then stop above it (portrait) rather than take its slot, so the parking suggestion never comes and goes.
        val reserveCallout = calloutPriority && !landscape && calloutSlot != null
        val cornerX = freeX
        val cornerY = if (landscape) margin else if (contentH > 0.1f) top + contentH + gap else top
        val cornerBottom = if (landscape) height - margin else if (reserveCallout) calloutSlot!!.y - gap else bottom
        val cornerRight = if (landscape) rightEdge else leftLimit
        val corner = if (speedWidth > 0.1f && speedHeight > 0.1f) {
            SpeedCorner.place(cornerX, cornerY, speedWidth, speedHeight, notes, cornerBottom, cornerRight, listOfNotNull(car, buttons, railSlot), gap, noteGap, minY = if (landscape) margin else top)
        } else {
            null
        }
        // The callout waits while the speed pill or a note needs its place — unless its slot was reserved
        // ([reserveCallout]: a priority callout in portrait), which the pill and its notes were already kept
        // out of. A note with no room below the pill goes beside it either way, so none is dropped for the callout.
        val taken = listOfNotNull(corner?.pill) + (corner?.notes ?: emptyList())
        if (!reserveCallout && calloutSlot != null && taken.any { it.overlaps(calloutSlot.grow(gap)) }) calloutSlot = null

        val free = if (landscape) Slot(freeX, margin, (rightEdge - freeX).coerceAtLeast(0f), fullH) else Slot(margin, top, (rightEdge - margin).coerceAtLeast(0f), midH)
        return HudFrame(landscape, turn, pill, attribution, railSlot, corner?.pill, corner?.scale ?: 1f, corner?.notes ?: emptyList(), buttons, stack, stackBox, calloutSlot, car, free, corner?.overflow == true)
    }
}

/** [this] grown by [by] on every side. */
fun Slot.grow(by: Float): Slot = Slot(x - by, y - by, w + 2 * by, h + 2 * by)

/**
 * Where the along-the-route callout (the highway card: services, fuel, toll ahead) goes, kept apart so
 * it is unit-tested: at the bottom of its [col] (bottom-left, just above the trip pill), at its natural
 * width, unless that covers the follow [car] with its compass ring. Then it narrows to end left of the
 * ring (wrapping, so nothing it shows is lost) when that leaves it at least [minBeside]; otherwise it
 * keeps its width and rises to sit above the ring. Null when neither fits in [col] (it waits for room).
 */
object CalloutPlacement {
    /**
     * The narrowest the callout is made beside the ring (dp): the fuel icon and the big distance (its unit
     * wraps under it), the name cut short as it always could be (TalkBack reads it whole). A 360 dp phone
     * leaves 85 dp there; narrower phones lift the callout above the ring instead.
     */
    const val MIN_BESIDE_DP = 80f

    fun place(col: Slot, naturalWidth: Float, heightAt: (Float) -> Float, car: Slot?, gap: Float, minBeside: Float): Slot? {
        if (col.isEmpty || naturalWidth <= 0.1f) return null
        val w0 = naturalWidth.coerceAtMost(col.w)
        val h0 = heightAt(w0)
        if (h0 <= 0.1f) return null
        val atBottom = Slot(col.x, col.bottom - h0, w0, h0)
        val keep = car?.grow(gap)
        if (keep == null || !atBottom.overlaps(keep)) return atBottom.takeIf { it.y >= col.y - 0.5f }
        val beside = keep.x - col.x
        if (beside >= minBeside) {
            val w1 = minOf(w0, beside)
            val h1 = heightAt(w1)
            val s = Slot(col.x, col.bottom - h1, w1, h1)
            if (s.y >= col.y - 0.5f && !s.overlaps(keep)) return s
        }
        val lifted = Slot(col.x, keep.y - h0, w0, h0)
        return lifted.takeIf { it.y >= col.y - 0.5f && it.bottom <= col.bottom + 0.5f }
    }
}

/**
 * The speed pill and its hazard notes, top-left, kept apart so it is unit-tested. The pill sits at
 * ([x], [y]). When the room below it, down to [bottomLimit] or to an obstacle in its way (the follow
 * car with its compass ring, the map buttons), is shorter than the pill, it compacts: it is scaled
 * down, to [MIN_SCALE] at the least, keeping every part (a narrower pill may also clear an obstacle
 * it would otherwise reach). Should even that not fit, it moves to the right of the obstacle that
 * stops it when it fits there (in a short landscape, past the car's ring, still at the top); failing
 * that ([Placed.overflow]: only with a tall panel open on a very short screen) it rises, not above
 * [minY], to end at the limit, and if it is still too tall there it is drawn smaller than [MIN_SCALE]. The notes go under the pill, nearest first, each clear of the
 * obstacles and above [bottomLimit]; those that do not fit there go beside the pill, top-aligned,
 * when they fit left of [rightLimit] (not when it rose); the rest wait for room. The pill is never left out.
 */
object SpeedCorner {
    /** The smallest the pill is drawn when the room is short (its digits are still over 19 sp). */
    const val MIN_SCALE = 0.7f

    data class Placed(val pill: Slot, val scale: Float, val notes: List<Slot>, val overflow: Boolean)

    fun place(
        x: Float,
        y: Float,
        pillW: Float,
        pillH: Float,
        notes: List<Pair<Float, Float>>,
        bottomLimit: Float,
        rightLimit: Float,
        obstacles: List<Slot>,
        gap: Float,
        noteGap: Float,
        minY: Float = y,
    ): Placed {
        val keep = obstacles.filterNot { it.isEmpty }.map { it.grow(gap) }
        // The lowest a pill [w] wide at [px] may reach: the limit, or the first obstacle under it.
        fun limitAt(px: Float, w: Float) = keep.filter { it.x < px + w && px < it.right && it.y > y }.fold(bottomLimit) { lim, o -> minOf(lim, o.y) }
        fun fits(px: Float, s: Float) = px + pillW * s <= rightLimit + 0.5f && pillH * s <= limitAt(px, pillW * s) - y
        // The largest scale in MIN_SCALE..1 that fits at [px], or null.
        fun bestScale(px: Float): Float? {
            if (fits(px, 1f)) return 1f
            if (!fits(px, MIN_SCALE)) return null
            var lo = MIN_SCALE
            var hi = 1f
            repeat(16) {
                val mid = (lo + hi) / 2
                if (fits(px, mid)) lo = mid else hi = mid
            }
            return lo
        }
        var px = x
        var scale = bestScale(x)
        if (scale == null) {
            val past = keep.filter { it.x < x + pillW && x < it.right && it.y > y }.maxOfOrNull { it.right }
            val there = past?.let { bestScale(it) }
            if (past != null && there != null) {
                px = past
                scale = there
            }
        }
        val overflow = scale == null
        // Risen to minY and still too tall (a small phone at the largest text, over the limit): smaller still, whole.
        val k = scale ?: minOf(MIN_SCALE, (limitAt(px, pillW * MIN_SCALE) - minY).coerceAtLeast(0f) / pillH)
        val w = pillW * k
        val h = pillH * k
        val pill = Slot(px, if (overflow) maxOf(minY, limitAt(px, w) - h) else y, w, h)
        val placed = ArrayList<Slot>()
        fun fits(s: Slot) = s.bottom <= bottomLimit + 0.5f && s.right <= rightLimit + 0.5f && keep.none { it.overlaps(s) }
        var i = 0
        var ny = pill.bottom + noteGap
        while (i < notes.size) {
            val s = Slot(px, ny, notes[i].first, notes[i].second)
            if (!fits(s)) break
            placed += s
            ny = s.bottom + noteGap
            i++
        }
        // Beside the pill only when it sits where it should: a pill that rose is over the column's foot.
        var by = pill.y
        val bx = pill.right + noteGap
        while (i < notes.size && !overflow) {
            val s = Slot(bx, by, notes[i].first, notes[i].second)
            if (!fits(s) || placed.any { it.overlaps(s) }) break
            placed += s
            by = s.bottom + noteGap
            i++
        }
        return Placed(pill, k, placed, overflow)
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
