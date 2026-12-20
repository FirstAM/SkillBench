package skillbench.proxy

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

class CodexFailure(message: String, val timeout: Boolean = false, val exitCode: Int? = null) : RuntimeException(message)

internal fun resolveCodexBinary(
    configured: String? = System.getenv("CODEX_BIN"),
    isMac: Boolean = System.getProperty("os.name").startsWith("Mac", ignoreCase = true),
    bundled: File = File("/Applications/ChatGPT.app/Contents/Resources/codex-cli/CodexCLI.app/Contents/MacOS/codex"),
): String {
    if (!configured.isNullOrBlank()) {
        return configured
    }
    if (isMac && bundled.isFile && bundled.canExecute()) {
        return bundled.absolutePath
    }
    return "codex"
}

class CodexCliRunner(
    private val binary: String = resolveCodexBinary(),
    private val timeoutSeconds: Long = 300,
) {
    suspend fun complete(turn: Turn): Answer = runInterruptible(Dispatchers.IO) {
        val dir = Files.createTempDirectory("codex-turn-").toFile()
        try {
            val result = execute(dir, turn)
            turn.decode(result)
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun execute(dir: File, turn: Turn): String {
        val schema = dir.resolve("schema.json").apply { writeText(turn.schema.toString()) }
        val prompt = dir.resolve("prompt").apply { writeText(turn.prompt) }
        val output = dir.resolve("answer")
        val errors = dir.resolve("errors")
        val process = ProcessBuilder(
            binary, "exec", "--ephemeral", "--skip-git-repo-check", "--ignore-user-config",
            "--sandbox", "read-only", "--disable", "shell_tool", "-c", "project_doc_max_bytes=0",
            "--model", turn.model, "--output-schema", schema.path, "-",
        ).directory(dir)
            .redirectInput(prompt).redirectOutput(output).redirectError(errors).start()
        try {
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                throw CodexFailure("Codex timed out after ${timeoutSeconds}s", timeout = true)
            }
            if (process.exitValue() != 0) {
                // Diagnostics can include the entire prompt. Never forward stderr to a client.
                val reason = errors.useLines { lines ->
                    lines.mapNotNull { line ->
                        when {
                            "model_not_found" in line -> "model unavailable"
                            "requires a newer version" in line -> "upgrade Codex CLI"
                            else -> null
                        }
                    }.firstOrNull()
                } ?: "CLI exited with code ${process.exitValue()}"
                throw CodexFailure("Codex failed for ${turn.model} ($reason)", exitCode = process.exitValue())
            }
            return output.readText()
        } finally {
            if (process.isAlive) {
                process.descendants().use { children -> children.forEach { it.destroyForcibly() } }
                process.destroyForcibly().waitFor()
            }
        }
    }
}
