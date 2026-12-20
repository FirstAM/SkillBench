package skillbench.proxy.infrastructure

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import skillbench.proxy.application.SavedThread
import skillbench.proxy.application.SessionStore
import skillbench.proxy.domain.HistoryCheckpoint
import skillbench.proxy.domain.TokenUsage
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.time.Clock
import java.time.Duration

// One atomic checkpoint per conversation. No directory scan on startup or lookup.
internal class FileSessionStore(
    private val directory: Path = Path.of(".codex-proxy", "sessions"),
    private val clock: Clock = Clock.systemUTC(),
) : SessionStore {
    @Serializable
    private data class Record(
        val key: String,
        val threadId: String,
        val lastTurnId: String,
        val messageCount: Int,
        val fingerprint: String,
        val callIds: List<String>,
        val savedAtMillis: Long,
        val totalUsage: TokenUsage? = null,
    )

    private val logger = LoggerFactory.getLogger(FileSessionStore::class.java)
    private val lifetime = Duration.ofHours(24).toMillis()
    private val keyPattern = Regex("[0-9a-f]{64}")

    private fun path(key: String): Path {
        require(keyPattern.matches(key)) { "Invalid session key" }
        return directory.resolve("$key.json")
    }

    override fun load(key: String): SavedThread? {
        val record = try {
            Json.decodeFromString<Record>(Files.readString(path(key)))
        } catch (_: NoSuchFileException) {
            return null
        } catch (_: SerializationException) {
            logger.warn("[proxy] Invalid session checkpoint, using full history")
            return null
        } catch (_: IOException) {
            logger.warn("[proxy] Cannot read session checkpoint, using full history")
            return null
        }
        if (record.key != key || record.threadId.isBlank() || record.lastTurnId.isBlank() ||
            record.messageCount <= 0 || !keyPattern.matches(record.fingerprint) ||
            clock.millis() - record.savedAtMillis !in 0 until lifetime
        ) {
            return null
        }
        val history = HistoryCheckpoint(record.messageCount, record.fingerprint, record.callIds)
        return SavedThread(record.threadId, history, record.lastTurnId, record.totalUsage)
    }

    override fun save(key: String, thread: SavedThread) {
        val record = Record(
            key, thread.id, thread.lastTurnId, thread.history.size, thread.history.fingerprint,
            thread.history.callIds, clock.millis(), thread.totalUsage,
        )
        val target = path(key)
        try {
            Files.createDirectories(directory)
            target.replaceAtomically(Json.encodeToString(record))
        } catch (_: IOException) {
            // Keep serving a valid answer. A stale record must pass the server's turn ID check.
            logger.warn("[proxy] Cannot persist session checkpoint, using memory only")
        }
    }
}
