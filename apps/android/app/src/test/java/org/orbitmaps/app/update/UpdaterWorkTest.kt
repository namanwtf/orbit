package org.orbitmaps.app.update

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.ContinuationInterceptor

class UpdaterWorkTest {
    @Test
    fun privateModeOnStopsTheRunningDownloadAndCheck() = runBlocking {
        val privateMode = MutableStateFlow(false)
        // Its own scope on the test's thread (the group's jobs never complete by themselves).
        val scope = CoroutineScope(SupervisorJob() + coroutineContext[ContinuationInterceptor]!!)
        val work = UpdaterWork(scope)
        val watcher = work.stopWhenOn(privateMode)
        val download = work.launch { awaitCancellation() }
        val check = work.launch { awaitCancellation() }
        yield()
        assertTrue(download.isActive && check.isActive)
        privateMode.value = true
        download.join()
        check.join()
        assertTrue(download.isCancelled)
        assertTrue(check.isCancelled)
        // Off again: new work runs as usual.
        privateMode.value = false
        val done = CompletableDeferred<Unit>()
        val next = work.launch { done.complete(Unit) }
        next.join()
        assertTrue(done.isCompleted)
        assertFalse(next.isCancelled)
        watcher.cancel()
        scope.cancel()
    }

    @Test
    fun turningPrivateModeOffStopsNothing() = runBlocking {
        val privateMode = MutableStateFlow(true)
        // Its own scope on the test's thread (the group's jobs never complete by themselves).
        val scope = CoroutineScope(SupervisorJob() + coroutineContext[ContinuationInterceptor]!!)
        val work = UpdaterWork(scope)
        val watcher = work.stopWhenOn(privateMode)
        yield()
        privateMode.value = false
        val running = work.launch { awaitCancellation() }
        yield()
        yield()
        assertTrue(running.isActive)
        running.cancel()
        watcher.cancel()
        scope.cancel()
    }
}
