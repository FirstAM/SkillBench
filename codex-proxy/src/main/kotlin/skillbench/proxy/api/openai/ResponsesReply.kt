package skillbench.proxy.api.openai

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import skillbench.proxy.api.Reply
import skillbench.proxy.api.event
import skillbench.proxy.api.id
import skillbench.proxy.domain.CompletionResult
import java.time.Instant

@Serializable
internal data class OpenAiResponse(
    val id: String,
    @SerialName("object") val kind: String,
    val model: String,
    @SerialName("created_at") val createdAt: Long,
    val status: String,
    val output: List<OutputItem>,
    val usage: ResponseUsage? = null,
)

@Serializable
internal data class ResponseUsage(
    @SerialName("input_tokens") val inputTokens: Long,
    @SerialName("output_tokens") val outputTokens: Long,
    @SerialName("total_tokens") val totalTokens: Long,
    @SerialName("input_tokens_details") val inputDetails: InputTokenDetails,
    @SerialName("output_tokens_details") val outputDetails: OutputTokenDetails,
)

@Serializable
internal sealed interface OutputItem {
    val id: String

    @Serializable
    @SerialName("message")
    data class Message(
        override val id: String,
        val role: String,
        val status: String,
        val content: List<OutputText>,
    ) : OutputItem

    @Serializable
    @SerialName("function_call")
    data class Call(
        override val id: String,
        val name: String,
        @SerialName("call_id") val callId: String,
        val arguments: String,
        val status: String,
    ) : OutputItem
}

@Serializable
internal data class OutputText(val type: String, val text: String, val annotations: List<JsonObject>)

internal class ResponsesReply(model: String, answer: CompletionResult) : Reply<OpenAiResponse> {
    private val output = buildList {
        if (answer.text.isNotEmpty()) {
            val part = OutputText("output_text", answer.text, emptyList())
            add(OutputItem.Message(id("msg_"), "assistant", "completed", listOf(part)))
        }
        for (call in answer.calls) {
            add(OutputItem.Call(id("fc_"), call.name, call.id, call.input.toString(), "completed"))
        }
    }

    override val body = OpenAiResponse(
        id = id("resp_"),
        kind = "response",
        model = model,
        createdAt = Instant.now().epochSecond,
        status = "completed",
        output = output,
        usage = answer.usage?.let {
            ResponseUsage(it.inputTokens, it.outputTokens, it.totalTokens,
                InputTokenDetails(it.cachedInputTokens), OutputTokenDetails(it.reasoningOutputTokens))
        },
    )

    override fun events() = sequence {
        val start = body.copy(status = "in_progress", output = emptyList(), usage = null)
        yield(ResponseEvent("response.created", response = start))
        yield(ResponseEvent("response.in_progress", response = start))
        for ((index, item) in output.withIndex()) {
            val initial = when (item) {
                is OutputItem.Call -> item.copy(status = "in_progress", arguments = "")
                is OutputItem.Message -> item.copy(status = "in_progress", content = emptyList())
            }
            yield(ResponseEvent("response.output_item.added", index, item = initial))
            when (item) {
                is OutputItem.Call -> yieldAll(callEvents(index, item))
                is OutputItem.Message -> yieldAll(textEvents(index, item))
            }
            yield(ResponseEvent("response.output_item.done", index, item = item))
        }
        yield(ResponseEvent("response.completed", response = body))
    }.mapIndexed { index, value -> event(value.copy(sequenceNumber = index), value.type) }

    private fun callEvents(index: Int, call: OutputItem.Call) = sequence {
        val args = call.arguments
        yield(ResponseEvent("response.function_call_arguments.delta", index, call.id, delta = args))
        yield(ResponseEvent("response.function_call_arguments.done", index, call.id, arguments = args))
    }

    private fun textEvents(index: Int, message: OutputItem.Message) = sequence {
        val part = message.content.single()
        yield(ResponseEvent("response.content_part.added", index, message.id, 0, part = part.copy(text = "")))
        yield(ResponseEvent("response.output_text.delta", index, message.id, 0, delta = part.text))
        yield(ResponseEvent("response.output_text.done", index, message.id, 0, text = part.text))
        yield(ResponseEvent("response.content_part.done", index, message.id, 0, part = part))
    }
}

@Serializable
private data class ResponseEvent(
    val type: String,
    @SerialName("output_index") val outputIndex: Int? = null,
    @SerialName("item_id") val itemId: String? = null,
    @SerialName("content_index") val contentIndex: Int? = null,
    val response: OpenAiResponse? = null,
    val item: OutputItem? = null,
    val part: OutputText? = null,
    val delta: String? = null,
    val text: String? = null,
    val arguments: String? = null,
    @SerialName("sequence_number") val sequenceNumber: Int? = null,
)
