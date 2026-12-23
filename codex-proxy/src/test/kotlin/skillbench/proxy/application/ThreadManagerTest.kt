package skillbench.proxy.application

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import skillbench.proxy.domain.Attachments
import skillbench.proxy.domain.CodexFailure
import skillbench.proxy.domain.CompletionRequest
import skillbench.proxy.domain.CompletionResult
import skillbench.proxy.domain.ThreadConfig
import skillbench.proxy.domain.SessionContext
import skillbench.proxy.domain.Conversation
import skillbench.proxy.domain.HistoryCheckpoint
import skillbench.proxy.domain.TokenUsage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ThreadManagerTest {
    private val request = CompletionRequest("demo", "hello")
    private val client = RecordingClient()
    private val threads = ThreadManager(client, RecordingSessionStore()) { _, text -> CompletionResult(text) }

    @Test
    fun identicalRequestsUseSeparateThreadsEvenWhenMessagesArriveBeforeAcknowledgement() = runBlocking {
        client.onStart = { thread ->
            threads.onAgentMessage(thread, "turn-1", "answer for $thread")
            threads.onTurnCompleted(thread, "turn-1")
        }
        withTimeout(1000) {
            assertEquals("answer for t1", threads.complete(request, null).text)
            assertEquals("answer for t2", threads.complete(request, null).text)
        }
        assertEquals(listOf("unsubscribe t1", "unsubscribe t2"), client.cleanup)
    }

    @Test
    fun onlyTheActiveTurnCanReadItsOwnAttachments() = runBlocking {
        val pending = listOf("alpha", "beta").map { text ->
            val files = Attachments(files = mapOf("same-id" to text))
            async(start = CoroutineStart.UNDISPATCHED) { threads.complete(request.copy(attachments = files), null) }
        }
        fun read(thread: String, turn: String = "turn-1") =
            threads.attachmentReader(thread, turn)?.read("same-id", 0, null)?.substringAfter('\n')

        assertEquals("alpha", read("t1"))
        assertEquals("beta", read("t2"))
        assertEquals(null, read("t2", "old-turn"))
        assertEquals(null, read("unknown"))
        pending.first().cancelAndJoin()
        assertEquals(null, read("t1"))
        finish("t2")
        pending.last().await()
        assertEquals(null, read("t2"))
    }

    @Test
    fun cancellationInterruptsBeforeUnsubscribing() = runBlocking {
        val pending = async(start = CoroutineStart.UNDISPATCHED) { threads.complete(request, null) }
        pending.cancelAndJoin()
        assertEquals(listOf("interrupt t1 turn-1", "unsubscribe t1"), client.cleanup)
    }

    @Test
    fun failureToStartTurnStillUnsubscribes() = runBlocking {
        client.onStart = { throw CodexFailure("turn rejected") }
        assertFailsWith<CodexFailure> { threads.complete(request, null) }
        assertEquals(listOf("unsubscribe t1"), client.cleanup)
    }

    @Test
    fun disconnectFailsAllPendingTurns() = runBlocking {
        val pending = List(2) {
            async(start = CoroutineStart.UNDISPATCHED) {
                assertFailsWith<CodexFailure> { threads.complete(request, null) }
            }
        }
        threads.onDisconnect(CodexFailure("disconnected"))
        withTimeout(1000) {
            pending.forEach { assertEquals("disconnected", it.await().message) }
        }
        assertEquals(listOf("unsubscribe t1", "unsubscribe t2"), client.cleanup.sorted())
    }

    private val sessionRequest = request.copy(conversation = object : Conversation {
        override val context = SessionContext("harness", "session", "demo", 0, "test", null, "", "")
        override val messageCount = 3
        override fun checkpoint(result: CompletionResult) = HistoryCheckpoint(2, "prefix", emptyList())
        override fun continuation(previous: HistoryCheckpoint) = "next"
    })

    private fun finish(thread: String) {
        threads.onAgentMessage(thread, "turn-1", thread)
        threads.onTurnCompleted(thread, "turn-1")
    }

    @Test
    fun combinesCompactionAndAnswerOnceAndIgnoresAnotherTurn() = runBlocking {
        val records = mutableListOf<Pair<String, TokenUsage>>()
        val usageStore = UsageStore { key, usage -> records.add(key to usage) }
        val manager = ThreadManager(client, RecordingSessionStore(), usageStore) { _, text -> CompletionResult(text) }
        val input = TokenUsage(1024, 25, 540, 9)
        var total = TokenUsage(0, 0)
        client.onStart = { thread ->
            manager.onTurnCompleted(thread, "old-turn", CodexFailure("turn failed"))
            manager.onTokenUsage(thread, "turn-1", total, input)
            repeat(if (records.isEmpty()) 1 else 2) {
                total += input
                manager.onTokenUsage(thread, "turn-1", total, input)
                manager.onTokenUsage(thread, "turn-1", total, input)
            }
            manager.onTokenUsage(thread, "other-turn", TokenUsage(5000, 10), input)
            manager.onAgentMessage(thread, "turn-1", "reply")
            manager.onTurnCompleted(thread, "turn-1")
        }
        try {
            assertEquals(input, manager.complete(sessionRequest, null).usage)
            assertEquals(input + input, manager.complete(sessionRequest, null).usage)
            assertEquals(listOf("harness" to input, "harness" to (input + input)), records)
        } finally {
            manager.onDisconnect(CodexFailure("shutdown"))
        }
    }

    @Test
    fun unknownOrResetCountersUseLastReportedUsage() {
        for (previous in listOf(null, TokenUsage(100, 25))) {
            val turn = ActiveTurn(previous)
            turn.bind("current")
            turn.tokens("current", TokenUsage(40, 4), TokenUsage(10, 2))
            assertEquals(TokenUsage(10, 2), turn.usage)
        }
    }

    @Test
    fun concurrentRequestCannotAppendToOrReplaceAnActiveThread() = runBlocking {
        val first = async(start = CoroutineStart.UNDISPATCHED) { threads.complete(sessionRequest, null) }
        client.onStart = ::finish
        assertEquals("t2", threads.complete(sessionRequest, null).text)
        finish("t1")
        assertEquals("t1", first.await().text)
        val next = threads.complete(sessionRequest, null)
        assertEquals("t1", next.text)
        assertEquals(3..3, next.window?.sent)
        assertEquals(listOf("unsubscribe t2"), client.cleanup)
        threads.onDisconnect(CodexFailure("shutdown"))
    }

    @Test
    fun failedContinuationDiscardsItsThread() = runBlocking {
        client.onStart = ::finish
        threads.complete(sessionRequest, null)
        client.onStart = { threads.onTurnCompleted(it, "turn-1", CodexFailure("turn failed")) }
        assertFailsWith<CodexFailure> { threads.complete(sessionRequest, null) }
        client.onStart = ::finish
        val next = threads.complete(sessionRequest, null)
        assertEquals("t2", next.text)
        assertEquals(1..3, next.window?.sent)
        assertEquals(listOf("unsubscribe t1"), client.cleanup)
        threads.onDisconnect(CodexFailure("shutdown"))
    }

    private class RecordingClient : ThreadClient {
        var onStart: (String) -> Unit = {}
        val cleanup = mutableListOf<String>()
        private var count = 0

        override suspend fun startThread(config: ThreadConfig, persistent: Boolean) = "t${++count}"

        override suspend fun resumeThread(thread: SavedThread, config: ThreadConfig) = false

        override suspend fun startTurn(threadId: String, request: CompletionRequest, effort: String?): String {
            onStart(threadId)
            return "turn-1"
        }

        override fun interrupt(threadId: String, turnId: String) {
            cleanup.add("interrupt $threadId $turnId")
        }

        override fun unsubscribe(threadId: String) {
            cleanup.add("unsubscribe $threadId")
        }
    }
}
