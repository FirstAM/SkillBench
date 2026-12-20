package skillbench.proxy.application

internal class RecordingSessionStore : SessionStore {
    val loadedKeys = mutableListOf<String>()
    val saved = mutableMapOf<String, SavedThread>()

    override fun load(key: String): SavedThread? {
        loadedKeys.add(key)
        return saved[key]
    }

    override fun save(key: String, thread: SavedThread) {
        saved[key] = thread
    }
}
