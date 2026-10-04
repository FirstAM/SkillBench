package skillbench.harness.pi

import skillbench.model.RunResult
import skillbench.shell.ShellResult
import skillbench.shell.ShellRunner
import skillbench.shell.renderCommandBlock
import java.io.File

class PiExecutor(
    private val model: String,
    private val shell: ShellRunner,
    private val bin: String = "pi",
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
        return RunResult(
            model = model,
            prompt = prompt,
            skillName = skillName,
            finalText = result.stdout.trim(),
            exitCode = result.exitCode,
            stderr = result.stderr.trim(),
        )
    }

    // Multi-line invocation template for logs; "<prompt>" marks where the case prompt goes.
    fun invocationTemplate(env: Map<String, String> = emptyMap()): String =
        renderCommandBlock(buildCommand("<prompt>"), env)

    private fun buildCommand(prompt: String): List<String> = buildList {
        add(bin)
        add("--print")
        // One-shot run: no session history, no user extensions (MCP etc.).
        add("--no-session")
        add("--no-extensions")
        // Trust the project — without it pi silently skips .agents/skills.
        add("--approve")
        // Model is "provider/id" like in opencode; a bare id is passed as-is.
        val provider = model.substringBefore('/', missingDelimiterValue = "")
        val modelId = model.substringAfter('/', missingDelimiterValue = model)
        if (provider.isNotEmpty()) {
            add("--provider"); add(provider)
        }
        add("--model"); add(modelId)
        add(prompt)
    }
}
