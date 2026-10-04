package skillbench.orchestrator

import kotlinx.serialization.json.JsonObject
import skillbench.config.OrchestratorOptions
import skillbench.harness.opencode.OpenCodeExecutor
import skillbench.shell.ShellRunner

class OpenCodeOrchestrator(
    private val model: String,
    private val shell: ShellRunner,
    private val options: OrchestratorOptions = OrchestratorOptions(),
) : Orchestrator {

    private val executor = OpenCodeExecutor(
        model = model,
        shell = shell,
        bin = options.bin,
        timeoutSeconds = options.timeout,
    )

    init {
        authenticate()
    }

    // The agent CLI has no native structured output — the schema goes into the prompt.
    override fun complete(prompt: String, schema: JsonObject?): String =
        executor.run(withSchemaInstruction(prompt, schema), skillName = null).finalText

    // Authorization stub: applies nothing for now.
    // TODO: apply options.auth (api_key/token) and options.configDir to the opencode call.
    private fun authenticate() = Unit
}
