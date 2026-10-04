package skillbench.judge

import kotlinx.serialization.Serializable
import skillbench.config.ClientType
import skillbench.dataset.CaseKey
import skillbench.dataset.EvalCase

@Serializable
data class CaseScore(
    val caseId: Int,
    val key: CaseKey,
    val score: Int,
    val gatePassed: Boolean,
    val answer: String = "",
    val verdict: JudgeVerdict? = null,
) {
    companion object {
        // Case score from the judge's verdict: error != null — a hard gate, the case is zeroed out.
        fun of(case: EvalCase, answer: String, verdict: JudgeVerdict): CaseScore {
            val gatePassed = verdict.error == null
            return CaseScore(
                caseId = case.id,
                key = case.key,
                score = if (gatePassed) verdict.score.coerceIn(0, 100) else 0,
                gatePassed = gatePassed,
                answer = answer,
                verdict = verdict,
            )
        }
    }
}

@Serializable
data class HarnessScore(
    val client: ClientType,
    val model: String,
    val datasetScore: Double,
    val passed: Boolean,
    val caseScores: List<CaseScore> = emptyList(),
)

@Serializable
data class ScoredReport(
    val skill: String,
    val minPassingScore: Int,
    val harnessScores: List<HarnessScore> = emptyList(),
)
