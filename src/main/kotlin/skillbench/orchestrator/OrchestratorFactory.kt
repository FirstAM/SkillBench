package skillbench.orchestrator

import io.github.oshai.kotlinlogging.KotlinLogging
import skillbench.config.AuthConfig
import skillbench.config.ClientType
import skillbench.config.OrchestratorConfig
import skillbench.error.ConfigError
import skillbench.shell.ShellRunner

private val logger = KotlinLogging.logger {}

class OrchestratorFactory(private val shell: ShellRunner) {

    // The orchestrator serves both the judge and the autotune tuner — target clients: anthropic-api / openai-api.
    // Agent clients (claude-code / opencode) are kept for local testing.
    fun create(config: OrchestratorConfig): Orchestrator = when (config.client) {
        ClientType.OPENCODE -> {
            logger.warn { "[orchestrator] judge/tuner via the opencode agent (model=${config.model}) — local-testing mode, use anthropic-api/openai-api for real runs" }
            OpenCodeOrchestrator(config.model, shell, config.options)
        }

        ClientType.CLAUDE_CODE -> {
            logger.warn { "[orchestrator] judge/tuner via the claude-code agent (model=${config.model}) — local-testing mode, use anthropic-api/openai-api for real runs" }
            ClaudeCodeOrchestrator(config.model, shell)
        }

        ClientType.PI, ClientType.CURSOR ->
            throw ConfigError("client: ${config.client} поддерживается только в harnesses; для оркестратора/судьи используй anthropic-api/openai-api")

        ClientType.ANTHROPIC_API -> {
            val baseUrl = config.options.baseUrl ?: AnthropicApiOrchestrator.DEFAULT_BASE_URL
            val keySource = when {
                config.options.auth?.apiKey != null -> "orchestrator.options.auth.api_key (config)"
                System.getenv("ANTHROPIC_API_KEY") != null -> "env ANTHROPIC_API_KEY"
                else -> "not found"
            }
            logger.info {
                "[orchestrator] judge/tuner: anthropic-api, model '${resolveAnthropicModel(config.model)}' " +
                    "via $baseUrl (key: $keySource)"
            }
            AnthropicApiOrchestrator(
                model = config.model,
                apiKey = requireAnthropicKey(config.options.auth),
                baseUrl = baseUrl,
            )
        }

        ClientType.OPENAI_API -> {
            val baseUrl = config.options.baseUrl ?: OpenAiApiOrchestrator.DEFAULT_BASE_URL
            // The key is optional: local OpenAI-compatible servers work without authorization.
            val configKey = config.options.auth?.apiKey
            val envKey = System.getenv("OPENAI_API_KEY")
            val keySource = when {
                configKey != null -> "orchestrator.options.auth.api_key (config)"
                envKey != null -> "env OPENAI_API_KEY"
                else -> "none (no auth)"
            }
            logger.info {
                "[orchestrator] judge/tuner: openai-api, model '${config.model}' via $baseUrl (key: $keySource)"
            }
            OpenAiApiOrchestrator(
                model = config.model,
                apiKey = configKey ?: envKey,
                baseUrl = baseUrl,
            )
        }
    }

    private fun requireAnthropicKey(auth: AuthConfig?): String =
        auth?.apiKey
            ?: System.getenv("ANTHROPIC_API_KEY")
            ?: throw ConfigError(
                "для client: anthropic-api нужен API-ключ: " +
                    "переменная окружения ANTHROPIC_API_KEY или orchestrator.options.auth.api_key в конфиге",
            )
}
