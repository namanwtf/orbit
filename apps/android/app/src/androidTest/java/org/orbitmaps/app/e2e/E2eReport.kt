package org.orbitmaps.app.e2e

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject

/**
 * Everything the run measured, written to metrics.json for the CI summary
 * (apps/android/tools/e2e/summary.py). Checks are collected, not thrown, so a
 * failed check still leaves the screenshots and numbers of the whole run.
 */
class E2eReport {
    private val checks = JSONArray()
    private val metrics = JSONObject()
    private val steps = JSONArray()
    private val screenshots = JSONArray()
    private val notes = JSONArray()
    val failures = ArrayList<String>()

    @Synchronized
    fun check(group: String, name: String, ok: Boolean, value: Any?, limit: String, detail: String = "") {
        checks.put(
            JSONObject().put("group", group).put("name", name).put("ok", ok)
                .put("value", value?.toString() ?: "n/a").put("limit", limit).put("detail", detail),
        )
        Log.i(Device.TAG, "check [${if (ok) "ok" else "FAIL"}] $group / $name = $value (limit $limit) $detail")
        if (!ok) failures.add("$group / $name = $value (limit $limit) $detail".trim())
    }

    @Synchronized
    fun metric(key: String, value: Any?) {
        metrics.put(key, value ?: JSONObject.NULL)
        Log.i(Device.TAG, "metric $key = $value")
    }

    @Synchronized
    fun note(text: String) {
        notes.put(text)
        Log.i(Device.TAG, "note $text")
    }

    @Synchronized
    fun screenshot(name: String, path: String, caption: String) {
        screenshots.put(JSONObject().put("name", name).put("file", path.substringAfterLast('/')).put("caption", caption))
    }

    /** Runs one step of the scenario and records its duration and outcome. */
    fun <T> step(name: String, block: () -> T): T {
        val start = System.currentTimeMillis()
        Log.i(Device.TAG, "step $name")
        try {
            val r = block()
            synchronized(this) { steps.put(JSONObject().put("name", name).put("ok", true).put("ms", System.currentTimeMillis() - start)) }
            return r
        } catch (t: Throwable) {
            synchronized(this) {
                steps.put(JSONObject().put("name", name).put("ok", false).put("ms", System.currentTimeMillis() - start).put("error", t.toString()))
                failures.add("step '$name': $t")
            }
            throw t
        }
    }

    @Synchronized
    fun toJson(): String = JSONObject()
        .put("steps", steps)
        .put("checks", checks)
        .put("metrics", metrics)
        .put("screenshots", screenshots)
        .put("notes", notes)
        .put("failures", JSONArray(failures))
        .toString(1)
}

/** Thrown by a step that cannot continue; the message is what the CI summary shows. */
class StepFailed(message: String) : AssertionError(message)
