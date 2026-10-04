package skillbench.orchestrator

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import skillbench.error.BackendError

private val logger = KotlinLogging.logger {}

// Model aliases: the config can use short names (as for claude-code);
// custom/full ids are passed to the API as-is.
private val MODEL_ALIASES = mapOf(
    "sonnet" to "claude-sonnet-5",
    "opus" to "claude-opus-4-8",
    "haiku" to "claude-haiku-4-5",
)

internal fun resolveAnthropicModel(model: String): String = MODEL_ALIASES[model] ?: model

// Orchestrator/judge via a direct call to the Anthropic Messages API, without an agent environment.
class AnthropicApiOrchestrator(
    model: String,
    private val apiKey: String,
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val maxTokens: Int = 16_000,
    requestTimeoutSeconds: Long = 300,
    maxRetries: Int = 2,
) : HttpApiOrchestrator("anthropic-api", requestTimeoutSeconds, maxRetries) {

    private val model: String = resolveAnthropicModel(model)

    override fun complete(prompt: String, schema: JsonObject?): String {
        val body = json.encodeToString(
            MessagesRequest.serializer(),
            MessagesRequest(
                model = model,
                maxTokens = maxTokens,
                messages = listOf(ApiMessage(role = "user", content = prompt)),
                // Structured output (beta): the API enforces the reply shape.
                outputFormat = schema?.let { OutputFormat(type = "json_schema", schema = it) },
            ),
        )
        val headers = buildMap {
            put("x-api-key", apiKey)
            put("anthropic-version", API_VERSION)
            if (schema != null) put("anthropic-beta", STRUCTURED_OUTPUTS_BETA)
        }
        val responseBody = postJsonWithRetry(
            url = "$baseUrl/v1/messages",
            headers = headers,
            body = body,
        )
        return extractText(json.decodeFromString(MessagesResponse.serializer(), responseBody))
    }

    private fun extractText(response: MessagesResponse): String {
        if (response.stopReason == "refusal") {
            throw BackendError("Anthropic API отклонил запрос (stop_reason=refusal)")
        }
        if (response.stopReason == "max_tokens") {
            logger.warn { "[anthropic-api] response truncated at max_tokens=$maxTokens — consider raising the limit" }
        }
        val text = response.content
            .filter { it.type == "text" }
            .joinToString("") { it.text.orEmpty() }
            .trim()
        if (text.isEmpty()) throw BackendError("Anthropic API вернул пустой ответ (stop_reason=${response.stopReason})")
        return text
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://api.anthropic.com"
        private const val API_VERSION = "2023-06-01"
        private const val STRUCTURED_OUTPUTS_BETA = "structured-outputs-2025-11-13"
    }
}

@Serializable
private data class MessagesRequest(
    val model: String,
    @SerialName("max_tokens") val maxTokens: Int,
    val messages: List<ApiMessage>,
    @SerialName("output_format") val outputFormat: OutputFormat? = null,
)

@Serializable
private data class OutputFormat(
    val type: String,
    val schema: JsonObject,
)

@Serializable
private data class ApiMessage(
    val role: String,
    val content: String,
)

@Serializable
private data class MessagesResponse(
    val content: List<ContentBlock> = emptyList(),
    @SerialName("stop_reason") val stopReason: String? = null,
)

@Serializable
private data class ContentBlock(
    val type: String,
    val text: String? = null,
)
