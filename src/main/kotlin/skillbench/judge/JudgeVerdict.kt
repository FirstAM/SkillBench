package skillbench.judge

import kotlinx.serialization.Serializable

@Serializable
data class JudgeVerdict(
    val score: Int = 0,
    val error: String? = null,
    val reasoning: String = "",
)
