package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class SpeechQueueTest {
    @Test
    fun aSpeakWhileTheVoiceLoadsDoesNotBlockTheCaller() {
        val q = SpeechQueue()
        val loading = CountDownLatch(1)
        val done = CountDownLatch(1)
        val order = Collections.synchronizedList(mutableListOf<String>())
        // The language load holds the engine (here: the thread) until released.
        q.execute { loading.await(5, TimeUnit.SECONDS); order += "language" }
        val t0 = System.nanoTime()
        q.execute { order += "speak" }
        q.execute { order += "stop"; done.countDown() }
        val callerMs = (System.nanoTime() - t0) / 1_000_000
        assertTrue("caller waited $callerMs ms", callerMs < 500)
        assertTrue(order.isEmpty())
        loading.countDown()
        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertEquals(listOf("language", "speak", "stop"), order)
    }

    @Test
    fun shutdownRunsLastAndNothingRunsAfterIt() {
        val q = SpeechQueue()
        val order = Collections.synchronizedList(mutableListOf<String>())
        q.execute { Thread.sleep(50); order += "speak" }
        q.close { order += "shutdown" }
        q.execute { order += "late" }
        q.close { order += "shutdown again" }
        assertTrue(q.isClosed)
        assertTrue(q.awaitClosed(5_000))
        assertEquals(listOf("speak", "shutdown"), order)
    }

    @Test
    fun aFailingCallDoesNotStopTheQueue() {
        val q = SpeechQueue()
        val done = CountDownLatch(1)
        q.execute { error("engine died") }
        q.execute { done.countDown() }
        assertTrue(done.await(5, TimeUnit.SECONDS))
        q.close()
    }
}
