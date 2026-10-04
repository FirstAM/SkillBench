package skillbench.harness.claudecode

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import skillbench.model.RunResult
import skillbench.model.TokenUsage
import skillbench.shell.ShellResult
import skillbench.shell.ShellRunner
import skillbench.shell.renderCommandBlock
import java.io.File

class ClaudeCodeExecutor(
    private val model: String,
    private val shell: ShellRunner,
    private val bin: String = "claude",
    private val timeoutSeconds: Long = 300,
) {
    fun run(
        prompt: String,
        skillName: String?,
        cwd: File? = null,
        env: Map<String, String> = emptyMap(),
    ): RunResult {
        val command = buildCommand(prompt)
        val result: ShellResult = shell.run(command, cwd, timeoutSeconds, env)
        val output = parseClaudeCodeOutput(result.stdout)
        return RunResult(
            model = model,
            prompt = prompt,
            tokens = output.tokens,
            stderr = result.stderr.trim(),
            exitCode = result.exitCode,
            sessionId = output.sessionId,
            skillName = skillName,
            finalText = output.finalText,
        )
    }

    // Multi-line invocation template for logs; "<prompt>" marks where the case prompt goes.
    fun invocationTemplate(env: Map<String, String> = emptyMap()): String =
        renderCommandBlock(buildCommand("<prompt>"), env)

    private fun buildCommand(prompt: String): List<String> = buildList {
        add(bin)
        add("--print")
        // JSON output: answer text + session_id + token usage.
        add("--output-format"); add("json")
        // Headless mode silently denies unlisted tools; Skill/Read/Bash cover the bench skills.
        // Variadic flags go BEFORE --model, otherwise they "eat" the prompt.
        add("--allowedTools"); add("Skill,Read,Bash")
        add("--model"); add(model)
        add(prompt)
    }
}

internal data class ClaudeCodeOutput(
    val finalText: String,
    val sessionId: String? = null,
    val tokens: TokenUsage = TokenUsage(),
)

private val json = Json { ignoreUnknownKeys = true; isLenient = true }

// Parses the JSON object from `claude --print --output-format json`;
// non-JSON output falls back to raw stdout as the final text.
internal fun parseClaudeCodeOutput(stdout: String): ClaudeCodeOutput {
    val raw = stdout.trim()
    return runCatching {
        val obj = json.parseToJsonElement(raw).jsonObject
        val usage = obj["usage"]?.jsonObject
        fun usageInt(key: String) = usage?.get(key)?.jsonPrimitive?.intOrNull ?: 0
        ClaudeCodeOutput(
            finalText = obj["result"]?.jsonPrimitive?.content ?: raw,
            sessionId = obj["session_id"]?.jsonPrimitive?.content,
            tokens = TokenUsage(
                input = usageInt("input_tokens"),
                output = usageInt("output_tokens"),
                cacheRead = usageInt("cache_read_input_tokens"),
                cacheWrite = usageInt("cache_creation_input_tokens"),
            ),
        )
    }.getOrElse { ClaudeCodeOutput(finalText = raw) }
}
