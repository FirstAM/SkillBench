package skillbench.proxy

import kotlinx.serialization.json.*
import java.util.UUID

internal fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
internal fun id(prefix: String) = prefix + UUID.randomUUID().toString().replace("-", "")

data class ToolCall(val name: String, val input: JsonObject, val id: String = id("call_"))
data class Answer(val text: String, val calls: List<ToolCall> = emptyList())

// Each request represents one assistant turn. The harness owns tool execution and history.
class Turn(endpoint: Endpoint, body: JsonObject) {
    val model = requireNotNull(body.string("model")) { "Missing model" }
    val stream = body["stream"] == JsonPrimitive(true)
    private val tools = (body["tools"] ?: JsonArray(emptyList())).jsonArray.map { tool ->
        val definition = tool.jsonObject
        val function = definition["function"]?.jsonObject ?: definition
        requireNotNull(function.string("name")) { "Only named tools are supported" }
    }
    val toolCount: Int get() = tools.size
    private val choice = body["tool_choice"]
    private val mode = (choice as? JsonObject)?.string("type") ?: body.string("tool_choice")
    private val forcedName = (choice as? JsonObject)?.let { (it["function"]?.jsonObject ?: it).string("name") }
    private val allowed = tools.filter { mode != "none" && (forcedName == null || it == forcedName) }
    private val required = mode in listOf("required", "any", "function", "tool")
    val prompt: String

    init {
        require(model.isNotBlank() && !model.startsWith("-") && model.none { it.isWhitespace() }) { "Invalid model" }
        require(!required || allowed.isNotEmpty()) { "Requested tool is unavailable" }
        require(body["previous_response_id"] == null || body["previous_response_id"] == JsonNull) {
            "Send full input history instead of previous_response_id"
        }
        val history = if (endpoint == Endpoint.RESPONSES) "input" else "messages"
        val input = body[history]
        require((input is JsonArray && input.isNotEmpty() && input.all { it is JsonObject }) ||
            (history == "input" && !body.string(history).isNullOrBlank())) { "Missing or invalid $history" }
        // Keep native content blocks, tool IDs and results intact across turns.
        val payload = JsonObject(body.filterKeys { it in payloadKeys })
        prompt = """
            Simulate exactly one assistant turn of the supplied API request.
            Follow its system instructions and conversation. Never run tools yourself.
            Request external tools only via calls, with arguments encoded as a JSON object string.
            Respect tool_choice. When a tool is needed, stop and wait for its result.
            Otherwise return the final answer in text with calls empty. Honor requested output formats in text.
            $payload
        """.trimIndent()
    }

    val schema: JsonObject get() {
        val names = if (allowed.isEmpty()) "" else ""","enum":${JsonArray(allowed.map(::JsonPrimitive))}"""
        return Json.parseToJsonElement("""
            {"type":"object","additionalProperties":false,"required":["text","calls"],"properties":{
              "text":{"type":"string"},
              "calls":{"type":"array","items":{"type":"object","additionalProperties":false,
                "required":["name","arguments"],"properties":{
                  "name":{"type":"string"$names},"arguments":{"type":"string"}
                }}}
            }}
        """).jsonObject
    }

    fun decode(raw: String): Answer {
        try {
            val obj = Json.parseToJsonElement(raw).jsonObject
            val text = requireNotNull(obj.string("text"))
            val calls = obj.getValue("calls").jsonArray.map {
                val name = requireNotNull(it.jsonObject.string("name"))
                require(name in allowed)
                val arguments = requireNotNull(it.jsonObject.string("arguments"))
                ToolCall(name, Json.parseToJsonElement(arguments).jsonObject)
            }
            require(calls.isNotEmpty() || (!required && text.isNotBlank()))
            return Answer(text, calls)
        } catch (_: IllegalArgumentException) {
            throw CodexFailure("Invalid structured response from Codex")
        } catch (_: NoSuchElementException) {
            throw CodexFailure("Missing calls in Codex response")
        }
    }

    private companion object {
        val payloadKeys = setOf("system", "instructions", "messages", "input", "tools", "tool_choice",
            "parallel_tool_calls", "response_format", "output_format", "output_config", "text")
    }
}
