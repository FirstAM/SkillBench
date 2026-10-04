package skillbench.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class TokenUsage(
    val input: Int = 0,
    val output: Int = 0,
    val reasoning: Int = 0,
    @SerialName("cache_read") val cacheRead: Int = 0,
    @SerialName("cache_write") val cacheWrite: Int = 0,
) {
    val total: Int get() = input + output + reasoning
}

@Serializable
data class RunResult(
    val model: String,
    val prompt: String,
    val tokens: TokenUsage = TokenUsage(),
    val stderr: String = "",
    @SerialName("exit_code") val exitCode: Int = 0,
    @SerialName("session_id") val sessionId: String? = null,
    @SerialName("skill_name") val skillName: String? = null,
    @SerialName("final_text") val finalText: String = "",
)
