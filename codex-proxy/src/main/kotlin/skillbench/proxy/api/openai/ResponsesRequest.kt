package skillbench.proxy.api.openai

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import skillbench.proxy.api.*

@Serializable
internal data class ResponsesRequest(
    val model: String,
    val input: TextOr<List<InputItem>>,
    val instructions: String? = null,
    val tools: List<ResponseTool> = emptyList(),
    @SerialName("tool_choice") val toolChoice: TextOr<ResponseTool>? = null,
    @SerialName("parallel_tool_calls") val parallelToolCalls: Boolean? = null,
    val text: JsonObject? = null,
    @SerialName("previous_response_id") val previousResponseId: String? = null,
    val stream: Boolean = false,
) : ProviderRequest {
    override fun separateAttachments(files: AttachmentCollector): ResponsesRequest {
        if (input is TextOr.Text) {
            return copy(input = TextOr.Text(files.text(0, input.text, tool = false)))
        }
        var index = 0
        return copy(input = TextOr.Value((input as TextOr.Value).value.map { item ->
            if (item.isInstruction()) {
                item
            } else {
                val position = index++
                when {
                    item.type == "function_call_output" -> item.copy(output = item.output?.separate(files, position, true))
                    item.role == "user" -> item.copy(content = item.content?.separate(files, position, false))
                    else -> item
                }
            }
        }))
    }

    override fun prepare(sessionId: String?): ApiRequest {
        require(previousResponseId == null) { "Send full input history instead of previous_response_id" }
        val items = when (input) {
            is TextOr.Text -> {
                require(input.text.isNotBlank()) { "Missing or invalid input" }
                listOf(InputItem(role = "user", content = input))
            }
            is TextOr.Value -> input.value
        }
        require(items.isNotEmpty()) { "Missing or invalid input" }
        val (rules, history) = items.partition(InputItem::isInstruction)
        val system = buildList {
            instructions?.let { add(it) }
            for (message in rules) {
                val content = requireNotNull(message.content) { "Missing instruction content" }
                add(content.instructionText { it.text })
            }
        }
        val settings = Settings(tools, toolChoice, parallelToolCalls, text)
        val developer = developerInstructions(system, wireJson.encodeToString(settings), tools)
        val payload = Prompt(if (input is TextOr.Text) input else TextOr.Value(history))
        val choice = (toolChoice as? TextOr.Value)?.value
        val mode = choice?.type ?: (toolChoice as? TextOr.Text)?.text
        return prepareRequest(
            model, stream, wireJson.encodeToString(payload), developer,
            messageCount = history.size,
            promptPreview = history.lastOrNull()?.preview() ?: "[no user text]",
            conversation = sessionId?.let { conversation(it, developer, history) },
            tools = tools.map { it.name },
            toolsDisabled = mode == "none",
            toolRequired = mode == "required" || mode == "function",
            forcedName = choice?.name,
        )
    }

    private fun conversation(
        sessionId: String,
        developer: Instructions,
        history: List<InputItem>,
    ): ConversationHistory<InputItem> {
        return ConversationHistory(
            sessionId, "responses", model, developer, history,
            userText = InputItem::userText,
            canonical = { wireJson.encodeToString(it.normalized()) },
            assistant = { result ->
                buildList {
                    if (result.text.isNotEmpty()) {
                        add(InputItem(role = "assistant", content = TextOr.Text(result.text)))
                    }
                    result.calls.forEach {
                        add(InputItem(type = "function_call", callId = it.id, name = it.name, arguments = it.input.toString()))
                    }
                }
            },
            toolResults = { item ->
                if (item.type == "function_call_output") listOfNotNull(item.callId) else emptyList()
            },
            encodeDelta = { delta, ids -> wireJson.encodeToString(Prompt(TextOr.Value(delta), ids)) },
        )
    }

    @Serializable
    private data class Prompt(
        val input: TextOr<List<InputItem>>,
        @SerialName("previous_call_ids") val previousCallIds: List<String> = emptyList(),
    )

    @Serializable
    private data class Settings(
        val tools: List<ResponseTool> = emptyList(),
        @SerialName("tool_choice") val toolChoice: TextOr<ResponseTool>? = null,
        @SerialName("parallel_tool_calls") val parallelToolCalls: Boolean? = null,
        val text: JsonObject? = null,
    )
}

@Serializable
internal data class ResponseTool(
    val type: String,
    val name: String,
    val description: String? = null,
    val parameters: JsonObject? = null,
    val strict: Boolean? = null,
)

@Serializable
internal data class InputItem(
    val type: String? = null,
    val id: String? = null,
    val role: String? = null,
    val content: TextOr<List<InputPart>>? = null,
    val name: String? = null,
    @SerialName("call_id") val callId: String? = null,
    val arguments: String? = null,
    val output: TextOr<List<InputPart>>? = null,
    val status: String? = null,
    val summary: List<InputPart>? = null,
    @SerialName("encrypted_content") val encryptedContent: String? = null,
)

@Serializable
internal data class InputPart(
    val type: String,
    val text: String? = null,
    @SerialName("image_url") val imageUrl: String? = null,
    val detail: String? = null,
    val filename: String? = null,
    @SerialName("file_data") val fileData: String? = null,
    @SerialName("file_id") val fileId: String? = null,
    val annotations: List<JsonObject>? = null,
)

private fun InputItem.userText(): String? {
    if (role != "user" || (type != null && type != "message")) {
        return null
    }
    return content.textPreview {
        if (it.type == "input_text" || it.type == "text") it.text else null
    }.ifEmpty { null }
}

private fun InputItem.preview(): String = when {
    type == "function_call_output" -> "[tool result]"
    role == "user" -> userText() ?: "[no text]"
    else -> "[no user text]"
}

private fun InputItem.normalized(): InputItem {
    if (type == "function_call") {
        return copy(id = null, status = null, arguments = arguments?.let(::canonicalArguments))
    }
    if (role == null || (type != null && type != "message")) {
        return this
    }
    val part = (content as? TextOr.Value)?.value?.singleOrNull()
    val value = if (part?.text != null && part.type in listOf("input_text", "output_text")) {
        TextOr.Text(part.text)
    } else {
        content
    }
    return copy(type = "message", id = null, status = null, content = value)
}

private fun InputItem.isInstruction() =
    (type == null || type == "message") && (role == "system" || role == "developer")

private fun TextOr<List<InputPart>>.separate(
    files: AttachmentCollector,
    index: Int,
    tool: Boolean,
): TextOr<List<InputPart>> = when (this) {
    is TextOr.Text -> TextOr.Text(files.text(index, text, tool))
    is TextOr.Value -> TextOr.Value(value.map { part ->
        when (part.type) {
            "input_image" -> InputPart("input_text", files.image(index, requireNotNull(part.imageUrl) { "Missing image URL" }))
            "input_file" -> {
                val data = requireNotNull(part.fileData) { "Send file_data instead of a remote file_id" }
                InputPart("input_text", files.file(index, data, part.filename))
            }
            else -> part.copy(text = part.text?.let { files.text(index, it, tool) })
        }
    })
}
