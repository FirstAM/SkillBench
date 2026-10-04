package skillbench.judge

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.serialization.json.Json
import skillbench.dataset.Assertion
import skillbench.dataset.EvalCase
import skillbench.model.RunResult
import skillbench.orchestrator.Orchestrator
import skillbench.session.SessionLogs
import java.io.File

private val logger = KotlinLogging.logger {}

private val judgeSerializer = Json {
    ignoreUnknownKeys = true
    isLenient = true
}

class BenchJudge(
    private val orchestrator: Orchestrator,
    judgePromptPath: String,
    private val sessionLogs: SessionLogs,
    private val maxAttempts: Int = 2,
) {
    // Read the judge instructions once and inline them into every prompt.
    private val judgeInstructions: String = File(judgePromptPath).readText()

    fun scoreCase(case: EvalCase, result: RunResult, globalAssertions: List<Assertion>): CaseScore {
        val prompt = judgePrompt(judgeInstructions, case, result, globalAssertions)
        val verdict = judgeWithRetry(case.id, prompt)

        return CaseScore.of(case, result.finalText, verdict).also { score ->
            sessionLogs.judge(
                "case#${case.id} (${case.key}): score=${score.score}, gatePassed=${score.gatePassed}\n" +
                    "error: ${verdict.error ?: "—"}\nreasoning: ${verdict.reasoning}",
            )
        }
    }

    // Sometimes the judge returns invalid JSON — retry once, with a firm reminder.
    private fun judgeWithRetry(caseId: Int, prompt: String): JudgeVerdict {
        repeat(maxAttempts) { attempt ->
            val request = if (attempt == 0) prompt else "$prompt\n\n$JUDGE_JSON_RETRY_REMINDER"
            // The verdict shape is enforced via structured output, not described in the prompt.
            val raw = orchestrator.complete(request, JUDGE_VERDICT_SCHEMA)
            sessionLogs.orchestrator(
                "case#$caseId, попытка ${attempt + 1}/$maxAttempts\n=== PROMPT ===\n$request\n=== RESPONSE ===\n$raw",
            )
            parseVerdict(raw)?.let { return it }
            logger.warn { "[judge] judge reply is not valid JSON (case#$caseId, attempt ${attempt + 1}/$maxAttempts)" }
        }
        return JudgeVerdict(error = "не удалось разобрать JSON-ответ судьи")
    }

    private fun parseVerdict(raw: String): JudgeVerdict? {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching {
            judgeSerializer.decodeFromString(JudgeVerdict.serializer(), raw.substring(start, end + 1))
        }.getOrNull()
    }
}
