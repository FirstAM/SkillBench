package skillbench.proxy.application

import skillbench.proxy.domain.CodexFailure
import skillbench.proxy.domain.CompletionRequest
import skillbench.proxy.domain.CompletionResult
import skillbench.proxy.domain.ThreadConfig
import skillbench.proxy.domain.ThreadReason
import skillbench.proxy.domain.Conversation
import skillbench.proxy.domain.MessageWindow
import skillbench.proxy.domain.TokenUsage
import java.util.concurrent.ConcurrentHashMap

internal interface ThreadClient {
    suspend fun startThread(config: ThreadConfig, persistent: Boolean): String
    suspend fun resumeThread(thread: SavedThread, config: ThreadConfig): Boolean
    suspend fun startTurn(threadId: String, request: CompletionRequest, effort: String?): String
    fun interrupt(threadId: String, turnId: String)
    fun unsubscribe(threadId: String)
}

// Only this connection’s subscribed threads are kept in the memory cache.
internal class ThreadManager(
    private val client: ThreadClient,
    private val store: SessionStore,
    private val usageStore: UsageStore = UsageStore { _, _ -> },
    private val decode: (CompletionRequest, String) -> CompletionResult,
) {
    private val sessions = SessionCache(client::unsubscribe)
    private val busySessions = ConcurrentHashMap.newKeySet<String>()
    private val activeThreads = ConcurrentHashMap<String, ActiveTurn>()

    suspend fun complete(request: CompletionRequest, effort: String?): CompletionResult {
        val conversation = request.conversation
        if (conversation == null || !busySessions.add(conversation.key)) {
            return runIsolated(request, effort)
        }

        try {
            return runSession(request, conversation, effort)
        } finally {
            busySessions.remove(conversation.key)
        }
    }

    private data class SelectedThread(
        val id: String,
        val request: CompletionRequest,
        val window: MessageWindow,
        val reason: ThreadReason,
        val previousUsage: TokenUsage? = TokenUsage(0, 0),
    )

    private suspend fun selectThread(request: CompletionRequest, conversation: Conversation): SelectedThread {
        val warm = sessions.take(conversation.key)
        val previous = warm ?: store.load(conversation.context)
        var reason = ThreadReason.NEW_CONTEXT
        if (previous != null) {
            val delta = try {
                conversation.continuation(previous.history)
            } catch (e: Exception) {
                warm?.let { client.unsubscribe(it.id) }
                throw e
            }
            // Never reopen a stored thread for a replay, a branch or a rewritten history.
            if (delta != null && (warm != null || client.resumeThread(previous, request.threadConfig))) {
                val window = MessageWindow(previous.history.size, conversation.messageCount, delta.length, restored = warm == null)
                val reuse = if (warm == null) ThreadReason.RESTORED else ThreadReason.CONTINUATION
                val next = request.copy(prompt = delta, attachments = request.attachments.after(previous.history.size))
                return SelectedThread(previous.id, next, window, reuse, previous.totalUsage)
            }
            reason = if (delta == null) ThreadReason.HISTORY_CHANGED else ThreadReason.RESUME_FAILED
            warm?.let { client.unsubscribe(it.id) }
        }
        val config = request.threadConfig.copy(name = conversation.threadName)
        val id = client.startThread(config, persistent = true)
        return SelectedThread(id, request, MessageWindow(0, conversation.messageCount, request.prompt.length), reason)
    }

    private suspend fun runSession(
        request: CompletionRequest,
        conversation: Conversation,
        effort: String?,
    ): CompletionResult {
        val thread = selectThread(request, conversation)
        try {
            request.observer?.selected(thread.id, thread.reason, thread.window.skipped, thread.request.prompt)
            val turn = runTurn(thread.id, thread.request, effort, thread.previousUsage)
            val saved = SavedThread(thread.id, conversation.checkpoint(turn.result), turn.id, turn.totalUsage)
            store.save(conversation.context, saved)
            sessions.save(conversation.key, saved)
            return turn.result.copy(window = thread.window)
        } catch (e: Exception) {
            // A failed or cancelled turn may already have changed server-side history.
            client.unsubscribe(thread.id)
            throw e
        }
    }

    private suspend fun runIsolated(request: CompletionRequest, effort: String?): CompletionResult {
        val threadId = client.startThread(request.threadConfig, persistent = false)
        try {
            val reason = if (request.conversation == null) ThreadReason.NO_SESSION else ThreadReason.BUSY
            request.observer?.selected(threadId, reason, 0, request.prompt)
            return runTurn(threadId, request, effort).result
        } finally {
            client.unsubscribe(threadId)
        }
    }

    private data class CompletedTurn(val id: String, val result: CompletionResult, val totalUsage: TokenUsage?)

    private suspend fun runTurn(
        threadId: String,
        request: CompletionRequest,
        effort: String?,
        previousUsage: TokenUsage? = TokenUsage(0, 0),
    ): CompletedTurn {
        val reader = AttachmentReader(request.attachments.files, request.attachments.pdfs)
        val active = ActiveTurn(previousUsage, request.observer, reader)
        activeThreads[threadId] = active
        var turnId: String? = null
        try {
            turnId = client.startTurn(threadId, request, effort)
            active.bind(turnId)
            val text = active.result.await()
            val answer = decode(request, text).copy(usage = active.usage)
            return CompletedTurn(turnId, answer, active.totalUsage)
        } finally {
            activeThreads.remove(threadId)
            if (!active.result.isCompleted && turnId != null) {
                client.interrupt(threadId, turnId)
            }
            // Even a failed turn can consume tokens. Count its final snapshot only once.
            val sessionKey = request.conversation?.sessionKey
            val usage = active.usage
            if (sessionKey != null && usage != null) {
                usageStore.add(sessionKey, usage)
            }
        }
    }

    fun onTokenUsage(threadId: String, turnId: String, total: TokenUsage, last: TokenUsage) {
        activeThreads[threadId]?.tokens(turnId, total, last)
    }

    fun attachmentReader(threadId: String, turnId: String): AttachmentReader? {
        return activeThreads[threadId]?.attachmentReader(turnId)
    }

    fun onCompaction(threadId: String, turnId: String) {
        activeThreads[threadId]?.compacted(turnId)
    }

    fun onAgentMessage(threadId: String, turnId: String, text: String?) {
        activeThreads[threadId]?.message(turnId, text)
    }

    fun onTurnCompleted(threadId: String, turnId: String, failure: CodexFailure? = null) {
        activeThreads[threadId]?.finish(turnId, failure)
    }

    fun onDisconnect(failure: CodexFailure) {
        sessions.disconnected()
        activeThreads.values.forEach { it.result.completeExceptionally(failure) }
    }
}
