package skillbench.proxy.infrastructure.exec

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import skillbench.proxy.domain.TokenUsage
import java.io.File

internal object ExecEvents {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class Event(
        val type: String,
        val usage: Usage? = null,
        @SerialName("thread_id") val threadId: String? = null,
    )

    @Serializable
    private data class Usage(
        @SerialName("input_tokens") val input: Long,
        @SerialName("output_tokens") val output: Long,
        @SerialName("cached_input_tokens") val cached: Long = 0,
        @SerialName("reasoning_output_tokens") val reasoning: Long = 0,
        @SerialName("cache_write_input_tokens") val written: Long = 0,
    )

    data class Summary(val threadId: String?, val usage: TokenUsage?)

    fun read(events: File): Summary = events.useLines { lines ->
        var threadId: String? = null
        var tokens: TokenUsage? = null
        for (line in lines) {
            val event = try {
                json.decodeFromString<Event>(line)
            } catch (_: IllegalArgumentException) {
                continue
            }
            val usage = event.usage
            if (event.type == "thread.started") {
                threadId = event.threadId
            }
            if (event.type == "turn.completed" && usage != null) {
                tokens = TokenUsage(usage.input, usage.output, usage.cached, usage.reasoning, usage.written)
            }
        }
        Summary(threadId, tokens)
    }
}
