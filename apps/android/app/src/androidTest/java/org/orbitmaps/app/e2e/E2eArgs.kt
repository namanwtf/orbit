package org.orbitmaps.app.e2e

import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import java.net.URI

/**
 * Instrumentation arguments (`am instrument -e name value`, or
 * `-Pandroid.testInstrumentationRunnerArguments.name=value` with Gradle).
 * Defaults fit the local data stack (infra/docker-compose.yml) seen from the
 * emulator; CI passes its own pack server.
 */
data class E2eArgs(
    /** Pack server: packs.json and the files of one region. */
    val packsUrl: String,
    /**
     * "device" (default): the app routes on the phone over the pack's routing
     * tiles, as it does for users. "online": the app's Online server mode, with
     * [routeUrl] or the bundled fixture route.
     */
    val routing: String,
    /** Valhalla base URL; blank = the bundled fixture route served on 127.0.0.1 by the test. */
    val routeUrl: String,
    /** Fixture in androidTest assets, used when [routeUrl] is blank. */
    val routeFixture: String,
    /** Typed into the search box, then the result with exactly [destination] as its name is picked. */
    val query: String,
    val destination: String,
    /** Simulation speed picked on the trip pill: 1, 2 or 4. */
    val simSpeed: Int,
    /** Length of each idle measurement. */
    val idleSeconds: Int,
    /** Most frames allowed during one idle measurement (map and UI separately). */
    val maxIdleFrames: Int,
    /** Most bytes the app may send while driving offline (see OrbitE2ETest). */
    val maxDriveTxBytes: Long,
    /** Where screenshots and metrics.json go (written by the shell user, survives uninstall). */
    val outDir: String,
    /** Extra IP addresses the app may connect to, comma-separated. */
    val extraAllowedIps: List<String>,
) {
    /** IP literals the app may talk to: the pack and routing hosts, plus extras. Loopback is always allowed. */
    val allowedIps: Set<String>
        get() = (listOf(packsUrl, routeUrl).mapNotNull { hostOf(it) } + extraAllowedIps)
            .filter { it.isNotBlank() && (it.first().isDigit() || it.contains(':')) }
            .toSet()

    companion object {
        fun fromInstrumentation(b: Bundle = InstrumentationRegistry.getArguments()) = E2eArgs(
            packsUrl = b.getString("packsUrl") ?: "http://10.0.2.2:8080/packs/",
            routing = if (b.getString("routing") == "online") "online" else "device",
            routeUrl = b.getString("routeUrl") ?: "",
            routeFixture = b.getString("routeFixture") ?: "e2e/route-amsterdam.json",
            query = b.getString("query") ?: "Vondelp",
            destination = b.getString("destination") ?: "Vondelpark",
            simSpeed = b.getString("simSpeed")?.toIntOrNull()?.takeIf { it in setOf(1, 2, 4) } ?: 4,
            idleSeconds = b.getString("idleSeconds")?.toIntOrNull() ?: 10,
            maxIdleFrames = b.getString("maxIdleFrames")?.toIntOrNull() ?: 2,
            maxDriveTxBytes = b.getString("maxDriveTxBytes")?.toLongOrNull() ?: 0L,
            outDir = (b.getString("outDir") ?: "/sdcard/orbit-e2e").trimEnd('/'),
            extraAllowedIps = (b.getString("allowIps") ?: "").split(',').map { it.trim() }.filter { it.isNotEmpty() },
        )

        fun hostOf(url: String): String? = runCatching { URI(url.trim()).host }.getOrNull()?.removePrefix("[")?.removeSuffix("]")
    }
}
