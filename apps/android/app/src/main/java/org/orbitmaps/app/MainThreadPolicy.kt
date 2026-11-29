package org.orbitmaps.app

import android.os.StrictMode

/**
 * StrictMode for debug builds: disk reads and writes, network calls and
 * calls marked slow (`StrictMode.noteSlowCall`) on the main thread are
 * logged (tag `StrictMode`, with the stack). Log only: nothing crashes or
 * flashes, and release builds never install it.
 */
object MainThreadPolicy {
    fun install() {
        StrictMode.setThreadPolicy(
            StrictMode.ThreadPolicy.Builder()
                .detectDiskReads()
                .detectDiskWrites()
                .detectNetwork()
                .detectCustomSlowCalls()
                .penaltyLog()
                .build(),
        )
    }
}
