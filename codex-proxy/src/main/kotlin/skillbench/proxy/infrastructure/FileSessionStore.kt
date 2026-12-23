package skillbench.proxy.infrastructure

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import skillbench.proxy.application.SavedThread
import skillbench.proxy.application.SessionStore
import skillbench.proxy.domain.HistoryCheckpoint
import skillbench.proxy.domain.SessionContext
import skillbench.proxy.domain.TokenUsage
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.time.Clock
import java.time.Duration

// One atomic checkpoint per conversation. No directory scan on startup or lookup.
internal class FileSessionStore(
    private val files: SessionFiles = SessionFiles(),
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
        val sessionKey: String? = null,
        val model: String? = null,
        val toolCount: Int? = null,
        val protocol: String? = null,
        val harness: String? = null,
    )

    private val logger = LoggerFactory.getLogger(FileSessionStore::class.java)
    private val lifetime = Duration.ofHours(24).toMillis()
    private val json = Json { prettyPrint = true }

    private fun path(context: SessionContext): Path {
        require(SessionFiles.isKey(context.key)) { "Invalid context key" }
        return files.directory(context.sessionKey).resolve("contexts").resolve("${context.contextId}.json")
    }

    override fun load(context: SessionContext): SavedThread? {
        val target = path(context)
        val record = try {
            val current = try {
                json.decodeFromString<Record>(Files.readString(target))
            } catch (_: NoSuchFileException) {
                null
            }
            if (current != null && current.sessionKey != context.sessionKey) {
                return null
            }
            current ?: json.decodeFromString<Record>(Files.readString(files.legacyCheckpoint(context.key)))
        } catch (_: NoSuchFileException) {
            return null
        } catch (_: SerializationException) {
            logger.warn("[proxy] Invalid checkpoint session=${context.sessionId} context=${context.contextId}")
            return null
        } catch (_: IOException) {
            logger.warn("[proxy] Cannot read checkpoint session=${context.sessionId} context=${context.contextId}")
            return null
        }
        if (record.key != context.key || record.threadId.isBlank() || record.lastTurnId.isBlank() ||
            record.messageCount <= 0 || !SessionFiles.isKey(record.fingerprint) ||
            clock.millis() - record.savedAtMillis !in 0 until lifetime
        ) {
            return null
        }
        val history = HistoryCheckpoint(record.messageCount, record.fingerprint, record.callIds)
        return SavedThread(record.threadId, history, record.lastTurnId, record.totalUsage)
    }

    override fun invalidate(context: SessionContext, threadId: String) {
        files.write(context.sessionKey) {
            for (file in listOf(path(context), files.legacyCheckpoint(context.key))) {
                val record = try {
                    json.decodeFromString<Record>(Files.readString(file))
                } catch (_: NoSuchFileException) {
                    continue
                } catch (_: SerializationException) {
                    continue
                }
                if (record.key == context.key && record.threadId == threadId) Files.deleteIfExists(file)
            }
        }
    }

    override fun save(context: SessionContext, thread: SavedThread) {
        val record = Record(
            key = context.key,
            threadId = thread.id,
            lastTurnId = thread.lastTurnId,
            messageCount = thread.history.size,
            fingerprint = thread.history.fingerprint,
            callIds = thread.history.callIds,
            savedAtMillis = clock.millis(),
            totalUsage = thread.totalUsage,
            sessionKey = context.sessionKey,
            model = context.model,
            toolCount = context.toolCount,
            protocol = context.protocol,
            harness = context.harness,
        )
        val target = path(context)
        try {
            files.write(context.sessionKey) {
                Files.createDirectories(target.parent)
                val existingKey = try {
                    json.decodeFromString<Record>(Files.readString(target)).key
                } catch (_: NoSuchFileException) {
                    null
                } catch (_: SerializationException) {
                    null
                }
                if (existingKey != null && existingKey != context.key) {
                    throw IOException("Context prefix collision")
                }
                target.replaceAtomically(json.encodeToString(record))
            }
        } catch (_: IOException) {
            logger.warn("[proxy] Cannot persist session=${context.sessionId} context=${context.contextId} thread=${thread.id}, using memory only")
        }
    }
}
