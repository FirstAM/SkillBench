package skillbench.proxy

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

// Supported subset of the OpenAI Chat Completions API.
// We accept content as JsonElement: a string or an array of parts [{type: "text", text: ...}].
@Serializable
data class ChatCompletionRequest(
    val model: String,
    val messages: List<ChatRequestMessage> = emptyList(),
    @SerialName("max_tokens") val maxTokens: Int? = null,
    // Structured output: {"type": "json_schema", "json_schema": {"schema": {...}}} — emulated via the prompt.
    @SerialName("response_format") val responseFormat: JsonObject? = null,
)

@Serializable
data class ChatRequestMessage(
    val role: String,
    val content: JsonElement? = null,
)

@Serializable
data class ChatCompletionResponse(
    val id: String,
    @SerialName("object") val objectType: String = "chat.completion",
    val created: Long,
    val model: String,
    val choices: List<ChatChoice>,
    val usage: ChatUsage = ChatUsage(),
)

@Serializable
data class ChatChoice(
    val index: Int = 0,
    val message: ChatResponseMessage,
    @SerialName("finish_reason") val finishReason: String = "stop",
)

@Serializable
data class ChatResponseMessage(
    val role: String = "assistant",
    val content: String,
)

@Serializable
data class ChatUsage(
    @SerialName("prompt_tokens") val promptTokens: Int = 0,
    @SerialName("completion_tokens") val completionTokens: Int = 0,
    @SerialName("total_tokens") val totalTokens: Int = 0,
)

// OpenAI error format: {"error": {"message", "type"}} — without an outer "type": "error".
@Serializable
data class OpenAiErrorResponse(
    val error: OpenAiErrorBody,
)

@Serializable
data class OpenAiErrorBody(
    val message: String,
    val type: String,
)

// OpenAI system turns live inside messages — we move them into the prompt header.
fun buildChatPrompt(request: ChatCompletionRequest): String {
    val (system, dialog) = request.messages.partition { it.role == "system" }
    val prompt = renderPrompt(
        system = system.joinToString("\n") { it.content?.flattenText().orEmpty() }.trim(),
        turns = dialog.map { it.role to it.content?.flattenText().orEmpty() },
    )
    val schema = request.responseFormat?.get("json_schema")?.jsonObject?.get("schema")
    return promptWithSchema(prompt, schema)
}

// --- OpenAI Responses API ---

// input — a string or an array of turns [{role, content: string | [{type: "input_text", text}]}];
// instructions — the equivalent of system.
@Serializable
data class ResponsesRequest(
    val model: String,
    val input: JsonElement? = null,
    val instructions: String? = null,
    @SerialName("max_output_tokens") val maxOutputTokens: Int? = null,
)

@Serializable
data class ResponsesResponse(
    val id: String,
    @SerialName("object") val objectType: String = "response",
    @SerialName("created_at") val createdAt: Long,
    val status: String = "completed",
    val model: String,
    val output: List<ResponseOutputMessage>,
    val usage: ResponsesUsage = ResponsesUsage(),
)

@Serializable
data class ResponseOutputMessage(
    val type: String = "message",
    val id: String,
    val status: String = "completed",
    val role: String = "assistant",
    val content: List<ResponseOutputText>,
)

@Serializable
data class ResponseOutputText(
    val type: String = "output_text",
    val text: String,
    val annotations: List<JsonElement> = emptyList(),
)

@Serializable
data class ResponsesUsage(
    @SerialName("input_tokens") val inputTokens: Int = 0,
    @SerialName("output_tokens") val outputTokens: Int = 0,
    @SerialName("total_tokens") val totalTokens: Int = 0,
)

fun buildResponsesPrompt(request: ResponsesRequest): String {
    val turns = when (val input = request.input) {
        null -> emptyList()
        is JsonPrimitive -> listOf("user" to input.content)
        is JsonArray -> input.map { element ->
            val message = element.jsonObject
            val role = message["role"]?.jsonPrimitive?.content ?: "user"
            role to (message["content"]?.flattenText().orEmpty())
        }
        else -> listOf("user" to input.toString())
    }
    val (system, dialog) = turns.partition { it.first == "system" }
    val instructions = listOfNotNull(request.instructions?.trim())
        .plus(system.map { it.second })
        .joinToString("\n")
        .trim()
    return renderPrompt(system = instructions, turns = dialog)
}
