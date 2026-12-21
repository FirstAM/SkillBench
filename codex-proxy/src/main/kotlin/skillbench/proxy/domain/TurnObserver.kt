package skillbench.proxy.domain

internal enum class ThreadReason {
    NEW_CONTEXT, HISTORY_CHANGED, RESUME_FAILED, CONTINUATION, RESTORED, NO_SESSION, BUSY, EXEC,
}

internal interface TurnObserver {
    fun selected(threadId: String?, reason: ThreadReason, skipped: Int, prompt: String)
    fun compacted(turnId: String)
}
