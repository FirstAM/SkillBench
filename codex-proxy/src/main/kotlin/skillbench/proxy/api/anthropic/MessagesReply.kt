package skillbench.proxy.api.anthropic

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import skillbench.proxy.api.*
import skillbench.proxy.domain.CompletionResult

@Serializable
internal data class AnthropicResponse(
    val id: String,
    val type: String,
    val role: String,
    val model: String,
    val content: List<ContentBlock>,
    @SerialName("stop_reason") val stopReason: String?,
    @SerialName("stop_sequence") val stopSequence: String?,
    val usage: Usage,
)

@Serializable
internal data class Usage(
    @SerialName("input_tokens") val inputTokens: Long,
    @SerialName("output_tokens") val outputTokens: Long,
    @SerialName("cache_read_input_tokens") val cacheRead: Long,
    @SerialName("cache_creation_input_tokens") val cacheCreation: Long,
)

internal fun CompletionResult.assistantBlocks() = buildList<ContentBlock.Assistant> {
    if (text.isNotEmpty()) {
        add(ContentBlock.Text(text))
    }
    for (call in calls) {
        add(ContentBlock.ToolUse(call.id, call.name, call.input))
    }
}

internal class MessagesReply(model: String, answer: CompletionResult) : Reply<AnthropicResponse> {
    private val blocks = answer.assistantBlocks()
    private val stop = if (answer.calls.isEmpty()) "end_turn" else "tool_use"
    override val body = AnthropicResponse(
        id = id("msg_"),
        type = "message",
        role = "assistant",
        model = model,
        content = blocks,
        stopReason = stop,
        stopSequence = null,
        usage = answer.usage?.let {
            Usage(
                inputTokens = (it.inputTokens - it.cachedInputTokens - it.cacheWriteInputTokens).coerceAtLeast(0),
                outputTokens = it.outputTokens,
                cacheRead = it.cachedInputTokens,
                cacheCreation = it.cacheWriteInputTokens,
            )
        } ?: Usage(0, 0, 0, 0),
    )

    override fun events() = sequence {
        val start = body.copy(content = emptyList(), stopReason = null, usage = body.usage.copy(outputTokens = 0))
        yield(MessageEvent("message_start", message = start).encode())
        for ((index, block) in blocks.withIndex()) {
            val initial: ContentBlock
            val delta: Delta
            when (block) {
                is ContentBlock.Text -> {
                    initial = block.copy(text = "")
                    delta = Delta.Text(block.text)
                }
                is ContentBlock.ToolUse -> {
                    initial = block.copy(input = JsonObject(emptyMap()))
                    delta = Delta.Input(block.input.toString())
                }
            }
            yield(MessageEvent("content_block_start", index, contentBlock = initial).encode())
            yield(MessageEvent("content_block_delta", index, delta = delta).encode())
            yield(MessageEvent("content_block_stop", index).encode())
        }
        val finish = MessageDelta("message_delta", Stop(stop, null), body.usage)
        yield(event(finish, finish.type))
        yield(MessageEvent("message_stop").encode())
    }
}

@Serializable
private data class MessageEvent(
    val type: String,
    val index: Int? = null,
    val message: AnthropicResponse? = null,
    @SerialName("content_block") val contentBlock: ContentBlock? = null,
    val delta: Delta? = null,
) {
    fun encode() = event(this, type)
}

@Serializable
private sealed interface Delta {
    @Serializable
    @SerialName("text_delta")
    data class Text(val text: String) : Delta

    @Serializable
    @SerialName("input_json_delta")
    data class Input(@SerialName("partial_json") val partialJson: String) : Delta
}

@Serializable
private data class MessageDelta(val type: String, val delta: Stop, val usage: Usage)

@Serializable
private data class Stop(
    @SerialName("stop_reason") val stopReason: String,
    @SerialName("stop_sequence") val stopSequence: String?,
)
