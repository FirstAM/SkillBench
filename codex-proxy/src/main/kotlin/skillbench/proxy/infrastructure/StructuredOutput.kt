package skillbench.proxy.infrastructure

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import skillbench.proxy.domain.CodexFailure
import skillbench.proxy.domain.CompletionRequest
import skillbench.proxy.domain.CompletionResult
import skillbench.proxy.domain.ToolCall

// Both Codex backends use the same schema. The harness executes each requested tool.
internal object StructuredOutput {
    @Serializable
    private data class Response(val text: String, val calls: List<Call>? = null)

    @Serializable
    private data class Call(val name: String, val arguments: String)

    private val json = Json { ignoreUnknownKeys = true }
    private val stringType = buildJsonObject { put("type", "string") }

    fun schema(request: CompletionRequest): JsonObject {
        val name = buildJsonObject {
            put("type", "string")
            if (request.allowedTools.isNotEmpty()) {
                put("enum", JsonArray(request.allowedTools.map(::JsonPrimitive)))
            }
        }
        val calls = buildJsonObject {
            put("type", "array")
            put("items", requiredObject("name" to name, "arguments" to stringType))
        }
        return requiredObject("text" to stringType, "calls" to calls)
    }

    private fun requiredObject(vararg fields: Pair<String, JsonObject>) = buildJsonObject {
        put("type", "object")
        put("additionalProperties", false)
        put("required", JsonArray(fields.map { JsonPrimitive(it.first) }))
        put("properties", JsonObject(fields.toMap()))
    }

    fun decode(request: CompletionRequest, raw: String): CompletionResult {
        try {
            val response = json.decodeFromString<Response>(raw)
            val calls = response.calls
                ?: throw CodexFailure("Missing calls in Codex response")
            require(calls.isNotEmpty() || (!request.toolRequired && response.text.isNotBlank()))
            val tools = calls.map { call ->
                require(call.name in request.allowedTools)
                ToolCall(call.name, json.parseToJsonElement(call.arguments).jsonObject)
            }
            return CompletionResult(response.text, tools)
        } catch (_: IllegalArgumentException) {
            throw CodexFailure("Invalid structured response from Codex")
        }
    }
}
