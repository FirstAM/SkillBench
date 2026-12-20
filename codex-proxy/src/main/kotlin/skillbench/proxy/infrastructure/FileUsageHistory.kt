package skillbench.proxy.infrastructure

import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import skillbench.proxy.application.UsageEntry
import skillbench.proxy.application.UsageHistory
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardOpenOption.*
import java.time.LocalDate

internal class FileUsageHistory(
    private val directory: Path = Path.of(".codex-proxy", "usage", "history"),
) : UsageHistory {
    private val log = LoggerFactory.getLogger(FileUsageHistory::class.java)
    private val json = Json { ignoreUnknownKeys = true }

    private fun file(day: Long) = directory.resolve("${LocalDate.ofEpochDay(day)}.jsonl")

    override fun append(entry: UsageEntry) {
        val data = ByteBuffer.wrap((json.encodeToString(entry) + "\n").toByteArray())
        try {
            Files.createDirectories(directory)
            synchronized(localLock) {
                FileChannel.open(file(entry.timestamp / 86400), CREATE, WRITE, APPEND).use { channel ->
                    channel.lock().use {
                        while (data.hasRemaining()) {
                            channel.write(data)
                        }
                    }
                }
            }
        } catch (_: IOException) {
            log.warn("[proxy] Cannot write usage history")
        }
    }

    override fun read(since: Long, until: Long) = sequence {
        for (day in since / 86400..until / 86400) {
            try {
                Files.newBufferedReader(file(day)).useLines { lines ->
                    for (line in lines) {
                        val entry = try {
                            json.decodeFromString<UsageEntry>(line)
                        } catch (_: IllegalArgumentException) {
                            continue
                        }
                        if (entry.timestamp in since..until) {
                            yield(entry)
                        }
                    }
                }
            } catch (_: NoSuchFileException) {
                continue
            }
        }
    }

    private companion object {
        val localLock = Any()
    }
}
