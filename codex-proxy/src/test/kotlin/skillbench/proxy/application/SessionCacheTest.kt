package skillbench.proxy.application

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import skillbench.proxy.domain.HistoryCheckpoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.milliseconds

class SessionCacheTest {
    private val history = HistoryCheckpoint(1, "prefix", emptyList())

    @Test
    fun evictsOldestIdleThreadAndForgetsTakenThreads() {
        val closed = mutableListOf<String>()
        val cache = SessionCache(closed::add, capacity = 1)
        try {
            cache.save("a", SavedThread("t1", history, "turn-1"))
            cache.save("b", SavedThread("t2", history, "turn-1"))
            assertEquals(listOf("t1"), closed)
            assertNull(cache.take("a"))
            assertEquals("t2", cache.take("b")?.id)
            assertNull(cache.take("b"))
        } finally {
            cache.disconnected()
        }
    }

    @Test
    fun idleThreadExpiresWithoutAnIncomingRequest() = runBlocking {
        val closed = CompletableDeferred<String>()
        val cache = SessionCache(closed::complete, idleTimeout = 20.milliseconds)
        try {
            cache.save("session", SavedThread("t1", history, "turn-1"))
            assertEquals("t1", withTimeout(2000) { closed.await() })
            assertNull(cache.take("session"))
        } finally {
            cache.disconnected()
        }
    }
}
