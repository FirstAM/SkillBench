package skillbench.proxy.application

import skillbench.proxy.domain.TokenUsage

internal fun interface UsageStore {
    fun add(sessionKey: String, usage: TokenUsage)
}
