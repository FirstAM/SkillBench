package skillbench.orchestrator

import skillbench.config.AuthConfig
import skillbench.config.ClientType
import skillbench.config.OrchestratorConfig
import skillbench.config.OrchestratorOptions
import skillbench.shell.ShellResult
import skillbench.shell.ShellRunner
import java.io.File
import kotlin.test.Test
import kotlin.test.assertIs

class OrchestratorFactoryTest {

    private val shell = object : ShellRunner {
        override fun run(cmd: List<String>, cwd: File?, timeoutSeconds: Long, env: Map<String, String>): ShellResult =
            ShellResult("", "", 0)
    }

    @Test
    fun createsAnthropicApiOrchestratorWithConfigKey() {
        val orchestrator = OrchestratorFactory(shell).create(
            OrchestratorConfig(
                client = ClientType.ANTHROPIC_API,
                model = "sonnet",
                options = OrchestratorOptions(auth = AuthConfig(apiKey = "key-from-config")),
            ),
        )
        assertIs<AnthropicApiOrchestrator>(orchestrator)
    }

    @Test
    fun createsOpenAiApiOrchestratorWithoutKey() {
        val orchestrator = OrchestratorFactory(shell).create(
            OrchestratorConfig(client = ClientType.OPENAI_API, model = "custom-model"),
        )
        assertIs<OpenAiApiOrchestrator>(orchestrator)
    }
}
