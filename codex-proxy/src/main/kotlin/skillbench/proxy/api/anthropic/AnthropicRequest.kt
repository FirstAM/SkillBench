package skillbench.proxy.api.anthropic

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import skillbench.proxy.api.*

@Serializable
internal data class AnthropicRequest(
    val model: String,
    val messages: List<Message>,
    val system: Content? = null,
    val tools: List<Tool> = emptyList(),
    @SerialName("tool_choice") val toolChoice: TextOr<ToolChoice>? = null,
    @SerialName("output_config") val outputConfig: JsonObject? = null,
    @SerialName("output_format") val outputFormat: JsonObject? = null,
    @SerialName("max_tokens") val maxTokens: Int? = null,
    val stream: Boolean = false,
) : ProviderRequest {
    override fun prepare(sessionId: String?): ApiRequest {
        require(messages.isNotEmpty()) { "Missing or invalid messages" }
        val rules = system?.instructionText { (it as? ContentBlock.Text)?.text }
        val settings = Settings(tools.map { it.copy(cacheControl = null) }, toolChoice, outputConfig, outputFormat)
        val instructions = developerInstructions(listOfNotNull(rules), wireJson.encodeToString(settings), settings.tools)
        val choice = (toolChoice as? TextOr.Value)?.value
        val mode = choice?.type ?: (toolChoice as? TextOr.Text)?.text
        return prepareRequest(
            model, stream, wireJson.encodeToString(Prompt(messages)), instructions,
            messageCount = messages.size,
            promptPreview = messages.last().preview(),
            conversation = sessionId?.let { conversation(it, instructions) },
            tools = tools.map { it.name },
            toolsDisabled = mode == "none",
            toolRequired = mode == "any" || mode == "tool",
            forcedName = choice?.name,
        )
    }

    private fun conversation(sessionId: String, instructions: Instructions): ConversationHistory<Message> {
        return ConversationHistory(
            sessionId, "messages", model, instructions, messages,
            userText = Message::userText,
            canonical = { wireJson.encodeToString(it.copy(content = it.content.withoutCacheHints())) },
            assistant = { result ->
                listOf(Message("assistant", TextOr.Value(result.assistantBlocks())))
            },
            toolResults = { message ->
                val blocks = (message.content as? TextOr.Value)?.value.orEmpty()
                blocks.filterIsInstance<ContentBlock.ToolResult>().map { it.toolUseId }
            },
            encodeDelta = { delta, ids -> wireJson.encodeToString(Prompt(delta, ids)) },
        )
    }

    @Serializable
    private data class Prompt(
        val messages: List<Message>,
        @SerialName("previous_call_ids") val previousCallIds: List<String> = emptyList(),
    )

    @Serializable
    private data class Settings(
        val tools: List<Tool> = emptyList(),
        @SerialName("tool_choice") val toolChoice: TextOr<ToolChoice>? = null,
        @SerialName("output_config") val outputConfig: JsonObject? = null,
        @SerialName("output_format") val outputFormat: JsonObject? = null,
    )
}

@Serializable
internal data class Tool(
    val name: String,
    val description: String? = null,
    @SerialName("input_schema") val inputSchema: JsonObject? = null,
    val type: String? = null,
    val strict: Boolean? = null,
    @SerialName("cache_control") val cacheControl: JsonObject? = null,
    @SerialName("defer_loading") val deferLoading: Boolean? = null,
)

@Serializable
internal data class ToolChoice(
    val type: String,
    val name: String? = null,
    @SerialName("disable_parallel_tool_use") val disableParallelToolUse: Boolean? = null,
)

internal typealias Content = TextOr<List<ContentBlock>>

@Serializable
internal data class Message(val role: String, val content: Content)

@Serializable
internal sealed interface ContentBlock {
    @Serializable
    sealed interface Assistant : ContentBlock

    @Serializable
    @SerialName("text")
    data class Text(
        val text: String,
        @SerialName("cache_control") val cacheControl: JsonObject? = null,
    ) : Assistant

    @Serializable
    @SerialName("tool_use")
    data class ToolUse(val id: String, val name: String, val input: JsonObject) : Assistant

    @Serializable
    @SerialName("tool_result")
    data class ToolResult(
        @SerialName("tool_use_id") val toolUseId: String,
        val content: Content? = null,
        @SerialName("is_error") val isError: Boolean? = null,
        @SerialName("cache_control") val cacheControl: JsonObject? = null,
    ) : ContentBlock

    @Serializable
    @SerialName("thinking")
    data class Thinking(val thinking: String, val signature: String? = null) : ContentBlock

    @Serializable
    @SerialName("redacted_thinking")
    data class RedactedThinking(val data: String) : ContentBlock

    @Serializable
    @SerialName("tool_reference")
    data class ToolReference(@SerialName("tool_name") val toolName: String) : ContentBlock

    @Serializable
    @SerialName("image")
    data class Image(val source: JsonObject) : ContentBlock
}

private fun Message.userText(): String? {
    if (role != "user") {
        return null
    }
    return content.textPreview { (it as? ContentBlock.Text)?.text }.ifEmpty { null }
}

private fun Message.preview(): String {
    val text = userText()
    if (text != null) {
        return text
    }
    val blocks = (content as? TextOr.Value)?.value.orEmpty()
    return when {
        role != "user" -> "[no user text]"
        blocks.any { it is ContentBlock.ToolResult } -> "[tool result]"
        blocks.any { it is ContentBlock.Image } -> "[image]"
        else -> "[no text]"
    }
}

// Claude Code moves cache markers and alternates between plain text and a single text block.
private fun Content.withoutCacheHints(): Content {
    if (this is TextOr.Text) {
        return this
    }
    val blocks = (this as TextOr.Value).value
    val text = blocks.singleOrNull() as? ContentBlock.Text
    if (text != null) {
        return TextOr.Text(text.text)
    }
    return TextOr.Value(blocks.map { block ->
        when (block) {
            is ContentBlock.Text -> block.copy(cacheControl = null)
            is ContentBlock.ToolResult -> block.copy(cacheControl = null, content = block.content?.withoutCacheHints())
            else -> block
        }
    })
}
