package skillbench.proxy.api.openai

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import skillbench.proxy.api.*
import skillbench.proxy.domain.CompletionResult
import java.time.Instant

@Serializable
internal data class ChatCompletion(
    val id: String,
    @SerialName("object") val kind: String,
    val created: Long,
    val model: String,
    val choices: List<ChatChoice>,
    val usage: ChatUsage?,
)

@Serializable
internal data class ChatUsage(
    @SerialName("prompt_tokens") val promptTokens: Long,
    @SerialName("completion_tokens") val completionTokens: Long,
    @SerialName("total_tokens") val totalTokens: Long,
    @SerialName("prompt_tokens_details") val promptDetails: InputTokenDetails,
    @SerialName("completion_tokens_details") val completionDetails: OutputTokenDetails,
)

@Serializable
internal data class ChatChoice(
    val index: Int,
    @SerialName("finish_reason") val finishReason: String?,
    val message: AssistantMessage? = null,
    val delta: ChatDelta? = null,
)

@Serializable
internal data class AssistantMessage(
    val role: String,
    val content: String?,
    @SerialName("tool_calls") val toolCalls: List<ChatToolCall> = emptyList(),
)

@Serializable
internal data class ChatDelta(
    val role: String? = null,
    val content: String? = null,
    @SerialName("tool_calls") val toolCalls: List<ChatToolCall> = emptyList(),
)

internal fun CompletionResult.chatCalls() = calls.map {
    ChatToolCall(it.id, "function", FunctionCall(it.name, it.input.toString()))
}

internal class ChatReply(
    model: String,
    private val answer: CompletionResult,
    private val includeUsage: Boolean = false,
) : Reply<ChatCompletion> {
    private val calls = answer.chatCalls()
    private val reason = if (calls.isEmpty()) "stop" else "tool_calls"
    private val message = AssistantMessage("assistant", answer.text.ifEmpty { null }, calls)

    override val body = ChatCompletion(
        id = id("chatcmpl-"),
        kind = "chat.completion",
        created = Instant.now().epochSecond,
        model = model,
        choices = listOf(ChatChoice(0, reason, message = message)),
        usage = answer.usage?.let {
            ChatUsage(it.inputTokens, it.outputTokens, it.totalTokens,
                InputTokenDetails(it.cachedInputTokens), OutputTokenDetails(it.reasoningOutputTokens))
        },
    )

    private fun chunk(delta: ChatDelta, finish: String? = null): StreamEvent {
        val choice = ChatChoice(0, finish, delta = delta)
        return event(body.copy(kind = "chat.completion.chunk", choices = listOf(choice), usage = null))
    }

    override fun events() = sequence {
        yield(chunk(ChatDelta(role = "assistant")))
        if (answer.text.isNotEmpty()) {
            yield(chunk(ChatDelta(content = answer.text)))
        }
        for ((index, call) in calls.withIndex()) {
            yield(chunk(ChatDelta(toolCalls = listOf(call.copy(index = index)))))
        }
        yield(chunk(ChatDelta(), reason))
        if (includeUsage) {
            yield(event(body.copy(kind = "chat.completion.chunk", choices = emptyList())))
        }
        yield(StreamEvent("[DONE]"))
    }
}
