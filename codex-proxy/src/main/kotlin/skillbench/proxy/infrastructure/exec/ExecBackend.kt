package skillbench.proxy.infrastructure.exec

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import skillbench.proxy.application.UsageStore
import skillbench.proxy.domain.CodexBackend
import skillbench.proxy.domain.CodexFailure
import skillbench.proxy.domain.CompletionRequest
import skillbench.proxy.domain.CompletionResult
import skillbench.proxy.domain.ThreadReason
import skillbench.proxy.infrastructure.CodexCli
import skillbench.proxy.infrastructure.StructuredOutput
import java.io.File
import java.nio.file.Files

internal class ExecBackend(
    private val codex: CodexCli,
    private val usageStore: UsageStore = UsageStore { _, _ -> },
) : CodexBackend {
    override suspend fun complete(request: CompletionRequest, effort: String?): CompletionResult =
        runInterruptible(Dispatchers.IO) {
            val dir = Files.createTempDirectory("codex-turn-").toFile()
            try {
                val events = dir.resolve("events.jsonl")
                val answer = dir.resolve("answer")
                val summary: ExecEvents.Summary
                try {
                    execute(dir, request, effort, events, answer)
                } finally {
                    summary = if (events.isFile) ExecEvents.read(events) else ExecEvents.Summary(null, null)
                    if (summary.threadId != null || answer.isFile) {
                        request.observer?.selected(summary.threadId, ThreadReason.EXEC, 0, request.prompt)
                    }
                }
                val usage = summary.usage
                val sessionKey = request.conversation?.sessionKey
                if (sessionKey != null && usage != null) {
                    usageStore.add(sessionKey, usage)
                }
                StructuredOutput.decode(request, answer.readText()).copy(usage = usage)
            } finally {
                dir.deleteRecursively()
            }
        }

    private fun execute(dir: File, request: CompletionRequest, effort: String?, events: File, answer: File) {
        val schema = dir.resolve("schema.json").apply { writeText(StructuredOutput.schema(request).toString()) }
        val prompt = dir.resolve("prompt")
        prompt.bufferedWriter().use { writer ->
            request.developerInstructions?.let { writer.appendLine(it) }
            writer.write(request.prompt)
        }
        val errors = dir.resolve("errors")
        val command = mutableListOf(
            "exec", "--json", "--output-last-message", answer.path, "--ephemeral", "--skip-git-repo-check", "--ignore-user-config",
            "--sandbox", "read-only", "--disable", "shell_tool", "-c", "project_doc_max_bytes=0",
        )
        if (effort != null) {
            command.addAll(listOf("-c", "model_reasoning_effort=\"$effort\""))
        }
        command.addAll(listOf("--model", request.model, "--output-schema", schema.path, "-"))
        val process = codex.command(command).directory(dir)
            .redirectInput(prompt).redirectOutput(events).redirectError(errors).start()
        try {
            if (process.waitFor() != 0) {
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
                throw CodexFailure("Codex failed for ${request.model} ($reason)", exitCode = process.exitValue())
            }
        } finally {
            if (process.isAlive) {
                process.descendants().use { children -> children.forEach { it.destroyForcibly() } }
                process.destroyForcibly().waitFor()
            }
        }
    }
}
