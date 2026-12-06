package org.orbitmaps.app.ui

/**
 * The turn card's countdown bar glides to each fix's value ([TurnCountdown])
 * in steps at most [FRAME_MS] apart: about 30 a second, the drive map's own
 * frame cap, instead of one per display refresh (60 to 120 a second). The bar
 * is redrawn for each step and nothing is recomposed. One ease per fix while
 * the car moves; none at a stop, where the HUD stays the same.
 */
object CountdownEase {
    /** The shortest gap between two steps (about 30 a second). */
    const val FRAME_MS = 33L

    /**
     * Ease from [from] to [to] over [durationMs] with [ease] (0..1 → 0..1),
     * handing each step to [emit]: a step is taken on a frame of the UI clock
     * ([frameMs], the frame's time in ms), and [wait] (a delay) keeps at least
     * [FRAME_MS] between two of them. The last step is exactly [to]. With
     * [durationMs] 0 (reduced motion) or nothing to move: one step to [to].
     */
    suspend fun run(
        from: Float,
        to: Float,
        durationMs: Int,
        ease: (Float) -> Float,
        frameMs: suspend () -> Long,
        wait: suspend (Long) -> Unit,
        emit: (Float) -> Unit,
    ) {
        if (durationMs <= 0 || from == to) {
            emit(to)
            return
        }
        val start = frameMs()
        while (true) {
            wait(FRAME_MS)
            val p = ((frameMs() - start).toFloat() / durationMs).coerceIn(0f, 1f)
            if (p >= 1f) {
                emit(to)
                return
            }
            emit(from + (to - from) * ease(p))
        }
    }
}
