package skillbench.autotune

import io.github.oshai.kotlinlogging.KotlinLogging
import skillbench.benchmark.BenchmarkRunner
import skillbench.config.RunConfig
import skillbench.dataset.Dataset
import skillbench.judge.CaseScore
import skillbench.judge.ScoredReport
import skillbench.orchestrator.Orchestrator
import skillbench.session.SessionLogs
import java.io.File

private val logger = KotlinLogging.logger {}

data class AutoTuneResult(
    val passed: Boolean,
    val iterations: Int,
    val finalReport: ScoredReport,
)

class AutoTuner(
    private val benchmarkRunner: BenchmarkRunner,
    private val tuner: Orchestrator,
    private val skillFile: File,
    private val sessionLogs: SessionLogs,
    private val maxIterations: Int = 5,
) {
    fun tune(config: RunConfig, dataset: Dataset): AutoTuneResult {
        snapshotSkill(0)
        var report = runIteration(0, config, dataset)

        var iteration = 0
        while (!isPassing(report) && iteration < maxIterations) {
            val newSkill = proposeSkill(iteration + 1, report, dataset) ?: break
            skillFile.writeText(newSkill)
            iteration++
            snapshotSkill(iteration)

            report = runIteration(iteration, config, dataset)
        }

        return AutoTuneResult(isPassing(report), iteration, report)
    }

    // A copy of the skill for each iteration in the session directory: the tuner's edit history
    // (iteration 0 — the original SKILL.md before tuning).
    private fun snapshotSkill(iteration: Int) {
        val snapshot = File(sessionLogs.dirPath, "SKILL.iter$iteration.md")
        snapshot.writeText(skillFile.readText())
        logger.info { "[autotune] iteration $iteration skill snapshot saved: ${snapshot.path}" }
    }

    private fun runIteration(iteration: Int, config: RunConfig, dataset: Dataset): ScoredReport {
        val title = if (iteration == 0) "базовый прогон" else "после правки SKILL.md"
        sessionLogs.iteration("АВТОТЮН · ИТЕРАЦИЯ $iteration ($title)")

        val report = benchmarkRunner.runSkillBenchmark(config, dataset)

        val scores = report.harnessScores.joinToString(", ") {
            "${it.client}=${"%.1f".format(it.datasetScore)}${if (it.passed) " PASS" else ""}"
        }
        logger.info { "[autotune] after iteration $iteration: $scores (passing threshold ${report.minPassingScore})" }
        return report
    }

    // Ask the tuner how to fix SKILL.md; null — the proposal is invalid, tuning stops.
    private fun proposeSkill(iteration: Int, report: ScoredReport, dataset: Dataset): String? {
        val failing = failingCases(report)
        logger.info { "[autotune] iteration $iteration: editing ${skillFile.name} based on ${failing.size} failing cases" }

        val prompt = tunePrompt(skillFile.readText(), failing, dataset)
        val proposal = tuner.complete(prompt)
        sessionLogs.orchestrator("[ТЮНЕР] итерация $iteration\n=== PROMPT ===\n$prompt\n=== RESPONSE ===\n$proposal")

        val newSkill = extractSkill(proposal)
        if (newSkill.isBlank() || !newSkill.contains("name:")) {
            logger.warn { "[autotune] tuner returned an invalid SKILL.md — stopping" }
            return null
        }
        val lines = newSkill.lines().size
        if (lines > SKILL_LINES_GUIDELINE * 2) {
            logger.warn { "[autotune] SKILL.md has grown to $lines lines (guideline $SKILL_LINES_GUIDELINE) — the tuner is patching instead of generalizing" }
        }
        return newSkill
    }

    private fun isPassing(report: ScoredReport): Boolean {
       return report.harnessScores.isNotEmpty() && report.harnessScores.all { it.passed }
    }


    // Tune to perfection: fix even cases above the threshold until each reaches PERFECT_SCORE.
    private fun failingCases(report: ScoredReport): List<CaseScore> =
        report.harnessScores.flatMap { it.caseScores }
            .filter { !it.gatePassed || it.score < PERFECT_SCORE }

    private fun extractSkill(raw: String): String {
        var text = raw.trim()
        if (text.startsWith("```")) {
            text = text.substringAfter('\n').substringBeforeLast("```")
        }
        return text.trim() + "\n"
    }

    companion object {
        private const val PERFECT_SCORE = 100
    }
}
