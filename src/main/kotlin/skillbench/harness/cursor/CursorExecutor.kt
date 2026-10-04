package skillbench.harness.cursor

import skillbench.model.RunResult
import skillbench.shell.ShellResult
import skillbench.shell.ShellRunner
import skillbench.shell.renderCommandBlock
import java.io.File

class CursorExecutor(
    private val model: String,
    private val shell: ShellRunner,
    private val bin: String = "cursor-agent",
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

    internal fun buildCommand(prompt: String): List<String> = buildList {
        add(bin)
        // Print mode: one-shot, final answer to stdout.
        add("-p")
        add("--output-format"); add("text")
        // Headless mode must not stop to confirm commands the skill runs.
        add("--force")
        add("--model"); add(model)
        add(prompt)
    }
}
