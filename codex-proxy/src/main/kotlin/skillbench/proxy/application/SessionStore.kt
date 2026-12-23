package skillbench.proxy.application

import skillbench.proxy.domain.HistoryCheckpoint
import skillbench.proxy.domain.SessionContext
import skillbench.proxy.domain.TokenUsage

internal data class SavedThread(
    val id: String,
    val history: HistoryCheckpoint,
    val lastTurnId: String,
    val totalUsage: TokenUsage? = null,
)

internal interface SessionStore {
    fun load(context: SessionContext): SavedThread?
    fun invalidate(context: SessionContext, threadId: String)
    fun save(context: SessionContext, thread: SavedThread)
}
