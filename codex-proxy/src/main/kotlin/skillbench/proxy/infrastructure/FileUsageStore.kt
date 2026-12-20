package skillbench.proxy.infrastructure

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import skillbench.proxy.application.UsageStore
import skillbench.proxy.domain.TokenUsage
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE

internal class FileUsageStore(
    private val directory: Path = Path.of(".codex-proxy", "usage"),
) : UsageStore {
    private val json = Json { encodeDefaults = true }
    private val logger = LoggerFactory.getLogger(FileUsageStore::class.java)
    private val keyPattern = Regex("[0-9a-f]{64}")

    override fun add(sessionKey: String, usage: TokenUsage) {
        require(keyPattern.matches(sessionKey)) { "Invalid session key" }
        val file = directory.resolve("$sessionKey.json")
        try {
            Files.createDirectories(directory)
            // Two proxy processes can share the directory. JVM file locks alone reject overlapping callers.
            synchronized(localLock) {
                FileChannel.open(directory.resolve(".lock"), CREATE, WRITE).use { channel ->
                    channel.lock().use {
                        val total = read(file) + usage
                        file.replaceAtomically(json.encodeToString(total))
                    }
                }
            }
        } catch (_: IOException) {
            logger.warn("[proxy] Cannot save token usage for session ${sessionKey.take(12)}")
        } catch (_: SerializationException) {
            logger.warn("[proxy] Invalid usage record for session ${sessionKey.take(12)}, leaving it unchanged")
        }
    }

    private fun read(file: Path): TokenUsage {
        return try {
            json.decodeFromString<TokenUsage>(Files.readString(file))
        } catch (_: NoSuchFileException) {
            TokenUsage(0, 0)
        }
    }

    private companion object {
        val localLock = Any()
    }
}
