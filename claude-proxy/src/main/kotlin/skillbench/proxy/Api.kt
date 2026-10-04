package skillbench.proxy

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

// Supported subset of the Anthropic Messages API. We accept system and content
// as JsonElement: clients send both a string and an array of blocks — both forms are valid.
@Serializable
data class MessagesRequest(
    val model: String,
    val messages: List<RequestMessage> = emptyList(),
    val system: JsonElement? = null,
    @SerialName("max_tokens") val maxTokens: Int? = null,
    // Structured output: {"type": "json_schema", "schema": {...}} — emulated via the prompt.
    @SerialName("output_format") val outputFormat: JsonObject? = null,
)

@Serializable
data class RequestMessage(
    val role: String,
    val content: JsonElement,
)

@Serializable
data class MessagesResponse(
    val id: String,
    val type: String = "message",
    val role: String = "assistant",
    val model: String,
    val content: List<TextBlock>,
    @SerialName("stop_reason") val stopReason: String = "end_turn",
    val usage: Usage = Usage(),
)

@Serializable
data class TextBlock(
    val type: String = "text",
    val text: String,
)

// The CLI doesn't report token stats — return zeros so we don't break clients that read usage.
@Serializable
data class Usage(
    @SerialName("input_tokens") val inputTokens: Int = 0,
    @SerialName("output_tokens") val outputTokens: Int = 0,
)

@Serializable
data class ErrorResponse(
    val type: String = "error",
    val error: ErrorBody,
)

@Serializable
data class ErrorBody(
    val type: String,
    val message: String,
)

// Flat text from string | [{type: "text", text: ...}, ...].
fun JsonElement.flattenText(): String = when (this) {
    is JsonPrimitive -> content
    is JsonArray -> joinToString("\n") { block ->
        (block as? JsonObject)?.get("text")?.jsonPrimitive?.content.orEmpty()
    }
    else -> toString()
}

// Prompt for claude --print: system + turns. A single user message is passed as-is.
fun buildPrompt(request: MessagesRequest): String = promptWithSchema(
    renderPrompt(
        system = request.system?.flattenText()?.trim().orEmpty(),
        turns = request.messages.map { it.role to it.content.flattenText() },
    ),
    request.outputFormat?.get("schema"),
)

// The CLI can't enforce structured output natively — emulate by appending the schema to the prompt.
internal fun promptWithSchema(prompt: String, schema: JsonElement?): String =
    if (schema == null) prompt
    else "$prompt\n\nReturn ONLY one valid JSON object matching this JSON Schema (no markdown, no extra text):\n$schema"

// Shared rendering of a dialog into a single text prompt (used by both contracts).
internal fun renderPrompt(system: String, turns: List<Pair<String, String>>): String {
    val single = turns.singleOrNull()?.takeIf { it.first == "user" }
    if (system.isEmpty() && single != null) return single.second

    return buildString {
        if (system.isNotEmpty()) {
            appendLine(system)
            appendLine()
        }
        turns.forEach { (role, text) ->
            if (turns.size > 1) appendLine("[$role]")
            appendLine(text)
        }
    }.trim()
}
