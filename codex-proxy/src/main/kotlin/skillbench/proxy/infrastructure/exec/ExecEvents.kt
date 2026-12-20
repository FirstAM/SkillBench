package skillbench.proxy.infrastructure.exec

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import skillbench.proxy.domain.TokenUsage
import java.io.File

internal object ExecEvents {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class Event(val type: String, val usage: Usage? = null)

    @Serializable
    private data class Usage(
        @SerialName("input_tokens") val input: Long,
        @SerialName("output_tokens") val output: Long,
        @SerialName("cached_input_tokens") val cached: Long = 0,
        @SerialName("reasoning_output_tokens") val reasoning: Long = 0,
        @SerialName("cache_write_input_tokens") val written: Long = 0,
    )

    fun usage(events: File): TokenUsage? = events.useLines { lines ->
        lines.mapNotNull { line ->
            val event = try {
                json.decodeFromString<Event>(line)
            } catch (_: IllegalArgumentException) {
                return@mapNotNull null
            }
            val usage = event.usage
                ?: return@mapNotNull null
            if (event.type == "turn.completed") {
                TokenUsage(usage.input, usage.output, usage.cached, usage.reasoning, usage.written)
            } else {
                null
            }
        }.lastOrNull()
    }
}
