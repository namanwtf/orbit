package org.orbitmaps.app.map

/**
 * What the user's fingers on the map do to the drive camera's follow, decided
 * from the touch stream and MapLibre's own gesture callbacks (move begin/end),
 * which arrive for every gesture.
 *
 * It does not read MapLibre's camera-move-started event: that event is only
 * sent when the camera was at rest, and the follow camera never rests while
 * the car moves (each fix eases a little longer than the gap to the next), so
 * a drag that began mid-ease went unseen and follow stayed on: the map slid
 * under a car pinned to the screen and the next fix pulled it back.
 *
 * The rules:
 *  - The first move of a one-finger drag lets go of follow, before the map has
 *    moved at all, so the free-look car is put down exactly where the
 *    following car was drawn and stays on its spot on the road from there.
 *  - A pinch, two-finger rotate or tilt while following keeps following: the
 *    camera turns and zooms about the car ([MapController.setFollowFocus]),
 *    and the map does not slide under it because a several-finger move must
 *    first travel [MULTI_FINGER_MOVE_DP] (the fingers' centre wanders a little
 *    in any pinch or twist); past that it is a deliberate two-finger drag and
 *    lets go of follow too.
 *  - While any finger is down the follow camera makes no move of its own
 *    ([fingersDown]), so it never fights the hand; the next fix after the
 *    fingers lift picks the follow up again.
 *
 * Pure (no Android, no map): [MapController] feeds it and applies its answers.
 */
class FollowGestures {
    /** The move threshold MapLibre's move detector should use. */
    enum class Threshold { DEFAULT, MULTI_FINGER }

    /** Fingers on the map now (0 when none). */
    var pointers = 0
        private set

    /** The threshold currently asked of the move detector. */
    var threshold = Threshold.DEFAULT
        private set

    /** A several-finger move began below the raised threshold and must be stopped at its next step. */
    var interruptPending = false
        private set

    /** Any finger on the map: the follow camera holds its moves until they lift. */
    val fingersDown: Boolean get() = pointers > 0

    /**
     * A touch event: [action] is the masked action and [count] the pointer count
     * of the event (for an up, the count still includes the lifting finger).
     * Returns the threshold to apply when it changes, else null.
     */
    fun onTouch(action: Int, count: Int, following: Boolean): Threshold? {
        val before = threshold
        when (action) {
            ACTION_DOWN -> {
                pointers = 1
                interruptPending = false
                threshold = Threshold.DEFAULT
            }
            ACTION_POINTER_DOWN -> {
                pointers = count
                // A second finger while following: a pinch, twist or tilt about the car, not a drag.
                if (following) threshold = Threshold.MULTI_FINGER
            }
            ACTION_POINTER_UP -> pointers = (count - 1).coerceAtLeast(1)
            ACTION_UP, ACTION_CANCEL -> {
                pointers = 0
                interruptPending = false
                threshold = Threshold.DEFAULT
            }
        }
        return threshold.takeIf { it != before }
    }

    /**
     * MapLibre's move detector began a move with [count] fingers. True when this
     * move is a drag (the caller reports the pan, which lets go of follow, or of
     * the overview); false when it is the centre wander of a pinch or twist
     * while following, which is stopped ([interruptPending]) instead of moving
     * the map.
     */
    fun onMoveBegin(count: Int, following: Boolean): Boolean {
        if (!following) return true
        if (count > 1 && threshold != Threshold.MULTI_FINGER) {
            // A second finger landed in the same frame as the move began: raise the bar first.
            threshold = Threshold.MULTI_FINGER
            interruptPending = true
            return false
        }
        return true
    }

    /** The pending interrupt was carried out (MapLibre ends that move and will begin a new one past the raised threshold). */
    fun interrupted() {
        interruptPending = false
    }

    companion object {
        /** How far (dp) the fingers' centre must travel in a several-finger gesture while following before it counts as a drag. */
        const val MULTI_FINGER_MOVE_DP = 72f

        // MotionEvent's masked actions (kept here so the logic stays free of Android).
        const val ACTION_DOWN = 0
        const val ACTION_UP = 1
        const val ACTION_CANCEL = 3
        const val ACTION_POINTER_DOWN = 5
        const val ACTION_POINTER_UP = 6
    }
}
