package org.orbitmaps.app.e2e

import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.File

/**
 * The UI helpers of the end-to-end tests for one test method: waiting for and
 * tapping what a person would, letting the map come to rest, and screenshots
 * named `<prefix>-NN-<name>.png` so several tests can share one output folder.
 */
class E2eUi(private val report: E2eReport, private val outDir: String, private val prefix: String) {
    val ui get() = Device.ui
    var frames: MapFrames? = null
    private var shot = 0

    fun need(selector: BySelector, timeoutMs: Long, what: String): UiObject2 =
        ui.wait(Until.findObject(selector), timeoutMs) ?: throw StepFailed("not found within ${timeoutMs / 1000} s: $what")

    fun click(selector: BySelector, what: String) {
        // Compose may replace the node between finding and tapping it (a row redrawn
        // while its state changes): find it again rather than fail on a stale node.
        repeat(2) {
            try {
                need(selector, 10_000, what).click()
                return
            } catch (_: androidx.test.uiautomator.StaleObjectException) {
                Thread.sleep(300)
            }
        }
        need(selector, 10_000, what).click()
    }

    /** Lets the UI and the map come to rest (camera animations, a style reload). */
    fun settle(styleChange: Boolean = false) {
        val f = frames
        if (f != null) {
            if (styleChange) {
                val loads = f.styleLoads.get()
                Device.waitFor(10_000, 100) { f.styleLoads.get() > loads }
            }
            f.waitUntilIdle(1_500, 20_000)
        } else {
            Thread.sleep(2_000)
        }
        ui.waitForIdle(3_000)
    }

    fun screenshot(name: String, caption: String) {
        shot++
        val file = "%s-%02d-%s".format(prefix, shot, name)
        val path = Device.screenshot(outDir, file)
        report.screenshot(file, path, caption)
    }

    /** The view tree (text, descriptions, bounds) as `<prefix>-<name>.xml`; the CI job prints it on failure. */
    fun dumpUi(name: String) {
        val tmp = File(Device.instrumentation.targetContext.cacheDir, "$prefix-$name.xml")
        ui.dumpWindowHierarchy(tmp)
        Device.writeFile("$outDir/$prefix-$name.xml", tmp.readText())
    }
}
