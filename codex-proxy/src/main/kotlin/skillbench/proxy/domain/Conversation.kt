package skillbench.proxy.domain

// The HTTP adapter knows how its harness represents the previous assistant response.
internal interface Conversation {
    val context: SessionContext
    val threadName: String? get() = null
    val harness: String? get() = context.harness
    val sessionKey: String get() = context.sessionKey
    val key: String get() = context.key
    val messageCount: Int
    fun checkpoint(result: CompletionResult): HistoryCheckpoint
    fun continuation(previous: HistoryCheckpoint): String?
}

internal data class SessionContext(
    val sessionKey: String,
    val key: String,
    val model: String,
    val toolCount: Int,
    val protocol: String,
    val harness: String?,
    val systemHash: String,
    val toolsHash: String,
) {
    val sessionId: String get() = sessionKey.take(12)
    val contextId: String get() = key.take(8)
}

// Keep only a fingerprint of the expected history, never its messages or tool outputs.
internal data class HistoryCheckpoint(
    val size: Int,
    val fingerprint: String,
    val callIds: List<String>,
)

internal data class MessageWindow(
    val skipped: Int,
    val total: Int,
    val promptChars: Int,
    val restored: Boolean = false,
) {
    val reused: Boolean get() = skipped > 0
    val sent: IntRange get() = (skipped + 1)..total
}
