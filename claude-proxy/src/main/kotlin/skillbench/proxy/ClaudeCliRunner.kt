package skillbench.proxy

import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

// Proxy backend: how to get the model's response to a prompt.
fun interface CompletionRunner {
    fun complete(model: String, prompt: String): String
}

class CliTimeoutException(message: String) : RuntimeException(message)

class CliFailedException(message: String) : RuntimeException(message)

// Runs the claude CLI in text-in/text-out mode: the same flags as ClaudeCodeOrchestrator
// in skillbench — reads are allowed, writing to disk is forbidden.
class ClaudeCliRunner(
    private val bin: String = "claude",
    private val timeoutSeconds: Long = 300,
) : CompletionRunner {

    override fun complete(model: String, prompt: String): String {
        val command = listOf(
            bin, "--print",
            "--allowedTools", "Read",
            "--disallowedTools", "Write,Edit,NotebookEdit,Bash",
            "--model", model,
            prompt,
        )
        val process = ProcessBuilder(command).start()

        // Read stderr on a separate thread to avoid a deadlock when the buffer fills up.
        val stderr = StringBuilder()
        val stderrReader = thread(isDaemon = true) {
            process.errorStream.bufferedReader().forEachLine { stderr.appendLine(it) }
        }
        val stdout = process.inputStream.bufferedReader().readText()

        if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            throw CliTimeoutException("claude CLI не ответил за ${timeoutSeconds}s")
        }
        stderrReader.join(1000)

        if (process.exitValue() != 0) {
            throw CliFailedException(
                "claude CLI завершился с кодом ${process.exitValue()}: ${stderr.toString().trim().take(500)}",
            )
        }
        return stdout.trim()
    }
}
