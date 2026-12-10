package org.orbitmaps.app.e2e

import android.os.SystemClock
import android.util.Log
import androidx.test.uiautomator.By
import java.util.regex.Pattern

/**
 * The system's "<app> isn't responding" dialog (an ANR) when it is another app's, such as the
 * emulator's launcher ("Quickstep isn't responding"), which a busy CI emulator sometimes shows
 * over the screen at the app's launch: nothing below it can be seen or tapped, so every later
 * wait would fail. Such a dialog is closed with Wait (the other app goes on; nothing is killed)
 * and the test carries on. Orbit's own dialog is never closed: it fails the step ([StepFailed]),
 * as an app that does not respond must. run-e2e.sh also turns the dialogs off for the run and
 * fails a test whose log has an ANR of Orbit's, so a dialog that is not shown is not missed.
 */
object SystemDialogs {
    private const val SYSTEM_PKG = "android"

    /** The ANR dialog's title and its Wait button (frameworks/base app_anr_dialog.xml). */
    private val TITLE = Pattern.compile("(.+) isn't responding")
    private const val WAIT_ID = "android:id/aerr_wait"

    /** Not more often than this from [Device.find]'s polling: one look costs an accessibility query. */
    private const val LOOK_EVERY_MS = 2_000L

    @Volatile
    private var lastLook = 0L

    /** The titles of the dialogs closed in this process (the tests report them). */
    val closed = java.util.concurrent.CopyOnWriteArrayList<String>()

    /** The app an ANR dialog's title names ("Quickstep isn't responding" → "Quickstep"), or null for another title. Pure. */
    fun appOf(title: String): String? = TITLE.matcher(title.trim()).takeIf { it.matches() }?.group(1)?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * The processes the window manager lists an ANR window for, from `dumpsys window`
     * ("Window{… u0 Application Not Responding: com.android.launcher3}"). Pure.
     */
    fun anrProcesses(dumpsysWindow: String): List<String> =
        Regex("""Application Not Responding: ([A-Za-z0-9_.:]+)""").findAll(dumpsysWindow).map { it.groupValues[1] }.distinct().toList()

    /**
     * Whether the ANR dialog titled [title] is Orbit's: the window manager names Orbit's process
     * ([pkg], or one of its `pkg:name` processes) among [processes], or the title names [label].
     * Pure.
     */
    fun isOwn(title: String, processes: List<String>, pkg: String, label: String): Boolean =
        processes.any { it == pkg || it.startsWith("$pkg:") } || appOf(title).equals(label, ignoreCase = true)

    /**
     * Closes another app's ANR dialog if one is on screen and returns its title (null when none is).
     * Orbit's own dialog is left on screen and fails the step instead.
     */
    fun closeOthers(): String? {
        lastLook = SystemClock.uptimeMillis()
        val titleNode = Device.ui.findObject(By.pkg(SYSTEM_PKG).text(TITLE)) ?: return null
        val title = runCatching { titleNode.text }.getOrNull() ?: return null
        val ctx = Device.instrumentation.targetContext
        val label = ctx.applicationInfo.loadLabel(ctx.packageManager).toString()
        val processes = anrProcesses(runCatching { Device.sh("dumpsys window") }.getOrDefault(""))
        if (isOwn(title, processes, ctx.packageName, label)) {
            throw StepFailed("the system says Orbit is not responding (\"$title\")")
        }
        val wait = Device.ui.findObject(By.res(WAIT_ID)) ?: Device.ui.findObject(By.pkg(SYSTEM_PKG).text("Wait")) ?: return null
        Log.w(Device.TAG, "closing another app's system dialog with Wait: \"$title\" (${processes.joinToString().ifEmpty { "process not listed" }})")
        runCatching { wait.click() }
        Device.ui.waitForIdle(1_000)
        closed.add(title)
        return title
    }

    /** [closeOthers] at most every [LOOK_EVERY_MS]; for waits that poll the screen. */
    fun closeOthersNowAndThen(): String? =
        if (SystemClock.uptimeMillis() - lastLook < LOOK_EVERY_MS) null else closeOthers()
}
