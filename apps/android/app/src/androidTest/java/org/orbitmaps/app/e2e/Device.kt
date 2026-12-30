package org.orbitmaps.app.e2e

import android.app.Activity
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.UiDevice

/**
 * Shell access through UiAutomation: commands run as the `shell` user, which
 * can read dumpsys and /proc/net and write to /sdcard. Files written this way
 * outlive the app (CI pulls them after the run, even if the test APK is
 * uninstalled).
 */
object Device {
    const val TAG = "OrbitE2E"

    val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    val ui: UiDevice get() = UiDevice.getInstance(instrumentation)

    /** Runs one command (no shell syntax: arguments are split on spaces) and returns its stdout. */
    fun sh(command: String): String {
        val pfd = instrumentation.uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
    }

    /**
     * Turns the animators on (1) or off (0) for the whole device. The emulator runs with them off so
     * the screens stay steady; the drive turns them on, as on a phone, because the car's glide between
     * GPS fixes is an animator. Only the animator scale: window and transition animations stay off.
     * Returns the value the device reports afterwards.
     */
    fun animations(on: Boolean): String {
        sh("settings put global animator_duration_scale ${if (on) 1 else 0}")
        return sh("settings get global animator_duration_scale").trim()
    }

    /** Writes [text] to [path] through `tee` (Android 12+); older devices only get the log. */
    fun writeFile(path: String, text: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            Log.w(TAG, "cannot write $path below Android 12; content follows")
            text.lines().forEach { Log.i(TAG, it) }
            return
        }
        val (stdout, stdin) = instrumentation.uiAutomation.executeShellCommandRw("tee $path").let { it[0] to it[1] }
        ParcelFileDescriptor.AutoCloseOutputStream(stdin).use { it.write(text.toByteArray()) }
        // Wait for tee to finish (it echoes the input to stdout).
        ParcelFileDescriptor.AutoCloseInputStream(stdout).use { it.readBytes() }
    }

    fun prepareOutput(dir: String) {
        sh("mkdir -p $dir/screenshots")
        sh("rm -f $dir/metrics.json $dir/route-request.json")
    }

    /** Full-screen PNG (status bar, map surface and overlays) via screencap. */
    fun screenshot(dir: String, name: String): String {
        ui.waitForIdle(2_000)
        val path = "$dir/screenshots/$name.png"
        sh("screencap -p $path")
        Log.i(TAG, "screenshot $path")
        return path
    }

    /**
     * The view tree as `<dir>/<name>.xml`: what the waits matched against. On Android 13+
     * UiAutomation keeps a node cache, refreshed only by accessibility events, and Compose sends
     * none while UiAutomator is the only accessibility client; so the tree is written again as
     * `<name>-fresh.xml` after clearing that cache (what the app has now). The CI job prints both:
     * when they differ, the test was matching a stale tree. Only once a test has stopped
     * ([fresh]): a cleared cache would change what the rest of a run sees.
     */
    fun dumpUi(dir: String, name: String, fresh: Boolean = true) {
        fun dump(file: String) {
            val tmp = java.io.File(instrumentation.targetContext.cacheDir, "$file.xml")
            ui.dumpWindowHierarchy(tmp)
            writeFile("$dir/$file.xml", tmp.readText())
        }
        dump(name)
        if (fresh && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.clearCache()
            dump("$name-fresh")
        }
    }

    /**
     * Waits up to [timeoutMs] for a node matching [selector] on the screen as it is now. On
     * Android 13+ UiAutomation answers from a node cache that only accessibility events refresh,
     * and Compose sends none while UiAutomator is the only accessibility client, so a plain wait
     * can keep matching a tree from before the content changed. The cache is cleared before each
     * look, so every look reads the app's current tree. Null when nothing matched in time.
     *
     * While nothing matches, another app's "isn't responding" dialog over the screen is closed
     * now and then ([SystemDialogs.closeOthers]); Orbit's own fails the step there.
     */
    fun find(selector: androidx.test.uiautomator.BySelector, timeoutMs: Long): androidx.test.uiautomator.UiObject2? {
        val start = android.os.SystemClock.uptimeMillis()
        val end = start + timeoutMs
        while (true) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) instrumentation.uiAutomation.clearCache()
            ui.findObject(selector)?.let { return it }
            if (android.os.SystemClock.uptimeMillis() >= end) return null
            if (android.os.SystemClock.uptimeMillis() - start >= 1_000) SystemDialogs.closeOthersNowAndThen()
            Thread.sleep(250)
        }
    }

    /**
     * Puts the screen in touch mode, as after a tap. A key event (run-e2e.sh's wake-up key, the
     * search step's `input text`) takes it out of touch mode, and an activity that starts then
     * gives its first text field the focus and opens the keyboard: Orbit's search box, whose
     * panel then covers the map and the place card. Each test starts as a finger leaves the phone.
     */
    fun touchMode() {
        runCatching { instrumentation.setInTouchMode(true) }.onFailure { Log.w(TAG, "could not set touch mode: $it") }
    }

    fun resumedActivity(): Activity? {
        var found: Activity? = null
        instrumentation.runOnMainSync {
            found = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).firstOrNull()
        }
        return found
    }

    /**
     * Waits until the resumed activity's window has finished drawing a frame that started after this
     * call (one is asked for), at most [timeoutMs]. On the slow emulator the view tree can already hold
     * new text while the screen still shows the frame before it (the choice's detour line was read
     * from the tree, but the screenshot still had the spinner); a screenshot taken after this shows it.
     */
    fun windowDrawn(timeoutMs: Long = 20_000): Boolean {
        val activity = resumedActivity() ?: return false
        val since = System.nanoTime()
        val drawn = java.util.concurrent.CountDownLatch(1)
        val thread = android.os.HandlerThread("e2e-frame-metrics").apply { start() }
        val listener = android.view.Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            if (metrics.getMetric(android.view.FrameMetrics.INTENDED_VSYNC_TIMESTAMP) >= since) drawn.countDown()
        }
        return try {
            instrumentation.runOnMainSync {
                activity.window.addOnFrameMetricsAvailableListener(listener, android.os.Handler(thread.looper))
                activity.window.decorView.invalidate()
            }
            drawn.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
        } finally {
            runCatching { instrumentation.runOnMainSync { activity.window.removeOnFrameMetricsAvailableListener(listener) } }
            thread.quitSafely()
        }
    }

    /** The app's activity in any live stage (after Home it is stopped, not resumed). */
    fun anyActivity(): Activity? {
        var found: Activity? = null
        instrumentation.runOnMainSync {
            val monitor = ActivityLifecycleMonitorRegistry.getInstance()
            found = listOf(Stage.RESUMED, Stage.PAUSED, Stage.STARTED, Stage.STOPPED, Stage.CREATED)
                .firstNotNullOfOrNull { monitor.getActivitiesInStage(it).firstOrNull() }
        }
        return found
    }

    fun waitFor(timeoutMs: Long, pollMs: Long = 250, condition: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (condition()) return true
            Thread.sleep(pollMs)
        }
        return condition()
    }

    /** `dumpsys gfxinfo <pkg>`: frames drawn by the app's windows (HWUI; not the map's GL/Vulkan surface). */
    fun resetUiFrames(pkg: String) {
        sh("dumpsys gfxinfo $pkg reset")
    }

    fun uiFrames(pkg: String): Int? =
        Regex("""Total frames rendered:\s*(\d+)""").find(sh("dumpsys gfxinfo $pkg"))?.groupValues?.get(1)?.toInt()
}
