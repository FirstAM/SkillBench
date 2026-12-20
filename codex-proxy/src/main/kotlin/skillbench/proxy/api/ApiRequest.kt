package skillbench.proxy.api

import kotlinx.serialization.Serializable
import skillbench.proxy.domain.CompletionRequest
import skillbench.proxy.domain.Conversation

internal interface ProviderRequest {
    fun prepare(sessionId: String? = null): ApiRequest
}

internal data class ApiRequest(val completion: CompletionRequest, val stream: Boolean, val toolCount: Int)

private val proxyInstructions = """
    Simulate exactly one assistant turn per API request. Follow the harness instructions and conversation.
    Each input contains the full history or only new messages continuing the same conversation.
    Never run tools yourself. Request external tools only via calls, with arguments encoded as a JSON object string.
    previous_call_ids lists the IDs assigned to your previous calls in order.
    Respect tool_choice. When a tool is needed, stop and wait for its result.
    Otherwise return the final answer in text with calls empty. Honor requested output formats in text.
""".trimIndent()

internal fun developerInstructions(system: List<String>, settings: String): String = buildString {
    append(proxyInstructions)
    if (system.isNotEmpty()) {
        append("\n\nHarness instructions\n")
        append(system.joinToString("\n\n"))
    }
    if (settings != "{}") {
        append("\n\nHarness request settings\n")
        append(settings)
    }
}

internal fun prepareRequest(
    model: String,
    stream: Boolean,
    payload: String,
    instructions: String,
    conversation: Conversation?,
    tools: List<String>,
    toolsDisabled: Boolean,
    toolRequired: Boolean,
    forcedName: String?,
): ApiRequest {
    val allowed = when {
        toolsDisabled -> emptyList()
        forcedName != null -> tools.filter { it == forcedName }
        else -> tools
    }
    val completion = CompletionRequest(
        model, payload, allowed, toolRequired, conversation, developerInstructions = instructions,
    )
    return ApiRequest(completion, stream, tools.size)
}

@Serializable
internal data class ErrorDetails(val type: String, val message: String)
