package skillbench.proxy.api.openai

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import skillbench.proxy.api.*

@Serializable
internal data class ChatRequest(
    val model: String,
    val messages: List<ChatMessage>,
    val tools: List<ChatTool> = emptyList(),
    @SerialName("tool_choice") val toolChoice: TextOr<ChatTool>? = null,
    @SerialName("parallel_tool_calls") val parallelToolCalls: Boolean? = null,
    @SerialName("response_format") val responseFormat: JsonObject? = null,
    @SerialName("max_tokens") val maxTokens: Int? = null,
    val stream: Boolean = false,
    @SerialName("stream_options") val streamOptions: StreamOptions? = null,
) : ProviderRequest {
    override fun separateAttachments(files: AttachmentCollector): ChatRequest {
        var index = 0
        return copy(messages = messages.map { message ->
            when (message.role) {
                "system", "developer" -> message
                "user", "tool", "function" -> {
                    val position = index++
                    message.copy(content = message.content?.separate(files, position, message.role != "user"))
                }
                else -> {
                    index++
                    message
                }
            }
        })
    }

    override fun prepare(sessionId: String?): ApiRequest {
        require(messages.isNotEmpty()) { "Missing or invalid messages" }
        val (rules, history) = messages.partition { it.role == "system" || it.role == "developer" }
        val system = rules.map { message ->
            requireNotNull(message.content) { "Missing instruction content" }.instructionText { it.text }
        }
        val settings = Settings(tools, toolChoice, parallelToolCalls, responseFormat)
        val instructions = developerInstructions(system, wireJson.encodeToString(settings), tools)
        val choice = (toolChoice as? TextOr.Value)?.value
        val mode = choice?.type ?: (toolChoice as? TextOr.Text)?.text
        return prepareRequest(
            model, stream, wireJson.encodeToString(Prompt(history)), instructions,
            messageCount = history.size,
            promptPreview = history.lastOrNull()?.preview() ?: "[no user text]",
            conversation = sessionId?.let { conversation(it, instructions, history) },
            tools = tools.map { it.function.name },
            toolsDisabled = mode == "none",
            toolRequired = mode == "required" || mode == "function",
            forcedName = choice?.function?.name,
        )
    }

    private fun conversation(
        sessionId: String,
        instructions: Instructions,
        history: List<ChatMessage>,
    ): ConversationHistory<ChatMessage> {
        return ConversationHistory(
            sessionId, "chat", model, instructions, history,
            userText = ChatMessage::userText,
            canonical = { wireJson.encodeToString(it.normalized()) },
            assistant = { result ->
                listOf(ChatMessage("assistant", TextOr.Text(result.text), toolCalls = result.chatCalls()))
            },
            toolResults = { listOfNotNull(it.toolCallId) },
            encodeDelta = { delta, ids -> wireJson.encodeToString(Prompt(delta, ids)) },
        )
    }

    @Serializable
    private data class Prompt(
        val messages: List<ChatMessage>,
        @SerialName("previous_call_ids") val previousCallIds: List<String> = emptyList(),
    )

    @Serializable
    private data class Settings(
        val tools: List<ChatTool> = emptyList(),
        @SerialName("tool_choice") val toolChoice: TextOr<ChatTool>? = null,
        @SerialName("parallel_tool_calls") val parallelToolCalls: Boolean? = null,
        @SerialName("response_format") val responseFormat: JsonObject? = null,
    )
}

@Serializable
internal data class StreamOptions(@SerialName("include_usage") val includeUsage: Boolean = false)

@Serializable
internal data class ChatMessage(
    val role: String,
    val content: TextOr<List<ChatPart>>? = null,
    val name: String? = null,
    @SerialName("tool_call_id") val toolCallId: String? = null,
    @SerialName("tool_calls") val toolCalls: List<ChatToolCall>? = null,
    @SerialName("reasoning_content") val reasoningContent: String? = null,
)

@Serializable
internal data class ChatPart(
    val type: String,
    val text: String? = null,
    @SerialName("image_url") val imageUrl: ChatImage? = null,
    val file: ChatFile? = null,
)

@Serializable
internal data class ChatImage(val url: String, val detail: String? = null)

@Serializable
internal data class ChatFile(
    val filename: String? = null,
    @SerialName("file_data") val data: String? = null,
    @SerialName("file_id") val id: String? = null,
)

@Serializable
internal data class ChatTool(val type: String, val function: FunctionDefinition)

@Serializable
internal data class FunctionDefinition(
    val name: String,
    val description: String? = null,
    val parameters: JsonObject? = null,
    val strict: Boolean? = null,
)

@Serializable
internal data class ChatToolCall(
    val id: String,
    val type: String,
    val function: FunctionCall,
    val index: Int? = null,
)

@Serializable
internal data class FunctionCall(val name: String, val arguments: String)

private fun ChatMessage.userText(): String? {
    if (role != "user") {
        return null
    }
    return content.textPreview { if (it.type == "text") it.text else null }.ifEmpty { null }
}

private fun ChatMessage.preview(): String = when (role) {
    "tool", "function" -> "[tool result]"
    "user" -> userText() ?: "[no text]"
    else -> "[no user text]"
}

private fun ChatMessage.normalized(): ChatMessage {
    val part = (content as? TextOr.Value)?.value?.singleOrNull()
    val value = when {
        part?.type == "text" && part.text != null -> TextOr.Text(part.text)
        content == null && !toolCalls.isNullOrEmpty() -> TextOr.Text("")
        else -> content
    }
    val calls = toolCalls?.map {
        val function = it.function.copy(arguments = canonicalArguments(it.function.arguments))
        it.copy(function = function, index = null)
    }
    return copy(content = value, toolCalls = calls?.ifEmpty { null })
}

private fun TextOr<List<ChatPart>>.separate(
    files: AttachmentCollector,
    index: Int,
    tool: Boolean,
): TextOr<List<ChatPart>> = when (this) {
    is TextOr.Text -> TextOr.Text(files.text(index, text, tool))
    is TextOr.Value -> TextOr.Value(value.map { part ->
        when (part.type) {
            "image_url" -> ChatPart("text", files.image(index, requireNotNull(part.imageUrl) { "Missing image URL" }.url))
            "file" -> {
                val data = requireNotNull(part.file?.data) { "Send file_data instead of a remote file_id" }
                ChatPart("text", files.file(index, data, part.file?.filename))
            }
            else -> part.copy(text = part.text?.let { files.text(index, it, tool) })
        }
    })
}
