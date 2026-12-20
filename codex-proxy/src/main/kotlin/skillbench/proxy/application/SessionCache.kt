package skillbench.proxy.application

import kotlinx.coroutines.*
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes


// Only idle threads are eligible for expiry or reuse. Active turns own their thread exclusively.
internal class SessionCache(
    private val unsubscribe: (String) -> Unit,
    private val capacity: Int = 32,
    private val idleTimeout: Duration = 10.minutes,
) {
    private class Entry(val thread: SavedThread, val expiry: Job)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val idle = LinkedHashMap<String, Entry>()

    @Synchronized
    fun take(key: String): SavedThread? {
        val entry = idle.remove(key)
            ?: return null
        entry.expiry.cancel()
        return entry.thread
    }

    @Synchronized
    fun save(key: String, thread: SavedThread) {
        if (!scope.isActive) {
            unsubscribe(thread.id)
            return
        }
        if (idle.size >= capacity) {
            val oldest = idle.keys.first()
            take(oldest)?.let { unsubscribe(it.id) }
        }
        val expiry = scope.launch {
            delay(idleTimeout)
            expire(key, thread)
        }
        idle[key] = Entry(thread, expiry)
    }

    @Synchronized
    private fun expire(key: String, thread: SavedThread) {
        if (idle[key]?.thread === thread) {
            idle.remove(key)
            unsubscribe(thread.id)
        }
    }

    @Synchronized
    fun disconnected() {
        scope.cancel()
        idle.clear()
    }
}
