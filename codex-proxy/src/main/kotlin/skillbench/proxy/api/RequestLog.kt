package skillbench.proxy.api

import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.JsonPrimitive
import skillbench.proxy.domain.CompletionResult
import kotlin.time.TimeSource

internal class RequestLog(
    path: String,
    private val debug: Boolean,
    private val info: (String) -> Unit,
    private val warn: (String) -> Unit,
) {
    private val started = TimeSource.Monotonic.markNow()
    private val prefix = "[proxy][${id("").take(8)}]"
    private val route = "POST ${label(path)}"

    fun received(request: ApiRequest) {
        val turn = request.completion
        val context = turn.conversation?.let { " session=${it.sessionKey.take(12)} context=${it.key.take(8)}" }.orEmpty()
        info("$prefix → $route model=${label(turn.model)} prompt=${turn.prompt.length} chars " +
            "tools=${request.toolCount} stream=${request.stream}$context")
        if (debug) {
            turn.developerInstructions?.let { info("$prefix [DEBUG] developerInstructions=${JsonPrimitive(it)}") }
            info("$prefix [DEBUG] prompt=${JsonPrimitive(turn.prompt)}")
        }
    }

    fun completed(answer: CompletionResult, body: () -> String) {
        answer.window?.let { window ->
            val thread = when {
                window.restored -> "restored"
                window.reused -> "reused"
                else -> "new"
            }
            info("$prefix thread=$thread messages=${window.sent}/${window.total} sent=${window.promptChars} chars")
        }
        answer.usage?.let {
            info("$prefix tokens=${it.totalTokens} input=${it.inputTokens} cached=${it.cachedInputTokens} " +
                "output=${it.outputTokens} reasoning=${it.reasoningOutputTokens}")
        }
        info("$prefix ← 200 OK duration=${started.elapsedNow().inWholeMilliseconds}ms response=${answer.text.length} chars")
        for (call in answer.calls) {
            info("$prefix tool_call=${label(call.name)}")
        }
        if (debug) {
            info("$prefix [DEBUG] response=${body()}")
        }
    }

    fun failed(status: HttpStatusCode, reason: String, exitCode: Int? = null) {
        val exit = exitCode?.let { " exit_code=$it" }.orEmpty()
        warn("$prefix ← $status $route duration=${started.elapsedNow().inWholeMilliseconds}ms$exit reason=${label(reason)}")
    }

    private fun label(value: String) = value.take(160).replace(controlCharacters, "?")

    private companion object {
        val controlCharacters = Regex("""[\p{Cc}\p{Zl}\p{Zp}]""")
    }
}
