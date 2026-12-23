package skillbench.proxy.application

import kotlinx.coroutines.CompletableDeferred
import skillbench.proxy.domain.CodexFailure
import skillbench.proxy.domain.TokenUsage
import skillbench.proxy.domain.TurnObserver

// Notifications may arrive before the caller gets the turn/start response.
internal class ActiveTurn(
    private val previousUsage: TokenUsage?,
    private val observer: TurnObserver? = null,
    private val attachments: AttachmentReader = AttachmentReader(emptyMap()),
) {
    private var expectedId: String? = null
    private val early = mutableListOf<Pair<String, () -> Unit>>()
    private var lastMessage: String? = null
    val result = CompletableDeferred<String>()

    @Volatile
    var totalUsage: TokenUsage? = null
        private set
    @Volatile
    var usage: TokenUsage? = null
        private set

    @Synchronized
    fun bind(turnId: String) {
        expectedId = turnId
        for ((id, action) in early) {
            if (id == turnId && !result.isCompleted) {
                action()
            }
        }
        early.clear()
    }

    @Synchronized
    private fun receive(turnId: String, action: () -> Unit) {
        if (result.isCompleted) {
            return
        }
        if (expectedId == null) {
            early.add(turnId to action)
        } else if (turnId == expectedId) {
            action()
        }
    }

    fun tokens(turnId: String, total: TokenUsage, last: TokenUsage) = receive(turnId) {
        totalUsage = total
        // Older checkpoints have no baseline. Codex can also reset a counter on resume.
        usage = previousUsage?.let { total.since(it) } ?: last
    }

    @Synchronized
    fun readAttachment(turnId: String, id: String, offset: Int, search: String?): String? {
        if (result.isCompleted || expectedId != turnId) {
            return null
        }
        return attachments.read(id, offset, search)
    }

    fun compacted(turnId: String) = receive(turnId) {
        observer?.compacted(turnId)
    }

    fun message(turnId: String, text: String?) = receive(turnId) {
        lastMessage = text
    }

    fun finish(turnId: String, failure: CodexFailure?) = receive(turnId) {
        val answer = lastMessage
        when {
            failure != null -> result.completeExceptionally(failure)
            answer == null -> result.completeExceptionally(CodexFailure("Codex completed the turn without an answer"))
            else -> result.complete(answer)
        }
    }
}
