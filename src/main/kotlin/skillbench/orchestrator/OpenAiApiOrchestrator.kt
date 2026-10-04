package skillbench.orchestrator

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import skillbench.error.BackendError

private val logger = KotlinLogging.logger {}

// Orchestrator/judge via an OpenAI-compatible Chat Completions API: OpenAI itself,
// a local llama-server (base_url: http://localhost:8080/v1), or any compatible gateway.
// The model is an arbitrary string, passed to the API as-is.
class OpenAiApiOrchestrator(
    private val model: String,
    // null — for local servers without authorization (llama-server, etc.).
    private val apiKey: String?,
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val maxTokens: Int = 16_000,
    requestTimeoutSeconds: Long = 300,
    maxRetries: Int = 2,
) : HttpApiOrchestrator("openai-api", requestTimeoutSeconds, maxRetries) {

    override fun complete(prompt: String, schema: JsonObject?): String {
        val body = json.encodeToString(
            ChatCompletionRequest.serializer(),
            ChatCompletionRequest(
                model = model,
                maxTokens = maxTokens,
                messages = listOf(ChatMessage(role = "user", content = prompt)),
                // Structured output: the server enforces the reply shape (llama-server — via grammar).
                responseFormat = schema?.let {
                    ResponseFormat(type = "json_schema", jsonSchema = JsonSchemaSpec(name = "reply", strict = true, schema = it))
                },
            ),
        )
        val headers = buildMap {
            apiKey?.let { put("Authorization", "Bearer $it") }
        }
        val responseBody = postJsonWithRetry(
            url = "$baseUrl/chat/completions",
            headers = headers,
            body = body,
        )
        return extractText(json.decodeFromString(ChatCompletionResponse.serializer(), responseBody))
    }

    private fun extractText(response: ChatCompletionResponse): String {
        val choice = response.choices.firstOrNull()
            ?: throw BackendError("OpenAI API вернул ответ без choices")
        if (choice.finishReason == "length") {
            logger.warn { "[openai-api] response truncated at max_tokens=$maxTokens — consider raising the limit" }
        }
        val text = choice.message?.content?.trim().orEmpty()
        if (text.isEmpty()) throw BackendError("OpenAI API вернул пустой ответ (finish_reason=${choice.finishReason})")
        return text
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://api.openai.com/v1"
    }
}

@Serializable
private data class ChatCompletionRequest(
    val model: String,
    @SerialName("max_tokens") val maxTokens: Int,
    val messages: List<ChatMessage>,
    @SerialName("response_format") val responseFormat: ResponseFormat? = null,
)

@Serializable
private data class ResponseFormat(
    val type: String,
    @SerialName("json_schema") val jsonSchema: JsonSchemaSpec,
)

@Serializable
private data class JsonSchemaSpec(
    val name: String,
    val strict: Boolean,
    val schema: JsonObject,
)

@Serializable
private data class ChatMessage(
    val role: String,
    val content: String,
)

@Serializable
private data class ChatCompletionResponse(
    val choices: List<Choice> = emptyList(),
)

@Serializable
private data class Choice(
    val message: ResponseMessage? = null,
    @SerialName("finish_reason") val finishReason: String? = null,
)

@Serializable
private data class ResponseMessage(
    val content: String? = null,
)
