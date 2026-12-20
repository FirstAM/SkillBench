package skillbench.proxy.domain

import kotlinx.serialization.Serializable

// Cache and reasoning counts are breakdowns, not additional tokens.
@Serializable
internal data class TokenUsage(
    val inputTokens: Long,
    val outputTokens: Long,
    val cachedInputTokens: Long = 0,
    val reasoningOutputTokens: Long = 0,
    val cacheWriteInputTokens: Long = 0,
    val totalTokens: Long = inputTokens + outputTokens,
) {
    operator fun plus(other: TokenUsage) = TokenUsage(
        inputTokens + other.inputTokens,
        outputTokens + other.outputTokens,
        cachedInputTokens + other.cachedInputTokens,
        reasoningOutputTokens + other.reasoningOutputTokens,
        cacheWriteInputTokens + other.cacheWriteInputTokens,
        totalTokens + other.totalTokens,
    )

    fun since(previous: TokenUsage): TokenUsage? {
        if (inputTokens < previous.inputTokens || outputTokens < previous.outputTokens ||
            cachedInputTokens < previous.cachedInputTokens || reasoningOutputTokens < previous.reasoningOutputTokens ||
            cacheWriteInputTokens < previous.cacheWriteInputTokens || totalTokens < previous.totalTokens
        ) {
            return null
        }
        return TokenUsage(
            inputTokens - previous.inputTokens,
            outputTokens - previous.outputTokens,
            cachedInputTokens - previous.cachedInputTokens,
            reasoningOutputTokens - previous.reasoningOutputTokens,
            cacheWriteInputTokens - previous.cacheWriteInputTokens,
            totalTokens - previous.totalTokens,
        )
    }
}
