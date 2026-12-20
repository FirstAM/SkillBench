package skillbench.proxy.domain

// The HTTP adapter knows how its harness represents the previous assistant response.
internal interface Conversation {
    val harness: String? get() = null
    val sessionKey: String
    val key: String
    val messageCount: Int
    fun checkpoint(result: CompletionResult): HistoryCheckpoint
    fun continuation(previous: HistoryCheckpoint): String?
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
