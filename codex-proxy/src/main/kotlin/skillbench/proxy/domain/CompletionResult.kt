package skillbench.proxy.domain

import kotlinx.serialization.json.JsonObject
import java.util.UUID

internal data class CompletionResult(
    val text: String,
    val calls: List<ToolCall> = emptyList(),
    val window: MessageWindow? = null,
    val usage: TokenUsage? = null,
)

internal data class ToolCall(
    val name: String,
    val input: JsonObject,
    val id: String = "call_" + UUID.randomUUID().toString().replace("-", ""),
)
