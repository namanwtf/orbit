package org.orbitmaps.app.tracks

/**
 * When the recording's own foreground service (service/RecordingService) runs:
 * only while a track is actively capturing and location is allowed, and not
 * while guidance or a free drive runs, because their service (one location
 * foreground service with one notification) already keeps the position coming
 * with the screen off. When the trip ends and the recording goes on, the
 * recording's service takes over.
 */
object RecordingKeepAlive {
    fun wanted(capturing: Boolean, guidanceRunning: Boolean, hasPermission: Boolean): Boolean =
        capturing && hasPermission && !guidanceRunning
}
