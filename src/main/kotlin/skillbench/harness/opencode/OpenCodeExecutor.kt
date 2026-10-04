package skillbench.harness.opencode

import skillbench.model.RunResult
import skillbench.shell.ShellResult
import skillbench.shell.ShellRunner
import skillbench.shell.renderCommandBlock
import java.io.File

class OpenCodeExecutor(
    private val model: String,
    private val shell: ShellRunner,
    private val bin: String = "opencode",
    private val timeoutSeconds: Long = 300,
) {
    fun run(
        prompt: String,
        skillName: String?,
        cwd: File? = null,
        agent: String? = null,
        env: Map<String, String> = emptyMap(),
    ): RunResult {
        val command = buildCommand(prompt, agent)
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
        renderCommandBlock(buildCommand("<prompt>", agent = null), env)

    private fun buildCommand(prompt: String, agent: String?): List<String> = buildList {
        add(bin)
        add("run")
        add("-m")
        add(model)
        if (agent != null) {
            add("--agent")
            add(agent)
        }
        add(prompt)
    }
}
