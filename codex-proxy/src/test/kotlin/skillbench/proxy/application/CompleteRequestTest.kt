package skillbench.proxy.application

import kotlinx.coroutines.*
import skillbench.proxy.domain.CodexBackend
import skillbench.proxy.domain.CodexFailure
import skillbench.proxy.domain.CompletionRequest
import skillbench.proxy.domain.CompletionResult
import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds

class CompleteRequestTest {
    @Test
    fun queuedRequestTimesOutBeforeStartingAndSlotsAreReleased() = runBlocking {
        val release = CompletableDeferred<Unit>()
        var starts = 0
        val backend = CodexBackend { _, _ ->
            starts++
            // Simulate backend cleanup holding all four permits after cancellation.
            withContext(NonCancellable) { release.await() }
            CompletionResult("done")
        }
        val complete = CompleteRequest(backend, 100.milliseconds) { null }
        val request = CompletionRequest("demo", "hello")
        val busy = List(4) {
            launch(start = CoroutineStart.UNDISPATCHED) {
                assertFailsWith<CodexFailure> { complete.execute(request) }
            }
        }
        try {
            withTimeout(2000) {
                val failure = assertFailsWith<CodexFailure> { complete.execute(request) }
                assertTrue(failure.timeout)
                assertEquals(4, starts)
            }
        } finally {
            release.complete(Unit)
        }
        busy.joinAll()
        assertEquals("done", complete.execute(request).text)
    }
}
