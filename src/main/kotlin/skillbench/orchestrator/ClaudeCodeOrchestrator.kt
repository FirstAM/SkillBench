package skillbench.orchestrator

import kotlinx.serialization.json.JsonObject
import skillbench.shell.ShellRunner

class ClaudeCodeOrchestrator(
    private val model: String,
    private val shell: ShellRunner,
    private val bin: String = "claude",
    private val timeoutSeconds: Long = 300,
    // Directory we allow the judge to read (the temporary prompt file lives there).
    private val readableDir: String = System.getProperty("java.io.tmpdir"),
) : Orchestrator {

    // The agent CLI has no native structured output — the schema goes into the prompt.
    override fun complete(prompt: String, schema: JsonObject?): String {
        val command = buildList {
            add(bin)
            add("--print")
            // Allow reading files in the temp directory (otherwise claude --print won't read the instruction).
            // Variadic flags go BEFORE the single --model, otherwise they "eat" the prompt.
            add("--allowedTools"); add("Read")
            // The orchestrator is pure "text in, text out": disk writes are forbidden, otherwise the tuner
            // tries to edit SKILL.md itself and hangs on the permission dialog.
            add("--disallowedTools"); add("Write,Edit,NotebookEdit,Bash")
            add("--add-dir"); add(readableDir)
            add("--model"); add(model)
            add(withSchemaInstruction(prompt, schema))
        }
        return shell.run(command, timeoutSeconds = timeoutSeconds).stdout.trim()
    }
}
