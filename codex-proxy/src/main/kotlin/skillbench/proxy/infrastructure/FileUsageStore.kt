package skillbench.proxy.infrastructure

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import skillbench.proxy.application.UsageStore
import skillbench.proxy.domain.TokenUsage
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path

internal class FileUsageStore(
    private val files: SessionFiles = SessionFiles(),
) : UsageStore {
    private val json = Json {
        encodeDefaults = true
        prettyPrint = true
    }
    private val logger = LoggerFactory.getLogger(FileUsageStore::class.java)

    override fun add(sessionKey: String, usage: TokenUsage) {
        try {
            files.write(sessionKey) { dir ->
                val file = dir.resolve("usage.json")
                val previous = read(file) ?: read(files.legacyUsage(sessionKey)) ?: TokenUsage(0, 0)
                file.replaceAtomically(json.encodeToString(previous + usage))
            }
        } catch (_: IOException) {
            logger.warn("[proxy] Cannot save token usage for session ${sessionKey.take(12)}")
        } catch (_: SerializationException) {
            logger.warn("[proxy] Invalid usage record for session ${sessionKey.take(12)}, leaving it unchanged")
        }
    }

    private fun read(file: Path): TokenUsage? {
        return try {
            json.decodeFromString<TokenUsage>(Files.readString(file))
        } catch (_: NoSuchFileException) {
            null
        }
    }
}
