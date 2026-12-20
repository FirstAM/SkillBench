package skillbench.proxy.api.openai

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal data class InputTokenDetails(@SerialName("cached_tokens") val cachedTokens: Long)

@Serializable
internal data class OutputTokenDetails(@SerialName("reasoning_tokens") val reasoningTokens: Long)
