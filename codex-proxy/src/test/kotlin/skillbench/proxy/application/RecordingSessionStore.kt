package skillbench.proxy.application

import skillbench.proxy.domain.SessionContext

internal class RecordingSessionStore : SessionStore {
    val loadedKeys = mutableListOf<String>()
    val saved = mutableMapOf<String, SavedThread>()

    override fun load(context: SessionContext): SavedThread? {
        loadedKeys.add(context.key)
        return saved[context.key]
    }

    override fun invalidate(context: SessionContext, threadId: String) {
        if (saved[context.key]?.id == threadId) saved.remove(context.key)
    }

    override fun save(context: SessionContext, thread: SavedThread) {
        saved[context.key] = thread
    }
}
