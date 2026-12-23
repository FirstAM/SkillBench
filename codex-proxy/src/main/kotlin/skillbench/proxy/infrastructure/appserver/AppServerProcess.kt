package skillbench.proxy.infrastructure.appserver

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import skillbench.proxy.domain.CodexFailure
import skillbench.proxy.infrastructure.CodexCli
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.TimeUnit

internal class AppServerProcess(codex: CodexCli) : AutoCloseable {
    private val dir = Files.createTempDirectory("codex-server-").toFile()
    val workingDirectory: String get() = dir.absolutePath
    private val process = try {
        val arguments = listOf(
            "app-server", "--disable", "shell_tool", "-c", "project_doc_max_bytes=0",
            "-c", "mcp_servers={}", "-c", "web_search=\"disabled\"",
        )
        codex.command(arguments).directory(dir).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    } catch (e: Exception) {
        dir.deleteRecursively()
        throw e
    }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val attachmentWorkers = Dispatchers.Default.limitedParallelism(2)
    private val outgoing = Channel<String>(64)
    val running: Boolean get() = scope.isActive && process.isAlive

    fun start(onLine: (String) -> Unit, onDisconnect: (CodexFailure) -> Unit) {
        // Keep blocking writes off the caller so timeouts still work with a full pipe.
        scope.launch {
            try {
                process.outputStream.bufferedWriter().use { writer ->
                    for (line in outgoing) {
                        writer.write(line)
                        writer.newLine()
                        writer.flush()
                    }
                }
            } catch (_: IOException) {
                disconnect(onDisconnect)
            }
        }
        scope.launch {
            try {
                process.inputStream.bufferedReader().useLines { it.forEach(onLine) }
            } catch (_: IOException) {
                // Both EOF and pipe errors end the connection.
            } catch (_: IllegalArgumentException) {
                // Never include malformed protocol data in the logs.
            } finally {
                disconnect(onDisconnect)
            }
        }
    }

    fun trySend(line: String): Boolean = running && outgoing.trySend(line).isSuccess

    // Rendering a PDF page must not block other turns on the shared RPC reader.
    fun replyToTool(reply: () -> String) {
        scope.launch(attachmentWorkers) {
            outgoing.send(reply())
        }
    }

    private fun disconnect(notify: (CodexFailure) -> Unit) {
        scope.cancel()
        outgoing.cancel()
        val exitCode = if (process.isAlive) null else process.exitValue()
        notify(CodexFailure("Codex app-server disconnected", exitCode = exitCode))
    }

    override fun close() {
        scope.cancel()
        outgoing.cancel()
        process.toHandle().destroy()
        if (!process.waitFor(2, TimeUnit.SECONDS)) {
            process.toHandle().destroyForcibly()
            process.waitFor(2, TimeUnit.SECONDS)
        }
        dir.deleteRecursively()
    }
}
