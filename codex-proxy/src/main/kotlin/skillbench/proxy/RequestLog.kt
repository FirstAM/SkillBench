package skillbench.proxy

import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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

    fun received(turn: Turn) {
        info("$prefix → $route model=${label(turn.model)} prompt=${turn.prompt.length} chars " +
            "tools=${turn.toolCount} stream=${turn.stream}")
        if (debug) {
            info("$prefix [DEBUG] prompt=${JsonPrimitive(turn.prompt)}")
        }
    }

    fun completed(answer: Answer, body: JsonObject) {
        info("$prefix ← 200 OK duration=${started.elapsedNow().inWholeMilliseconds}ms response=${answer.text.length} chars")
        for (call in answer.calls) {
            info("$prefix tool_call=${label(call.name)}")
        }
        if (debug) {
            info("$prefix [DEBUG] response=$body")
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
