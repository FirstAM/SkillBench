package skillbench.proxy.domain

import kotlinx.serialization.Serializable

@Serializable
internal data class WeeklyLimit(val usedPercent: Int, val resetsAt: Long) {
    val startsAt: Long get() = resetsAt - 7 * 86400
}

internal fun interface LimitSource {
    suspend fun weeklyLimit(): WeeklyLimit?
}
