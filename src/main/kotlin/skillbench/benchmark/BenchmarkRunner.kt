package skillbench.benchmark

import io.github.oshai.kotlinlogging.KotlinLogging
import skillbench.config.HarnessConfig
import skillbench.config.RunConfig
import skillbench.dataset.Assertion
import skillbench.dataset.Dataset
import skillbench.dataset.EvalCase
import skillbench.dataset.renderInputPrompt
import skillbench.harness.Harness
import skillbench.harness.HarnessFactory
import skillbench.judge.BenchJudge
import skillbench.judge.CaseScore
import skillbench.judge.HarnessScore
import skillbench.judge.ScoredReport
import skillbench.model.RunResult
import skillbench.session.SessionLogs
import kotlin.system.measureTimeMillis

private val logger = KotlinLogging.logger {}

private fun Long.asSeconds(): String = "%.1fs".format(this / 1000.0)

class BenchmarkRunner(
    private val harnessFactory: HarnessFactory,
    private val judge: BenchJudge,
    private val sessionLogs: SessionLogs,
) {

    // Run the skill in each of the configured agents and score the results.
    fun runSkillBenchmark(config: RunConfig, dataset: Dataset) = ScoredReport(
        skill = config.skill,
        minPassingScore = dataset.minPassingScore,
        harnessScores = config.harnesses.map { benchmarkOn(it, config.skill, dataset) },
    )

    // A single harness (agent + skill): stage 1 — run the prompts, stage 2 — judge scoring.
    private fun benchmarkOn(harnessConfig: HarnessConfig, skill: String, dataset: Dataset): HarnessScore {
        val harness = harnessFactory.create(harnessConfig)
        val client = harnessConfig.client.name.lowercase().replace('_', '-')
        val target = harnessConfig.options.baseUrl?.let { " via $it" } ?: " (no base_url — the client's native API)"
        logger.info { "[harness] $client: model '${harnessConfig.model}'$target" }
        harness.setup(skill)

        val runs = runPrompts(harness, skill, dataset.evals)
        val scores = runAssessment(runs, dataset.globalAssertions)

        return harnessScore(harnessConfig, dataset.minPassingScore, scores)
    }

    private fun runPrompts(harness: Harness, skill: String, cases: List<EvalCase>): List<CaseRunResult> =
        cases.map { case ->
            val key = case.key.name.lowercase()
            // Some dataset titles already start with the key ("positive — ...") — don't print it twice.
            val title = case.title?.removePrefix("$key — ")?.let { " — $it" } ?: ""
            logger.info { "  [run]   case#${case.id} ($key)$title" }
            // Full case input: prompt + contents of the attached files (case.files).
            val inputPrompt = case.renderInputPrompt()
            val result: RunResult
            val elapsedMs = measureTimeMillis { result = harness.run(inputPrompt, skill) }
            logger.info { "  [run]   case#${case.id} done in ${elapsedMs.asSeconds()}" }
            sessionLogs.executor(
                "case#${case.id} (${case.key})\nprompt: $inputPrompt\n=== ANSWER ===\n${result.finalText}",
            )
            CaseRunResult(case, result)
        }

    private fun runAssessment(runs: List<CaseRunResult>, globalAssertions: List<Assertion>): List<CaseScore> =
        runs.map { run ->
            logger.info { "  [judge] case#${run.case.id}" }
            val score: CaseScore
            val elapsedMs = measureTimeMillis { score = judge.scoreCase(run.case, run.result, globalAssertions) }
            logger.info { "  [judge] case#${run.case.id} done in ${elapsedMs.asSeconds()}: score=${score.score}" }
            score
        }

    private fun harnessScore(config: HarnessConfig, minScore: Int, scores: List<CaseScore>): HarnessScore {
        val datasetScore = if (scores.isEmpty()) 0.0 else scores.map { it.score }.average()
        return HarnessScore(
            client = config.client,
            model = config.model,
            datasetScore = datasetScore,
            passed = datasetScore >= minScore,
            caseScores = scores,
        )
    }
}

private data class CaseRunResult(val case: EvalCase, val result: RunResult)
