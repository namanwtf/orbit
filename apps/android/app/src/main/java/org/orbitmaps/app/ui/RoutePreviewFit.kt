package org.orbitmaps.app.ui

import androidx.compose.runtime.withFrameNanos
import kotlin.math.abs

/**
 * When the route preview's camera fit is made, and with what padding.
 *
 * The route options are fitted into the map above the bottom sheet. That
 * sheet does not reach its final height at once: it springs open with the
 * options, then grows again when each option's stats (cameras, tolls) are
 * read from the region, and the user can drag it. A single fit made when the
 * options arrived could leave the end of the route under the sheet, or fit
 * it above a sheet that has since grown. So the fit is made again each time
 * the sheet comes to rest at another height, as long as the user has not
 * moved the map themselves since the last fit (a drag, pinch, twist or
 * double-tap, counted by MapController.userCameraMoves): once they have, the
 * camera is theirs until new route options come.
 *
 * Plain Kotlin, main thread only; unit-tested (RoutePreviewFitTest).
 */
class RoutePreviewFit {
    /** The sheet top (root px) the last fit was made for; NaN before the first fit of these options. */
    private var fittedTop = Float.NaN

    /** MapController.userCameraMoves at the last fit. */
    private var movesAtFit = 0

    /** New route options: the next settled sheet fits them, whatever the user did to the map before. */
    fun reset() {
        fittedTop = Float.NaN
    }

    /**
     * The sheet has come to rest with its top at [sheetTop] (root px, NaN or
     * infinite when not measured yet) over a map [mapHeight] px tall, and the
     * user has moved the camera [userMoves] times so far: true when the routes
     * should be fitted (again) now. [slackPx] is how far the sheet may have
     * moved without a refit; [minRoomPx] the least map height above the sheet
     * worth fitting into again (a sheet dragged to full height leaves the
     * camera where the last fit put it). The first fit of new options is
     * always made: [padding] keeps it sane whatever the sheet.
     */
    fun wants(sheetTop: Float, mapHeight: Int, userMoves: Int, slackPx: Float, minRoomPx: Float): Boolean {
        if (mapHeight <= 0) return false
        if (fittedTop.isNaN()) return true
        if (userMoves != movesAtFit) return false
        val top = if (sheetTop.isFinite()) sheetTop else mapHeight.toFloat()
        if (top < minRoomPx) return false
        return abs(top - fittedTop) > slackPx
    }

    /** A fit was made for a sheet top of [sheetTop] (as passed to [wants]) with the user's move count at [userMoves]. */
    fun fitted(sheetTop: Float, mapHeight: Int, userMoves: Int) {
        fittedTop = if (sheetTop.isFinite()) sheetTop else mapHeight.toFloat()
        movesAtFit = userMoves
    }

    companion object {
        /**
         * Camera padding (left, top, right, bottom px) for the route options
         * on a map [mapWidth] × [mapHeight] px: the sides and top as given,
         * the bottom clear of the sheet whose top is at [sheetTop] (root px)
         * plus [margin], or [fallbackBottom] when the sheet has not been
         * measured. The route always keeps at least [minSpan] px of the map
         * each way: over a tall sheet the top gives way first, down to
         * [minTop] (just under the search bar), so the route stays clear of
         * the sheet; only then does the bottom give way, and the camera never
         * gets a padding larger than the map.
         */
        fun padding(
            mapWidth: Int,
            mapHeight: Int,
            sheetTop: Float,
            left: Int,
            top: Int,
            right: Int,
            margin: Int,
            fallbackBottom: Int,
            minSpan: Int,
            minTop: Int,
        ): IntArray {
            val wanted = if (sheetTop.isFinite()) (mapHeight - sheetTop).toInt() + margin else fallbackBottom
            var t = top.coerceAtLeast(0)
            var b = wanted.coerceAtLeast(0)
            if (mapHeight - t - b < minSpan) t = maxOf(minOf(minTop, t), mapHeight - b - minSpan)
            if (mapHeight - t - b < minSpan) b = (mapHeight - t - minSpan).coerceAtLeast(0)
            if (mapHeight - t - b < minSpan) t = (mapHeight - b - minSpan).coerceAtLeast(0)
            val spareX = (mapWidth - minSpan).coerceAtLeast(0)
            val l = left.coerceIn(0, spareX / 2)
            val r = right.coerceIn(0, spareX - l)
            return intArrayOf(l, t, r, b)
        }
    }
}

/**
 * The route sheet's top ([sheetTop], root px, written on each layout) once it
 * holds still: read after each frame until two frames in a row agree, at most
 * [maxFrames], so a row over the sheet that is still expanding (the "Search
 * along route" chip) is counted at its final height.
 */
internal suspend fun awaitSheetTop(sheetTop: FloatArray, maxFrames: Int = 30): Float {
    var last = Float.NaN
    repeat(maxFrames) {
        withFrameNanos { }
        val now = sheetTop[0]
        if (now == last) return now
        last = now
    }
    return sheetTop[0]
}
