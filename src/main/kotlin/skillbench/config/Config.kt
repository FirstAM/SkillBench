package skillbench.config

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class HarnessOptions(
    // Agent CLI binary; if not set, each client uses its own default (opencode / claude / pi).
    val bin: String? = null,
    val timeout: Long = 300,
    @SerialName("config_dir") val configDir: String? = null,
    // Root of the agent's model server (without /v1). If set, skillbench (1) health-checks
    // it before the run and (2) pins the model provider's baseURL in opencode via an
    // OPENCODE_CONFIG override, i.e. the agent actually talks to this address. If null, health
    // checks the default http://localhost:8080, and the agent's address is taken from its opencode.jsonc.
    @SerialName("base_url") val baseUrl: String? = null,
)

@Serializable
data class HarnessConfig(
    val client: ClientType,
    val model: String,
    val options: HarnessOptions = HarnessOptions(),
)

@Serializable
data class AuthConfig(
    // API key for client: anthropic-api (takes precedence over env ANTHROPIC_API_KEY).
    @SerialName("api_key") val apiKey: String? = null,
    val token: String? = null,
)

@Serializable
data class OrchestratorOptions(
    val bin: String = "opencode",
    val timeout: Long = 300,
    @SerialName("config_dir") val configDir: String? = null,
    val auth: AuthConfig? = null,
    // Custom API address (anthropic-api / openai-api): gateway, local llama-server, etc.
    @SerialName("base_url") val baseUrl: String? = null,
)

@Serializable
data class OrchestratorConfig(
    val client: ClientType,
    val model: String,
    val options: OrchestratorOptions = OrchestratorOptions(),
)

// Serialization DTO: exactly what is in the yaml file (raw paths, @SerialName).
@Serializable
data class RunConfigFile(
    val skill: String,
    @SerialName("dataset") val datasetPath: String,
    val orchestrator: OrchestratorConfig,
    val harnesses: List<HarnessConfig>,
    val debug: Boolean = false,
    // Path to SKILL.md for autotune (edited in the loop). Needed only for the tune command.
    @SerialName("skill_path") val skillPath: String? = null,
    @SerialName("autotune_max_iterations") val autotuneMaxIterations: Int = 5,
) {
    init {
        require(harnesses.isNotEmpty()) { "нужен хотя бы один harness" }
    }
}

// Domain model returned by ConfigLoader: paths are already resolved and validated.
data class RunConfig(
    val skill: String,
    val datasetPath: String,
    val orchestrator: OrchestratorConfig,
    val harnesses: List<HarnessConfig>,
    val debug: Boolean,
    val skillPath: String?,
    val autotuneMaxIterations: Int,
)
