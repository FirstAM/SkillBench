package skillbench.proxy.infrastructure

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.WRITE

internal class SessionFiles(private val root: Path = Path.of(".codex-proxy")) {
    private val sessions = root.resolve("sessions")

    fun directory(sessionKey: String): Path {
        require(isKey(sessionKey)) { "Invalid session key" }
        return sessions.resolve(sessionKey.take(12))
    }

    fun legacyCheckpoint(key: String): Path {
        require(isKey(key)) { "Invalid context key" }
        return sessions.resolve("$key.json")
    }

    fun legacyUsage(sessionKey: String) = root.resolve("usage").resolve("$sessionKey.json")

    // Serialize the two API processes. The lock doubles as an owner marker for short directory names.
    fun write(sessionKey: String, action: (Path) -> Unit) {
        val dir = directory(sessionKey)
        Files.createDirectories(dir)
        val lock = dir.resolve(".lock")
        synchronized(localLock) {
            FileChannel.open(lock, CREATE, READ, WRITE).use { channel ->
                channel.lock().use {
                    checkOwner(channel, sessionKey)
                    action(dir)
                }
            }
        }
    }

    private fun checkOwner(channel: FileChannel, sessionKey: String) {
        val key = sessionKey.toByteArray()
        if (channel.size() == 0L) {
            val bytes = ByteBuffer.wrap(key)
            while (bytes.hasRemaining()) {
                channel.write(bytes)
            }
            return
        }
        val saved = ByteBuffer.allocate(key.size)
        if (channel.size() != key.size.toLong() || channel.read(saved) != key.size || !key.contentEquals(saved.array())) {
            throw IOException("Session directory belongs to another session")
        }
    }

    companion object {
        private val localLock = Any()
        private val keyPattern = Regex("[0-9a-f]{64}")
        fun isKey(value: String) = keyPattern.matches(value)
    }
}
