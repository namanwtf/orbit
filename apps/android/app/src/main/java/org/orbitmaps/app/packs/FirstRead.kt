package org.orbitmaps.app.packs

import org.orbitmaps.app.geo.LngLat

/**
 * A position the active region should follow, asked for before the downloaded regions were first read
 * from disk. On a cold start a shared place (a map link from another app) or the first fix can come before
 * that read, when no region is known to hold it: the newest such position is kept and used once the
 * regions are read, so the region holding the shared place becomes active without waiting for another
 * fix. Nothing is read or kept after that first read.
 */
class FirstRead {
    @Volatile
    private var read = false

    @Volatile
    private var waiting: LngLat? = null

    /** Whether the active region can follow [p] now; if not, [p] is kept (the newest one wins) for [done]. */
    fun ask(p: LngLat): Boolean {
        if (read) return true
        waiting = p
        return false
    }

    /** The regions were read: the position kept by [ask] before then, once, or null. */
    fun done(): LngLat? {
        if (read) return null
        read = true
        return waiting.also { waiting = null }
    }
}
