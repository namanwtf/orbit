package org.orbitmaps.app.update

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

/**
 * The updater's online work (checks of update.json and APK downloads), as one group that can
 * be stopped at once: turning Private mode on stops a check in flight and a running download,
 * whichever screen turned it on. A stopped download keeps its partial file, as Cancel does,
 * and resumes when Update is tapped again with Private mode off. Plain coroutines, unit-tested.
 */
class UpdaterWork(private val scope: CoroutineScope) {
    private var group = SupervisorJob(scope.coroutineContext[Job])

    /** Starts [block] in the group. */
    fun launch(block: suspend CoroutineScope.() -> Unit): Job = scope.launch(group, block = block)

    /** Cancels everything started so far; later [launch] calls run normally. */
    fun stopAll() {
        group.cancel()
        group = SupervisorJob(scope.coroutineContext[Job])
    }

    /** Stops all work each time [privateMode] is (or turns) on. */
    fun stopWhenOn(privateMode: Flow<Boolean>): Job = scope.launch {
        privateMode.distinctUntilChanged().filter { it }.collect { stopAll() }
    }
}
